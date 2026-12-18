package com.music.bitchord.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.TelevisoreVideos
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.giradischi_preamp
import com.music.bitchord.sharedui.resources.televisore_corpo
import com.music.bitchord.sharedui.resources.televisore_manopola_alta
import com.music.bitchord.sharedui.resources.televisore_manopola_bassa
import com.music.bitchord.sharedui.resources.televisore_vetro
import kotlin.math.exp
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

// Televisore skin: Leo's photo of a cream 1970s television, 932 x 714, scaled to the
// screen. Whatever plays shows inside the tube: the listener's own video for the song
// (or for every song), else the song's music video, else its cover. The top knob
// changes channel (next song), the bottom one opens the equaliser, the little switch
// is play/pause, and the speaker grille glows with the music.
const val TV_W = 932f
const val TV_H = 714f
internal const val TV_RATIO = TV_W / TV_H

/** The tube's glass: the hole cut in the body picture. The picture goes under it. */
val TV_SCREEN = Rect(82f, 76f, 649f, 520f)

/** Where the picture is drawn: the glass plus a little under the bezel, so no seam shows. */
internal val TV_PICTURE = Rect(TV_SCREEN.left - 4f, TV_SCREEN.top - 4f, TV_SCREEN.right + 4f, TV_SCREEN.bottom + 4f)

internal val TV_KNOB_TOP = Offset(802f, 145f)
internal val TV_KNOB_BOTTOM = Offset(805f, 295f)
internal const val TV_KNOB_R = 42f
/** The knobs' touch area, a little larger than the knob for a finger. */
internal const val TV_KNOB_TOUCH_R = 60f
/** The power switch between the tube and the knobs, and its touch area. */
internal val TV_SWITCH = Rect(690f, 185f, 735f, 260f)
/** The speaker grille under the knobs. */
internal val TV_GRILLE = Rect(738f, 372f, 870f, 528f)

/** What fills the screen, in order of preference. */
internal enum class TelevisoreShows { OWN_VIDEO, MUSIC_VIDEO, COVER }

/** The listener's own video wins, then the music video, then the cover. */
internal fun televisoreShows(ownVideo: String?, musicVideo: Boolean): TelevisoreShows = when {
    ownVideo != null -> TelevisoreShows.OWN_VIDEO
    musicVideo -> TelevisoreShows.MUSIC_VIDEO
    else -> TelevisoreShows.COVER
}

/** How long the tube's interference lasts when a song starts. */
const val TV_WARM_UP_MS = 2_600

/**
 * How strong the warm-up interference is at [t], 0 (song start) to 1 (clear):
 * full for the first moments, then fading, clean for the last fifth.
 */
fun televisoreInterference(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return when {
        c < 0.25f -> 1f
        c < 0.8f -> 1f - (c - 0.25f) / 0.55f
        else -> 0f
    }
}

/** How long before the song's end the tube switches off. */
const val TV_OFF_MS = 900L

/**
 * How far the switch-off has gone, 0 (picture on) to 1 (dark), for a song of
 * [durationMs] at [progress]: the last [TV_OFF_MS] of every song. Unknown
 * lengths never switch off.
 */
fun televisoreOff(progress: Float, durationMs: Long): Float {
    if (durationMs <= TV_OFF_MS * 2) return 0f
    val remaining = (1f - progress.coerceIn(0f, 1f)) * durationMs
    return (1f - remaining / TV_OFF_MS).coerceIn(0f, 1f)
}

/** Whether [point], in picture coordinates, is on the screen's glass. */
internal fun onTelevisoreScreen(point: Offset): Boolean = TV_SCREEN.contains(point)

private val Avorio = Color(0xFFEDE3CC)
private val CaldoTenue = Color(0xFFFFC772)

@Composable
internal fun TelevisoreNowPlaying(
    song: Song,
    durationMs: Long,
    artwork: Any?,
    isPlaying: Boolean,
    liked: Boolean,
    previousEnabled: Boolean,
    nextEnabled: Boolean,
    canSeek: Boolean,
    shown: () -> Float,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onFavorite: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onMenu: () -> Unit,
    onOpenPicker: (() -> Unit)?,
    pane: PlayerPane,
    lyricsPane: @Composable (Boolean) -> Unit,
    queuePane: @Composable (Boolean) -> Unit,
    lyrics: @Composable () -> Unit,
    volume: (@Composable () -> Unit)?,
    quality: @Composable () -> Unit,
    actions: @Composable (compactToFit: Boolean) -> Unit,
    landscape: Boolean,
    onToggleRotate: (() -> Unit)?,
    reduceAnimation: Boolean,
    video: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    preview: Boolean = false,
) {
    val prefs by PlayerSettings.televisorePrefs.collectAsStateWithLifecycle()
    val videos by PlayerSettings.televisoreVideos.collectAsStateWithLifecycle()
    val calm = prefs.calm || reduceAnimation
    var choosing by remember { mutableStateOf(false) }
    // Which choice the gallery is open for: this song, or every song.
    var forAllSongs by remember { mutableStateOf(false) }
    val songId by rememberUpdatedState(song.videoId)
    val picker = if (preview) null else PlayerPlatform.host.rememberPersonalVideoPicker { uri ->
        val now = PlayerSettings.televisoreVideos.value
        PlayerSettings.setTelevisoreVideos(if (forAllSongs) now.copy(allSongs = uri) else now.withSong(songId, uri))
    }
    val ownVideo = if (preview || picker == null) null else videos.forSong(song.videoId)
    val export by PlayerPlatform.host.televisoreExport.collectAsStateWithLifecycle()
    // The picture the player is showing for this song: a matched music video, or the song's own.
    val companion by PlayerPlatform.host.musicVideoCompanionId.collectAsStateWithLifecycle()
    val musicVideoId = if (video == null || preview) null else companion ?: song.videoId.takeIf { song.isVideo }
    val exportLine = export.takeIf { it.songId == song.videoId && !preview }?.let { e ->
        e.progress?.let { "Sto creando il video… ${(it * 100).toInt().coerceIn(0, 100)}%" } ?: e.message
    }
    val background = Brush.verticalGradient(listOf(Color(0xFF2B2722), Color(0xFF1E1B18), Color(0xFF141210)))

    val machine: @Composable (Modifier) -> Unit = { m ->
        if (pane == PlayerPane.Main || preview) {
            TelevisoreSet(
                song = song,
                durationMs = durationMs,
                progress = shown,
                artwork = artwork,
                isPlaying = isPlaying,
                calm = calm,
                scanlines = prefs.scanlines,
                blackWhite = prefs.blackWhite,
                preview = preview,
                ownVideo = ownVideo,
                autoExport = prefs.autoExport,
                exportLine = exportLine,
                musicVideo = video != null && !preview,
                musicVideoId = musicVideoId,
                nextEnabled = nextEnabled,
                onNext = onNext,
                onPlayPause = onPlayPause,
                onHoldScreen = if (picker != null) ({ choosing = true }) else null,
                onHold = onOpenPicker,
                modifier = m,
            )
        } else {
            Box(m.then(Modifier.statusBarsPadding())) {
                if (pane == PlayerPane.Lyrics) lyricsPane(true) else queuePane(true)
            }
        }
    }
    val buttons: @Composable (Dp) -> Unit = { size ->
        if (onToggleRotate != null && !preview) VintageRoundBtn(Icons.Rounded.ScreenRotation, size, false, onToggleRotate)
        VintageRoundBtn(Icons.Rounded.MoreHoriz, size, false, onMenu)
        VintageRoundBtn(
            if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, size, false, onFavorite,
            tint = if (liked) Color(0xFFFF5A7A) else Lavanda,
        )
        VintageRoundBtn(Icons.Rounded.FastRewind, size, false, onPrevious, enabled = previousEnabled)
        VintageRoundBtn(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, size, true, onPlayPause)
        VintageRoundBtn(Icons.Rounded.FastForward, size, false, onNext, enabled = nextEnabled)
        if (!preview) {
            Image(
                painterResource(Res.drawable.giradischi_preamp), null,
                modifier = Modifier.size(size).clip(CircleShape).clickable { PlayerPlatform.host.openEqualizer() },
            )
        }
    }
    val lyricStrip: @Composable (Modifier) -> Unit = { m ->
        if (pane == PlayerPane.Main && !preview) {
            Box(m, contentAlignment = Alignment.CenterStart) {
                CompositionLocalProvider(LocalLyricStripMaxLines provides 2) { key(song.swipeIdentity) { lyrics() } }
            }
        }
    }

    Box(modifier.fillMaxSize().background(background)) {
        if (!landscape) {
            Column(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 4.dp)) {
                Box(Modifier.fillMaxWidth().weight(1f).statusBarsPadding(), contentAlignment = Alignment.Center) {
                    if (pane == PlayerPane.Main || preview) {
                        machine(Modifier.fillMaxWidth().aspectRatio(TV_RATIO))
                    } else {
                        machine(Modifier.fillMaxSize())
                    }
                }
                lyricStrip(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 24.dp))
                VintageInfo(song, Modifier.fillMaxWidth().padding(horizontal = 24.dp))
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) { buttons(38.dp) }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) { quality() }
                VintageSeek(durationMs, shown, canSeek, onScrub, onScrubFinished)
                volume?.let { Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) { it() } }
                actions(true)
            }
        } else {
            Row(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Box(Modifier.fillMaxHeight().weight(1.15f), contentAlignment = Alignment.Center) {
                    machine(Modifier.aspectRatio(TV_RATIO))
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(horizontal = 24.dp),
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    VintageInfo(song, Modifier.fillMaxWidth())
                    lyricStrip(Modifier.fillMaxWidth().heightIn(max = 90.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        buttons(44.dp)
                    }
                    Column {
                        quality()
                        VintageSeek(durationMs, shown, canSeek, onScrub, onScrubFinished)
                        volume?.invoke()
                    }
                    actions(true)
                }
            }
        }
        if (picker != null) {
            TelevisoreVideoChoice(
                open = choosing,
                videos = videos,
                songId = song.videoId,
                onPick = { all ->
                    forAllSongs = all
                    choosing = false
                    picker()
                },
                onRemove = { all ->
                    val now = PlayerSettings.televisoreVideos.value
                    PlayerSettings.setTelevisoreVideos(if (all) now.copy(allSongs = null) else now.withSong(song.videoId, null))
                    choosing = false
                },
                onExport = ownVideo?.let { uri ->
                    {
                        PlayerPlatform.host.exportTelevisoreVideo(song, uri, durationMs, share = true)
                        choosing = false
                    }
                },
                onDismiss = { choosing = false },
            )
        }
    }
}

/** What moves on the set, read only while drawing. */
private class TelevisoreMotion {
    /** The speaker grille's glow, 0 to 1. */
    var glow = 0f
    var bass = 0f
}

@Composable
private fun TelevisoreSet(
    song: Song,
    durationMs: Long,
    progress: () -> Float,
    artwork: Any?,
    isPlaying: Boolean,
    calm: Boolean,
    scanlines: Boolean,
    blackWhite: Boolean,
    preview: Boolean,
    ownVideo: String?,
    autoExport: Boolean,
    exportLine: String?,
    musicVideo: Boolean,
    musicVideoId: String?,
    nextEnabled: Boolean,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
    onHoldScreen: (() -> Unit)?,
    onHold: (() -> Unit)?,
    modifier: Modifier,
) {
    val motion = remember { TelevisoreMotion().apply { if (preview) glow = 0.4f } }
    val frame = remember { mutableLongStateOf(0L) }
    val live = !preview && !calm
    val scope = rememberCoroutineScope()
    val topKnob = remember { Animatable(0f) }
    val bottomKnob = remember { Animatable(0f) }
    // The tube warming up at every new song: a few seconds of interference
    // (snow, a rolling band, torn lines) clearing into the picture.
    val warmUp = remember { Animatable(0f) }
    LaunchedEffect(song.swipeIdentity, calm) {
        if (calm || preview) return@LaunchedEffect
        warmUp.snapTo(1f)
        warmUp.animateTo(0f, tween(TV_WARM_UP_MS, easing = LinearEasing))
    }
    val snow = remember { televisoreSnow() }
    var ownRendered by remember(ownVideo) { mutableStateOf(false) }
    var musicRendered by remember(musicVideoId) { mutableStateOf(false) }
    // Automatic export: once the song with the listener's video has played to its end.
    val progressNow by rememberUpdatedState(progress)
    LaunchedEffect(song.swipeIdentity, ownVideo, autoExport, isPlaying) {
        val uri = ownVideo ?: return@LaunchedEffect
        if (!autoExport || !isPlaying || preview || durationMs <= 0L) return@LaunchedEffect
        snapshotFlow { progressNow() >= 0.97f }.first { it }
        PlayerPlatform.host.exportTelevisoreVideo(song, uri, durationMs, share = false)
    }

    if (live && isPlaying) {
        DisposableEffect(Unit) {
            PlayerPlatform.host.setVisualizerActive(true)
            onDispose { PlayerPlatform.host.setVisualizerActive(false) }
        }
    }
    LaunchedEffect(live, isPlaying) {
        if (!live) {
            motion.glow = 0f
            frame.longValue += 1
            return@LaunchedEffect
        }
        val raw = FloatArray(AuralisMeter.SPECTRUM_BANDS)
        var last = 0L
        var clock = 0f
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0.001f, 0.1f)
            last = now
            clock += dt
            val target = when {
                !isPlaying -> 0f
                PlayerPlatform.host.readVisualizerSpectrum(raw) -> {
                    // The low bands, where the beat is.
                    var sum = 0f
                    val n = (raw.size / 4).coerceAtLeast(1)
                    for (i in 0 until n) sum += raw[i]
                    (sum / n).coerceIn(0f, 1f)
                }
                else -> 0.35f + 0.25f * kotlin.math.sin(clock * 5.2f).let { it * it }
            }
            val k = if (target > motion.bass) 14f else 4f
            motion.bass += (target - motion.bass) * (1f - exp(-dt * k))
            motion.glow = motion.bass
            frame.longValue = now
            if (!isPlaying && motion.bass < 0.003f) {
                motion.glow = 0f
                frame.longValue = now + 1
                break
            }
        }
    }

    val hold by rememberUpdatedState(onHold)
    val holdScreen by rememberUpdatedState(onHoldScreen)
    BoxWithConstraints(
        modifier
            .clipToBounds()
            .then(
                if (preview) Modifier else Modifier.pointerInput(Unit) {
                    // One long-press for the whole set: on the glass it chooses the
                    // listener's video, elsewhere it opens the layout picker. Taps
                    // pass through to the knobs and the video's own buttons.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                        val scale = size.width / TV_W
                        val onGlass = onTelevisoreScreen(Offset(down.position.x / scale, down.position.y / scale))
                        val action = if (onGlass) holdScreen ?: hold else hold
                        if (action != null) {
                            held.consume()
                            action()
                        }
                    }
                },
            ),
    ) {
        val s = maxWidth.value / TV_W
        fun dp(v: Float) = (v * s).dp

        // 1. The picture, under the body: only the glass lets it through.
        Box(
            Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .offset(dp(TV_PICTURE.left), dp(TV_PICTURE.top))
                .size(dp(TV_PICTURE.width), dp(TV_PICTURE.height))
                .clipToBounds()
                .background(Color.Black)
                // Only black and white needs its own layer to blend in; otherwise the
                // video draws straight, untouched.
                .then(if (blackWhite) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } else Modifier),
        ) {
            when (televisoreShows(ownVideo, musicVideo)) {
                TelevisoreShows.OWN_VIDEO -> ownVideo?.let { uri ->
                    if (!ownRendered) LayoutArtwork(artwork, Modifier.fillMaxSize())
                    PlayerPlatform.host.PersonalVideo(
                        uri = uri,
                        playing = isPlaying,
                        restartKey = song.swipeIdentity,
                        onRenderedChanged = { ownRendered = it },
                        onError = {
                            val now = PlayerSettings.televisoreVideos.value
                            PlayerSettings.setTelevisoreVideos(now.without(uri))
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                TelevisoreShows.MUSIC_VIDEO -> {
                    // The music video fills the whole tube, cropped at the edges, with no
                    // buttons or labels over it.
                    if (!musicRendered || musicVideoId == null) LayoutArtwork(artwork, Modifier.fillMaxSize())
                    if (musicVideoId != null) {
                        PlayerPlatform.host.MusicVideo(
                            videoId = musicVideoId,
                            fit = false,
                            onRenderedChanged = { musicRendered = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                TelevisoreShows.COVER -> LayoutArtwork(artwork, Modifier.fillMaxSize())
            }
            // The tube itself: lines, darker corners, black and white, the warm-up glow.
            Canvas(Modifier.fillMaxSize()) {
                if (blackWhite) drawRect(Color.Gray, blendMode = BlendMode.Saturation)
                // The picture stays clean: lines and shading only in the outer tenth.
                drawTubeEdge(scanlines)
                val w = warmUp.value
                if (w > 0f) drawWarmUp(1f - w, snow)
                // The end of the song: the classic switch-off, the picture folding into a
                // bright line, the line into a dot, the dot fading out.
                val off = if (preview) 0f else televisoreOff(progress(), durationMs)
                if (off > 0f) drawSwitchOff(off, calm)
            }
        }
        // What the export is doing, on the glass's top edge.
        if (exportLine != null) {
            Box(
                Modifier
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .offset(dp(TV_SCREEN.left), dp(TV_SCREEN.top + 18f))
                    .size(dp(TV_SCREEN.width), dp(60f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    exportLine,
                    color = Color.White, fontSize = 12.sp, maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        // 2. The set itself, with the glass cut out.
        Image(
            painterResource(Res.drawable.televisore_corpo), null,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
        )
        // 3. The glass's own reflections over the picture.
        Image(
            painterResource(Res.drawable.televisore_vetro), null,
            modifier = Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .offset(dp(TV_SCREEN.left), dp(TV_SCREEN.top))
                .size(dp(TV_SCREEN.width), dp(TV_SCREEN.height)),
            contentScale = ContentScale.FillBounds,
        )
        // 4. The speaker grille's glow.
        Canvas(Modifier.fillMaxSize()) {
            frame.longValue // redraw on every animation frame
            val g = motion.glow
            if (g > 0.01f) {
                val sc = size.width / TV_W
                val r = Rect(TV_GRILLE.left * sc, TV_GRILLE.top * sc, TV_GRILLE.right * sc, TV_GRILLE.bottom * sc)
                drawRect(
                    Brush.radialGradient(
                        listOf(CaldoTenue.copy(alpha = 0.32f * g), Color.Transparent),
                        center = r.center,
                        radius = r.maxDimension * 0.7f,
                    ),
                    topLeft = r.topLeft,
                    size = r.size,
                    blendMode = BlendMode.Screen,
                )
            }
        }
        // 5. The knobs: they turn when used.
        TelevisoreKnob(Res.drawable.televisore_manopola_alta, TV_KNOB_TOP, s, topKnob.value)
        TelevisoreKnob(Res.drawable.televisore_manopola_bassa, TV_KNOB_BOTTOM, s, bottomKnob.value)
        if (!preview) {
            TelevisoreTouch(TV_KNOB_TOP, s, enabled = nextEnabled) {
                scope.launch { topKnob.animateTo(topKnob.value + 30f, tween(if (calm) 1 else 220)) }
                onNext()
            }
            TelevisoreTouch(TV_KNOB_BOTTOM, s, enabled = true) {
                scope.launch { bottomKnob.animateTo(bottomKnob.value + 30f, tween(if (calm) 1 else 220)) }
                PlayerPlatform.host.openEqualizer()
            }
            Box(
                Modifier
                    .offset(dp(TV_SWITCH.left), dp(TV_SWITCH.top))
                    .size(dp(TV_SWITCH.width), dp(TV_SWITCH.height))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onPlayPause),
            )
        }
    }
}

private const val SNOW_W = 192
private const val SNOW_H = 144

/** A tile of grey noise, drawn once; each frame shows a different part of it. */
private fun televisoreSnow(): ImageBitmap {
    val image = ImageBitmap(SNOW_W, SNOW_H)
    val canvas = androidx.compose.ui.graphics.Canvas(image)
    val random = Random(1970)
    val levels = 6
    val points = List(levels) { ArrayList<Offset>() }
    for (y in 0 until SNOW_H) for (x in 0 until SNOW_W) {
        points[random.nextInt(levels)].add(Offset(x + 0.5f, y + 0.5f))
    }
    val paint = Paint().apply { strokeWidth = 1f }
    points.forEachIndexed { i, list ->
        val v = i / (levels - 1f)
        paint.color = Color(v, v, v, 1f)
        canvas.drawPoints(PointMode.Points, list, paint)
    }
    return image
}

/**
 * The warm-up at [t], 0 (song start) to 1 (clear): a white flash, snow over
 * the picture, a dark band rolling up and a few torn bright lines, all clearing.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWarmUp(t: Float, snow: ImageBitmap) {
    val strength = televisoreInterference(t)
    if (t < 0.08f) drawRect(Color(0xFFF4F1E6).copy(alpha = 0.5f * (1f - t / 0.08f)))
    if (strength <= 0f) return
    val w = size.width
    val h = size.height
    // Show half the tile, from a new place every frame, stretched over the glass.
    val sx = Random.nextInt(SNOW_W / 2)
    val sy = Random.nextInt(SNOW_H / 2)
    drawImage(
        snow,
        srcOffset = IntOffset(sx, sy),
        srcSize = IntSize(SNOW_W / 2, SNOW_H / 2),
        dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
        alpha = 0.85f * strength,
        filterQuality = FilterQuality.None,
    )
    // The rolling band: a darker stripe climbing the screen.
    val bandH = h * 0.22f
    val bandY = h - ((t * 2.3f) % 1f) * (h + bandH)
    drawRect(Color.Black.copy(alpha = 0.35f * strength), topLeft = Offset(0f, bandY), size = Size(w, bandH))
    // A few torn lines.
    repeat(3) {
        val y = Random.nextFloat() * h
        val lineH = (1.5f + Random.nextFloat() * 3f).dp.toPx()
        drawRect(Color.White.copy(alpha = 0.45f * strength), topLeft = Offset(0f, y), size = Size(w, lineH))
    }
}

/** The outer part of the glass, as a share of the screen's shorter side, where the tube shows. */
const val TV_EDGE = 0.10f

/**
 * The tube's edge: darker towards the bezel and, with [scanlines], faint lines —
 * only in the outer [TV_EDGE] of the screen, so the picture itself stays clear.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTubeEdge(scanlines: Boolean) {
    val w = size.width
    val h = size.height
    val band = minOf(w, h) * TV_EDGE
    val dark = Color.Black.copy(alpha = 0.5f)
    drawRect(Brush.verticalGradient(listOf(dark, Color.Transparent), startY = 0f, endY = band), size = Size(w, band))
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, dark), startY = h - band, endY = h),
        topLeft = Offset(0f, h - band), size = Size(w, band),
    )
    drawRect(Brush.horizontalGradient(listOf(dark, Color.Transparent), startX = 0f, endX = band), size = Size(band, h))
    drawRect(
        Brush.horizontalGradient(listOf(Color.Transparent, dark), startX = w - band, endX = w),
        topLeft = Offset(w - band, 0f), size = Size(band, h),
    )
    if (!scanlines) return
    val step = 3.dp.toPx().coerceAtLeast(2f)
    val line = (step * 0.4f).coerceAtLeast(1f)
    val lineColor = Color.Black.copy(alpha = 0.2f)
    var y = 0f
    while (y < h) {
        if (y < band || y > h - band) {
            drawRect(lineColor, topLeft = Offset(0f, y), size = Size(w, line))
        } else {
            drawRect(lineColor, topLeft = Offset(0f, y), size = Size(band, line))
            drawRect(lineColor, topLeft = Offset(w - band, y), size = Size(band, line))
        }
        y += step
    }
}

/** The tube switching off, [t] from 0 (on) to 1 (dark). Calm: a plain fade. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSwitchOff(t: Float, calm: Boolean) {
    if (calm) {
        drawRect(Color.Black.copy(alpha = t))
        return
    }
    val w = size.width
    val h = size.height
    val glow = Color(0xFFF4F1E6)
    // 0 to 0.45: the picture closes from top and bottom into a line.
    // 0.45 to 0.75: the line shrinks to a dot. 0.75 to 1: the dot fades.
    val fold = (t / 0.45f).coerceIn(0f, 1f)
    val shrink = ((t - 0.45f) / 0.30f).coerceIn(0f, 1f)
    val fade = ((t - 0.75f) / 0.25f).coerceIn(0f, 1f)
    val lineH = (h * (1f - fold)).coerceAtLeast(2.dp.toPx())
    val lineW = w * (1f - shrink * 0.985f)
    val top = (h - lineH) / 2f
    val left = (w - lineW) / 2f
    // Dark everywhere outside the shrinking band.
    drawRect(Color.Black, size = Size(w, top))
    drawRect(Color.Black, topLeft = Offset(0f, top + lineH), size = Size(w, h - top - lineH))
    drawRect(Color.Black, topLeft = Offset(0f, top), size = Size(left, lineH))
    drawRect(Color.Black, topLeft = Offset(left + lineW, top), size = Size(w - left - lineW, lineH))
    // The band brightens as it closes, then the dot glows and fades.
    drawRect(glow.copy(alpha = (0.15f + 0.85f * fold) * (1f - fade)), topLeft = Offset(left, top), size = Size(lineW, lineH))
    if (shrink > 0f) {
        drawCircle(
            Brush.radialGradient(
                listOf(glow.copy(alpha = 0.9f * (1f - fade)), Color.Transparent),
                center = center,
                radius = 10.dp.toPx() + lineW * 0.1f,
            ),
            radius = 10.dp.toPx() + lineW * 0.1f,
            center = center,
        )
    }
}

@Composable
private fun TelevisoreKnob(
    image: org.jetbrains.compose.resources.DrawableResource,
    at: Offset,
    scale: Float,
    angle: Float,
) {
    Image(
        painterResource(image), null,
        modifier = Modifier
            .offset(((at.x - TV_KNOB_R) * scale).dp, ((at.y - TV_KNOB_R) * scale).dp)
            .size((2 * TV_KNOB_R * scale).dp)
            .graphicsLayer { rotationZ = angle },
        contentScale = ContentScale.FillBounds,
    )
}

@Composable
private fun TelevisoreTouch(at: Offset, scale: Float, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .offset(((at.x - TV_KNOB_TOUCH_R) * scale).dp, ((at.y - TV_KNOB_TOUCH_R) * scale).dp)
            .size((2 * TV_KNOB_TOUCH_R * scale).dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
    )
}

/**
 * The choice that a long press on the glass opens: one of the listener's own
 * videos for this song or for every song, or none. Drawn inside the player
 * (the player is already a sheet), closed by a tap outside it.
 */
@Composable
private fun TelevisoreVideoChoice(
    open: Boolean,
    videos: TelevisoreVideos,
    songId: String,
    onPick: (forAllSongs: Boolean) -> Unit,
    onRemove: (forAllSongs: Boolean) -> Unit,
    onExport: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    AnimatedVisibility(open, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .navigationBarsPadding()
                    .padding(12.dp)
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF26231F))
                    // Taps on the card stay on the card.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .padding(vertical = 10.dp),
            ) {
                Text(
                    "Il tuo video sullo schermo",
                    color = Avorio, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
                if (onExport != null) ChoiceRow("Crea il video con la canzone", onExport)
                ChoiceRow("Scegli un video per questo brano") { onPick(false) }
                ChoiceRow("Scegli un video per tutti i brani") { onPick(true) }
                if (songId in videos.bySong) ChoiceRow("Togli il video di questo brano") { onRemove(false) }
                if (videos.allSongs != null) ChoiceRow("Togli il video per tutti i brani") { onRemove(true) }
                Text(
                    "Il video scelto resta solo su questo telefono e non cambia l'audio.",
                    color = Grigio, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun ChoiceRow(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = Lavanda, fontSize = 16.sp,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
    )
}

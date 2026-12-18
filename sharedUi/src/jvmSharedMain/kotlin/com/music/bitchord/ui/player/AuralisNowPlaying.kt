package com.music.bitchord.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.model.Song
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.auralis_cono
import com.music.bitchord.sharedui.resources.auralis_corpo
import com.music.bitchord.sharedui.resources.giradischi_preamp
import kotlin.math.exp
import kotlin.math.sin
import org.jetbrains.compose.resources.painterResource

// Auralis skin: Leo's tube-amplifier picture (horn, seven meters, two tubes, cassette deck)
// drawn in its own 832 x 1248 frame scaled to the screen. The cover sits in the horn, the
// meters, tubes, lamps and SIGNAL INTEGRITY marker follow the music after the equaliser,
// and the cassette comes alive on play: reels turn, the tape moves from one reel to the
// other with the song and a warm light comes on inside.
private const val AU_W = 832f
private const val AU_H = 1248f
private const val AU_RATIO = AU_W / AU_H

// The horn's mouth, where the cover goes.
private const val HORN_CX = 415f
private const val HORN_CY = 228f
private const val HORN_RX = 223f
private const val HORN_RY = 159f

// The seven meter windows (left, right edges) and their lit span.
private val METER_X = floatArrayOf(261f, 292f, 306f, 338f, 352f, 385f, 400f, 432f, 447f, 480f, 494f, 526f, 540f, 572f)
private const val METER_TOP = 607f
private const val METER_BOTTOM = 782f
private const val METER_SEGMENTS = 24

private val TUBE_LEFT = Offset(174f, 598f)
private val TUBE_RIGHT = Offset(658f, 600f)
private val LAMP_LEFT = Offset(147f, 827f)
private val LAMP_RIGHT = Offset(687f, 828f)
private const val SIGNAL_X0 = 327f
private const val SIGNAL_X1 = 502f
private const val SIGNAL_Y = 842f

// Cassette deck: the window, the two reels and the five keys.
private val CASSETTE = Rect(179f, 903f, 361f, 972f)
private val REEL_LEFT = Offset(230f, 937f)
private val REEL_RIGHT = Offset(320f, 938f)
private const val PACK_MIN = 10.5f
private const val PACK_MAX = 17f
private val KEYS_X = floatArrayOf(173f, 208f, 211f, 246f, 248f, 284f, 286f, 322f, 324f, 361f)
private const val KEY_TOP = 990f
private const val KEY_BOTTOM = 1017f

private val TUBE_DRIVE = Offset(168f, 756f)
private const val KNOB_R = 34f

private val Amber = Color(0xFFFFB347)
private val OvalShape = GenericShape { size, _ -> addOval(Rect(0f, 0f, size.width, size.height)) }

@Composable
internal fun AuralisNowPlaying(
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
    modifier: Modifier = Modifier,
    preview: Boolean = false,
) {
    val prefs by PlayerSettings.auralisPrefs.collectAsStateWithLifecycle()
    val calm = prefs.calm || reduceAnimation
    val background = Brush.verticalGradient(listOf(Color(0xFF161617), Color(0xFF2A2A2B), Color(0xFF1B1B1C), Color(0xFF0D0D0E)))
    val hold = Modifier.openLayoutOnHold(onOpenPicker)

    val machine: @Composable (Modifier) -> Unit = { m ->
        if (pane == PlayerPane.Main || preview) {
            AuralisMachine(
                artwork = artwork,
                isPlaying = isPlaying,
                liked = liked,
                progress = shown,
                calm = calm,
                preview = preview,
                previousEnabled = previousEnabled,
                nextEnabled = nextEnabled,
                onPrevious = onPrevious,
                onPlayPause = onPlayPause,
                onNext = onNext,
                onFavorite = onFavorite,
                modifier = m.then(hold),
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
                        machine(Modifier.aspectRatio(AU_RATIO, matchHeightConstraintsFirst = true))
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
                machine(Modifier.aspectRatio(AU_RATIO, matchHeightConstraintsFirst = true))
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
    }
}

/** What moves on the machine, read only while drawing. */
private class AuralisMotion {
    val meter = AuralisMeterState()
    /** The cassette's inner light, 0 (off) to 1. */
    var light = 0f
    /** Reel drive, 0 (stopped) to 1 (full speed). */
    var drive = 0f
    var leftAngle = 0f
    var rightAngle = 0f
}

@Composable
private fun AuralisMachine(
    artwork: Any?,
    isPlaying: Boolean,
    liked: Boolean,
    progress: () -> Float,
    calm: Boolean,
    preview: Boolean,
    previousEnabled: Boolean,
    nextEnabled: Boolean,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onFavorite: () -> Unit,
    modifier: Modifier,
) {
    val motion = remember {
        AuralisMotion().apply {
            if (preview) {
                AuralisMeter.standIn(1.7f, meter.bars)
                meter.bars.copyInto(meter.peaks)
                meter.tubeLeft = 0.6f
                meter.tubeRight = 0.5f
                meter.lampLeft = 0.6f
                meter.lampRight = 0.5f
                meter.signal = 0.5f
                light = 0.8f
            }
        }
    }
    val frame = remember { mutableLongStateOf(0L) }
    val live = !preview
    val progressNow by rememberUpdatedState(progress)

    if (live && isPlaying) {
        DisposableEffect(Unit) {
            PlayerPlatform.host.setVisualizerActive(true)
            onDispose { PlayerPlatform.host.setVisualizerActive(false) }
        }
    }
    LaunchedEffect(live, isPlaying, calm) {
        if (!live) return@LaunchedEffect
        val raw = FloatArray(AuralisMeter.SPECTRUM_BANDS)
        val seven = FloatArray(AuralisMeter.BARS)
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0.001f, 0.1f)
            last = now
            val m = motion.meter
            m.clock += dt
            val targets = when {
                !isPlaying -> null
                PlayerPlatform.host.readVisualizerSpectrum(raw) -> seven.also { AuralisMeter.sevenBands(raw, it) }
                else -> seven.also { AuralisMeter.standIn(m.clock, it) }
            }
            AuralisMeter.step(m, targets, dt, calm)
            val on = if (isPlaying) 1f else 0f
            motion.light += (on - motion.light) * (1f - exp(-dt * if (calm) 2f else 3.5f))
            if (motion.light < 0.002f) motion.light = 0f
            motion.drive += (on - motion.drive) * (1f - exp(-dt * if (calm) 1.5f else 2.5f))
            if (motion.drive < 0.002f) motion.drive = 0f
            if (motion.drive > 0f) {
                // Constant tape speed: the smaller pack turns faster. Calm: slower still.
                val p = progressNow().coerceIn(0f, 1f)
                val leftR = PACK_MAX + (PACK_MIN - PACK_MAX) * p
                val rightR = PACK_MIN + (PACK_MAX - PACK_MIN) * p
                val speed = dt * motion.drive * (if (calm) 900f else 2600f)
                motion.leftAngle = (motion.leftAngle + speed / leftR) % 360f
                motion.rightAngle = (motion.rightAngle + speed / rightR) % 360f
            }
            frame.longValue = now
            if (!isPlaying && m.idle && motion.light == 0f && motion.drive == 0f) break
        }
    }

    BoxWithConstraints(modifier.clipToBounds()) {
        val s = maxWidth.value / AU_W
        fun dp(v: Float) = (v * s).dp
        Image(
            painterResource(Res.drawable.auralis_corpo), null,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
        )
        // The cover in the horn's mouth, under the horn's own seams and shading.
        Box(
            Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .offset(dp(HORN_CX - HORN_RX), dp(HORN_CY - HORN_RY))
                .size(dp(2 * HORN_RX), dp(2 * HORN_RY))
                .clip(OvalShape),
        ) {
            LayoutArtwork(artwork, Modifier.fillMaxSize())
            Image(
                painterResource(Res.drawable.auralis_cono), null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            frame.longValue // redraw on every animation frame
            withTransform({ scale(size.width / AU_W, size.height / AU_H, Offset.Zero) }) {
                drawMeters(motion.meter)
                drawTubes(motion.meter)
                drawCassette(motion, progressNow().coerceIn(0f, 1f), isPlaying, liked)
            }
        }
        if (!preview) {
            // The deck's keys work: rewind, stop, play, fast forward, and the round one is the heart.
            val keyActions: List<Pair<() -> Unit, Boolean>> = listOf(
                onPrevious to previousEnabled,
                { if (isPlaying) onPlayPause() } to true,
                { if (!isPlaying) onPlayPause() } to true,
                onNext to nextEnabled,
                onFavorite to true,
            )
            keyActions.forEachIndexed { i, (action, enabled) ->
                val x0 = KEYS_X[i * 2]
                val x1 = KEYS_X[i * 2 + 1]
                // A finger needs more room than the key's picture: reach half-way to the neighbours and well above and below.
                val left = if (i == 0) x0 - 10f else (KEYS_X[i * 2 - 1] + x0) / 2f
                val right = if (i == 4) x1 + 10f else (x1 + KEYS_X[i * 2 + 2]) / 2f
                DeckKey(
                    keyRect = Rect(x0, KEY_TOP, x1, KEY_BOTTOM),
                    touchRect = Rect(left, KEY_TOP - 22f, right, KEY_BOTTOM + 22f),
                    scale = s,
                    enabled = enabled,
                    onClick = action,
                )
            }
            // The TUBE DRIVE knob opens the equaliser, like the Giradischi's preamp.
            Box(
                Modifier
                    .offset(dp(TUBE_DRIVE.x - KNOB_R), dp(TUBE_DRIVE.y - KNOB_R))
                    .size(dp(2 * KNOB_R))
                    .clip(CircleShape)
                    .clickable { PlayerPlatform.host.openEqualizer() },
            )
        }
    }
}

@Composable
private fun DeckKey(keyRect: Rect, touchRect: Rect, scale: Float, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        Modifier
            .offset((touchRect.left * scale).dp, (touchRect.top * scale).dp)
            .size((touchRect.width * scale).dp, (touchRect.height * scale).dp)
            .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick),
    ) {
        if (pressed) {
            // The key sinks: shaded and a touch lower.
            Box(
                Modifier
                    .offset(((keyRect.left - touchRect.left) * scale).dp, ((keyRect.top - touchRect.top + 1.5f) * scale).dp)
                    .size((keyRect.width * scale).dp, (keyRect.height * scale).dp)
                    .background(Color.Black.copy(alpha = 0.38f)),
            )
        }
    }
}

private fun segmentColor(k: Int): Color {
    val f = (k + 0.5f) / METER_SEGMENTS
    return when {
        f < 0.5f -> lerp(Color(0xFF52FF6E), Color(0xFFB8FF3C), f / 0.5f)
        f < 0.78f -> lerp(Color(0xFFE8FF3A), Color(0xFFFFC233), (f - 0.5f) / 0.28f)
        else -> lerp(Color(0xFFFFA22E), Color(0xFFFF5A2A), (f - 0.78f) / 0.22f)
    }
}

private fun DrawScope.drawMeters(m: AuralisMeterState) {
    val pitch = (METER_BOTTOM - METER_TOP) / METER_SEGMENTS
    val segH = pitch * 0.72f
    for (bar in 0 until AuralisMeter.BARS) {
        val x0 = METER_X[bar * 2] + 8f
        val x1 = METER_X[bar * 2 + 1] - 7f
        val lit = AuralisMeter.litSegments(m.bars[bar], METER_SEGMENTS)
        val peak = AuralisMeter.litSegments(m.peaks[bar], METER_SEGMENTS) - 1
        for (k in 0 until METER_SEGMENTS) {
            val y = METER_BOTTOM - (k + 1) * pitch + (pitch - segH) / 2f
            val color = segmentColor(k)
            when {
                k < lit -> {
                    drawRect(color.copy(alpha = 0.22f), Offset(x0 - 2.5f, y - 2f), Size(x1 - x0 + 5f, segH + 4f), blendMode = BlendMode.Plus)
                    drawRect(color, Offset(x0, y), Size(x1 - x0, segH))
                }
                k == peak && peak >= lit -> drawRect(color.copy(alpha = 0.85f), Offset(x0, y), Size(x1 - x0, segH))
                else -> drawRect(color.copy(alpha = 0.07f), Offset(x0, y), Size(x1 - x0, segH))
            }
        }
    }
    // SIGNAL INTEGRITY: a glowing marker that rides the scale with the overall level.
    val x = SIGNAL_X0 + (SIGNAL_X1 - SIGNAL_X0) * (m.signal * 1.5f).coerceIn(0f, 1f)
    val glow = 0.25f + 0.75f * (m.signal * 2f).coerceIn(0f, 1f)
    drawCircle(
        Brush.radialGradient(listOf(Amber.copy(alpha = 0.55f * glow), Color.Transparent), Offset(x, SIGNAL_Y), 10f),
        10f, Offset(x, SIGNAL_Y), blendMode = BlendMode.Plus,
    )
    drawRect(Amber.copy(alpha = glow), Offset(x - 1.2f, SIGNAL_Y - 7f), Size(2.4f, 14f))
}

private fun DrawScope.drawTubes(m: AuralisMeterState) {
    val flicker = 0.025f * sin(m.clock * 41f) + 0.015f * sin(m.clock * 23f)
    for ((center, level) in listOf(TUBE_LEFT to m.tubeLeft, TUBE_RIGHT to m.tubeRight)) {
        // A warm idle glow while the machine is on; brighter with the music.
        val g = (0.16f + 0.84f * level + flicker * level).coerceIn(0f, 1f)
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFFFFD58F).copy(alpha = 0.85f * g), Color(0xFFFF9A30).copy(alpha = 0.4f * g), Color.Transparent),
                center, 48f,
            ),
            48f, center, blendMode = BlendMode.Plus,
        )
        drawOval(
            Color(0xFFFFF4C8).copy(alpha = g),
            Offset(center.x - 3.2f, center.y - 12f), Size(6.4f, 24f), blendMode = BlendMode.Plus,
        )
    }
    for ((center, level) in listOf(LAMP_LEFT to m.lampLeft, LAMP_RIGHT to m.lampRight)) {
        val g = (0.2f + 0.8f * level).coerceIn(0f, 1f)
        drawCircle(
            Brush.radialGradient(listOf(Amber.copy(alpha = 0.95f * g), Amber.copy(alpha = 0.25f * g), Color.Transparent), center, 13f),
            13f, center, blendMode = BlendMode.Plus,
        )
    }
}

private fun DrawScope.drawCassette(motion: AuralisMotion, progress: Float, isPlaying: Boolean, liked: Boolean) {
    val light = motion.light
    val signal = motion.meter.signal
    clipRect(CASSETTE.left, CASSETTE.top, CASSETTE.right, CASSETTE.bottom) {
        // The inner light: warm, breathing a little with the music.
        if (light > 0f) {
            val a = light * (0.2f + 0.1f * signal)
            drawRoundRect(
                Brush.verticalGradient(
                    listOf(Color(0xFFFFC27A).copy(alpha = a), Color(0xFFFF8A3A).copy(alpha = a * 0.55f)),
                    CASSETTE.top, CASSETTE.bottom,
                ),
                CASSETTE.topLeft, CASSETTE.size, CornerRadius(4f), blendMode = BlendMode.Plus,
            )
        }
        val leftR = PACK_MAX + (PACK_MIN - PACK_MAX) * progress
        val rightR = PACK_MIN + (PACK_MAX - PACK_MIN) * progress
        drawReel(REEL_LEFT, leftR, motion.leftAngle, light)
        drawReel(REEL_RIGHT, rightR, motion.rightAngle, light)
        // The tape between the packs, lit from behind.
        if (light > 0f) {
            drawLine(
                Color(0xFFFFD9A0).copy(alpha = 0.35f * light),
                Offset(REEL_LEFT.x, REEL_LEFT.y + leftR),
                Offset(REEL_RIGHT.x, REEL_RIGHT.y + rightR),
                strokeWidth = 1.2f, blendMode = BlendMode.Plus,
            )
        }
    }
    // ▶ shows a green light while playing; the round key is red when the song is liked.
    keyGlow(2, Color(0xFF7CFF6A), if (isPlaying) 0.55f else 0f)
    keyGlow(4, Color(0xFFFF4A4A), if (liked) 0.6f else 0f)
}

private fun DrawScope.drawReel(center: Offset, packR: Float, angle: Float, light: Float) {
    // The tape pack: dark brown, catching the inner light on its edge.
    drawCircle(Color(0xFF2B1D16), packR, center)
    drawCircle(
        Brush.radialGradient(listOf(Color.Transparent, Color(0xFFB06A3A).copy(alpha = 0.18f + 0.35f * light)), center, packR),
        packR, center,
    )
    drawCircle(Color(0xFF8E8E90), 7.6f, center, style = Stroke(2.2f))
    drawCircle(Color(0xFF1A1A1B), 6.4f, center)
    rotate(angle, center) {
        for (i in 0 until 6) {
            rotate(i * 60f, center) {
                drawRect(Color(0xFFCFCFD2), Offset(center.x - 0.9f, center.y - 6.4f), Size(1.8f, 3.2f))
            }
        }
        // A glint that turns with the hub, so the motion shows even in the dark.
        drawCircle(Color.White.copy(alpha = 0.25f + 0.5f * light), 1.3f, Offset(center.x, center.y - 4.6f))
    }
    drawCircle(Color(0xFF6E6E72), 1.6f, center)
}

private fun DrawScope.keyGlow(index: Int, color: Color, alpha: Float) {
    if (alpha <= 0f) return
    val x0 = KEYS_X[index * 2]
    val x1 = KEYS_X[index * 2 + 1]
    val c = Offset((x0 + x1) / 2f, (KEY_TOP + KEY_BOTTOM) / 2f)
    drawCircle(
        Brush.radialGradient(listOf(color.copy(alpha = alpha), Color.Transparent), c, 11f),
        11f, c, blendMode = BlendMode.Plus,
    )
}

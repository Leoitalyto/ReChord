package com.music.bitchord.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.model.Song
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.giradischi_braccio
import com.music.bitchord.sharedui.resources.giradischi_piatto
import com.music.bitchord.sharedui.resources.giradischi_preamp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import org.jetbrains.compose.resources.painterResource

// Giradischi skin: a photographic turntable (plate + arm) drawn in a fixed 672 x 853 frame
// that is scaled to the screen. The arm rests at the side, lands at the start of the disc on
// play, slides toward the centre with the song and goes back to the side on pause.
private const val TT_W = 672f
private const val TT_H = 853f
private const val TT_RATIO = TT_W / TT_H
private val TT_CENTER = Offset(181f, 430f)
private const val TT_RADIUS = 392f
private val TT_LABEL_CENTER = Offset(168f, 425f)
private const val TT_LABEL_R = 199f
private val TT_SPINDLE = Offset(170f, 425f)
private val TT_PIVOT = Offset(598f, 158f)
private val TT_TIP = Offset(598f, 720f)
private const val TT_ARM_X = 547f
private const val TT_ARM_Y = 33f
private const val TT_ARM_W = 125f
private const val TT_ARM_H = 695f

private val Lavanda = Color(0xFFD9D2FF)
private val Grigio = Color(0xFFA9A6B8)
private val Viola = Color(0xFF9B7BFF)

private fun rotatePoint(p: Offset, pivot: Offset, deg: Float): Offset {
    val r = Math.toRadians(deg.toDouble())
    val c = cos(r).toFloat()
    val s = sin(r).toFloat()
    val dx = p.x - pivot.x
    val dy = p.y - pivot.y
    return Offset(pivot.x + dx * c - dy * s, pivot.y + dx * s + dy * c)
}

/** Arm angle for which the needle lands [target] design-units away from the disc centre. */
private fun angleForRadius(target: Float): Float {
    var best = 0f
    var bestDiff = Float.MAX_VALUE
    var a = -45f
    while (a <= 45f) {
        val d = (rotatePoint(TT_TIP, TT_PIVOT, a) - TT_CENTER).getDistance()
        val diff = abs(d - target)
        if (diff < bestDiff) {
            bestDiff = diff
            best = a
        }
        a += 0.1f
    }
    return best
}

// Where the needle must land when playing starts: the light glint on the disc groove.
private val TT_GLINT = Offset(428f, 737f)
// Real lowest point of the arm picture (the needle).
private val TT_NEEDLE = Offset(607.75f, 727f)
private val START_ANGLE = Math.toDegrees(
    kotlin.math.atan2((TT_PIVOT.x - TT_GLINT.x).toDouble(), (TT_GLINT.y - TT_PIVOT.y).toDouble()),
).toFloat()
// The arm is a little too short to reach the glint by turning alone: slide it along itself.
private val START_SHIFT = TT_GLINT - rotatePoint(TT_NEEDLE, TT_PIVOT, START_ANGLE)
private val END_ANGLE = angleForRadius(0.56f * TT_RADIUS)

private fun fmtTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}

@Composable
internal fun GiradischiNowPlaying(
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
    val prefs by PlayerSettings.giradischiPrefs.collectAsStateWithLifecycle()
    val calm = prefs.calm || reduceAnimation
    val background = Brush.verticalGradient(listOf(Color(0xFF1B1A21), Color(0xFF0E0E12), Color(0xFF09090C)))
    val hold = Modifier.openLayoutOnHold(onOpenPicker)

    val table: @Composable (Modifier) -> Unit = { m ->
        if (pane == PlayerPane.Main || preview) {
            Turntable(
                artwork = artwork,
                isPlaying = isPlaying,
                progress = shown,
                label = prefs.label,
                rpm = prefs.rpm,
                showArm = prefs.showArm,
                fullCover = prefs.fullCover,
                calm = calm,
                canSeek = canSeek && !preview,
                onScrub = onScrub,
                onScrubFinished = onScrubFinished,
                modifier = m.then(hold),
            )
        } else {
            Box(m.then(Modifier.statusBarsPadding())) {
                if (pane == PlayerPane.Lyrics) lyricsPane(true) else queuePane(true)
            }
        }
    }
    val buttons: @Composable (Dp) -> Unit = { size ->
        if (onToggleRotate != null && !preview) RoundBtn(Icons.Rounded.ScreenRotation, size, false, onToggleRotate)
        RoundBtn(Icons.Rounded.MoreHoriz, size, false, onMenu)
        RoundBtn(
            if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, size, false, onFavorite,
            tint = if (liked) Color(0xFFFF5A7A) else Lavanda,
        )
        RoundBtn(Icons.Rounded.FastRewind, size, false, onPrevious, enabled = previousEnabled)
        RoundBtn(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, size, true, onPlayPause)
        RoundBtn(Icons.Rounded.FastForward, size, false, onNext, enabled = nextEnabled)
        if (!preview) {
            Image(
                painterResource(Res.drawable.giradischi_preamp), null,
                modifier = Modifier.size(size).clip(CircleShape).clickable { PlayerPlatform.host.openEqualizer() },
            )
        }
    }

    Box(modifier.fillMaxSize().background(background)) {
        if (!landscape) {
            if (pane == PlayerPane.Main || preview) {
                table(Modifier.fillMaxWidth().aspectRatio(TT_RATIO).align(Alignment.TopStart))
            } else {
                table(Modifier.fillMaxWidth().fillMaxHeight(0.55f).align(Alignment.TopStart))
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 4.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f).padding(end = 8.dp, bottom = 6.dp), verticalArrangement = Arrangement.Bottom) {
                        if (pane == PlayerPane.Main && !preview) {
                            Box(Modifier.fillMaxWidth().height(84.dp).padding(bottom = 6.dp), contentAlignment = Alignment.CenterStart) {
                                CompositionLocalProvider(LocalLyricStripMaxLines provides 2) {
                                    key(song.swipeIdentity) { lyrics() }
                                }
                            }
                        }
                        GiradischiInfo(song, Modifier.fillMaxWidth())
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        buttons(36.dp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) { quality() }
                GiradischiSeek(durationMs, shown, canSeek, onScrub, onScrubFinished)
                volume?.let { Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) { it() } }
                actions(true)
            }
        } else {
            Row(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                table(Modifier.fillMaxHeight().aspectRatio(TT_RATIO))
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(horizontal = 24.dp),
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    GiradischiInfo(song, Modifier.fillMaxWidth())
                    if (pane == PlayerPane.Main && !preview) {
                        Box(Modifier.fillMaxWidth().heightIn(max = 90.dp)) { CompositionLocalProvider(LocalLyricStripMaxLines provides 2) { key(song.swipeIdentity) { lyrics() } } }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        buttons(44.dp)
                    }
                    Column {
                        quality()
                        GiradischiSeek(durationMs, shown, canSeek, onScrub, onScrubFinished)
                        volume?.invoke()
                    }
                    actions(true)
                }
            }
        }
    }
}

@Composable
private fun GiradischiInfo(song: Song, modifier: Modifier) {
    Column(modifier) {
        Text(
            text = song.title.orEmpty(), color = Lavanda, fontSize = 20.5.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(text = song.artist, color = Grigio, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun GiradischiSeek(
    durationMs: Long,
    shown: () -> Float,
    canSeek: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
) {
    val p = shown().coerceIn(0f, 1f)
    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(fmtTime((p * durationMs).toLong()), color = Grigio, fontSize = 11.sp)
        Slider(
            value = p,
            onValueChange = onScrub,
            onValueChangeFinished = onScrubFinished,
            enabled = canSeek,
            colors = SliderDefaults.colors(
                thumbColor = Lavanda, activeTrackColor = Viola, inactiveTrackColor = Color(0x33FFFFFF),
                disabledThumbColor = Grigio, disabledActiveTrackColor = Color(0x55FFFFFF),
            ),
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
        )
        Text(fmtTime(durationMs), color = Grigio, fontSize = 11.sp)
    }
}

@Composable
private fun RoundBtn(
    icon: ImageVector,
    size: Dp,
    active: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = Lavanda,
) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    if (active) listOf(Color(0xFF8E6BFF), Color(0xFF4B2FB8)) else listOf(Color(0xFF3A3846), Color(0xFF1C1B24)),
                ),
            )
            .border(1.dp, Color(0x33FFFFFF), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(size * 0.55f))
    }
}

@Composable
private fun Turntable(
    artwork: Any?,
    isPlaying: Boolean,
    progress: () -> Float,
    label: Int,
    rpm: Int,
    showArm: Boolean,
    fullCover: Boolean,
    calm: Boolean,
    canSeek: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    modifier: Modifier,
) {
    var spin by remember { mutableFloatStateOf(0f) }
    var speed by remember { mutableFloatStateOf(0f) }
    val degPerSec = when (rpm) { 45 -> 270f; 78 -> 468f; else -> 200f }
    val target by rememberUpdatedState(if (isPlaying && !calm) degPerSec else 0f)
    LaunchedEffect(isPlaying, calm) {
        var last = androidx.compose.runtime.withFrameNanos { it }
        while (isPlaying || speed > 1f) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            val dt = (now - last) / 1_000_000_000f
            last = now
            speed += (target - speed) * min(1f, dt * 2.5f)
            spin = (spin + speed * dt) % 360f
        }
        speed = 0f
    }
    val engaged = remember { Animatable(0f) }
    LaunchedEffect(isPlaying, calm) {
        val to = if (isPlaying) 1f else 0f
        if (calm) engaged.snapTo(to) else engaged.animateTo(to, tween(1000, easing = FastOutSlowInEasing))
    }
    val accent = LocalPlayerAccent.current

    BoxWithConstraints(modifier.clipToBounds()) {
        val s = maxWidth.value / TT_W
        fun dp(v: Float) = (v * s).dp
        Image(
            painterResource(Res.drawable.giradischi_piatto), null,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
        )
        // cover spread over the whole disc: see-through, so the grooves still show
        if (fullCover && label == 0) {
            val r = TT_RADIUS - 8f
            Box(
                Modifier
                    // no incoming limits: a limited parent would shrink or re-centre the circle
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .offset(dp(TT_CENTER.x - r), dp(TT_CENTER.y - r))
                    .size(dp(2 * r))
                    .clip(CircleShape)
                    .graphicsLayer { rotationZ = spin; alpha = 0.55f },
            ) { LayoutArtwork(artwork, Modifier.fillMaxSize()) }
        }
        // spinning label
        Box(
            Modifier
                .offset(dp(TT_LABEL_CENTER.x - TT_LABEL_R), dp(TT_LABEL_CENTER.y - TT_LABEL_R))
                .size(dp(2 * TT_LABEL_R))
                .clip(CircleShape)
                .graphicsLayer { rotationZ = spin },
        ) {
            when (label) {
                0 -> LayoutArtwork(artwork, Modifier.fillMaxSize())
                1 -> Box(Modifier.fillMaxSize().background(accent))
                else -> Box(
                    Modifier.fillMaxSize().background(
                        Brush.sweepGradient(
                            listOf(Color(0xFF7C4DFF), Color(0xFFD16BA5), Color(0xFF3F51B5), Color(0xFF7C4DFF)),
                        ),
                    ),
                )
            }
        }
        Box(
            Modifier
                .offset(dp(TT_LABEL_CENTER.x - TT_LABEL_R), dp(TT_LABEL_CENTER.y - TT_LABEL_R))
                .size(dp(2 * TT_LABEL_R))
                .border(dp(3f), Color.Black.copy(alpha = 0.8f), CircleShape),
        )
        // spindle: polished chrome
        Box(
            Modifier
                .offset(dp(TT_SPINDLE.x - 12f), dp(TT_SPINDLE.y - 12f))
                .size(dp(24f))
                .clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        listOf(
                            Color(0xFFF7F9FC), Color(0xFF8C9199), Color(0xFF2E3136), Color(0xFFD5D9DF),
                            Color(0xFF5A5F66), Color(0xFFFFFFFF), Color(0xFF7C818A), Color(0xFF26292D), Color(0xFFF7F9FC),
                        ),
                    ),
                )
                .border(dp(1.2f), Color(0xFF15171A), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(dp(15f)).clip(CircleShape).background(
                    Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0xFFB6BBC3), Color(0xFF50555C), Color(0xFFE9ECF0))),
                ),
            )
            Box(
                Modifier.size(dp(5f)).offset(dp(-3f), dp(-3.5f)).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color.White, Color.Transparent))),
            )
        }
        if (showArm) {
            Image(
                painterResource(Res.drawable.giradischi_braccio), null,
                modifier = Modifier
                    .offset(dp(TT_ARM_X), dp(TT_ARM_Y))
                    .size(dp(TT_ARM_W), dp(TT_ARM_H))
                    .graphicsLayer {
                        val p = progress().coerceIn(0f, 1f)
                        val play = START_ANGLE + (END_ANGLE - START_ANGLE) * p
                        rotationZ = play * engaged.value
                        val k = (1f - p) * engaged.value
                        translationX = START_SHIFT.x * s * density * k
                        translationY = START_SHIFT.y * s * density * k
                        transformOrigin = TransformOrigin(
                            (TT_PIVOT.x - TT_ARM_X) / TT_ARM_W,
                            (TT_PIVOT.y - TT_ARM_Y) / TT_ARM_H,
                        )
                    },
                contentScale = ContentScale.FillBounds,
            )
            if (canSeek) {
                val seekNow by rememberUpdatedState(onScrub)
                val doneNow by rememberUpdatedState(onScrubFinished)
                Box(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        var active = false
                        detectDragGestures(
                            onDragStart = { active = it.x > size.width * 0.55f },
                            onDragEnd = { if (active) doneNow(); active = false },
                            onDragCancel = { if (active) doneNow(); active = false },
                        ) { change, _ ->
                            if (!active) return@detectDragGestures
                            change.consume()
                            val u = size.width / TT_W
                            val dx = TT_PIVOT.x * u - change.position.x
                            val dy = change.position.y - TT_PIVOT.y * u
                            val deg = Math.toDegrees(kotlin.math.atan2(dx.toDouble(), dy.toDouble())).toFloat()
                            seekNow(((deg - START_ANGLE) / (END_ANGLE - START_ANGLE)).coerceIn(0f, 1f))
                        }
                    },
                )
            }
        }
    }
}

package com.music.bitchord.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.data.model.Song

// Pieces shared by the vintage player skins (Giradischi, Auralis): title and
// artist, seek bar with times, and the round buttons.

internal val Lavanda = Color(0xFFD9D2FF)
internal val Grigio = Color(0xFFA9A6B8)
internal val Viola = Color(0xFF9B7BFF)

internal fun vintageTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}

@Composable
internal fun VintageInfo(song: Song, modifier: Modifier) {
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
internal fun VintageSeek(
    durationMs: Long,
    shown: () -> Float,
    canSeek: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
) {
    val p = shown().coerceIn(0f, 1f)
    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(vintageTime((p * durationMs).toLong()), color = Grigio, fontSize = 11.sp)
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
        Text(vintageTime(durationMs), color = Grigio, fontSize = 11.sp)
    }
}

@Composable
internal fun VintageRoundBtn(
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

package com.music.bitchord.ui.player

import android.content.Intent
import android.net.Uri
import android.util.Log
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.ui.rememberIsForeground
import kotlin.math.roundToInt

private const val TAG = "PersonalVideo"

/**
 * The Televisore's gallery button: the system photo picker, videos only, which
 * needs no permission. The grant is made to last across restarts; where the
 * system refuses that, the video still plays now, and a later start that can't
 * read it drops it (see [AndroidPersonalVideo]'s onError).
 */
@Composable
internal fun rememberAndroidPersonalVideoPicker(onPicked: (String) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val picked by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Log.w(TAG, "no lasting grant for the picked video")
        }
        picked(uri.toString())
    }
    return remember(launcher) {
        val open: () -> Unit = {
            try {
                launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            } catch (e: android.content.ActivityNotFoundException) {
                Log.w(TAG, "video picker unavailable")
            }
        }
        open
    }
}

/**
 * One of the listener's own videos, muted and looping, cropped to fill the
 * bounds. Its own small player, separate from the music's: the audio track is
 * switched off and audio focus left alone, so it never opens an audio output
 * and the music (USB and bit-perfect paths included) is untouched. Held only
 * while the app is on screen and released when it leaves composition.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun AndroidPersonalVideo(
    uri: String,
    playing: Boolean,
    restartKey: Any?,
    onRenderedChanged: (Boolean) -> Unit,
    onError: () -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val foreground = rememberIsForeground()
    val report by rememberUpdatedState(onRenderedChanged)
    val failed by rememberUpdatedState(onError)
    var rendered by remember(uri) { mutableStateOf(false) }
    var aspect by remember(uri) { mutableFloatStateOf(16f / 9f) }
    var view by remember { mutableStateOf<TextureView?>(null) }

    val player = remember(uri, foreground) {
        if (!foreground) return@remember null
        ExoPlayer.Builder(context)
            .build()
            .apply {
                volume = 0f
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .build()
                setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, /* handleAudioFocus = */ false)
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(Uri.parse(uri)))
                prepare()
            }
    }
    DisposableEffect(player) {
        val p = player ?: return@DisposableEffect onDispose { }
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                rendered = true
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "personal video failed: ${error.errorCodeName}")
                rendered = false
                // A file gone or no longer readable is forgotten; anything else
                // (a decoder hiccup) only falls back to the cover this time.
                if (error.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED until PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                ) {
                    failed()
                }
            }
        }
        p.addListener(listener)
        onDispose {
            p.removeListener(listener)
            p.release()
            rendered = false
        }
    }
    DisposableEffect(player, view) {
        val p = player
        val target = view
        if (p != null && target != null) p.setVideoTextureView(target)
        onDispose { if (p != null && target != null) p.clearVideoTextureView(target) }
    }
    LaunchedEffect(player, restartKey) {
        player?.seekTo(0L)
    }
    LaunchedEffect(player, playing) {
        player?.playWhenReady = playing
    }
    LaunchedEffect(rendered) { report(rendered) }
    DisposableEffect(Unit) { onDispose { report(false) } }

    val alpha by animateFloatAsState(if (rendered) 1f else 0f, tween(320), label = "personalVideoAlpha")
    Box(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    isOpaque = false
                    this.alpha = 0f
                    view = this
                }
            },
            update = {
                it.alpha = alpha
                // Like any video being watched, it keeps the screen awake while it plays.
                it.keepScreenOn = rendered && playing
            },
            onRelease = {
                it.keepScreenOn = false
                if (view === it) view = null
            },
            // The picture at its own shape, overflowing the bounds and cropped by the clip.
            modifier = Modifier.layout { measurable, constraints ->
                val width = constraints.maxWidth
                val height = if (constraints.hasBoundedHeight) constraints.maxHeight else (width / aspect).roundToInt()
                val wider = width.toFloat() / height.coerceAtLeast(1) > aspect
                val (w, h) = if (wider) width to (width / aspect).roundToInt() else (height * aspect).roundToInt() to height
                val placeable = measurable.measure(Constraints.fixed(w.coerceAtLeast(1), h.coerceAtLeast(1)))
                layout(width, height) { placeable.place((width - w) / 2, (height - h) / 2) }
            },
        )
    }
}

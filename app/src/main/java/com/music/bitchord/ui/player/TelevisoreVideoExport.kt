package com.music.bitchord.ui.player

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbFilter
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.TelevisorePrefs
import com.music.bitchord.download.Downloads
import com.music.bitchord.sharedui.resources.Res
import java.io.File
import kotlin.coroutines.resume
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.ExperimentalResourceApi
import com.music.bitchord.data.DebugLog as Log

/**
 * The Televisore's "video with the song": the listener's own video inside Leo's
 * television photo, the song as its sound, as long as the song — the video loops
 * when shorter and is cut when longer — with the tube's lines, the warm-up
 * interference and the switch-off at the end, as on the player. Saved to
 * Movies/ReChord (one per song, replaced on a new export) and, when asked,
 * handed to the share sheet (WhatsApp, e-mail…). One export at a time.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object TelevisoreVideoExport {

    private const val TAG = "TelevisoreExport"

    /** Output frame: the photo's proportions, sides a multiple of 16 for every encoder. */
    const val OUT_W = 1248
    const val OUT_H = 960

    /** About 10 MB a minute with the sound: small enough for a chat. */
    private const val VIDEO_BITRATE = 1_300_000

    private val scope = MainScope()
    private val queue = Mutex()
    private val _state = MutableStateFlow(TelevisoreExportUi())
    val state: StateFlow<TelevisoreExportUi> = _state.asStateFlow()

    /** Songs whose automatic export already ran this session, so a replay doesn't redo it. */
    private val autoDone = HashSet<String>()

    /** The screen's rectangle in the output frame, in pixels. */
    fun screenRect(): RectF = RectF(
        TV_SCREEN.left / TV_W * OUT_W,
        TV_SCREEN.top / TV_H * OUT_H,
        TV_SCREEN.right / TV_W * OUT_W,
        TV_SCREEN.bottom / TV_H * OUT_H,
    )


    fun export(context: Context, song: Song, videoUri: String, durationMs: Long, share: Boolean) {
        val app = context.applicationContext
        if (!share) {
            // Automatic: once per song and session.
            if (!autoDone.add(song.videoId)) return
        }
        scope.launch {
            queue.withLock { run(app, song, videoUri, durationMs, share) }
        }
    }

    private suspend fun run(context: Context, song: Song, videoUri: String, durationMs: Long, share: Boolean) {
        _state.value = TelevisoreExportUi(song.videoId, 0f, null)
        val prefs = AppSettings.televisorePrefs.value
        val audio = audioFor(song)
        if (audio == null) {
            finish(song, "Serve la connessione per questo brano")
            return
        }
        val overlay = try {
            TelevisoreOverlay.create(prefs, durationMs)
        } catch (e: Exception) {
            Log.w(TAG, "overlay failed", e)
            finish(song, "Non riesco a creare il video")
            return
        }
        val folder = File(context.cacheDir, "shared").apply { mkdirs() }
        val out = File(folder, "televisore.mp4")
        val ok = transform(context, song, videoUri, audio, overlay, prefs, out)
        overlay.recycleBitmaps()
        if (!ok) {
            finish(song, "Non riesco a creare il video")
            return
        }
        val saved = saveVideoToGallery(context, out, televisoreFileLabel(song.artist, song.title), prefix = "rechord-televisore", replace = true)
        if (share) {
            shareVideoIntent(context, out)?.let { send ->
                runCatching {
                    context.startActivity(
                        Intent.createChooser(send, "Condividi il video").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.onFailure { Log.w(TAG, "no share sheet", it) }
            }
        }
        finish(song, if (saved) "Video salvato in Galleria" else "Video creato, ma non salvato in Galleria")
    }

    private suspend fun finish(song: Song, message: String) {
        _state.value = TelevisoreExportUi(song.videoId, null, message)
        delay(4_000L)
        if (_state.value.songId == song.videoId && _state.value.progress == null) _state.value = TelevisoreExportUi()
    }

    /** Where the song's sound comes from: its own file, a download, or YouTube's Opus. */
    private sealed interface Audio {
        class Local(val uri: String) : Audio
        class Stream(val factory: androidx.media3.datasource.DataSource.Factory, val uri: Uri) : Audio
    }

    private suspend fun audioFor(song: Song): Audio? {
        val key = song.videoId
        if (key.startsWith("content://") || key.startsWith("file://")) return Audio.Local(key)
        withContext(Dispatchers.IO) { runCatching { Downloads.verifiedSavedUri(key) }.getOrNull() }
            ?.let { return Audio.Local(it) }
        return runCatching { shareOpusFor(song) }.getOrNull()?.let { (factory, uri) -> Audio.Stream(factory, uri) }
    }

    private suspend fun transform(
        context: Context,
        song: Song,
        videoUri: String,
        audio: Audio,
        overlay: TelevisoreOverlay,
        prefs: TelevisorePrefs,
        out: File,
    ): Boolean {
        val screen = screenRect()
        val screenW = (screen.width().toInt() and 1.inv()).coerceAtLeast(2)
        val screenH = (screen.height().toInt() and 1.inv()).coerceAtLeast(2)
        val videoEffects = buildList {
            // Fill the tube, cropping what overflows, then place it where the tube is.
            add(Presentation.createForWidthAndHeight(screenW, screenH, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
            add(IntoScreen(screen))
            if (prefs.blackWhite) add(RgbFilter.createGrayscaleFilter())
        }
        val video = EditedMediaItem.Builder(MediaItem.fromUri(videoUri))
            .setRemoveAudio(true)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()
        val songItem = when (audio) {
            is Audio.Local -> MediaItem.fromUri(audio.uri)
            is Audio.Stream -> MediaItem.Builder().setUri(audio.uri).setTag(SongAudio).build()
        }
        val sound = EditedMediaItem.Builder(songItem).setRemoveVideo(true).build()
        // The song sets the length; the video loops under it.
        val composition = Composition.Builder(
            listOf(
                EditedMediaItemSequence.Builder(video).setIsLooping(true).build(),
                EditedMediaItemSequence.Builder(sound).build(),
            ),
        )
            .setEffects(Effects(emptyList(), listOf(OverlayEffect(listOf(overlay)))))
            .build()
        val songFactory: MediaSource.Factory = when (audio) {
            is Audio.Stream -> DefaultMediaSourceFactory(audio.factory)
            is Audio.Local -> DefaultMediaSourceFactory(context)
        }

        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setAssetLoaderFactory(
                        DefaultAssetLoaderFactory(
                            context,
                            DefaultDecoderFactory.Builder(context).build(),
                            Clock.DEFAULT,
                            RoutingSourceFactory(DefaultMediaSourceFactory(context), songFactory),
                            DataSourceBitmapLoader(context),
                        ),
                    )
                    .setEncoderFactory(
                        DefaultEncoderFactory.Builder(context)
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(VIDEO_BITRATE).build())
                            .build(),
                    )
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            Log.w(TAG, "export failed", exportException)
                            if (cont.isActive) cont.resume(false)
                        }
                    })
                    .build()
                out.delete()
                transformer.start(composition, out.path)
                // Progress, twice a second, while it runs.
                val handler = Handler(Looper.getMainLooper())
                val holder = ProgressHolder()
                val poll = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                            _state.value = TelevisoreExportUi(song.videoId, holder.progress / 100f, null)
                        }
                        handler.postDelayed(this, 500L)
                    }
                }
                handler.post(poll)
                cont.invokeOnCancellation { handler.post { transformer.cancel() } }
            }
        }
    }

}

/** The saved file's name part for a song: artist and title, kept to safe characters. */
internal fun televisoreFileLabel(artist: String?, title: String?): String {
    val raw = "${artist.orEmpty()} ${title.orEmpty()}"
    return raw.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
        .trim().replace(Regex(" +"), " ").take(60).trim().ifBlank { "video" }
}

/**
 * Puts the tube-sized picture where the tube is in the output frame. Works in
 * GL's normalised coordinates: x and y from -1 to 1, y upwards.
 */
@androidx.annotation.OptIn(UnstableApi::class)
private class IntoScreen(private val screen: RectF) : MatrixTransformation {
    override fun configure(inputWidth: Int, inputHeight: Int): Size =
        Size(TelevisoreVideoExport.OUT_W, TelevisoreVideoExport.OUT_H)

    override fun getMatrix(presentationTimeUs: Long): Matrix = Matrix().apply {
        val w = TelevisoreVideoExport.OUT_W.toFloat()
        val h = TelevisoreVideoExport.OUT_H.toFloat()
        setScale(screen.width() / w, screen.height() / h)
        postTranslate(screen.centerX() / w * 2f - 1f, 1f - screen.centerY() / h * 2f)
    }
}

/**
 * The television over every frame: the body with the glass cut out and the
 * glass's reflections, the tube's lines and darker corners, and — only for the
 * first seconds and the last moment — the warm-up interference and the
 * switch-off. Outside those moments the same still bitmap is returned, so it
 * is uploaded once.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class TelevisoreOverlay private constructor(
    private val body: Bitmap,
    private val glass: Bitmap,
    private val prefs: TelevisorePrefs,
    private val durationMs: Long,
) : BitmapOverlay() {
    private val w = TelevisoreVideoExport.OUT_W
    private val h = TelevisoreVideoExport.OUT_H
    private val screen = TelevisoreVideoExport.screenRect()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val snow = Bitmap.createBitmap(192, 144, Bitmap.Config.ARGB_8888).apply {
        val random = Random(1970)
        val pixels = IntArray(width * height) {
            val v = random.nextInt(256)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        setPixels(pixels, 0, width, 0, 0, width, height)
    }
    private val moving = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    // Last: drawing it needs everything above.
    private val still = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(it, null, 0f, 0f) }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val ms = presentationTimeUs / 1000L
        val warm = if (prefs.calm) 1f else (ms.toFloat() / TV_WARM_UP_MS).coerceIn(0f, 1f)
        val off = if (durationMs > 0) televisoreOff(ms.toFloat() / durationMs, durationMs) else 0f
        if (warm >= 1f && off <= 0f) return still
        draw(moving, warm.takeIf { it < 1f }, off, ms.toFloat())
        return moving
    }

    fun recycleBitmaps() {
        still.recycle()
        moving.recycle()
        snow.recycle()
        body.recycle()
        glass.recycle()
    }

    private fun draw(target: Bitmap, warm: Float?, off: Float, ms: Float) {
        target.eraseColor(0)
        val c = Canvas(target)
        c.save()
        c.clipRect(screen)
        if (warm != null) drawWarmUp(c, warm, ms)
        if (off > 0f) drawOff(c, off)
        // As on the player: the picture clear, lines and shading only in the outer tenth.
        val band = minOf(screen.width(), screen.height()) * TV_EDGE
        val dark = 0x80000000.toInt()
        fun edge(x0: Float, y0: Float, x1: Float, y1: Float, gx0: Float, gy0: Float, gx1: Float, gy1: Float) {
            paint.shader = LinearGradient(gx0, gy0, gx1, gy1, dark, 0x00000000, Shader.TileMode.CLAMP)
            c.drawRect(x0, y0, x1, y1, paint)
        }
        edge(screen.left, screen.top, screen.right, screen.top + band, 0f, screen.top, 0f, screen.top + band)
        edge(screen.left, screen.bottom - band, screen.right, screen.bottom, 0f, screen.bottom, 0f, screen.bottom - band)
        edge(screen.left, screen.top, screen.left + band, screen.bottom, screen.left, 0f, screen.left + band, 0f)
        edge(screen.right - band, screen.top, screen.right, screen.bottom, screen.right, 0f, screen.right - band, 0f)
        paint.shader = null
        if (prefs.scanlines) {
            paint.color = 0x33000000
            var y = screen.top
            while (y < screen.bottom) {
                if (y < screen.top + band || y > screen.bottom - band) {
                    c.drawRect(screen.left, y, screen.right, y + 1.5f, paint)
                } else {
                    c.drawRect(screen.left, y, screen.left + band, y + 1.5f, paint)
                    c.drawRect(screen.right - band, y, screen.right, y + 1.5f, paint)
                }
                y += 4f
            }
        }
        c.restore()
        val full = Rect(0, 0, w, h)
        c.drawBitmap(body, null, full, bitmapPaint)
        c.drawBitmap(glass, null, screen, bitmapPaint)
    }

    /** Snow, a dark band rolling up and torn lines, clearing over [t] 0..1. */
    private fun drawWarmUp(c: Canvas, t: Float, ms: Float) {
        if (t < 0.08f) {
            paint.color = argb(0.5f * (1f - t / 0.08f), 0xF4, 0xF1, 0xE6)
            c.drawRect(screen, paint)
        }
        val strength = televisoreInterference(t)
        if (strength <= 0f) return
        val random = Random(ms.toInt())
        val sx = random.nextInt(snow.width / 2)
        val sy = random.nextInt(snow.height / 2)
        val snowPaint = Paint().apply {
            isFilterBitmap = false
            alpha = (0.85f * strength * 255).toInt()
        }
        c.drawBitmap(snow, Rect(sx, sy, sx + snow.width / 2, sy + snow.height / 2), screen, snowPaint)
        val bandH = screen.height() * 0.22f
        val bandY = screen.bottom - ((t * 2.3f) % 1f) * (screen.height() + bandH)
        paint.color = argb(0.35f * strength, 0, 0, 0)
        c.drawRect(screen.left, bandY, screen.right, bandY + bandH, paint)
        paint.color = argb(0.45f * strength, 255, 255, 255)
        repeat(3) {
            val y = screen.top + random.nextFloat() * screen.height()
            c.drawRect(screen.left, y, screen.right, y + 2f + random.nextFloat() * 5f, paint)
        }
    }

    /** The tube folding into a line, then a dot, then dark; [t] 0..1. Calm: a fade. */
    private fun drawOff(c: Canvas, t: Float) {
        if (prefs.calm) {
            paint.color = argb(t, 0, 0, 0)
            c.drawRect(screen, paint)
            return
        }
        val fold = (t / 0.45f).coerceIn(0f, 1f)
        val shrink = ((t - 0.45f) / 0.30f).coerceIn(0f, 1f)
        val fade = ((t - 0.75f) / 0.25f).coerceIn(0f, 1f)
        val lineH = (screen.height() * (1f - fold)).coerceAtLeast(3f)
        val lineW = screen.width() * (1f - shrink * 0.985f)
        val top = screen.centerY() - lineH / 2f
        val left = screen.centerX() - lineW / 2f
        paint.color = 0xFF000000.toInt()
        c.drawRect(screen.left, screen.top, screen.right, top, paint)
        c.drawRect(screen.left, top + lineH, screen.right, screen.bottom, paint)
        c.drawRect(screen.left, top, left, top + lineH, paint)
        c.drawRect(left + lineW, top, screen.right, top + lineH, paint)
        paint.color = argb((0.15f + 0.85f * fold) * (1f - fade), 0xF4, 0xF1, 0xE6)
        c.drawRect(left, top, left + lineW, top + lineH, paint)
        if (shrink > 0f) {
            val r = 14f + lineW * 0.1f
            paint.shader = RadialGradient(
                screen.centerX(), screen.centerY(), r,
                intArrayOf(argb(0.9f * (1f - fade), 0xF4, 0xF1, 0xE6), 0x00000000), null, Shader.TileMode.CLAMP,
            )
            c.drawCircle(screen.centerX(), screen.centerY(), r, paint)
            paint.shader = null
        }
    }

    private fun argb(alpha: Float, r: Int, g: Int, b: Int): Int =
        ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24) or (r shl 16) or (g shl 8) or b

    companion object {
        @OptIn(ExperimentalResourceApi::class)
        suspend fun create(prefs: TelevisorePrefs, durationMs: Long): TelevisoreOverlay {
            val body = decode(Res.readBytes("drawable/televisore_corpo.webp"))
            val glass = decode(Res.readBytes("drawable/televisore_vetro.webp"))
            return withContext(Dispatchers.Default) { TelevisoreOverlay(body, glass, prefs, durationMs) }
        }

        private fun decode(bytes: ByteArray): Bitmap =
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("undecodable")
    }
}

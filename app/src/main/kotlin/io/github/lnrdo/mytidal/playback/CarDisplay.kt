package io.github.lnrdo.mytidal.playback

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.core.LyricLine
import io.github.lnrdo.mytidal.core.Spectrum
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream

/**
 * What a car, and the notification of the phone, show of the song while it plays. A car does not draw an app's own screen, but it does draw the cover of the song that plays, so the app draws a
 * picture and gives it as that cover: the cover of the album dimmed, the line of the lyrics that sings now between the lines around it, and, if the listener wants
 * it, the spectrum as bars below. The picture changes a few times a second while a car is connected and music plays, and the cover goes back when the car leaves.
 *
 * The cover is changed as the metadata of the song that plays, which the player takes without preparing the song again. If a change ever seems to stop the sound,
 * the display turns itself off until the app is started again, and the sound is what stays.
 *
 * Everything here runs on the main thread, as the service does; the drawing and the transform run on another.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CarDisplay(
    private val app: OpenTuneApp,
    private val scope: CoroutineScope,
    private val player: () -> ExoPlayer,
    private val lyricsOf: suspend (String) -> List<LyricLine>?,
) {
    private val cars = mutableSetOf<String>()
    private var job: Job? = null
    private var broken = false
    private var shownId: String? = null
    private var original: MediaItem? = null
    private var lastChange = 0L
    private var lastSignature = ""
    private var loadedId: String? = null
    private var lines: List<LyricLine>? = null
    private var cover: Bitmap? = null
    private var watching = false
    private var screenOn = false

    private fun active() = cars.isNotEmpty() || screenOn

    /** The screen turns on or off: with it on, the notification and the lock screen show the picture too, whenever the app itself is not in front. */
    fun screen(on: Boolean) {
        screenOn = on
        if (on) ensureRunning() else if (cars.isEmpty()) { stop(); restore() }
    }

    private fun appInFront(): Boolean {
        val info = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(info)
        return info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /** A controller that is a car's app (Android Auto, or the media app of a car that runs Android). */
    fun isCar(packageName: String) = packageName in CAR_APPS || CAR_PREFIXES.any { packageName.startsWith(it) }

    fun connected(packageName: String) { if (isCar(packageName)) { cars += packageName; ensureRunning() } }

    fun disconnected(packageName: String) {
        if (cars.remove(packageName) && !active()) { stop(); restore() }
    }

    fun release() { screenOn = false; stop(); restore() }

    private fun ensureRunning() {
        if (job?.isActive == true || broken || app.settings.state.value.carDisplay <= 0) return
        job = scope.launch { loop() }
    }

    private fun stop() {
        job?.cancel(); job = null
        if (watching) { AudioSpectrum.release(); watching = false }
    }

    /** Puts the song's own cover back in the metadata. */
    private fun restore() {
        val id = shownId ?: return
        val item = original ?: return
        shownId = null; original = null; lastSignature = ""
        val p = player()
        val at = (0 until p.mediaItemCount).firstOrNull { p.getMediaItemAt(it).mediaId == id } ?: return
        runCatching { p.replaceMediaItem(at, item) }
    }

    private suspend fun loop() {
        while (scope.isActive && active()) {
            val mode = app.settings.state.value.carDisplay
            if (mode <= 0) { restore(); delay(2_000); continue }
            // With no car, the picture is for the notification: nothing is drawn while the app itself is on the screen.
            if (cars.isEmpty() && appInFront()) { delay(1_000); continue }
            val p = player()
            val item = p.currentMediaItem
            if (item == null || !p.isPlaying) { delay(500); continue }
            if (SystemClock.elapsedRealtime() - lastChange < 1_500 && p.playbackState == Player.STATE_BUFFERING) {
                broken = true
                Log.w("OpenTune", "The car display seemed to stop the sound; it is off until the app starts again")
                restore(); stop(); return
            }
            if (loadedId != item.mediaId) load(item)
            if (loadedId != item.mediaId) { delay(500); continue }
            val shown = lines
            val active = shown?.indexOfLast { it.timeMs <= p.currentPosition } ?: -1
            val bars = mode >= 2
            if (!bars && (shown == null || shown.isEmpty())) { delay(1_000); continue }
            if (bars && !watching) { AudioSpectrum.watch(); watching = true }
            if (!bars && watching) { AudioSpectrum.release(); watching = false }
            // Lyrics alone change with the lines; with the bars the picture is drawn a few times a second.
            val signature = if (bars) "" else "${item.mediaId}:$active"
            if (!bars && signature == lastSignature) { delay(400); continue }
            val levels = if (bars) readBars() else null
            val picture = withContext(Dispatchers.Default) { draw(shown, active, levels) }
            val current = player()
            val now = current.currentMediaItem
            if (now?.mediaId == item.mediaId) {
                val base = original?.takeIf { shownId == item.mediaId } ?: now
                val updated = base.buildUpon().setMediaMetadata(base.mediaMetadata.buildUpon().setArtworkData(picture, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()).build()
                val at = current.currentMediaItemIndex
                if (original == null || shownId != item.mediaId) { original = base; shownId = item.mediaId }
                lastChange = SystemClock.elapsedRealtime(); lastSignature = signature
                runCatching { current.replaceMediaItem(at, updated) }
            }
            delay(if (bars) 330 else 400)
        }
    }

    private fun readBars(): FloatArray? {
        val samples = FloatArray(Spectrum.SIZE)
        if (!AudioSpectrum.latest(samples)) return null
        return Spectrum.bands(samples, AudioSpectrum.sampleRate, BARS, 30f, AudioSpectrum.sampleRate / 2f)
    }

    private suspend fun load(item: MediaItem) {
        loadedId = null; lines = null; cover?.recycle(); cover = null; lastSignature = ""
        val id = item.mediaId
        val text = runCatching { lyricsOf(id) }.getOrNull()
        val art = withContext(Dispatchers.IO) { runCatching { fetchCover(item) }.getOrNull() }
        lines = text; cover = art; loadedId = id
    }

    private fun fetchCover(item: MediaItem): Bitmap? {
        val uri = (original?.takeIf { it.mediaId == item.mediaId } ?: item).mediaMetadata.artworkUri?.toString() ?: return null
        val bytes = if (uri.startsWith("http")) app.http.newCall(Request.Builder().url(uri).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null }
            else app.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { it.readBytes() }
        bytes ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= SIZE) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun draw(lines: List<LyricLine>?, active: Int, bars: FloatArray?): ByteArray {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val art = cover
        if (art != null && !art.isRecycled) {
            val side = minOf(art.width, art.height)
            val from = android.graphics.Rect((art.width - side) / 2, (art.height - side) / 2, (art.width + side) / 2, (art.height + side) / 2)
            canvas.drawBitmap(art, from, android.graphics.Rect(0, 0, SIZE, SIZE), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val dim = if (lines.isNullOrEmpty()) 90 else 170
        canvas.drawColor(Color.argb(dim, 0, 0, 0))
        if (!lines.isNullOrEmpty()) {
            val width = SIZE - 2 * MARGIN
            val bottom = if (bars != null) SIZE * 0.74f else SIZE * 0.92f
            val middle = bottom / 2f
            fun layout(text: String, size: Float, color: Int, bold: Boolean): StaticLayout {
                val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = size; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
                return StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(4).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            }
            val now = lines.getOrNull(active)?.text?.takeIf { it.isNotBlank() } ?: "♪"
            val main = layout(now, 36f, Color.WHITE, true)
            var top = middle - main.height / 2f
            val before = lines.getOrNull(active - 1)?.text?.takeIf { it.isNotBlank() }
            val after = lines.getOrNull(active + 1)?.text?.takeIf { it.isNotBlank() }
            if (before != null) { val l = layout(before, 22f, Color.argb(130, 255, 255, 255), false); canvas.save(); canvas.translate(MARGIN.toFloat(), (top - l.height - 14f).coerceAtLeast(6f)); l.draw(canvas); canvas.restore() }
            canvas.save(); canvas.translate(MARGIN.toFloat(), top); main.draw(canvas); canvas.restore()
            top += main.height + 14f
            if (after != null) { val l = layout(after, 22f, Color.argb(130, 255, 255, 255), false); canvas.save(); canvas.translate(MARGIN.toFloat(), top); l.draw(canvas); canvas.restore() }
        }
        if (bars != null) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 255, 255, 255) }
            val area = SIZE * 0.22f
            val pitch = (SIZE - 2f * MARGIN / 2) / bars.size
            val gap = pitch * .22f
            for (i in bars.indices) {
                val h = (bars[i].coerceIn(0f, 1f) * area).coerceAtLeast(3f)
                val x = MARGIN / 2f + i * pitch
                canvas.drawRect(x, SIZE - 14f - h, x + pitch - gap, SIZE - 14f, paint)
            }
        }
        val out = ByteArrayOutputStream(40_000)
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    companion object {
        private const val SIZE = 480
        private const val MARGIN = 32
        private const val BARS = 28
        private val CAR_APPS = setOf("com.google.android.projection.gearhead", "com.google.android.gms", "com.google.android.apps.automotive.media", "com.google.android.carassistant")
        private val CAR_PREFIXES = listOf("com.android.car", "com.google.android.apps.automotive", "com.google.android.projection")
    }
}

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
    @Volatile private var lines: List<LyricLine>? = null
    @Volatile private var cover: Bitmap? = null
    private var watching = false
    private var screenOn = false
    private var surfaceUsers = 0
    private var surfaceWatching = false
    @Volatile private var heading = ""
    @Volatile private var subheading = ""
    @Volatile private var anchorPos = 0L
    @Volatile private var anchorAt = 0L
    @Volatile private var playingNow = false
    @Volatile private var anchorDuration = 0L
    private val smooth = FloatArray(BARS)

    // With the picture of the cover off, a car or a screen that is on is no reason to run: only the screen that the app draws itself is.
    private fun active() = surfaceUsers > 0 || (COVER_PICTURE && (cars.isNotEmpty() || screenOn))

    /** A screen of the car that the app draws itself (the navigation surface) starts or stops: while one is open, the song, its lyrics and the spectrum are kept ready for it. */
    fun surface(on: Boolean) {
        surfaceUsers = (surfaceUsers + if (on) 1 else -1).coerceAtLeast(0)
        if (on && !surfaceWatching) { AudioSpectrum.watch(); surfaceWatching = true }
        if (!on && surfaceUsers == 0 && surfaceWatching) { AudioSpectrum.release(); surfaceWatching = false }
        if (surfaceUsers > 0) ensureRunning() else if (!active()) { stop(); restore() }
    }

    /** The screen turns on or off: with it on, the notification and the lock screen show the picture too, whenever the app itself is not in front. */
    fun screen(on: Boolean) {
        screenOn = on
        if (active()) ensureRunning() else { stop(); restore() }
    }

    private fun appInFront(): Boolean {
        val info = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(info)
        return info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /** A controller that is a car's app (Android Auto, or the media app of a car that runs Android). */
    fun isCar(packageName: String) = packageName in CAR_APPS || CAR_PREFIXES.any { packageName.startsWith(it) } || CAR_WORDS.any { packageName.contains(it, ignoreCase = true) }

    fun connected(packageName: String) { if (isCar(packageName)) { cars += packageName; if (active()) ensureRunning() } }

    fun disconnected(packageName: String) {
        if (cars.remove(packageName) && !active()) { stop(); restore() }
    }

    fun release() { screenOn = false; surfaceUsers = 0; if (surfaceWatching) { AudioSpectrum.release(); surfaceWatching = false }; stop(); restore() }

    private fun ensureRunning() {
        if (job?.isActive == true) return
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
            val p = player()
            val item = p.currentMediaItem
            if (item != null) { anchorPos = io.github.lnrdo.mytidal.playback.dj.SongClock.nowMs(item.mediaId, p.currentPosition); anchorAt = SystemClock.elapsedRealtime(); playingNow = p.isPlaying; anchorDuration = p.duration.coerceAtLeast(0L) }
            // What the screens that the app draws itself need: the song, its lyrics and its cover, loaded as soon as the song changes.
            if (surfaceUsers > 0 && item != null && loadedId != item.mediaId) load(item)
            // The picture for the cover (a car's media screen, the notification) is separate: it is off with no car and no screen, with the choice at "the cover only",
            // and, with no car, while the app itself is on the screen.
            val picture = COVER_PICTURE && (cars.isNotEmpty() || screenOn) && mode > 0 && !broken && !(cars.isEmpty() && appInFront())
            if (!picture) { restore(); delay(if (surfaceUsers > 0) 250 else 1_000); continue }
            if (item == null || !p.isPlaying) { delay(500); continue }
            if (SystemClock.elapsedRealtime() - lastChange < 1_500 && p.playbackState == Player.STATE_BUFFERING) {
                broken = true
                Log.w("OpenTune", "The car display seemed to stop the sound; it is off until the app starts again")
                restore(); stop(); return
            }
            if (loadedId != item.mediaId) load(item)
            if (loadedId != item.mediaId) { delay(500); continue }
            val shown = lines
            val heard = io.github.lnrdo.mytidal.playback.dj.SongClock.nowMs(p.currentMediaItem?.mediaId, p.currentPosition)
            val active = shown?.indexOfLast { it.timeMs <= heard } ?: -1
            val bars = mode >= 2
            if (!bars && (shown == null || shown.isEmpty())) { delay(1_000); continue }
            if (bars && !watching) { AudioSpectrum.watch(); watching = true }
            if (!bars && watching) { AudioSpectrum.release(); watching = false }
            // Lyrics alone change with the lines; with the bars the picture is drawn a few times a second.
            val signature = if (bars) "" else "${item.mediaId}:$active"
            if (!bars && signature == lastSignature) { delay(400); continue }
            val now0 = if (bars) readBars() else null
            val frame = withContext(Dispatchers.Default) { draw(shown, active, now0) }
            val current = player()
            val now = current.currentMediaItem
            if (now?.mediaId == item.mediaId) {
                val base = original?.takeIf { shownId == item.mediaId } ?: now
                // The remote cover is taken out while the picture is in: a host that prefers the address would show the plain cover.
                val updated = base.buildUpon().setMediaMetadata(base.mediaMetadata.buildUpon().setArtworkUri(null).setArtworkData(frame, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()).build()
                val at = current.currentMediaItemIndex
                if (original == null || shownId != item.mediaId) { original = base; shownId = item.mediaId }
                lastChange = SystemClock.elapsedRealtime(); lastSignature = signature
                runCatching { current.replaceMediaItem(at, updated) }
            }
            delay(if (bars) 330 else 400)
        }
    }

    // What a reading of the bars works in, kept between the frames of the car's screen.
    private val samples = FloatArray(Spectrum.SIZE)
    private val levels = FloatArray(BARS)
    private val work = Array(3) { FloatArray(Spectrum.SIZE / 2) }

    private fun readBars(): FloatArray? {
        if (!AudioSpectrum.latest(samples)) return null
        return Spectrum.bands(samples, AudioSpectrum.sampleRate, levels, BARS, 30f, AudioSpectrum.sampleRate / 2f, work[0], work[1], work[2])
    }

    private suspend fun load(item: MediaItem) {
        // The old cover is left to the garbage collector: the thread of the car's screen may be drawing it, and drawing a recycled one ends the app.
        loadedId = null; lines = null; cover = null; lastSignature = ""
        val id = item.mediaId
        val text = runCatching { lyricsOf(id) }.getOrNull()
        val art = withContext(Dispatchers.IO) { runCatching { fetchCover(item) }.getOrNull() }
        heading = item.mediaMetadata.title?.toString().orEmpty(); subheading = item.mediaMetadata.artist?.toString().orEmpty()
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

    /** The picture for the cover that a media screen shows: square, with the lyrics and the bars, as a JPEG. */
    private fun draw(lines: List<LyricLine>?, active: Int, bars: FloatArray?): ByteArray {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.RGB_565)
        paint(Canvas(bitmap), SIZE, SIZE, lines, active, bars, cover, withTitle = false)
        val out = ByteArrayOutputStream(40_000)
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    /** What the buttons of the car's screen do, on the thread that the car calls them on (the main one). */
    /** Whether the picture moves by itself now: the music plays, or the bars are still falling. Any thread may ask. */
    fun moving(visual: Boolean) = playingNow || (visual && smooth.any { it > .01f })

    fun isPlaying(): Boolean = player().isPlaying
    fun togglePlay() { val p = player(); if (p.isPlaying) p.pause() else p.play() }
    fun next() { player().seekToNextMediaItem() }
    fun previous() { player().seekToPreviousMediaItem() }

    private var backdropOf: Bitmap? = null
    private var backdropDim = -1
    private var backdrop: Bitmap? = null

    /**
     * The cover, cut to fill the canvas and darkened by [dim]. It only changes with the song and the view, so it is made once and copied after that: scaling a
     * cover to the size of a car's screen, thirty times a second and without a GPU, was most of the work of a frame.
     */
    private fun backdrop(canvas: Canvas, w: Int, h: Int, art: Bitmap?, dim: Int) {
        if (art == null) { backdrop = null; backdropOf = null; return }
        val ready = backdrop?.takeIf { backdropOf === art && backdropDim == dim && it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565).also { made ->
            val wanted = w.toFloat() / h
            val have = art.width.toFloat() / art.height
            // The cover fills the canvas, cut at the edges where the shapes differ.
            val from = if (have > wanted) { val cut = (art.height * wanted).toInt(); android.graphics.Rect((art.width - cut) / 2, 0, (art.width + cut) / 2, art.height) }
                else { val cut = (art.width / wanted).toInt(); android.graphics.Rect(0, (art.height - cut) / 2, art.width, (art.height + cut) / 2) }
            Canvas(made).apply { drawBitmap(art, from, android.graphics.Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)); drawColor(Color.argb(dim, 0, 0, 0)) }
            backdrop = made; backdropOf = art; backdropDim = dim
        }
        canvas.drawBitmap(ready, 0f, 0f, null)
    }

    // The lines of the lyrics as they were laid out last: laying out text is slow, and a line stays for seconds.
    private var laidKey = ""
    private var laid: Array<StaticLayout?> = arrayOfNulls(3)

    /** The view of the controls: the cover large, the song and how far it has played. The buttons are the car's own, in the strip of the screen. */
    private fun paintControls(canvas: Canvas, w: Int, h: Int) {
        val unit = minOf(w, h) / SIZE.toFloat()
        val margin = MARGIN * unit * (if (w > h) 2f else 1f)
        canvas.drawColor(Color.BLACK)
        backdrop(canvas, w, h, cover, 150)
        val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 40f * unit; typeface = Typeface.DEFAULT_BOLD }
        val artist = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 255, 255, 255); textSize = 26f * unit }
        val middle = h * 0.46f
        canvas.drawText(android.text.TextUtils.ellipsize(heading.ifBlank { "MyTidal" }, name, w - 2 * margin, android.text.TextUtils.TruncateAt.END).toString(), margin, middle, name)
        canvas.drawText(android.text.TextUtils.ellipsize(subheading, artist, w - 2 * margin, android.text.TextUtils.TruncateAt.END).toString(), margin, middle + 40f * unit, artist)
        // How far the song has played.
        val position = anchorPos + if (playingNow) SystemClock.elapsedRealtime() - anchorAt else 0L
        val fraction = if (anchorDuration > 0) (position.toFloat() / anchorDuration).coerceIn(0f, 1f) else 0f
        val y = h - 36f * unit
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255) }
        val done = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRect(margin, y, w - margin, y + 6f * unit, track)
        canvas.drawRect(margin, y, margin + (w - 2 * margin) * fraction, y + 6f * unit, done)
    }

    /** One frame of the screen that the app draws itself, on a canvas of any size, from the thread of the surface. The lyrics follow the clock of the song. */
    fun drawFrame(canvas: Canvas, width: Int, height: Int, visual: Boolean = true) {
        if (!visual) { paintControls(canvas, width, height); return }
        val mode = app.settings.state.value.carDisplay
        val shown = if (mode >= 1) lines else null
        val position = anchorPos + if (playingNow) SystemClock.elapsedRealtime() - anchorAt else 0L
        val active = shown?.indexOfLast { it.timeMs <= position } ?: -1
        var bars: FloatArray? = null
        if (mode >= 2) {
            val fresh = if (playingNow) readBars() else null
            for (i in smooth.indices) {
                val target = fresh?.getOrNull(i) ?: 0f
                smooth[i] = if (target > smooth[i]) smooth[i] + (target - smooth[i]) * .6f else (smooth[i] - .03f).coerceAtLeast(target)
            }
            bars = smooth
        }
        paint(canvas, width, height, shown, active, bars, cover, withTitle = true)
    }

    private fun paint(canvas: Canvas, w: Int, h: Int, lines: List<LyricLine>?, active: Int, bars: FloatArray?, art: Bitmap?, withTitle: Boolean) {
        val unit = minOf(w, h) / SIZE.toFloat()
        val margin = MARGIN * unit * (if (w > h) 2f else 1f)
        canvas.drawColor(Color.BLACK)
        backdrop(canvas, w, h, art, if (lines.isNullOrEmpty()) 110 else 175)
        var top = 14f * unit
        if (withTitle && heading.isNotBlank()) {
            val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 26f * unit; typeface = Typeface.DEFAULT_BOLD }
            val artist = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255); textSize = 18f * unit }
            canvas.drawText(android.text.TextUtils.ellipsize(heading, name, w - 2 * margin, android.text.TextUtils.TruncateAt.END).toString(), margin, top + 26f * unit, name)
            canvas.drawText(android.text.TextUtils.ellipsize(subheading, artist, w - 2 * margin, android.text.TextUtils.TruncateAt.END).toString(), margin, top + 52f * unit, artist)
            top += 64f * unit
        }
        val barsArea = if (bars != null) h * 0.22f else 0f
        if (!lines.isNullOrEmpty()) {
            val width = (w - 2 * margin).toInt().coerceAtLeast(40)
            val bottom = h - barsArea - 14f * unit
            val middle = top + (bottom - top) / 2f
            fun layout(text: String, size: Float, color: Int, bold: Boolean): StaticLayout {
                val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = size * unit; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
                return StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(4).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            }
            val now = lines.getOrNull(active)?.text?.takeIf { it.isNotBlank() } ?: "♪"
            val before = lines.getOrNull(active - 1)?.text?.takeIf { it.isNotBlank() }
            val after = lines.getOrNull(active + 1)?.text?.takeIf { it.isNotBlank() }
            val key = "$w:$h:$before|$now|$after"
            if (key != laidKey) {
                val soft = Color.argb(130, 255, 255, 255)
                laid = arrayOf(before?.let { layout(it, 22f, soft, false) }, layout(now, 36f, Color.WHITE, true), after?.let { layout(it, 22f, soft, false) })
                laidKey = key
            }
            val main = laid[1]!!
            var y = middle - main.height / 2f
            laid[0]?.let { l -> canvas.save(); canvas.translate(margin, (y - l.height - 14f * unit).coerceAtLeast(top)); l.draw(canvas); canvas.restore() }
            canvas.save(); canvas.translate(margin, y); main.draw(canvas); canvas.restore()
            y += main.height + 14f * unit
            laid[2]?.let { l -> canvas.save(); canvas.translate(margin, y); l.draw(canvas); canvas.restore() }
        }
        if (bars != null) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 255, 255, 255) }
            val pitch = (w - margin) / bars.size
            val gap = pitch * .22f
            val floor = h - 14f * unit
            for (i in bars.indices) {
                val bar = (bars[i].coerceIn(0f, 1f) * barsArea).coerceAtLeast(3f * unit)
                val x = margin / 2f + i * pitch
                canvas.drawRect(x, floor - bar, x + pitch - gap, floor, paint)
            }
        }
    }

    companion object {
        /**
         * Whether the picture is also put on the cover of the song that plays, which a media screen and the notification show. It is off: replacing the item of the
         * song that plays made the player prepare it again, and the song started over each time the app left the screen. The screen that the app draws itself
         * (the navigation surface) does not touch the player and stays.
         */
        private const val COVER_PICTURE = false

        /** The display of the player that runs, for the screens that the app draws itself; null while the player is not running. */
        @Volatile var current: CarDisplay? = null

        private const val SIZE = 480
        private const val MARGIN = 32
        private const val BARS = 28
        private val CAR_APPS = setOf("com.google.android.projection.gearhead", "com.google.android.gms", "com.google.android.apps.automotive.media", "com.google.android.carassistant")
        // Apps that put the phone on a car's screen: ZLink, Carlinkit and the like.
        private val CAR_WORDS = listOf("zlink", "carlink", "carplay", "autokit")
        private val CAR_PREFIXES = listOf("com.android.car", "com.google.android.apps.automotive", "com.google.android.projection")
    }
}

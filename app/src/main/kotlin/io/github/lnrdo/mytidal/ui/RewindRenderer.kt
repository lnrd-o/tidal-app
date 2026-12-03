package io.github.lnrdo.mytidal.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.Rewind
import io.github.lnrdo.mytidal.core.RewindPersona
import io.github.lnrdo.mytidal.core.RewindSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** The pages of a year in review, in the order that they are shown. */
enum class RewindSlide {
    INTRO, MINUTES, TOP_ARTIST, TOP_ARTISTS, TOP_SONGS, RHYTHM, QUALITY, OUTRO, MONTHS_A, MONTHS_B;

    companion object {
        /** The pages of a review, in order: the played view has minutes and hours, and TIDAL's own listening history has its months. */
        fun of(data: Rewind): List<RewindSlide> =
            if (data.source == RewindSource.TIDAL && data.months.isNotEmpty()) listOf(INTRO, MONTHS_A, MONTHS_B, TOP_ARTIST, TOP_ARTISTS, TOP_SONGS, QUALITY, OUTRO)
            else listOf(INTRO, MINUTES, TOP_ARTIST, TOP_ARTISTS, TOP_SONGS, RHYTHM, QUALITY, OUTRO)
    }
}

/** The covers that the pages draw, loaded once: those of the top artists and of the top songs. */
class RewindPictures(val artists: List<Bitmap?>, val songs: List<Bitmap?>, val months: List<Bitmap?> = emptyList())

/**
 * Draws the pages of a year in review as story cards of 1080 by 1920, and also at a smaller size for the preview. Like the story cards, every text is measured and
 * shrinks to fit its width, so no name can run off a page.
 */
object RewindRenderer {
    private const val W = 1080f
    private const val H = 1920f
    private const val SIDE = 90f
    private const val CONTENT = W - 2 * SIDE
    private const val GOLD = 0xFFE3C07A.toInt()
    private const val CYAN = 0xFF22D3EE.toInt()
    private const val GRAY = 0xFF9A9A9A.toInt()

    suspend fun pictures(context: Context, data: Rewind): RewindPictures = withContext(Dispatchers.IO) {
        RewindPictures(data.artists.take(5).map { TidalStoryRenderer.loadArtworkBitmap(context, it.artwork.orEmpty()) },
            data.songs.take(5).map { TidalStoryRenderer.loadArtworkBitmap(context, it.track.artwork.orEmpty()) },
            data.months.map { TidalStoryRenderer.loadArtworkBitmap(context, it.top?.artwork.orEmpty()) })
    }

    /** One page, at [scale] times the size of a story (a half for the preview). */
    suspend fun slide(context: Context, data: Rewind, slide: RewindSlide, pictures: RewindPictures, scale: Float = 1f): Bitmap = withContext(Dispatchers.Default) {
        val bitmap = Bitmap.createBitmap((W * scale).toInt(), (H * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        val face = ResourcesCompat.getFont(context, R.font.dm_sans) ?: Typeface.SANS_SERIF
        val mono = ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
        val tint = pictures.artists.firstOrNull()?.let(TidalStoryRenderer::dominant) ?: 0xFF2B3A55.toInt()
        val accent = if (data.source == RewindSource.TIDAL) CYAN else bright(tint)
        Page(context, canvas, face, mono, data, pictures, tint, accent).draw(slide)
        bitmap
    }

    private fun bright(color: Int): Int {
        val hsv = FloatArray(3); Color.colorToHSV(color, hsv)
        hsv[1] = hsv[1].coerceIn(.4f, .85f); hsv[2] = 1f
        return Color.HSVToColor(hsv)
    }

    private class Page(val context: Context, val canvas: Canvas, val face: Typeface, val mono: Typeface, val data: Rewind, val pictures: RewindPictures, val tint: Int, val accent: Int) {
        val tidal get() = data.source == RewindSource.TIDAL
        /** The TIDAL view built from its own listening history (with months), not from the saved songs. */
        val history get() = tidal && data.months.isNotEmpty()
        val numbers: NumberFormat = NumberFormat.getIntegerInstance(Locale.getDefault())

        fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        fun stroke(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = width }
        fun styled(base: Typeface, weight: Int): Typeface = TidalStoryRenderer.styled(base, weight)

        /** Text that fits [width] in at most [lines] lines: it shrinks to 55 percent of [size] and then it is cut. */
        fun layout(text: String, size: Float, weight: Int, color: Int, width: Float, align: Layout.Alignment, lines: Int = 1, mono: Boolean = false, spacing: Float = 0f): StaticLayout {
            var s = size
            while (true) {
                val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = s; typeface = styled(if (mono) this@Page.mono else face, weight); letterSpacing = spacing }
                val built = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt()).setAlignment(align).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
                    .setIncludePad(false).build()
                val cut = (0 until built.lineCount).any { built.getEllipsisCount(it) > 0 }
                if (!cut || s <= size * .55f) return built
                s *= .94f
            }
        }

        /** Draws [layout] with its top left at ([x], [y]) and returns the height that it took. */
        fun put(layout: StaticLayout, x: Float, y: Float): Float { canvas.save(); canvas.translate(x, y); layout.draw(canvas); canvas.restore(); return layout.height.toFloat() }

        fun text(text: String, x: Float, y: Float, size: Float, weight: Int, color: Int, width: Float = CONTENT, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, lines: Int = 1,
            mono: Boolean = false, spacing: Float = 0f): Float = put(layout(text, size, weight, color, width, align, lines, mono, spacing), x, y)

        fun centred(text: String, y: Float, size: Float, weight: Int, color: Int, lines: Int = 1, mono: Boolean = false, spacing: Float = 0f): Float =
            text(text, SIDE, y, size, weight, color, CONTENT, Layout.Alignment.ALIGN_CENTER, lines, mono, spacing)

        fun circle(bitmap: Bitmap?, cx: Float, cy: Float, radius: Float) {
            if (bitmap == null) { canvas.drawCircle(cx, cy, radius, fill(TidalStoryRenderer.shade(tint, .5f))); return }
            canvas.save()
            canvas.clipPath(Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) })
            canvas.drawBitmap(bitmap, null, RectF(cx - radius, cy - radius, cx + radius, cy + radius), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            canvas.restore()
        }

        fun square(bitmap: Bitmap?, x: Float, y: Float, size: Float) {
            val rect = RectF(x, y, x + size, y + size)
            if (bitmap == null) canvas.drawRoundRect(rect, 10f, 10f, fill(TidalStoryRenderer.shade(tint, .5f)))
            else canvas.drawBitmap(bitmap, null, rect, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }

        fun hourName(hour: Int): String = LocalTime.of(hour, 0).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()))
        fun monthName(index: Int): String = Month.of(index + 1).getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())
        fun dayName(index: Int): String = DayOfWeek.of(index + 1).getDisplayName(TextStyle.FULL, Locale.getDefault())
        fun s(id: Int, vararg args: Any): String = context.getString(id, *args)

        fun draw(slide: RewindSlide) {
            frame(slide)
            when (slide) {
                RewindSlide.INTRO -> intro(); RewindSlide.MINUTES -> minutes(); RewindSlide.TOP_ARTIST -> topArtist(); RewindSlide.TOP_ARTISTS -> topArtists()
                RewindSlide.TOP_SONGS -> topSongs(); RewindSlide.RHYTHM -> rhythm(); RewindSlide.QUALITY -> quality(); RewindSlide.OUTRO -> outro()
                RewindSlide.MONTHS_A -> months(false); RewindSlide.MONTHS_B -> months(true)
            }
        }

        /** The background, the header with the year and where the numbers come from, and the foot with the dots of the pages. */
        fun frame(slide: RewindSlide) {
            canvas.drawRect(0f, 0f, W, H, Paint().apply { shader = LinearGradient(0f, 0f, 0f, H, TidalStoryRenderer.shade(tint, .6f), 0xFF050506.toInt(), Shader.TileMode.CLAMP) })
            // Rings that spread from a corner, in the colour of the page.
            for (i in 0 until 6) canvas.drawCircle(W + 60f, 260f, 300f + i * 150f, stroke((accent and 0x00FFFFFF) or ((.16f - i * .02f).coerceAtLeast(.03f) * 255).toInt().shl(24), 3f))
            text(s(R.string.rewind_header, data.year), SIDE, 130f, 30f, 600, accent, 600f, mono = true, spacing = .2f)
            val source = s(if (tidal) R.string.rewind_source_tidal else R.string.rewind_source_app)
            text(source, W - SIDE - 400f, 130f, 26f, 500, GRAY, 400f, Layout.Alignment.ALIGN_OPPOSITE, mono = true, spacing = .16f)
            val slides = RewindSlide.of(data)
            for (i in slides.indices) canvas.drawCircle(SIDE + 12f + i * 34f, 1800f, if (slides[i] == slide) 10f else 6f, fill(if (slides[i] == slide) accent else 0x44FFFFFF))
            text(s(R.string.rewind_brand), W - SIDE - 500f, 1782f, 24f, 500, GRAY, 500f, Layout.Alignment.ALIGN_OPPOSITE, mono = true, spacing = .12f)
        }

        fun intro() {
            centred(data.year.toString(), 520f, 380f, 800, Color.WHITE, spacing = -.02f)
            centred(s(R.string.rewind_word).uppercase(), 930f, 160f, 800, accent, spacing = .04f)
            centred(s(if (history) R.string.rewind_intro_history else if (tidal) R.string.rewind_intro_tidal else R.string.rewind_intro_app), 1180f, 46f, 400, GRAY, lines = 2)
            if (data.isEmpty) centred(s(R.string.rewind_empty), 1400f, 40f, 500, Color.WHITE, lines = 3)
        }

        fun minutes() {
            centred(s(if (tidal) R.string.rewind_saved_label else R.string.rewind_minutes_label).uppercase(), 420f, 34f, 600, GRAY, mono = true, spacing = .2f)
            val big = if (tidal) data.plays else data.minutes.toInt()
            centred(numbers.format(big), 520f, 330f, 800, Color.WHITE, spacing = -.02f)
            centred(s(if (tidal) R.string.rewind_saved_word else R.string.rewind_minutes_word).uppercase(), 920f, 90f, 800, accent, spacing = .08f)
            var y = 1140f
            val hours = data.minutes / 60
            val sub = if (tidal) s(R.string.rewind_saved_sub, numbers.format(hours), data.days) else s(R.string.rewind_minutes_sub, numbers.format(data.plays), data.days)
            y += centred(sub, y, 44f, 500, Color.WHITE, lines = 2) + 40f
            val albums = (data.minutes / 45).toInt()
            if (albums > 0) y += centred(s(R.string.rewind_albums, numbers.format(albums)), y, 38f, 400, GRAY, lines = 2) + 30f
            if (data.longestStreak >= 2) centred(s(R.string.rewind_streak, data.longestStreak), y, 38f, 600, accent, lines = 2)
        }

        fun topArtist() {
            val top = data.artists.firstOrNull()
            centred(s(if (history) R.string.rewind_top_artist_history else if (tidal) R.string.rewind_top_artist_tidal else R.string.rewind_top_artist).uppercase(), 380f, 34f, 600, GRAY, mono = true, spacing = .2f)
            if (top == null) { centred(s(R.string.rewind_empty), 800f, 44f, 500, Color.WHITE, lines = 3); return }
            canvas.drawCircle(W / 2f, 830f, 372f, stroke(accent, 6f))
            circle(pictures.artists.firstOrNull(), W / 2f, 830f, 350f)
            var y = 1260f
            y += centred(top.name, y, 130f, 800, Color.WHITE, lines = 2, spacing = -.01f) + 30f
            val line = if (history) s(R.string.rewind_top_artist_history_sub, top.plays) else if (tidal) s(R.string.rewind_top_artist_tidal_sub, top.plays) else s(R.string.rewind_top_artist_sub, numbers.format(top.plays), top.minutes / 60, top.minutes % 60)
            centred(line, y, 44f, 500, accent, lines = 2)
        }

        fun topArtists() {
            centred(s(if (history) R.string.rewind_artists_history else if (tidal) R.string.rewind_artists_tidal else R.string.rewind_artists).uppercase(), 380f, 34f, 600, GRAY, mono = true, spacing = .2f)
            val list = data.artists.take(5)
            // The history has points and no counts, so its bars follow the points.
            fun weight(artist: io.github.lnrdo.mytidal.core.RewindArtist) = if (history) artist.score else artist.plays.toDouble()
            val most = (list.maxOfOrNull(::weight) ?: 1.0).coerceAtLeast(1.0)
            list.forEachIndexed { i, artist ->
                val y = 500f + i * 235f
                val bar = (CONTENT * (weight(artist) / most).toFloat()).coerceAtLeast(120f)
                canvas.drawRect(SIDE, y + 150f, SIDE + bar, y + 160f, fill((accent and 0x00FFFFFF) or 0x66000000))
                text((i + 1).toString(), SIDE, y + 6f, 110f, 800, if (i == 0) accent else 0x88FFFFFF.toInt(), 120f, mono = true)
                circle(pictures.artists.getOrNull(i), SIDE + 200f, y + 70f, 62f)
                text(artist.name, SIDE + 290f, y + 20f, 54f, 700, Color.WHITE, CONTENT - 290f - 130f, lines = 2)
                text(numbers.format(artist.plays), W - SIDE - 130f, y + 40f, 46f, 600, accent, 130f, Layout.Alignment.ALIGN_OPPOSITE, mono = true)
            }
        }

        fun topSongs() {
            centred(s(if (history) R.string.rewind_songs_history else if (tidal) R.string.rewind_songs_tidal else R.string.rewind_songs).uppercase(), 380f, 34f, 600, GRAY, mono = true, spacing = .2f)
            data.songs.take(5).forEachIndexed { i, song ->
                val y = 490f + i * 235f
                square(pictures.songs.getOrNull(i), SIDE, y, 170f)
                val height = text(song.track.title, SIDE + 200f, y + 4f, 50f, 700, Color.WHITE, CONTENT - 200f - 150f, lines = 2)
                text(song.track.artist, SIDE + 200f, y + 4f + height + 6f, 36f, 400, GRAY, CONTENT - 200f - 150f)
                if (history) text("#" + (i + 1), W - SIDE - 150f, y + 50f, 56f, 700, accent, 150f, Layout.Alignment.ALIGN_OPPOSITE, mono = true)
                else if (!tidal) text("×" + song.plays, W - SIDE - 150f, y + 50f, 56f, 700, accent, 150f, Layout.Alignment.ALIGN_OPPOSITE, mono = true)
            }
            if (data.songs.isEmpty()) centred(s(R.string.rewind_empty), 800f, 44f, 500, Color.WHITE, lines = 3)
        }

        fun rhythm() {
            centred(s(if (tidal) R.string.rewind_rhythm_tidal else R.string.rewind_rhythm).uppercase(), 380f, 34f, 600, GRAY, mono = true, spacing = .2f)
            if (data.isEmpty) { centred(s(R.string.rewind_empty), 800f, 44f, 500, Color.WHITE, lines = 3); return }
            val values = if (tidal) data.byMonth else data.byHour
            val peak = if (tidal) data.peakMonth else data.peakHour
            val name = if (tidal) monthName(peak).uppercase() else hourName(peak)
            var y = 470f
            y += centred(name, y, if (tidal) 150f else 200f, 800, accent, spacing = -.01f) + 10f
            y += centred(s(if (tidal) R.string.rewind_rhythm_tidal_sub else R.string.rewind_rhythm_sub), y, 42f, 400, GRAY) + 60f
            // The bars, one for each hour or month, the tallest in colour.
            val top = y; val base = y + 480f
            val most = (values.maxOrNull() ?: 1).coerceAtLeast(1)
            val pitch = CONTENT / values.size
            values.forEachIndexed { i, v ->
                val h = (480f * v / most).coerceAtLeast(6f)
                canvas.drawRoundRect(RectF(SIDE + i * pitch + pitch * .12f, base - h, SIDE + (i + 1) * pitch - pitch * .12f, base), 6f, 6f, fill(if (i == peak) accent else 0x55FFFFFF))
            }
            val marks = if (tidal) (0 until 12).toList() else listOf(0, 6, 12, 18, 23)
            marks.forEach { i ->
                val label = if (tidal) Month.of(i + 1).getDisplayName(TextStyle.NARROW_STANDALONE, Locale.getDefault()).uppercase() else i.toString()
                text(label, SIDE + i * pitch, base + 14f, 26f, 500, GRAY, pitch + 20f, mono = true)
            }
            if (top > 0) y = base + 100f
            val day = data.peakWeekday
            if (data.byWeekday.sum() > 0) centred(s(R.string.rewind_weekday, dayName(day)), y, 44f, 600, Color.WHITE, lines = 2)
        }

        fun quality() {
            centred(s(R.string.rewind_quality).uppercase(), 380f, 34f, 600, GRAY, mono = true, spacing = .2f)
            val known = data.max + data.hifi + data.lossy
            if (known == 0) { centred(s(R.string.rewind_quality_none), 800f, 44f, 500, Color.WHITE, lines = 3); return }
            val pct = Math.round(data.losslessShare * 100)
            centred("$pct%", 470f, 330f, 800, if (data.max >= data.hifi) GOLD else CYAN, spacing = -.02f)
            centred(s(R.string.rewind_quality_sub), 860f, 46f, 500, Color.WHITE, lines = 2)
            // One bar split in Max (gold), HiFi (cyan) and the rest (grey).
            val top = 1060f
            var x = SIDE
            listOf(data.max to GOLD, data.hifi to CYAN, data.lossy to 0xFF6A6A6E.toInt()).forEach { (count, color) ->
                val w = CONTENT * count / known
                if (w > 0f) canvas.drawRect(x, top, x + w, top + 80f, fill(color)); x += w
            }
            listOf(Triple(data.max, GOLD, R.string.badge_max), Triple(data.hifi, CYAN, R.string.badge_hifi), Triple(data.lossy, 0xFF6A6A6E.toInt(), R.string.rewind_quality_other)).forEachIndexed { i, (count, color, label) ->
                val y = top + 140f + i * 90f
                canvas.drawRect(SIDE, y + 8f, SIDE + 36f, y + 44f, fill(color))
                text(s(label), SIDE + 66f, y, 44f, 600, Color.WHITE, 500f)
                text(numbers.format(count), W - SIDE - 300f, y, 44f, 600, color, 300f, Layout.Alignment.ALIGN_OPPOSITE, mono = true)
            }
        }

        /** Six months a page: each month with the cover and the title of the song that was listened to most in it. */
        fun months(second: Boolean) {
            centred(s(R.string.rewind_months).uppercase(), 380f, 34f, 600, GRAY, mono = true, spacing = .2f)
            val first = if (second) 7 else 1
            for (i in 0 until 6) {
                val month = first + i
                val entry = data.months.firstOrNull { it.month == month }
                val y = 470f + i * 215f
                val picture = pictures.months.getOrNull(data.months.indexOf(entry))
                if (entry != null) square(picture, SIDE, y, 160f) else canvas.drawRoundRect(RectF(SIDE, y, SIDE + 160f, y + 160f), 10f, 10f, fill(0x22FFFFFF))
                text(monthName(month - 1).uppercase(), SIDE + 195f, y + 4f, 28f, 600, accent, CONTENT - 195f, mono = true, spacing = .16f)
                val top = entry?.top
                if (top != null) {
                    val height = text(top.title, SIDE + 195f, y + 46f, 46f, 700, Color.WHITE, CONTENT - 195f, lines = 2)
                    text(top.artist, SIDE + 195f, y + 46f + height + 6f, 34f, 400, GRAY, CONTENT - 195f)
                } else text("\u2014", SIDE + 195f, y + 46f, 46f, 700, 0x55FFFFFF, CONTENT - 195f)
            }
        }

        fun outro() {
            val persona = data.persona
            val title = when {
                history -> data.songs.firstOrNull()?.track?.title.orEmpty()
                tidal -> if (data.isEmpty) "" else monthName(data.peakMonth).uppercase()
                else -> when (persona) {
                    RewindPersona.NIGHT_OWL -> s(R.string.rewind_persona_night); RewindPersona.EARLY_BIRD -> s(R.string.rewind_persona_early)
                    RewindPersona.DAYTIME -> s(R.string.rewind_persona_day); RewindPersona.EVENING -> s(R.string.rewind_persona_evening)
                    RewindPersona.MARATHON -> s(R.string.rewind_persona_marathon); RewindPersona.NONE -> ""
                }
            }
            val text = when {
                history -> data.songs.firstOrNull()?.track?.artist.orEmpty()
                tidal -> if (data.isEmpty) "" else s(R.string.rewind_outro_tidal)
                else -> when (persona) {
                    RewindPersona.NIGHT_OWL -> s(R.string.rewind_persona_night_text); RewindPersona.EARLY_BIRD -> s(R.string.rewind_persona_early_text)
                    RewindPersona.DAYTIME -> s(R.string.rewind_persona_day_text); RewindPersona.EVENING -> s(R.string.rewind_persona_evening_text)
                    RewindPersona.MARATHON -> s(R.string.rewind_persona_marathon_text, data.longestStreak); RewindPersona.NONE -> ""
                }
            }
            centred(s(if (history) R.string.rewind_outro_history_label else if (tidal) R.string.rewind_outro_tidal_label else R.string.rewind_persona_label).uppercase(), 480f, 34f, 600, GRAY, mono = true, spacing = .2f)
            var y = 640f
            if (title.isNotBlank()) y += centred(title, y, 170f, 800, accent, lines = 2, spacing = -.01f) + 40f
            if (text.isNotBlank()) y += centred(text, y, 46f, 400, Color.WHITE, lines = 4) + 80f
            centred(s(R.string.rewind_see_you, data.year + 1), maxOf(y, 1300f), 52f, 700, Color.WHITE)
            TidalStoryRenderer.diamonds(canvas, W / 2f - 40f, 1500f, 80f)
        }
    }
}

package io.github.lnrdo.mytidal.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import io.github.lnrdo.mytidal.core.MaxQuality
import io.github.lnrdo.mytidal.core.MaxTier
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.Credit
import io.github.lnrdo.mytidal.core.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The layouts of the story card. Three of them tell the credits of the song, and the Max sheet tells the best quality that TIDAL has for it. */
enum class StoryLayout(val titleRes: Int, val credits: Boolean = false) {
    CENTERED(R.string.story_layout_1), AURA(R.string.story_layout_2), NOIR(R.string.story_layout_3),
    MINI(R.string.story_layout_4), BACKDROP(R.string.story_layout_5), CARD(R.string.story_layout_6),
    GLOW(R.string.story_layout_7), SLATE(R.string.story_layout_8), SPLIT(R.string.story_layout_9),
    LINER(R.string.story_layout_10, true), SLEEVE(R.string.story_layout_11, true), POSTER(R.string.story_layout_12, true),
    VINYL(R.string.story_layout_13), POLAROID(R.string.story_layout_14), RECEIPT(R.string.story_layout_15), SPEC(R.string.story_layout_16),
    TYPE(R.string.story_layout_17), PLAYER(R.string.story_layout_18), RIPPLE(R.string.story_layout_19),
    HALFTONE(R.string.story_layout_20), EQUALISER(R.string.story_layout_21), CASSETTE(R.string.story_layout_22), MUSEUM(R.string.story_layout_23),
    FILM(R.string.story_layout_24), NEON(R.string.story_layout_25), MOSAIC(R.string.story_layout_26), TICKET(R.string.story_layout_27)
}

/** What the credit layouts need besides the track: its release date and who made it. */
/** [maxTags] are the quality tags of the song when the track itself brought none. */
class StoryDetails(val releaseDate: String? = null, val credits: List<Credit> = emptyList(), val maxTags: List<String> = emptyList()) {
    val isEmpty: Boolean get() = releaseDate == null && credits.isEmpty()
}

/**
 * Draws story cards and shares them. Rendering never throws: a missing cover gives a plain card, and a hardware bitmap is copied before it is drawn.
 *
 * Every layout is a vertical stack of blocks inside a safe zone, because Instagram covers the top and the bottom of a story with its own controls.
 * The text is measured and shrinks to fit its width, and the cover takes whatever height is left, so nothing can overlap or run off the card.
 */
object TidalStoryRenderer {
    const val STORY_WIDTH = 1080
    const val STORY_HEIGHT = 1920
    private const val W = STORY_WIDTH.toFloat()
    private const val H = STORY_HEIGHT.toFloat()
    private const val SIDE = 96f
    private const val CONTENT = W - 2 * SIDE
    private const val TOP = 250f
    private const val BOTTOM = 1670f
    private const val GOLD = 0xFFE3C07A.toInt()
    private const val GRAY = 0xFF9A9A9A.toInt()
    private const val CYAN = 0xFF22D3EE.toInt()

    private class Ctx(
        val context: Context, val canvas: Canvas, val art: Bitmap?, val track: Track, val tint: Int, val chips: List<String>, val maxLabel: String,
        val face: Typeface, val mono: Typeface, val details: StoryDetails,
        /** The best quality that TIDAL has for the song (not what plays now) and its format, depth and rate as one text, parts told by " \u00b7 ". */
        val tier: MaxTier = MaxTier.UNKNOWN, val spec: String = "",
    )

    /** A piece of a row, with a size and a way to draw itself at a position. */
    private class Part(val width: Float, val height: Float, val draw: (x: Float, y: Float) -> Unit)
    /** A piece of a vertical stack. [gapAfter] is the space below it, which the last block does not use. */
    private class Block(val height: Float, val gapAfter: Float, val draw: (top: Float) -> Unit)

    suspend fun generateStoryCard(context: Context, track: Track, quality: String, layout: StoryLayout = StoryLayout.CENTERED, details: StoryDetails = StoryDetails()): Bitmap =
        withContext(Dispatchers.Default) {
            val bitmap = Bitmap.createBitmap(STORY_WIDTH, STORY_HEIGHT, Bitmap.Config.ARGB_8888)
            val art = loadArtworkBitmap(context, track.artwork.orEmpty())
            val readout = SourceReadout.from(quality)
            // The best that the catalogue has for the song, whatever plays now: a song heard in AAC may be Max.
            val playing = when (qualityTier(quality)) { QualityTier.MAX -> MaxTier.MAX; QualityTier.HIFI -> MaxTier.HIFI; QualityTier.LOSSY -> MaxTier.LOSSY; QualityTier.UNKNOWN -> MaxTier.UNKNOWN }
            val tier = MaxQuality.best(MaxQuality.of(track.tags.ifEmpty { details.maxTags }), playing)
            val chips = when (tier) {
                MaxTier.MAX -> listOf(context.getString(R.string.badge_max))
                MaxTier.HIFI -> listOf(context.getString(R.string.badge_hifi))
                MaxTier.LOSSY -> listOf(readout.codec.ifBlank { context.getString(R.string.badge_aac) })
                MaxTier.UNKNOWN -> emptyList()
            }
            val spec = when (tier) {
                MaxTier.MAX -> context.getString(R.string.story_spec_max); MaxTier.HIFI -> context.getString(R.string.story_spec_hifi)
                MaxTier.LOSSY -> context.getString(R.string.story_spec_lossy); MaxTier.UNKNOWN -> ""
            }
            val base = ResourcesCompat.getFont(context, R.font.dm_sans) ?: Typeface.SANS_SERIF
            val mono = ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
            val c = Ctx(context, Canvas(bitmap), art, track, art?.let(::dominant) ?: 0xFF3A3A3A.toInt(), chips, context.getString(R.string.badge_max), base, mono, details, tier, spec)
            when (layout) {
                StoryLayout.CENTERED -> centered(c); StoryLayout.AURA -> aura(c); StoryLayout.NOIR -> noir(c)
                StoryLayout.MINI -> mini(c); StoryLayout.BACKDROP -> backdrop(c); StoryLayout.CARD -> card(c)
                StoryLayout.GLOW -> glow(c); StoryLayout.SLATE -> slate(c); StoryLayout.SPLIT -> split(c)
                StoryLayout.LINER -> liner(c); StoryLayout.SLEEVE -> sleeve(c); StoryLayout.POSTER -> poster(c)
                StoryLayout.VINYL -> vinyl(c); StoryLayout.POLAROID -> polaroid(c); StoryLayout.RECEIPT -> receipt(c); StoryLayout.SPEC -> spec(c)
                StoryLayout.TYPE -> typeCard(c); StoryLayout.PLAYER -> playerCard(c); StoryLayout.RIPPLE -> ripple(c)
                StoryLayout.HALFTONE -> halftone(c); StoryLayout.EQUALISER -> equaliser(c); StoryLayout.CASSETTE -> cassette(c); StoryLayout.MUSEUM -> museum(c)
                StoryLayout.FILM -> film(c); StoryLayout.NEON -> neon(c); StoryLayout.MOSAIC -> mosaic(c); StoryLayout.TICKET -> ticket(c)
            }
            bitmap
        }

    // ---- Layouts ----

    private fun centered(c: Ctx) {
        c.canvas.drawColor(0xFF0B0B0C.toInt())
        c.art?.let { backdropImage(c.canvas, it, .5f, 0f, 1100f) }
        gradient(c.canvas, 760f, 1300f, 0x000B0B0C, 0xFF0B0B0C.toInt())
        val title = fit(c, c.track.title, 66f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 42f, 400, GRAY, CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val blocks = coverStack(TOP, BOTTOM, 380f, 760f) { size -> listOf(
            coverBlock(c, size, 64f, center = true, radius = 6f, shadow = false),
            textBlock(c, title, 16f), textBlock(c, artist, 52f),
            rowBlock(c, listOf(chipsPart(c)), 20f, Align.CENTER, 60f), rowBlock(c, listOf(logoPart(c)), 0f, Align.CENTER, 0f)) }
        stack(blocks, TOP, BOTTOM)
    }

    private fun aura(c: Ctx) {
        c.canvas.drawColor(shade(c.tint, .18f))
        c.art?.let { backdropImage(c.canvas, it, .95f, 0f, H) }
        gradient(c.canvas, 0f, H, 0x66000000, 0x66000000)
        gradient(c.canvas, 900f, H, 0x00000000, 0xF2000000.toInt())
        val line = fit(c, c.chips.joinToString("   |   "), 30f, 700, 0xFFE8D9B0.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1, spacing = .12f)
        val title = fit(c, c.track.title, 72f, 700, 0xFFE6E6E6.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 44f, 400, 0xFFA0A0A0.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val blocks = coverStack(TOP, BOTTOM, 400f, 800f) { size ->
            (if (c.chips.isNotEmpty()) listOf(textBlock(c, line, 56f)) else emptyList()) +
                listOf(coverBlock(c, size, 60f, center = true, radius = 8f, shadow = true), textBlock(c, title, 14f), textBlock(c, artist, 56f),
                    rowBlock(c, listOf(logoPart(c)), 0f, Align.CENTER, 0f)) }
        stack(blocks, TOP, BOTTOM)
    }

    private fun noir(c: Ctx) {
        c.canvas.drawColor(0xFF08040A.toInt())
        gradient(c.canvas, 0f, 900f, (shade(c.tint, .22f) and 0x00FFFFFF) or 0x55000000, 0x00000000)
        val title = fit(c, c.track.title, 62f, 700, 0xFFD0D0D0.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 42f, 400, 0xFF8C8C8C.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val blocks = coverStack(TOP, BOTTOM, 380f, 760f) { size -> listOf(
            coverBlock(c, size, 64f, center = true, radius = 6f, shadow = true), textBlock(c, title, 14f), textBlock(c, artist, 48f),
            rowBlock(c, listOfNotNull(c.chips.firstOrNull()?.let { pillPart(c, it, toneOf(c, it)) }), 0f, Align.CENTER, 56f),
            rowBlock(c, listOf(logoPart(c)), 0f, Align.CENTER, 0f)) }
        stack(blocks, TOP, BOTTOM)
    }

    private fun mini(c: Ctx) {
        c.canvas.drawColor(0xFF050B0C.toInt())
        gradient(c.canvas, 0f, 1000f, 0x22000000 or (shade(c.tint, .5f) and 0x00FFFFFF), 0x00000000)
        val title = fit(c, c.track.title, 56f, 700, 0xFFCFCFCF.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 38f, 400, 0xFF8A8A8A.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val bottom = rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 56f, Align.CENTER, 0f)
        val areaBottom = BOTTOM - bottom.height - 70f
        val blocks = coverStack(TOP, areaBottom, 300f, 460f) { size -> listOf(coverBlock(c, size, 56f, center = true, radius = 4f, shadow = true), textBlock(c, title, 12f), textBlock(c, artist, 0f)) }
        stack(blocks, TOP, areaBottom)
        bottom.draw(BOTTOM - bottom.height)
    }

    private fun backdrop(c: Ctx) {
        c.canvas.drawColor(0xFF060606.toInt())
        c.art?.let { backdropImage(c.canvas, it, 1f, 0f, 1450f) }
        gradient(c.canvas, 0f, 1450f, 0x33000000, 0x22000000)
        gradient(c.canvas, 1000f, 1700f, 0x00060606, 0xFF060606.toInt())
        val title = fit(c, c.track.title, 88f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 52f, 400, GRAY, CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val badges = listOfNotNull(c.chips.lastOrNull()?.let { chipPart(c, it, Color.WHITE, true) }, diamondPart(c))
        val blocks = coverStack(TOP, BOTTOM, 480f, 800f) { size -> listOf(
            rowBlock(c, badges, 18f, Align.CENTER, 56f), coverBlock(c, size, 60f, center = true, radius = 6f, shadow = true), textBlock(c, title, 14f), textBlock(c, artist, 0f)) }
        stack(blocks, TOP, BOTTOM)
    }

    private fun card(c: Ctx) {
        gradient(c.canvas, 0f, H, 0xFF2B2B2D.toInt(), 0xFF19191B.toInt())
        val half = 600f
        val title = fit(c, c.track.title, 76f, 700, 0xFFDADADA.toInt(), half, Layout.Alignment.ALIGN_NORMAL, 3)
        val artist = fit(c, c.track.artist, 48f, 400, 0xFF8E8E90.toInt(), half, Layout.Alignment.ALIGN_NORMAL, 2)
        val titleRow = Block(title.height.toFloat(), 14f) { y ->
            c.canvas.save(); c.canvas.translate(SIDE, y); title.draw(c.canvas); c.canvas.restore()
            val logo = logoStackedPart(c); logo.draw(W - SIDE - logo.width, y + 6f)
        }
        val blocks = coverStack(TOP, BOTTOM, 420f, CONTENT) { size -> listOf(
            coverBlock(c, size, 56f, center = false, radius = 14f, shadow = true), titleRow, textBlock(c, artist, 48f, x = SIDE),
            rowBlock(c, listOfNotNull(if (c.chips.isNotEmpty()) chipPart(c, c.chips.joinToString(" • "), 0xFFBFBFC2.toInt(), true, grey = true) else null), 0f, Align.LEFT, 0f)) }
        stack(blocks, TOP, BOTTOM)
    }

    private fun glow(c: Ctx) {
        c.canvas.drawColor(0xFF0A0505.toInt())
        c.art?.let { backdropImage(c.canvas, it, .9f, 0f, H) }
        gradient(c.canvas, 0f, H, 0x44000000, 0x99000000.toInt())
        gradient(c.canvas, 1000f, H, 0x00000000, 0xEE000000.toInt())
        val title = fit(c, c.track.title, 66f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 44f, 400, 0xFFA8A8A8.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val blocks = coverStack(TOP, BOTTOM, 400f, 740f) { size -> listOf(
            coverBlock(c, size, 64f, center = true, radius = 8f, shadow = true), textBlock(c, title, 14f), textBlock(c, artist, 56f),
            rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 48f, Align.CENTER, 0f)) }
        stack(blocks, TOP, BOTTOM)
    }

    private fun slate(c: Ctx) {
        gradient(c.canvas, 0f, H, 0xFF273034.toInt(), 0xFF171C1F.toInt())
        val title = fit(c, c.track.title, 78f, 700, 0xFFE8E8E8.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 48f, 400, 0xFF9AA2A6.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val blocks = coverStack(TOP, BOTTOM, 420f, 780f) { size -> listOf(
            rowBlock(c, listOf(logoPart(c)), 0f, Align.CENTER, 64f), coverBlock(c, size, 64f, center = true, radius = 6f, shadow = true),
            textBlock(c, title, 14f), textBlock(c, artist, 52f),
            rowBlock(c, listOfNotNull(c.chips.lastOrNull()?.let { chipPart(c, it, 0xFFE0E0E0.toInt(), true, grey = true) }), 0f, Align.CENTER, 0f)) }
        stack(blocks, TOP, BOTTOM)
    }

    private fun split(c: Ctx) {
        c.canvas.drawColor(shade(c.tint, .16f))
        c.art?.let { backdropImage(c.canvas, it, .8f, 0f, H) }
        gradient(c.canvas, 0f, H, 0x66000000, 0xCC000000.toInt())
        c.canvas.drawRect(0f, 0f, 380f, H, Paint().apply { color = (shade(c.tint, .55f) and 0x00FFFFFF) or 0xE6000000.toInt() })
        val title = fit(c, c.track.title, 76f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_NORMAL, 2)
        val artist = fit(c, c.track.artist, 50f, 400, 0xFFB0B0B0.toInt(), CONTENT, Layout.Alignment.ALIGN_NORMAL, 1)
        val footer = Block(56f, 0f) { y ->
            val logo = logoPart(c); logo.draw(SIDE, y)
            val chips = chipsPart(c); chips.draw(W - SIDE - chips.width, y)
        }
        val blocks = coverStack(TOP, BOTTOM, 400f, 780f) { size -> listOf(
            // The cover starts inside the coloured panel and reaches across its edge.
            Block(size, 56f) { y -> drawCover(c, 170f, y, size, 6f, true) }, textBlock(c, title, 14f, x = SIDE), textBlock(c, artist, 56f, x = SIDE), footer) }
        stack(blocks, TOP, BOTTOM)
    }

    /** Liner notes: the cover and the title at the top, then when it was released and who made it. */
    private fun liner(c: Ctx) {
        c.canvas.drawColor(0xFF0A0A0B.toInt())
        c.art?.let { backdropImage(c.canvas, it, .42f, 0f, H) }
        gradient(c.canvas, 0f, H, 0x99000000.toInt(), 0xF2000000.toInt())
        val size = 300f
        val gapAfterHeader = 64f
        val textWidth = CONTENT - size - 48f
        val title = fit(c, c.track.title, 56f, 700, Color.WHITE, textWidth, Layout.Alignment.ALIGN_NORMAL, 3)
        val artist = fit(c, c.track.artist, 38f, 400, 0xFFB0B0B0.toInt(), textWidth, Layout.Alignment.ALIGN_NORMAL, 2)
        val header = Block(maxOf(size, title.height + 14f + artist.height.toFloat()), gapAfterHeader) { y ->
            drawCover(c, SIDE, y, size, 6f, true)
            val textHeight = title.height + 14f + artist.height
            val ty = y + (size - textHeight).coerceAtLeast(0f) / 2f
            c.canvas.save(); c.canvas.translate(SIDE + size + 48f, ty); title.draw(c.canvas); c.canvas.restore()
            c.canvas.save(); c.canvas.translate(SIDE + size + 48f, ty + title.height + 14f); artist.draw(c.canvas); c.canvas.restore()
        }
        val logo = rowBlock(c, listOf(logoPart(c)), 0f, Align.LEFT, 0f)
        val room = BOTTOM - TOP - header.height - header.gapAfter - logo.height - 60f
        val rest = dateBlocks(c, CONTENT, 24f, 46f, Layout.Alignment.ALIGN_NORMAL, SIDE) + creditBlocks(c, CONTENT, SIDE, Layout.Alignment.ALIGN_NORMAL, 22f, 38f, room - 150f, 2)
        stack(listOf(header) + rest.withGap(34f) + listOf(Block(0f, 60f) {}) + logo, TOP, BOTTOM, alignTop = true)
    }

    /** A record sleeve: a big cover, the release date in a line under the title, and the credits in two columns of label and names. */
    private fun sleeve(c: Ctx) {
        c.canvas.drawColor(shade(c.tint, .22f))
        c.art?.let { backdropImage(c.canvas, it, .35f, 0f, H) }
        gradient(c.canvas, 0f, H, 0x55000000, 0xEE000000.toInt())
        val title = fit(c, c.track.title, 60f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 38f, 400, 0xFFB8B8B8.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val date = releaseDateText(c)
        val dateBlock = date?.let { d -> textBlock(c, fit(c, d, 30f, 500, GOLD, CONTENT, Layout.Alignment.ALIGN_CENTER, 1, spacing = .16f, mono = true), 40f) }
        val credits = rows(c).take(5)
        val rowsBlock = Block(credits.sumOf { (60f).toDouble() }.toFloat(), 0f) { y ->
            credits.forEachIndexed { i, (label, value) ->
                val l = fit(c, label, 24f, 600, GRAY, CONTENT * .36f, Layout.Alignment.ALIGN_NORMAL, 1, spacing = .12f)
                val v = fit(c, value, 34f, 500, Color.WHITE, CONTENT * .6f, Layout.Alignment.ALIGN_OPPOSITE, 1)
                val top = y + i * 60f
                c.canvas.save(); c.canvas.translate(SIDE, top + 8f); l.draw(c.canvas); c.canvas.restore()
                c.canvas.save(); c.canvas.translate(W - SIDE - CONTENT * .6f, top); v.draw(c.canvas); c.canvas.restore()
                c.canvas.drawRect(SIDE, top + 54f, W - SIDE, top + 55f, Paint().apply { color = 0x33FFFFFF })
            }
        }
        val blocks = coverStack(TOP, BOTTOM, 360f, 620f) { size -> listOfNotNull(
            coverBlock(c, size, 52f, center = true, radius = 4f, shadow = true), textBlock(c, title, 12f), textBlock(c, artist, 40f), dateBlock,
            if (credits.isEmpty()) null else Block(rowsBlock.height, 52f, rowsBlock.draw), rowBlock(c, listOf(logoPart(c)), 0f, Align.CENTER, 0f)) }
        stack(blocks, TOP, BOTTOM)
    }

    /** A poster: the year of release set very large, then the cover, the title and the credits centred under it. */
    private fun poster(c: Ctx) {
        gradient(c.canvas, 0f, H, shade(c.tint, .38f), 0xFF050505.toInt())
        val year = c.details.releaseDate?.take(4)?.takeIf { it.length == 4 }
        val yearLayout = year?.let { fit(c, it, 250f, 800, 0x33FFFFFF, CONTENT, Layout.Alignment.ALIGN_CENTER, 1, spacing = -.02f) }
        val title = fit(c, c.track.title, 64f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 40f, 400, 0xFFB8B8B8.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val date = releaseDateText(c)?.let { fit(c, it, 28f, 500, GOLD, CONTENT, Layout.Alignment.ALIGN_CENTER, 1, spacing = .16f, mono = true) }
        val credits = rows(c).take(4)
        val lines = credits.map { (label, value) ->
            val l = fit(c, label, 22f, 600, GRAY, CONTENT, Layout.Alignment.ALIGN_CENTER, 1, spacing = .14f)
            val v = fit(c, value, 36f, 500, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
            Block(l.height + 4f + v.height, 26f) { y ->
                c.canvas.save(); c.canvas.translate(SIDE, y); l.draw(c.canvas); c.canvas.restore()
                c.canvas.save(); c.canvas.translate(SIDE, y + l.height + 4f); v.draw(c.canvas); c.canvas.restore()
            }
        }
        val blocks = coverStack(TOP, BOTTOM, 300f, 460f) { size ->
            (if (yearLayout != null) listOf(textBlock(c, yearLayout, 8f)) else emptyList()) +
                listOf(coverBlock(c, size, 48f, center = true, radius = 4f, shadow = true), textBlock(c, title, 12f), textBlock(c, artist, 20f)) +
                (if (date != null) listOf(textBlock(c, date, 44f)) else emptyList()) + lines +
                listOf(Block(0f, 20f) {}, rowBlock(c, listOf(logoPart(c)), 0f, Align.CENTER, 0f)) }
        stack(blocks, TOP, BOTTOM)
    }

    // ---- Layouts that draw more than text and a cover ----

    private fun fillPaint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private fun strokePaint(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = width }

    private fun textPaint(c: Ctx, size: Float, weight: Int, color: Int, align: Paint.Align = Paint.Align.LEFT, spacing: Float = 0f, mono: Boolean = false) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = size; typeface = styled(if (mono) c.mono else c.face, weight); letterSpacing = spacing; textAlign = align }

    /** A brighter, more saturated version of a colour, for words set large on a dark card. */
    private fun bright(color: Int): Int {
        val hsv = FloatArray(3); Color.colorToHSV(color, hsv)
        hsv[1] = hsv[1].coerceIn(.35f, .8f); hsv[2] = 1f
        return Color.HSVToColor(hsv)
    }

    private fun clock(ms: Long): String = if (ms <= 0) "--:--" else "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

    /** The colour of the quality of the song: gold for Max, cyan for HiFi and grey for the rest. */
    private fun tierColor(c: Ctx): Int = when (c.tier) { MaxTier.MAX -> GOLD; MaxTier.HIFI -> CYAN; else -> 0xFFB8B8B8.toInt() }

    /** The cover as a circle centred at ([cx], [cy]). */
    private fun drawCircleCover(c: Ctx, cx: Float, cy: Float, radius: Float) {
        val art = c.art
        if (art == null) { c.canvas.drawCircle(cx, cy, radius, fillPaint(shade(c.tint, .3f))); return }
        c.canvas.save()
        c.canvas.clipPath(Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) })
        c.canvas.drawBitmap(art, null, RectF(cx - radius, cy - radius, cx + radius, cy + radius), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        c.canvas.restore()
    }

    /** A record on a deck: grooves and a sheen, the cover as its label, and the tonearm over it. */
    private fun vinyl(c: Ctx) {
        c.canvas.drawColor(shade(c.tint, .2f))
        gradient(c.canvas, 0f, H, 0x00000000, 0xCC000000.toInt())
        val cx = W / 2f; val cy = 800f; val r = 430f
        c.canvas.drawCircle(cx, cy + 16f, r, fillPaint(0x66000000))
        c.canvas.drawCircle(cx, cy, r, fillPaint(0xFF0C0C0D.toInt()))
        var groove = 190f
        while (groove < r - 8f) { c.canvas.drawCircle(cx, cy, groove, strokePaint(0x14FFFFFF, 2f)); groove += 11f }
        val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.SweepGradient(cx, cy, intArrayOf(0x00FFFFFF, 0x24FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x24FFFFFF, 0x00FFFFFF, 0x00FFFFFF), floatArrayOf(0f, .06f, .12f, .5f, .56f, .62f, 1f))
        }
        c.canvas.drawCircle(cx, cy, r - 2f, sheen)
        drawCircleCover(c, cx, cy, 175f)
        c.canvas.drawCircle(cx, cy, 175f, strokePaint(0x55000000, 4f))
        c.canvas.drawCircle(cx, cy, 16f, fillPaint(shade(c.tint, .2f)))
        // The tonearm: its base, the arm that bends once, and the head over the record.
        val arm = Path().apply { moveTo(940f, 300f); lineTo(880f, 640f); lineTo(790f, 740f) }
        c.canvas.drawCircle(940f, 300f, 52f, fillPaint(0xFF2A2A2D.toInt())); c.canvas.drawCircle(940f, 300f, 52f, strokePaint(0xFF5A5A5F.toInt(), 5f))
        c.canvas.drawPath(arm, strokePaint(0xFFC9C9CE.toInt(), 14f).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND })
        c.canvas.save(); c.canvas.rotate(42f, 790f, 740f); c.canvas.drawRoundRect(RectF(750f, 718f, 830f, 762f), 8f, 8f, fillPaint(0xFFE4E4E8.toInt())); c.canvas.restore()
        val title = fit(c, c.track.title, 70f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 42f, 400, GRAY, CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val blocks = listOf(textBlock(c, title, 14f), textBlock(c, artist, 44f),
            rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f))
        stack(blocks, 1300f, BOTTOM, alignTop = true)
    }

    /** A polaroid held by a strip of tape, a little crooked, over the blurred cover. */
    private fun polaroid(c: Ctx) {
        c.canvas.drawColor(0xFF0B0B0C.toInt())
        c.art?.let { backdropImage(c.canvas, it, .55f, 0f, H) }
        gradient(c.canvas, 0f, H, 0x55000000, 0xAA000000.toInt())
        val left = 150f; val top = 300f; val width = W - 2 * left; val height = 1120f; val pad = 44f; val size = width - 2 * pad
        c.canvas.save(); c.canvas.rotate(-4f, W / 2f, 900f)
        c.canvas.drawRect(left, top, left + width, top + height, Paint().apply { color = 0xFF000000.toInt(); setShadowLayer(48f, 0f, 24f, 0x99000000.toInt()) })
        c.canvas.drawRect(left, top, left + width, top + height, fillPaint(0xFFF4F1EA.toInt()))
        drawCover(c, left + pad, top + pad, size, 0f, false)
        val title = fit(c, c.track.title, 64f, 700, 0xFF1B1B1D.toInt(), width - 2 * pad, Layout.Alignment.ALIGN_NORMAL, 2)
        val artist = fit(c, c.track.artist, 40f, 400, 0xFF6C6A66.toInt(), width - 2 * pad, Layout.Alignment.ALIGN_NORMAL, 1)
        val captionTop = top + pad + size + 36f
        c.canvas.save(); c.canvas.translate(left + pad, captionTop); title.draw(c.canvas); c.canvas.restore()
        c.canvas.save(); c.canvas.translate(left + pad, captionTop + title.height + 8f); artist.draw(c.canvas); c.canvas.restore()
        c.canvas.save(); c.canvas.rotate(-6f, W / 2f, top); c.canvas.drawRect(W / 2f - 130f, top - 34f, W / 2f + 130f, top + 34f, fillPaint(0xB0E8D9A0.toInt())); c.canvas.restore()
        c.canvas.restore()
        rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f).draw(1530f)
    }

    /** A till receipt for the song: what it is in rows, its quality, and a barcode made from its number. */
    private fun receipt(c: Ctx) {
        c.canvas.drawColor(shade(c.tint, .28f))
        gradient(c.canvas, 0f, H, 0x33000000, 0x88000000.toInt())
        val left = 130f; val right = W - 130f; val top = 210f; val bottom = 1720f
        val paper = Path().apply {
            moveTo(left, top)
            var x = left; var low = true
            while (x < right) { x = minOf(x + 26f, right); lineTo(x, top + if (low) 22f else 0f); low = !low }
            lineTo(right, bottom)
            low = true
            while (x > left) { x = maxOf(x - 26f, left); lineTo(x, bottom - if (low) 22f else 0f); low = !low }
            close()
        }
        c.canvas.drawPath(paper, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt(); setShadowLayer(40f, 0f, 20f, 0x88000000.toInt()) })
        c.canvas.drawPath(paper, fillPaint(0xFFF3EFE6.toInt()))
        val ink = 0xFF1F1E1B.toInt(); val faint = 0xFF8A867D.toInt()
        val x0 = left + 60f; val x1 = right - 60f; val cw = x1 - x0
        var y = top + 80f
        fun centred(text: String, size: Float, weight: Int, color: Int, spacing: Float) {
            c.canvas.drawText(text, W / 2f, y + size, textPaint(c, size, weight, color, Paint.Align.CENTER, spacing, mono = true)); y += size * 1.5f
        }
        fun dashes() { var x = x0; while (x < x1) { c.canvas.drawRect(x, y, minOf(x + 14f, x1), y + 3f, fillPaint(faint)); x += 26f }; y += 30f }
        centred(c.context.getString(R.string.story_receipt_title), 40f, 700, ink, .06f)
        centred(c.context.getString(R.string.app_name).uppercase(), 26f, 500, faint, .14f)
        y += 12f; dashes()
        // The cover in grey, like a printed picture.
        val art = c.art
        val side = 360f
        if (art != null) c.canvas.drawBitmap(art, null, RectF(W / 2f - side / 2f, y, W / 2f + side / 2f, y + side), Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
        }) else c.canvas.drawRect(W / 2f - side / 2f, y, W / 2f + side / 2f, y + side, fillPaint(0xFFD0CCC2.toInt()))
        y += side + 36f; dashes()
        val rows = listOfNotNull(
            c.context.getString(R.string.story_row_song) to c.track.title,
            c.context.getString(R.string.story_row_artist) to c.track.artist,
            c.track.album.takeIf { it.isNotBlank() }?.let { c.context.getString(R.string.story_row_album) to it },
            c.track.durationMs.takeIf { it > 0 }?.let { c.context.getString(R.string.story_row_length) to clock(it) },
            c.track.bpm?.let { c.context.getString(R.string.story_row_bpm) to it.toInt().toString() },
            c.track.key?.let { c.context.getString(R.string.story_row_key) to it },
            (c.chips.firstOrNull() ?: "").takeIf { it.isNotBlank() }?.let { c.context.getString(R.string.story_row_quality) to it + if (c.spec.isNotBlank()) "  " + c.spec.substringBefore(" · ") else "" },
        )
        for ((label, value) in rows) {
            val l = fit(c, label.uppercase(), 26f, 600, faint, cw * .28f, Layout.Alignment.ALIGN_NORMAL, 1, spacing = .08f, mono = true)
            val v = fit(c, value, 30f, 600, ink, cw * .68f, Layout.Alignment.ALIGN_OPPOSITE, 2, mono = true)
            c.canvas.save(); c.canvas.translate(x0, y + 4f); l.draw(c.canvas); c.canvas.restore()
            c.canvas.save(); c.canvas.translate(x1 - cw * .68f, y); v.draw(c.canvas); c.canvas.restore()
            y += maxOf(l.height + 4f, v.height.toFloat()) + 26f
        }
        dashes()
        // The barcode: bars of different widths, always the same ones for the same song.
        val random = java.util.Random(c.track.id.hashCode().toLong())
        var bx = x0 + 20f
        val barTop = y + 10f
        while (bx < x1 - 20f) {
            val w = 3f + random.nextInt(8)
            c.canvas.drawRect(bx, barTop, minOf(bx + w, x1 - 20f), barTop + 130f, fillPaint(ink)); bx += w + 3f + random.nextInt(7)
        }
        y = barTop + 130f + 18f
        c.canvas.drawText(c.track.id.take(24), W / 2f, y + 26f, textPaint(c, 26f, 500, faint, Paint.Align.CENTER, .2f, mono = true)); y += 70f
        centred(c.context.getString(R.string.story_receipt_thanks), 26f, 500, ink, .1f)
        centred("T I D A L", 26f, 700, faint, .1f)
    }

    /** The quality sheet of the song: the best that TIDAL has for it, in gold for Max and cyan for HiFi, with its format, depth and rate. */
    private fun spec(c: Ctx) {
        val tone = tierColor(c)
        c.canvas.drawColor(0xFF070708.toInt())
        c.canvas.drawCircle(W / 2f, 900f, 700f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(W / 2f, 900f, 700f, (tone and 0x00FFFFFF) or 0x44000000, 0x00000000, Shader.TileMode.CLAMP)
        })
        val word = when (c.tier) { MaxTier.MAX -> c.maxLabel.uppercase(); MaxTier.HIFI -> c.context.getString(R.string.badge_hifi); MaxTier.LOSSY -> c.chips.firstOrNull().orEmpty(); MaxTier.UNKNOWN -> "" }
        val title = fit(c, c.track.title, 54f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 36f, 400, GRAY, CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val big = fit(c, word, 300f, 800, tone, CONTENT, Layout.Alignment.ALIGN_CENTER, 1, spacing = .02f)
        val parts = c.spec.split(" · ").filter { it.isNotBlank() }
        val labels = listOf(R.string.story_spec_format, R.string.story_spec_depth, R.string.story_spec_rate)
        val specRows = if (parts.size == 3) parts.mapIndexed { i, v -> c.context.getString(labels[i]).uppercase() to v } else parts.mapIndexed { i, v -> c.context.getString(listOf(R.string.story_spec_format, R.string.story_spec_rate)[i.coerceAtMost(1)]).uppercase() to v }
        val atmos = if ("DOLBY_ATMOS" in c.track.tags) listOf(c.context.getString(R.string.story_spec_atmos).uppercase() to c.context.getString(R.string.story_spec_yes)) else emptyList()
        val rowBlocks = (specRows + atmos).map { (label, value) ->
            val l = fit(c, label, 26f, 600, GRAY, CONTENT * .4f, Layout.Alignment.ALIGN_NORMAL, 1, spacing = .12f, mono = true)
            val v = fit(c, value, 38f, 600, Color.WHITE, CONTENT * .56f, Layout.Alignment.ALIGN_OPPOSITE, 1)
            Block(64f, 0f) { y ->
                c.canvas.save(); c.canvas.translate(SIDE, y + 14f); l.draw(c.canvas); c.canvas.restore()
                c.canvas.save(); c.canvas.translate(W - SIDE - CONTENT * .56f, y + 6f); v.draw(c.canvas); c.canvas.restore()
                c.canvas.drawRect(SIDE, y + 62f, W - SIDE, y + 63f, fillPaint(0x33FFFFFF))
            }
        }
        val blocks = coverStack(TOP, BOTTOM, 200f, 340f) { size ->
            listOf(coverBlock(c, size, 36f, center = true, radius = 6f, shadow = true), textBlock(c, title, 8f), textBlock(c, artist, 40f)) +
                (if (word.isNotBlank()) listOf(textBlock(c, big, 48f)) else emptyList()) + rowBlocks + listOf(Block(0f, 40f) {}, rowBlock(c, listOf(logoPart(c)), 0f, Align.CENTER, 0f))
        }
        stack(blocks, TOP, BOTTOM)
    }

    /** The title set large, a line or two words at a time, in the colours of the cover. */
    private fun typeCard(c: Ctx) {
        c.canvas.drawColor(shade(c.tint, .26f))
        gradient(c.canvas, 0f, H, 0x00000000, 0xAA000000.toInt())
        val lines = c.track.title.split(" ").filter { it.isNotBlank() }.chunked(2).take(4)
        val accent = bright(c.tint)
        val words = lines.mapIndexed { i, line -> textBlock(c, fit(c, line.joinToString(" ").uppercase(), 200f, 800, if (i % 2 == 0) Color.WHITE else accent, CONTENT, Layout.Alignment.ALIGN_NORMAL, 1, spacing = -.02f), 4f) }
        val artist = textBlock(c, fit(c, c.track.artist.uppercase(), 40f, 600, 0xFFC8C8C8.toInt(), CONTENT, Layout.Alignment.ALIGN_NORMAL, 1, spacing = .18f, mono = true), 70f)
        val footer = Block(260f, 0f) { y ->
            drawCover(c, SIDE, y, 260f, 4f, true)
            val chips = chipsPart(c); chips.draw(W - SIDE - chips.width, y + 260f - chips.height)
            val logo = logoPart(c); logo.draw(W - SIDE - logo.width, y)
        }
        stack(words + artist + footer, TOP, BOTTOM)
    }

    /** A player: the cover, the title, a seek line and the controls, as on a phone. */
    private fun playerCard(c: Ctx) {
        c.canvas.drawColor(0xFF08080A.toInt())
        c.art?.let { backdropImage(c.canvas, it, .8f, 0f, H) }
        gradient(c.canvas, 0f, H, 0x88000000.toInt(), 0xE0000000.toInt())
        val title = fit(c, c.track.title, 62f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_NORMAL, 2)
        val artist = fit(c, c.track.artist, 42f, 400, 0xFFB0B0B0.toInt(), CONTENT, Layout.Alignment.ALIGN_NORMAL, 1)
        val seek = Block(40f, 8f) { y ->
            val mid = y + 20f
            c.canvas.drawLine(SIDE, mid, W - SIDE, mid, strokePaint(0x44FFFFFF, 8f).apply { strokeCap = Paint.Cap.ROUND })
            val at = SIDE + CONTENT * .38f
            c.canvas.drawLine(SIDE, mid, at, mid, strokePaint(Color.WHITE, 8f).apply { strokeCap = Paint.Cap.ROUND })
            c.canvas.drawCircle(at, mid, 17f, fillPaint(Color.WHITE))
        }
        val times = Block(36f, 44f) { y ->
            val total = c.track.durationMs
            c.canvas.drawText(clock((total * .38f).toLong()), SIDE, y + 28f, textPaint(c, 28f, 500, GRAY, mono = true))
            c.canvas.drawText(if (total > 0) "-" + clock(total - (total * .38f).toLong()) else "--:--", W - SIDE, y + 28f, textPaint(c, 28f, 500, GRAY, Paint.Align.RIGHT, mono = true))
        }
        val controls = Block(130f, 40f) { y ->
            val mid = y + 65f
            val white = fillPaint(Color.WHITE)
            fun triangle(x: Float, dir: Float) = c.canvas.drawPath(Path().apply { moveTo(x + dir * 34f, mid); lineTo(x - dir * 22f, mid - 30f); lineTo(x - dir * 22f, mid + 30f); close() }, white)
            val centre = W / 2f
            c.canvas.drawCircle(centre, mid, 64f, white)
            c.canvas.drawRect(centre - 24f, mid - 28f, centre - 8f, mid + 28f, fillPaint(0xFF0A0A0C.toInt())); c.canvas.drawRect(centre + 8f, mid - 28f, centre + 24f, mid + 28f, fillPaint(0xFF0A0A0C.toInt()))
            triangle(centre - 230f, -1f); triangle(centre - 262f, -1f); triangle(centre + 230f, 1f); triangle(centre + 262f, 1f)
        }
        val blocks = coverStack(TOP, BOTTOM, 360f, CONTENT) { size ->
            listOf(coverBlock(c, size, 56f, center = true, radius = 30f, shadow = true), textBlock(c, title, 10f), textBlock(c, artist, 44f), seek, times, controls,
                rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f))
        }
        stack(blocks, TOP, BOTTOM)
    }

    /** The cover as a round label with rings spreading out from it, as from a stone dropped in water. */
    private fun ripple(c: Ctx) {
        gradient(c.canvas, 0f, H, shade(c.tint, .5f), 0xFF050506.toInt())
        val cx = W / 2f; val cy = 780f
        for (i in 0 until 8) {
            val alpha = ((.34f - i * .04f).coerceAtLeast(.04f) * 255).toInt()
            c.canvas.drawCircle(cx, cy, 360f + i * 96f, strokePaint((alpha shl 24) or 0x00FFFFFF, 3f))
        }
        c.canvas.drawCircle(cx, cy + 12f, 340f, fillPaint(0x66000000))
        drawCircleCover(c, cx, cy, 330f)
        val title = fit(c, c.track.title, 68f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 42f, 400, 0xFFB8B8B8.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val blocks = listOf(textBlock(c, title, 14f), textBlock(c, artist, 48f),
            rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f))
        stack(blocks, 1260f, BOTTOM, alignTop = true)
    }

    // ---- More layouts that draw their own picture ----

    /** The cover as a halftone: a grid of dots, big where the picture is bright and small where it is dark, all in one colour. */
    private fun halftone(c: Ctx) {
        c.canvas.drawColor(shade(c.tint, .16f))
        gradient(c.canvas, 0f, H, 0x00000000, 0xAA000000.toInt())
        val n = 36
        val cell = CONTENT / n
        val top = 290f
        val sample = c.art?.let { Bitmap.createScaledBitmap(it, n, n, true) }
        val dot = fillPaint(bright(c.tint))
        for (row in 0 until n) for (col in 0 until n) {
            val light = sample?.getPixel(col, row)?.let { (Color.red(it) * .299f + Color.green(it) * .587f + Color.blue(it) * .114f) / 255f } ?: .5f
            c.canvas.drawCircle(SIDE + col * cell + cell / 2f, top + row * cell + cell / 2f, cell / 2f * (.1f + .92f * light), dot)
        }
        sample?.recycle()
        val title = fit(c, c.track.title, 70f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 42f, 400, GRAY, CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        stack(listOf(textBlock(c, title, 12f), textBlock(c, artist, 40f), rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f)),
            top + CONTENT + 50f, BOTTOM, alignTop = true)
    }

    /** A bank of equaliser bars, always the same ones for the same song, standing under the cover with their reflection. */
    private fun equaliser(c: Ctx) {
        gradient(c.canvas, 0f, H, shade(c.tint, .5f), 0xFF050506.toInt())
        val size = 440f
        drawCover(c, (W - size) / 2f, 270f, size, 8f, true)
        val random = java.util.Random(c.track.id.hashCode().toLong())
        val bars = 32
        val pitch = CONTENT / bars
        val base = 1330f
        val colour = bright(c.tint)
        for (i in 0 until bars) {
            val envelope = (Math.sin(Math.PI * (i + .5) / bars) * .55 + .45).toFloat()
            val h = (120f + 460f * random.nextFloat()) * envelope
            val x = SIDE + i * pitch
            val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, base - h, 0f, base, Color.WHITE, colour, Shader.TileMode.CLAMP) }
            c.canvas.drawRoundRect(RectF(x + pitch * .15f, base - h, x + pitch * .85f, base), 8f, 8f, bar)
            c.canvas.drawRoundRect(RectF(x + pitch * .15f, base + 10f, x + pitch * .85f, base + 10f + h * .2f), 8f, 8f, fillPaint((colour and 0x00FFFFFF) or 0x33000000))
        }
        val title = fit(c, c.track.title, 56f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        val artist = fit(c, c.track.artist, 38f, 400, GRAY, CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        stack(listOf(textBlock(c, title, 8f), textBlock(c, artist, 26f), rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f)),
            1470f, BOTTOM, alignTop = true)
    }

    /** A cassette: the title and the artist written on its label, the reels in its window and the cover under it. */
    private fun cassette(c: Ctx) {
        c.canvas.drawColor(shade(c.tint, .22f))
        gradient(c.canvas, 0f, H, 0x00000000, 0xBB000000.toInt())
        val left = 100f; val top = 230f; val w = W - 200f; val h = 650f
        c.canvas.drawRoundRect(RectF(left, top + 24f, left + w, top + h + 24f), 36f, 36f, fillPaint(0x66000000))
        c.canvas.drawRoundRect(RectF(left, top, left + w, top + h), 36f, 36f, fillPaint(0xFF2A2A2D.toInt()))
        c.canvas.drawRoundRect(RectF(left, top, left + w, top + h), 36f, 36f, strokePaint(0xFF4A4A50.toInt(), 4f))
        val label = RectF(left + 50f, top + 50f, left + w - 50f, top + 380f)
        c.canvas.drawRoundRect(label, 14f, 14f, fillPaint(0xFFF1ECDD.toInt()))
        c.canvas.drawRoundRect(RectF(label.left, label.top, label.right, label.top + 56f), 14f, 14f, fillPaint(bright(c.tint)))
        c.canvas.drawRect(label.left, label.top + 30f, label.right, label.top + 56f, fillPaint(bright(c.tint)))
        c.canvas.drawText(c.context.getString(R.string.story_cassette_side), label.left + 26f, label.top + 40f, textPaint(c, 28f, 700, 0xFF1B1B1D.toInt(), spacing = .16f, mono = true))
        c.canvas.drawText(c.chips.firstOrNull().orEmpty(), label.right - 26f, label.top + 40f, textPaint(c, 28f, 700, 0xFF1B1B1D.toInt(), Paint.Align.RIGHT, .12f, mono = true))
        val title = fit(c, c.track.title, 58f, 700, 0xFF1B1B1D.toInt(), label.width() - 60f, Layout.Alignment.ALIGN_NORMAL, 2)
        val artist = fit(c, c.track.artist, 38f, 500, 0xFF5A564C.toInt(), label.width() - 60f, Layout.Alignment.ALIGN_NORMAL, 1)
        c.canvas.save(); c.canvas.translate(label.left + 30f, label.top + 84f); title.draw(c.canvas); c.canvas.restore()
        c.canvas.save(); c.canvas.translate(label.left + 30f, label.top + 84f + title.height + 8f); artist.draw(c.canvas); c.canvas.restore()
        val window = RectF(left + 190f, top + 430f, left + w - 190f, top + 570f)
        c.canvas.drawRoundRect(window, 70f, 70f, fillPaint(0xFF0E0E10.toInt()))
        c.canvas.drawRoundRect(window, 70f, 70f, strokePaint(0xFF55555B.toInt(), 3f))
        c.canvas.drawRect(window.left + 70f, window.centerY() - 7f, window.right - 70f, window.centerY() + 7f, fillPaint(0xFF5B3A24.toInt()))
        for (cx in listOf(window.left + 70f, window.right - 70f)) {
            c.canvas.drawCircle(cx, window.centerY(), 54f, fillPaint(0xFFDAD5C5.toInt()))
            c.canvas.drawCircle(cx, window.centerY(), 24f, fillPaint(0xFF0E0E10.toInt()))
            for (k in 0 until 6) { val a = Math.PI / 3 * k; c.canvas.drawLine(cx + Math.cos(a).toFloat() * 24f, window.centerY() + Math.sin(a).toFloat() * 24f, cx + Math.cos(a).toFloat() * 44f, window.centerY() + Math.sin(a).toFloat() * 44f, strokePaint(0xFF0E0E10.toInt(), 6f)) }
        }
        for ((sx, sy) in listOf(left + 38f to top + 38f, left + w - 38f to top + 38f, left + 38f to top + h - 38f, left + w - 38f to top + h - 38f)) {
            c.canvas.drawCircle(sx, sy, 14f, fillPaint(0xFF8A8A92.toInt())); c.canvas.drawLine(sx - 8f, sy, sx + 8f, sy, strokePaint(0xFF3A3A40.toInt(), 3f))
        }
        val size = 500f
        drawCover(c, (W - size) / 2f, 985f, size, 8f, true)
        rowBlock(c, listOf(logoPart(c)), 0f, Align.CENTER, 0f).draw(1570f)
    }

    /** A framed picture on a gallery wall, lit from above, with a plaque under it that names it as a museum would. */
    private fun museum(c: Ctx) {
        gradient(c.canvas, 0f, H, shade(c.tint, .36f), shade(c.tint, .12f))
        c.canvas.drawPath(Path().apply { moveTo(W / 2f - 90f, 0f); lineTo(W / 2f + 90f, 0f); lineTo(W / 2f + 500f, 1250f); lineTo(W / 2f - 500f, 1250f); close() },
            Paint().apply { shader = LinearGradient(0f, 0f, 0f, 1250f, 0x38FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP) })
        val frame = 700f; val fx = (W - frame) / 2f; val fy = 250f
        c.canvas.drawRect(fx, fy, fx + frame, fy + frame, Paint().apply { color = 0xFF000000.toInt(); setShadowLayer(50f, 12f, 28f, 0xAA000000.toInt()) })
        c.canvas.drawRect(fx, fy, fx + frame, fy + frame, fillPaint(0xFF4A3524.toInt()))
        c.canvas.drawRect(fx + 14f, fy + 14f, fx + frame - 14f, fy + frame - 14f, strokePaint(0xFF6E4F36.toInt(), 6f))
        c.canvas.drawRect(fx + 34f, fy + 34f, fx + frame - 34f, fy + frame - 34f, strokePaint(0xFF2A1D13.toInt(), 6f))
        c.canvas.drawRect(fx + 44f, fy + 44f, fx + frame - 44f, fy + frame - 44f, fillPaint(0xFFF3EFE6.toInt()))
        val inner = frame - 2 * 104f
        drawCover(c, fx + 104f, fy + 104f, inner, 0f, false)
        c.canvas.drawRect(fx + 104f, fy + 104f, fx + 104f + inner, fy + 104f + inner, strokePaint(0x33000000, 3f))
        val pw = 640f; val px = (W - pw) / 2f; val py = fy + frame + 80f
        val year = c.details.releaseDate?.take(4)?.takeIf { it.length == 4 }
        val title = fit(c, c.track.title, 44f, 700, 0xFF211E18.toInt(), pw - 70f, Layout.Alignment.ALIGN_NORMAL, 2)
        val artist = fit(c, c.track.artist + if (year != null) ", $year" else "", 32f, 500, 0xFF4E493D.toInt(), pw - 70f, Layout.Alignment.ALIGN_NORMAL, 1)
        val medium = fit(c, c.context.getString(when (c.tier) { MaxTier.MAX -> R.string.story_museum_max; MaxTier.HIFI -> R.string.story_museum_hifi; else -> R.string.story_museum_other }),
            24f, 500, 0xFF6C6757.toInt(), pw - 70f, Layout.Alignment.ALIGN_NORMAL, 1, mono = true)
        val ph = 35f + title.height + 8f + artist.height + 14f + medium.height + 35f
        c.canvas.drawRect(px, py, px + pw, py + ph, Paint().apply { color = 0xFF000000.toInt(); setShadowLayer(24f, 0f, 12f, 0x88000000.toInt()) })
        c.canvas.drawRect(px, py, px + pw, py + ph, fillPaint(0xFFD9D2BC.toInt()))
        c.canvas.drawRect(px + 8f, py + 8f, px + pw - 8f, py + ph - 8f, strokePaint(0x44000000, 2f))
        var y = py + 35f
        c.canvas.save(); c.canvas.translate(px + 35f, y); title.draw(c.canvas); c.canvas.restore(); y += title.height + 8f
        c.canvas.save(); c.canvas.translate(px + 35f, y); artist.draw(c.canvas); c.canvas.restore(); y += artist.height + 14f
        c.canvas.save(); c.canvas.translate(px + 35f, y); medium.draw(c.canvas); c.canvas.restore()
        rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f).draw(maxOf(py + ph + 60f, 1560f).coerceAtMost(1612f))
    }

    /** Three frames of a film strip: the cover as it is, in sepia and in black and white, between the holes that pull the film. */
    private fun film(c: Ctx) {
        c.canvas.drawColor(0xFF0B0B0C.toInt())
        val stripW = 700f; val sx = (W - stripW) / 2f; val stripH = 1290f
        c.canvas.drawRect(sx, 0f, sx + stripW, stripH, fillPaint(0xFF171717.toInt()))
        var hole = 18f
        while (hole < stripH - 30f) {
            for (x in listOf(sx + 20f, sx + stripW - 48f)) c.canvas.drawRoundRect(RectF(x, hole, x + 28f, hole + 40f), 7f, 7f, fillPaint(0xFF060606.toInt()))
            hole += 64f
        }
        val fw = 460f; val fh = 345f; val fx = sx + (stripW - fw) / 2f
        val sepia = android.graphics.ColorMatrix(floatArrayOf(.393f, .769f, .189f, 0f, 0f, .349f, .686f, .168f, 0f, 0f, .272f, .534f, .131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
        val mono = android.graphics.ColorMatrix().apply { setSaturation(0f) }
        val filters = listOf<android.graphics.ColorMatrix?>(null, sepia, mono)
        val art = c.art
        for (i in 0 until 3) {
            val top = 110f + i * (fh + 52f)
            val target = RectF(fx, top, fx + fw, top + fh)
            if (art != null) {
                val cropH = (art.width * fh / fw).toInt().coerceAtMost(art.height)
                val src = android.graphics.Rect(0, (art.height - cropH) / 2, art.width, (art.height - cropH) / 2 + cropH)
                c.canvas.drawBitmap(art, src, target, Paint(Paint.FILTER_BITMAP_FLAG).apply { filters[i]?.let { colorFilter = android.graphics.ColorMatrixColorFilter(it) } })
            } else c.canvas.drawRect(target, fillPaint(shade(c.tint, .5f)))
            c.canvas.drawText("${i + 11}  ▶  ${i + 11}A", fx, top - 12f, textPaint(c, 22f, 500, 0xFFE59A3C.toInt(), spacing = .1f, mono = true))
        }
        val title = fit(c, c.track.title, 62f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 40f, 400, GRAY, CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        stack(listOf(textBlock(c, title, 10f), textBlock(c, artist, 30f), rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f)),
            stripH + 40f, BOTTOM, alignTop = true)
    }

    /** The title as a neon sign on a dark wall, glowing in the colour of the cover. */
    private fun neon(c: Ctx) {
        c.canvas.drawColor(0xFF07050A.toInt())
        c.art?.let { backdropImage(c.canvas, it, .32f, 0f, H) }
        gradient(c.canvas, 0f, H, 0xAA07050A.toInt(), 0xF007050A.toInt())
        var brick = 120f
        while (brick < H) { c.canvas.drawRect(0f, brick, W, brick + 2f, fillPaint(0x0DFFFFFF)); brick += 70f }
        val colour = bright(c.tint)
        drawCircleCover(c, W / 2f, 400f, 150f)
        c.canvas.drawCircle(W / 2f, 400f, 166f, strokePaint((colour and 0x00FFFFFF) or 0xAA000000.toInt(), 6f).apply { maskFilter = android.graphics.BlurMaskFilter(18f, android.graphics.BlurMaskFilter.Blur.NORMAL) })
        c.canvas.drawCircle(W / 2f, 400f, 166f, strokePaint(colour, 3f))
        val box = RectF(SIDE, 640f, W - SIDE, 1330f)
        val glowing = strokePaint((colour and 0x00FFFFFF) or 0xCC000000.toInt(), 14f).apply { maskFilter = android.graphics.BlurMaskFilter(30f, android.graphics.BlurMaskFilter.Blur.NORMAL) }
        c.canvas.drawRoundRect(box, 60f, 60f, glowing)
        c.canvas.drawRoundRect(box, 60f, 60f, strokePaint(colour, 6f))
        c.canvas.drawRoundRect(RectF(box.left + 14f, box.top + 14f, box.right - 14f, box.bottom - 14f), 48f, 48f, strokePaint((colour and 0x00FFFFFF) or 0x55000000, 2f))
        val lines = c.track.title.split(" ").filter { it.isNotBlank() }.chunked(2).take(3).map { it.joinToString(" ") }
        val layouts = lines.map { fit(c, it.uppercase(), 130f, 800, Color.WHITE, box.width() - 110f, Layout.Alignment.ALIGN_CENTER, 1) }
        val total = layouts.sumOf { it.height.toDouble() }.toFloat() + 14f * (layouts.size - 1).coerceAtLeast(0)
        var y = box.centerY() - total / 2f
        for (layout in layouts) {
            for ((radius, alpha) in listOf(70f to 1f, 28f to 1f)) { layout.paint.setShadowLayer(radius, 0f, 0f, colour); layout.paint.color = (colour and 0x00FFFFFF) or ((alpha * 255).toInt() shl 24); c.canvas.save(); c.canvas.translate(box.left + 55f, y); layout.draw(c.canvas); c.canvas.restore() }
            layout.paint.clearShadowLayer(); layout.paint.color = 0xFFFFF4F0.toInt()
            c.canvas.save(); c.canvas.translate(box.left + 55f, y); layout.draw(c.canvas); c.canvas.restore()
            y += layout.height + 14f
        }
        val artist = fit(c, c.track.artist.uppercase(), 42f, 600, 0xFFE8E0F0.toInt(), CONTENT, Layout.Alignment.ALIGN_CENTER, 1, spacing = .2f, mono = true)
        stack(listOf(textBlock(c, artist, 40f), rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f)), 1390f, BOTTOM, alignTop = true)
    }

    /** The cover made of a few big square tiles, each in the average colour of its part of the picture. */
    private fun mosaic(c: Ctx) {
        c.canvas.drawColor(0xFF0A0A0B.toInt())
        gradient(c.canvas, 0f, 900f, (shade(c.tint, .3f) and 0x00FFFFFF) or 0x55000000, 0x00000000)
        val n = 14
        val gap = 8f
        val cell = (CONTENT - gap * (n - 1)) / n
        val top = 280f
        val sample = c.art?.let { Bitmap.createScaledBitmap(it, n, n, true) }
        for (row in 0 until n) for (col in 0 until n) {
            val colour = sample?.getPixel(col, row) ?: shade(c.tint, .5f)
            c.canvas.drawRoundRect(RectF(SIDE + col * (cell + gap), top + row * (cell + gap), SIDE + col * (cell + gap) + cell, top + row * (cell + gap) + cell), 10f, 10f, fillPaint(colour or 0xFF000000.toInt()))
        }
        sample?.recycle()
        val title = fit(c, c.track.title, 66f, 700, Color.WHITE, CONTENT, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 42f, 400, GRAY, CONTENT, Layout.Alignment.ALIGN_CENTER, 1)
        stack(listOf(textBlock(c, title, 12f), textBlock(c, artist, 40f), rowBlock(c, listOfNotNull(logoPart(c), c.chips.firstOrNull()?.let { chipPart(c, it, toneOf(c, it), false) }), 40f, Align.CENTER, 0f)),
            top + CONTENT + 50f, BOTTOM, alignTop = true)
    }

    /** A concert ticket with a perforated stub: the cover and the title on the ticket, the length, tempo and key on the stub, and the quality in a box. */
    private fun ticket(c: Ctx) {
        c.canvas.drawColor(shade(c.tint, .2f))
        gradient(c.canvas, 0f, H, 0x00000000, 0xBB000000.toInt())
        val left = 110f; val right = W - 110f; val top = 220f; val bottom = 1690f; val cut = 1170f
        val paper = Path().apply { addRoundRect(RectF(left, top, right, bottom), 28f, 28f, Path.Direction.CW) }
        paper.op(Path().apply { addCircle(left, cut, 38f, Path.Direction.CW); addCircle(right, cut, 38f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
        c.canvas.drawPath(paper, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt(); setShadowLayer(40f, 0f, 20f, 0x99000000.toInt()) })
        c.canvas.drawPath(paper, fillPaint(0xFFF3E9D2.toInt()))
        val ink = 0xFF1E1B16.toInt(); val faint = 0xFF857D6B.toInt()
        c.canvas.save(); c.canvas.clipPath(paper)
        c.canvas.drawRect(left, top, right, top + 78f, fillPaint(bright(c.tint)))
        c.canvas.restore()
        c.canvas.drawText(c.context.getString(R.string.story_ticket_admit), W / 2f, top + 52f, textPaint(c, 36f, 800, ink, Paint.Align.CENTER, .3f, mono = true))
        val size = 560f
        drawCover(c, (W - size) / 2f, top + 126f, size, 4f, false)
        val width = right - left - 100f
        val title = fit(c, c.track.title, 54f, 700, ink, width, Layout.Alignment.ALIGN_CENTER, 2)
        val artist = fit(c, c.track.artist, 36f, 500, faint, width, Layout.Alignment.ALIGN_CENTER, 1)
        c.canvas.save(); c.canvas.translate(left + 50f, top + 126f + size + 36f); title.draw(c.canvas); c.canvas.restore()
        c.canvas.save(); c.canvas.translate(left + 50f, top + 126f + size + 36f + title.height + 6f); artist.draw(c.canvas); c.canvas.restore()
        var dash = left + 60f
        while (dash < right - 60f) { c.canvas.drawRect(dash, cut - 2f, minOf(dash + 16f, right - 60f), cut + 2f, fillPaint(faint)); dash += 30f }
        val columns = listOf(
            c.context.getString(R.string.story_row_length) to clock(c.track.durationMs),
            c.context.getString(R.string.story_row_bpm) to (c.track.bpm?.toInt()?.toString() ?: "—"),
            c.context.getString(R.string.story_row_key) to (c.track.key ?: "—"),
        )
        val colWidth = (right - left - 100f) / 3f
        columns.forEachIndexed { i, (label, value) ->
            val x = left + 50f + i * colWidth + colWidth / 2f
            c.canvas.drawText(label.uppercase(), x, cut + 90f, textPaint(c, 24f, 600, faint, Paint.Align.CENTER, .14f, mono = true))
            c.canvas.drawText(value, x, cut + 160f, textPaint(c, 56f, 700, ink, Paint.Align.CENTER, mono = true))
        }
        val word = c.chips.firstOrNull().orEmpty()
        if (word.isNotBlank()) {
            val box = RectF(W / 2f - 190f, cut + 210f, W / 2f + 190f, cut + 290f)
            c.canvas.drawRoundRect(box, 14f, 14f, fillPaint(0xFF121214.toInt()))
            c.canvas.drawText(word, W / 2f, box.centerY() + 18f, textPaint(c, 52f, 800, tierColor(c), Paint.Align.CENTER, .08f))
        }
        val random = java.util.Random(c.track.id.hashCode().toLong() + 7)
        var bx = left + 70f
        while (bx < right - 70f) { val bw = 3f + random.nextInt(7); c.canvas.drawRect(bx, cut + 330f, minOf(bx + bw, right - 70f), bottom - 60f, fillPaint(ink)); bx += bw + 3f + random.nextInt(6) }
    }

    // ---- Credits ----

    /** The roles of the song that the cards tell, in this order, with the names of the people who have them. */
    private fun rows(c: Ctx): List<Pair<String, String>> {
        val credits = c.details.credits
        fun names(vararg keys: String, exclude: List<String> = emptyList()): String {
            val found = credits.filter { credit -> val role = credit.role.lowercase(); keys.any { it in role } && exclude.none { it in role } }
                .flatMap { it.people }.map { it.name }.distinct()
            return if (found.size > 4) found.take(4).joinToString(", ") + " +" + (found.size - 4) else found.joinToString(", ")
        }
        val result = mutableListOf<Pair<String, String>>()
        fun add(label: Int, value: String) { if (value.isNotBlank()) result += c.context.getString(label).uppercase() to value }
        add(R.string.credit_label_producer, names("producer", exclude = listOf("executive")))
        add(R.string.credit_label_writer, names("writer", "composer", "lyricist"))
        add(R.string.credit_label_mixing, names("mix"))
        add(R.string.credit_label_mastering, names("master"))
        add(R.string.credit_label_recording, names("record", "engineer", exclude = listOf("mix", "master")))
        add(R.string.credit_label_executive, names("executive"))
        return result
    }

    private fun releaseDateText(c: Ctx): String? {
        val raw = c.details.releaseDate ?: return null
        val date = runCatching { LocalDate.parse(raw.take(10)) }.getOrNull() ?: return raw
        return c.context.getString(R.string.story_released).uppercase() + "  " +
            date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Locale.getDefault())).uppercase()
    }

    /** The release date as a block, or nothing when it is not known. */
    private fun dateBlocks(c: Ctx, width: Float, size: Float, valueSize: Float, align: Layout.Alignment, x: Float): List<Block> {
        val raw = c.details.releaseDate ?: return emptyList()
        val date = runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
        val text = date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Locale.getDefault())) ?: raw
        val label = fit(c, c.context.getString(R.string.story_released).uppercase(), size, 600, GRAY, width, align, 1, spacing = .14f)
        val value = fit(c, text, valueSize, 600, GOLD, width, align, 1)
        return listOf(Block(label.height + 6f + value.height, 30f) { y ->
            c.canvas.save(); c.canvas.translate(x, y); label.draw(c.canvas); c.canvas.restore()
            c.canvas.save(); c.canvas.translate(x, y + label.height + 6f); value.draw(c.canvas); c.canvas.restore()
        })
    }

    /** The credit rows as blocks, as many as fit in [budget] pixels of height. */
    private fun creditBlocks(c: Ctx, width: Float, x: Float, align: Layout.Alignment, labelSize: Float, valueSize: Float, budget: Float, maxLines: Int): List<Block> {
        val blocks = ArrayList<Block>()
        var used = 0f
        for ((label, value) in rows(c)) {
            val l = fit(c, label, labelSize, 600, GRAY, width, align, 1, spacing = .14f)
            val v = fit(c, value, valueSize, 500, Color.WHITE, width, align, maxLines)
            val height = l.height + 6f + v.height
            if (used + height > budget) break
            used += height + 30f
            blocks += Block(height, 30f) { y ->
                c.canvas.save(); c.canvas.translate(x, y); l.draw(c.canvas); c.canvas.restore()
                c.canvas.save(); c.canvas.translate(x, y + l.height + 6f); v.draw(c.canvas); c.canvas.restore()
            }
        }
        return blocks
    }

    private fun List<Block>.withGap(gap: Float): List<Block> = mapIndexed { i, b -> if (i < lastIndex) Block(b.height, gap, b.draw) else Block(b.height, 0f, b.draw) }

    // ---- Toolkit ----

    private enum class Align { LEFT, CENTER }

    /** The size of the cover is whatever height the other blocks leave, between [min] and [max]. */
    private fun coverStack(top: Float, bottom: Float, min: Float, max: Float, build: (Float) -> List<Block>): List<Block> {
        val used = total(build(0f))
        return build((bottom - top - used).coerceIn(min, max))
    }

    private fun total(blocks: List<Block>): Float {
        var sum = 0f
        blocks.forEachIndexed { i, b -> sum += b.height + if (i < blocks.lastIndex) b.gapAfter else 0f }
        return sum
    }

    /** Draws the blocks one under the other, centred in the zone between [top] and [bottom], or from the top with [alignTop]. */
    private fun stack(blocks: List<Block>, top: Float, bottom: Float, alignTop: Boolean = false) {
        var y = if (alignTop) top else top + ((bottom - top) - total(blocks)).coerceAtLeast(0f) / 2f
        blocks.forEachIndexed { i, b -> b.draw(y); y += b.height + if (i < blocks.lastIndex) b.gapAfter else 0f }
    }

    private fun coverBlock(c: Ctx, size: Float, gapAfter: Float, center: Boolean, radius: Float, shadow: Boolean): Block =
        Block(size, gapAfter) { y -> drawCover(c, if (center) SIDE + (CONTENT - size) / 2f else SIDE, y, size, radius, shadow) }

    private fun textBlock(c: Ctx, layout: StaticLayout, gapAfter: Float, x: Float = SIDE): Block =
        Block(layout.height.toFloat(), gapAfter) { y -> c.canvas.save(); c.canvas.translate(x, y); layout.draw(c.canvas); c.canvas.restore() }

    /** A row of parts. A row without parts has no height. */
    private fun rowBlock(c: Ctx, parts: List<Part>, gap: Float, align: Align, gapAfter: Float): Block {
        val usable = parts
        val height = usable.maxOfOrNull { it.height } ?: 0f
        val width = usable.sumOf { it.width.toDouble() }.toFloat() + gap * (usable.size - 1).coerceAtLeast(0)
        return Block(height, if (usable.isEmpty()) 0f else gapAfter) { y ->
            var x = if (align == Align.CENTER) (W - width) / 2f else SIDE
            usable.forEach { it.draw(x, y + (height - it.height) / 2f); x += it.width + gap }
        }
    }

    /** Text that fits [width] in at most [maxLines] lines: it shrinks to 60 percent of [size], and only then is it cut with an ellipsis. */
    private fun fit(c: Ctx, text: String, size: Float, weight: Int, color: Int, width: Float, align: Layout.Alignment, maxLines: Int, spacing: Float = 0f, mono: Boolean = false): StaticLayout {
        var s = size
        while (true) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color; textSize = s; typeface = styled(if (mono) c.mono else c.face, weight); letterSpacing = spacing
            }
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt()).setAlignment(align).setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build()
            val clipped = (0 until layout.lineCount).any { layout.getEllipsisCount(it) > 0 }
            if (!clipped || s <= size * .6f) return layout
            s *= .94f
        }
    }

    private fun measure(c: Ctx, text: String, size: Float, weight: Int, spacing: Float, mono: Boolean = false): Float =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = styled(if (mono) c.mono else c.face, weight); letterSpacing = spacing }.measureText(text)

    /** A small rectangular label such as MAX or HiFi. */
    private fun chipPart(c: Ctx, label: String, color: Int, filled: Boolean, grey: Boolean = false): Part {
        val textWidth = measure(c, label, 30f, 600, .08f)
        val width = textWidth + 40f
        return Part(width, 56f) { x, y ->
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = if (grey) 0x40FFFFFF else if (filled) 0x33FFFFFF else (color and 0x00FFFFFF) or 0x26000000 }
            c.canvas.drawRoundRect(RectF(x, y, x + width, y + 56f), 6f, 6f, fill)
            c.canvas.drawText(label, x + 20f, y + 38f, TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = 30f; typeface = styled(c.face, 600); letterSpacing = .08f })
        }
    }

    /** MAX in gold and HiFi in grey, side by side. */
    private fun chipsPart(c: Ctx): Part {
        val parts = c.chips.map { chipPart(c, it, toneOf(c, it), false) }
        val width = parts.sumOf { it.width.toDouble() }.toFloat() + 20f * (parts.size - 1).coerceAtLeast(0)
        return Part(width, if (parts.isEmpty()) 0f else 56f) { x, y ->
            var at = x
            parts.forEach { it.draw(at, y); at += it.width + 20f }
        }
    }

    private fun pillPart(c: Ctx, label: String, color: Int): Part {
        val textWidth = measure(c, label, 30f, 600, .1f)
        val width = textWidth + 64f
        return Part(width, 56f) { x, y ->
            c.canvas.drawRoundRect(RectF(x, y, x + width, y + 56f), 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = (color and 0x00FFFFFF) or 0xAA000000.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f })
            c.canvas.drawText(label, x + 32f, y + 38f, TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = 30f; typeface = styled(c.face, 600); letterSpacing = .1f })
        }
    }

    /** Gold for Max, cyan for HiFi and light grey for the rest. */
    private fun toneOf(c: Ctx, label: String) = when (label) { c.maxLabel -> GOLD; c.context.getString(R.string.badge_hifi) -> CYAN; else -> 0xFFC8C8C8.toInt() }

    /** The TIDAL mark: four diamonds and the tracked name. */
    private fun logoPart(c: Ctx): Part {
        val name = "T I D A L"
        val width = 56f + 18f + measure(c, name, 34f, 700, .12f)
        return Part(width, 56f) { x, y ->
            diamonds(c.canvas, x, y + 4f, 56f)
            c.canvas.drawText(name, x + 56f + 18f, y + 40f, TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 34f; typeface = styled(c.face, 700); letterSpacing = .12f })
        }
    }

    private fun logoStackedPart(c: Ctx): Part {
        val width = maxOf(56f, measure(c, "TIDAL", 30f, 700, .16f))
        return Part(width, 56f + 14f + 30f) { x, y ->
            diamonds(c.canvas, x + (width - 56f) / 2f, y, 56f)
            c.canvas.drawText("TIDAL", x, y + 56f + 14f + 26f, TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 30f; typeface = styled(c.face, 700); letterSpacing = .16f })
        }
    }

    private fun diamondPart(c: Ctx): Part = Part(96f, 56f) { x, y ->
        c.canvas.drawRoundRect(RectF(x, y, x + 96f, y + 56f), 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF })
        diamonds(c.canvas, x + 24f, y + 4f, 48f)
    }

    /** Four diamonds in the arrangement of the TIDAL mark. */
    internal fun diamonds(canvas: Canvas, x: Float, y: Float, size: Float) {
        // The mark is [size] wide and a little less than that tall.
        val unit = size / 6f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        fun diamond(cx: Float, cy: Float) = canvas.drawPath(Path().apply { moveTo(cx, cy - unit); lineTo(cx + unit, cy); lineTo(cx, cy + unit); lineTo(cx - unit, cy); close() }, paint)
        diamond(x + unit, y + unit * 2); diamond(x + unit * 3, y + unit * 2); diamond(x + unit * 5, y + unit * 2)
        diamond(x + unit * 3, y + unit * 4)
    }

    private fun drawCover(c: Ctx, x: Float, y: Float, size: Float, radius: Float, shadow: Boolean) {
        val rect = RectF(x, y, x + size, y + size)
        if (shadow) c.canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt(); setShadowLayer(size * .07f, 0f, size * .035f, 0x99000000.toInt()) })
        val art = c.art
        if (art == null) { c.canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shade(c.tint, .3f) }); return }
        val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        c.canvas.save(); c.canvas.clipPath(clip)
        c.canvas.drawBitmap(art, null, rect, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        c.canvas.restore()
    }

    private fun gradient(canvas: Canvas, from: Float, to: Float, start: Int, end: Int) {
        canvas.drawRect(0f, from, W, to, Paint().apply { shader = LinearGradient(0f, from, 0f, to, start, end, Shader.TileMode.CLAMP) })
    }

    /** The cover scaled to fill the width, blurred by scaling down and up again, drawn between [top] and [top] + [height]. */
    private fun backdropImage(canvas: Canvas, art: Bitmap, alpha: Float, top: Float, height: Float) {
        val small = Bitmap.createScaledBitmap(art, 32, 32, true)
        val mid = Bitmap.createScaledBitmap(small, 128, 128, true)
        val side = maxOf(height, W)
        val left = W / 2f - side / 2f
        canvas.save()
        canvas.clipRect(0f, top, W, top + height)
        canvas.drawBitmap(mid, null, RectF(left, top, left + side, top + side), Paint(Paint.FILTER_BITMAP_FLAG).apply { this.alpha = (alpha * 255).toInt() })
        canvas.restore()
        small.recycle(); mid.recycle()
    }

    internal fun styled(base: Typeface, value: Int): Typeface =
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(base, value, false) else Typeface.create(base, if (value >= 600) Typeface.BOLD else Typeface.NORMAL)

    /** A dark version of a colour. [amount] is the brightness that it keeps. */
    internal fun shade(color: Int, amount: Float): Int {
        val hsv = FloatArray(3); Color.colorToHSV(color, hsv)
        hsv[2] = (hsv[2] * amount).coerceIn(0f, 1f); hsv[1] = (hsv[1] * .9f).coerceIn(0f, 1f)
        return Color.HSVToColor(hsv)
    }

    /** The colour of the cover that stands out most: the average of a small copy, weighted toward saturated pixels. */
    internal fun dominant(art: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(art, 16, 16, true)
        var r = 0.0; var g = 0.0; var b = 0.0; var total = 0.0
        val hsv = FloatArray(3)
        for (y in 0 until 16) for (x in 0 until 16) {
            val pixel = small.getPixel(x, y); Color.colorToHSV(pixel, hsv)
            val w = 0.15 + hsv[1] * hsv[2]
            r += Color.red(pixel) * w; g += Color.green(pixel) * w; b += Color.blue(pixel) * w; total += w
        }
        small.recycle()
        return Color.rgb((r / total).toInt(), (g / total).toInt(), (b / total).toInt())
    }

    /** Loads the cover into a software bitmap. Coil decodes into hardware bitmaps, which a canvas cannot draw. */
    internal suspend fun loadArtworkBitmap(context: Context, uriString: String): Bitmap? = withContext(Dispatchers.IO) {
        if (uriString.isBlank()) return@withContext null
        try {
            val result = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(uriString).build())
            if (result is SuccessResult) {
                val bmp = result.image.toBitmap()
                return@withContext if (bmp.config == Bitmap.Config.HARDWARE) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
            }
        } catch (_: Throwable) { }
        null
    }

    // ---- Sharing ----

    fun saveStoryToCache(context: Context, bitmap: Bitmap): Uri {
        val dir = File(context.cacheDir, "stories").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("tidal_story_") }?.forEach { it.delete() }
        val file = File(dir, "tidal_story_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    /**
     * Opens the Instagram Stories composer with the card as the background, or falls back to the system share sheet.
     * The card is the whole background. It is not sent as a sticker too, because Instagram would then put a second copy on top of it.
     */
    fun shareToInstagramStories(context: Context, imageUri: Uri, track: Track): Boolean {
        runCatching { context.grantUriPermission("com.instagram.android", imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val intent = Intent("com.instagram.share.ADD_TO_STORY").apply {
            setDataAndType(imageUri, "image/png")
            setPackage("com.instagram.android")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("source_application", context.packageName)
        }
        return try { context.startActivity(intent); true } catch (_: Throwable) { shareToGeneric(context, imageUri, track); false }
    }

    fun shareToGeneric(context: Context, imageUri: Uri, track: Track) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            putExtra(Intent.EXTRA_TEXT, "${track.title} · ${track.artist}\nhttps://tidal.com/browse/track/${track.id}") // i18n-ignore
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_story_preview_title)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun saveStoryToGallery(context: Context, bitmap: Bitmap, track: Track): Boolean = saveImageToGallery(context, bitmap, "TidalStory_${track.id}_${System.currentTimeMillis()}.png")

    /** Opens the Instagram Stories composer with an image of any kind as its background; [text] goes with it where the system share sheet takes over. */
    fun shareImageToInstagram(context: Context, imageUri: Uri, text: String): Boolean {
        runCatching { context.grantUriPermission("com.instagram.android", imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val intent = Intent("com.instagram.share.ADD_TO_STORY").apply {
            setDataAndType(imageUri, "image/png")
            setPackage("com.instagram.android")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("source_application", context.packageName)
        }
        return try { context.startActivity(intent); true } catch (_: Throwable) { shareImage(context, imageUri, text); false }
    }

    fun shareImage(context: Context, imageUri: Uri, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_story_preview_title)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun saveImageToGallery(context: Context, bitmap: Bitmap, filename: String): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MyTidal")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MyTidal").apply { mkdirs() }
            val file = File(dir, filename)
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            @Suppress("DEPRECATION")
            context.sendBroadcast(Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(file)))
        }
        true
    }.getOrDefault(false)
}

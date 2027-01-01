package io.github.lnrdo.mytidal.ui

import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.lnrdo.mytidal.R

/** The designs of the app. Each has its own player; [round] ones share the round corners, the glass and the colours of the cover. */
enum class AppDesign(val id: String, @StringRes val nameRes: Int, @StringRes val hintRes: Int) {
    Square("square", R.string.look_classic, R.string.look_classic_text),
    Rounded("rounded", R.string.look_rounded, R.string.look_rounded_text),
    Cards("cards", R.string.look_cards, R.string.look_cards_text),
    Glass("glass", R.string.look_glass, R.string.look_glass_text),
    Immersive("immersive", R.string.look_immersive, R.string.look_immersive_text),
    Compact("compact", R.string.look_compact, R.string.look_compact_text);

    val round get() = this != Square

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: Square

        /** The design of settings that were kept: older versions only said whether the app was [rounded]. */
        fun kept(id: String?, rounded: Boolean): String = id?.takeIf { value -> entries.any { it.id == value } } ?: if (rounded) Rounded.id else Square.id
    }
}

val LocalDesign = staticCompositionLocalOf { AppDesign.Square }

/** True when the device asks for no animations. What moves only for show stands still then. */
val LocalStill = staticCompositionLocalOf { false }

@Composable
fun rememberStill(): Boolean {
    val context = LocalContext.current
    return remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/** The corners of the round designs: soft on small things, round on cards and sheets. What is fully round uses CircleShape. */
val RoundShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp),
)

/** Every corner of the square design is square. */
val SquareShapes = RoundedCornerShape(0.dp).let { Shapes(extraSmall = it, small = it, medium = it, large = it, extraLarge = it) }

/** The shape of a bottom sheet: square in the square design, round at its top in the others. */
val SheetShape: Shape
    @Composable get() = if (LocalDesign.current.round) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RectangleShape

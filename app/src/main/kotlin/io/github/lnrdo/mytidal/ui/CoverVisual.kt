package io.github.lnrdo.mytidal.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lnrdo.mytidal.R

/** What the cover of the player shows: the picture, the audio animation in its place, or the animation over the picture. */
object CoverVisual {
    const val COVER = 0
    const val ANIMATION = 1
    const val MIX = 2

    /** Kept while the app runs, so that closing the player does not go back to the cover. */
    var mode by mutableIntStateOf(COVER)
        private set

    fun next() { mode = (mode + 1) % 3 }
}

/** A tap with two fingers. From the moment the second finger lands, no single tap, long press or swipe comes of the same touch. */
@Composable
fun Modifier.twoFingerTap(onTap: () -> Unit): Modifier {
    val action by rememberUpdatedState(onTap)
    val label = stringResource(R.string.cover_show_animation)
    return semantics { customActions = listOf(CustomAccessibilityAction(label) { action(); true }) }.pointerInput(Unit) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val origins = HashMap<PointerId, Offset>().apply { put(first.id, first.position) }
            var most = 1
            var moved = false
            var end = first.uptimeMillis
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { change ->
                    val origin = origins.getOrPut(change.id) { change.position }
                    if ((change.position - origin).getDistance() > viewConfiguration.touchSlop * 2) moved = true
                    end = change.uptimeMillis
                }
                most = maxOf(most, event.changes.count { it.pressed })
                if (most >= 2) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
            if (most == 2 && !moved && end - first.uptimeMillis < 500) action()
        }
    }
}

/** The dark ground under the audio animation: whole in place of the cover, half over it. It draws nothing while the cover alone is shown. */
@Composable
fun CoverShade(modifier: Modifier) {
    val mode = CoverVisual.mode
    if (mode != CoverVisual.COVER) Box(modifier.background(Color.Black.copy(alpha = if (mode == CoverVisual.ANIMATION) 1f else .5f)))
}

/**
 * The audio animation in the room of the cover, standing on its bottom edge. [inset] keeps it off what lies over the cover. It draws nothing while the cover
 * alone is shown.
 */
@Composable
fun CoverAnimation(state: AppState, color: Color, modifier: Modifier = Modifier, inset: Modifier = Modifier) {
    if (CoverVisual.mode == CoverVisual.COVER) return
    val style = SpectrumStyle.of(state.settings.spectrumStyle)
    var nameVisible by remember { mutableStateOf(false) }
    LaunchedEffect(style) { nameVisible = true; kotlinx.coroutines.delay(1_200); nameVisible = false }
    Box(modifier.then(inset).graphicsLayer().testTag("cover-animation")) {
        SpectrumAnalyzer(state.playback.playing, Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 14.dp), color = color, columns = 24, rows = 20,
            fill = true, style = style, readout = false, grounded = true, fps = state.settings.animationFps)
        AnimatedVisibility(nameVisible, Modifier.align(Alignment.TopCenter).padding(top = 14.dp), enter = fadeIn(), exit = fadeOut()) {
            Text(stringResource(style.nameRes).uppercase(), fontFamily = AppFonts.mono, fontSize = 11.sp, letterSpacing = 2.sp, color = Color.White.copy(alpha = .8f))
        }
    }
}

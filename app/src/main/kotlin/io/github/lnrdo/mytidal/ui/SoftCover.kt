package io.github.lnrdo.mytidal.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation
import io.github.lnrdo.mytidal.core.SoftBlur

private const val SIDE = 96

private object SoftBlurTransformation : Transformation() {
    override val cacheKey = "soft-blur-$SIDE"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val scale = SIDE.toFloat() / maxOf(input.width, input.height)
        val width = (input.width * scale).toInt().coerceAtLeast(1); val height = (input.height * scale).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(input, width, height, true)
        val pixels = IntArray(width * height).also { small.getPixels(it, 0, width, 0, 0, width, height) }
        SoftBlur.blur(pixels, width, height, 12)
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}

/** The cover blurred far, as the backdrop of a player. It is blurred once, small, when the song changes, and then only stretched over the screen. */
@Composable
fun SoftCover(artwork: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Crossfade(artwork, modifier, animationSpec = tween(500), label = "soft-cover") { art ->
        val request = remember(art) { ImageRequest.Builder(context).data(art).size(SIDE).transformations(SoftBlurTransformation).crossfade(false).build() }
        AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

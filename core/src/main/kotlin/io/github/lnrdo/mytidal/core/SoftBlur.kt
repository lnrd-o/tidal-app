package io.github.lnrdo.mytidal.core

/**
 * Blurs a small picture in place, for the backdrop of the player: three passes of a box blur, which come close to a Gaussian. The picture is made once for
 * each cover and then only stretched, so the screen does not have to blur anything while it moves.
 */
object SoftBlur {
    fun blur(pixels: IntArray, width: Int, height: Int, radius: Int, passes: Int = 3) {
        require(pixels.size >= width * height)
        if (radius < 1 || width < 1 || height < 1) return
        val line = IntArray(maxOf(width, height))
        repeat(passes) {
            for (y in 0 until height) pass(pixels, y * width, 1, width, radius, line)
            for (x in 0 until width) pass(pixels, x, width, height, radius, line)
        }
    }

    /** One line of [count] pixels from [start], [step] apart. Past its ends the line goes on with its last pixel. */
    private fun pass(pixels: IntArray, start: Int, step: Int, count: Int, radius: Int, line: IntArray) {
        for (i in 0 until count) line[i] = pixels[start + i * step]
        val span = 2 * radius + 1
        var a = 0; var r = 0; var g = 0; var b = 0
        fun add(pixel: Int, sign: Int) { a += sign * (pixel ushr 24); r += sign * (pixel shr 16 and 255); g += sign * (pixel shr 8 and 255); b += sign * (pixel and 255) }
        for (i in -radius..radius) add(line[i.coerceIn(0, count - 1)], 1)
        for (i in 0 until count) {
            val half = span / 2
            pixels[start + i * step] = ((a + half) / span shl 24) or ((r + half) / span shl 16) or ((g + half) / span shl 8) or ((b + half) / span)
            add(line[(i + radius + 1).coerceAtMost(count - 1)], 1); add(line[(i - radius).coerceAtLeast(0)], -1)
        }
    }
}

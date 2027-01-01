package io.github.lnrdo.mytidal.core

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class SoftBlurTest {
    @Test fun aPlainPictureStaysAsItIs() {
        val colour = 0xFF336699.toInt()
        val pixels = IntArray(20 * 12) { colour }
        SoftBlur.blur(pixels, 20, 12, 5)
        assertTrue(pixels.all { it == colour })
    }

    @Test fun aPointSpreadsEvenlyAndKeepsItsLight() {
        val size = 41
        val pixels = IntArray(size * size) { 0xFF000000.toInt() }
        for (y in 18..22) for (x in 18..22) pixels[y * size + x] = 0xFFFFFFFF.toInt()
        SoftBlur.blur(pixels, size, size, 2)
        fun light(x: Int, y: Int) = pixels[y * size + x] and 255
        assertTrue(light(20, 20) in 60..254)
        assertEquals(light(15, 20), light(25, 20)); assertEquals(light(20, 15), light(20, 25)); assertTrue(kotlin.math.abs(light(15, 20) - light(20, 15)) <= 2)
        assertEquals(0, light(0, 0))
        val total = pixels.sumOf { it and 255 }
        assertTrue("the light went from ${25 * 255} to $total", total in 25 * 255 * 9 / 10..25 * 255 * 11 / 10)
        assertTrue(pixels.all { it ushr 24 == 255 })
    }

    @Test fun aPictureSmallerThanTheBlurIsFine() {
        val pixels = intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt())
        SoftBlur.blur(pixels, 2, 1, 12)
        assertTrue(pixels.all { (it and 255) in 90..165 })
    }
}

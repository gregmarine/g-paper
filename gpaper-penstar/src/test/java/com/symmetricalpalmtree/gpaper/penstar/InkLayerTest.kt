package com.symmetricalpalmtree.gpaper.penstar

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** The ink layer against the upright screen, as the service's own strokes were found in it. */
class InkLayerTest {
    private val height = 1404

    @Test
    fun `a pixel lies at screen y, height less one less screen x`() {
        assertEquals(Box(70, 1404 - 1 - 20, 71, 1404 - 20), InkLayer.of(Box(20, 70, 21, 71), height))
    }

    @Test
    fun `the whole screen is the whole layer`() {
        assertEquals(Box(0, 0, 1872, 1404), InkLayer.of(Box(0, 0, 1404, 1872), height))
    }

    @Test
    fun `a block lands pixel by pixel where each pixel lies`() {
        val at = Box(20, 70, 23, 72)
        val block = byteArrayOf(1, 2, 3, 4, 5, 6)
        val to = InkLayer.of(at, height)
        val row = ByteArray(2)
        for (y in 0 until 3) {
            InkLayer.row(block, 3, 2, y, row)
            val expected = ByteArray(2) { x ->
                val screenX = height - 1 - (to.top + y)
                val screenY = to.left + x
                block[(screenY - at.top) * 3 + screenX - at.left]
            }
            assertArrayEquals(expected, row)
        }
    }
}

package com.symmetricalpalmtree.gpaper.core.geometry

import com.symmetricalpalmtree.gpaper.core.model.StrokePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test

class MarkerTrimTest {

    private fun p(x: Float, y: Float) = StrokePoint(x, y)

    @Test
    fun `a straight finish is untouched`() {
        val pts = listOf(p(0f, 0f), p(50f, 0f), p(100f, 0f), p(150f, 0f))
        assertSame(pts, MarkerTrim.trim(pts, 17.5f))
        assertEquals(2, MarkerTrim.stableIndex(pts, 17.5f))
        assertEquals(1, MarkerTrim.stableStartIndex(pts, 17.5f))
    }

    @Test
    fun `the wobble inside half the width of the end is dropped, the end kept`() {
        val pts = listOf(p(0f, 0f), p(50f, 0f), p(100f, 0f), p(104f, 3f), p(101f, 6f), p(105f, 5f))
        val t = MarkerTrim.trim(pts, 17.5f)
        // (100, 0) is seven px from the end, inside the zone too: the finish runs from (50, 0).
        assertEquals(listOf(p(0f, 0f), p(50f, 0f), p(105f, 5f)), t)
        assertEquals(1, MarkerTrim.stableIndex(pts, 17.5f))
    }

    @Test
    fun `the start is trimmed the same way`() {
        val pts = listOf(p(0f, 0f), p(3f, 2f), p(-2f, 4f), p(50f, 0f), p(100f, 0f))
        assertEquals(listOf(p(0f, 0f), p(50f, 0f), p(100f, 0f)), MarkerTrim.trim(pts, 17.5f))
    }

    @Test
    fun `a stroke that never leaves either zone is its two ends`() {
        val pts = listOf(p(0f, 0f), p(3f, 2f), p(5f, 1f), p(8f, 4f))
        assertEquals(listOf(p(0f, 0f), p(8f, 4f)), MarkerTrim.trim(pts, 17.5f))
    }

    @Test
    fun `two points or fewer are left alone`() {
        val two = listOf(p(0f, 0f), p(1f, 1f))
        assertSame(two, MarkerTrim.trim(two, 17.5f))
        assertEquals(0, MarkerTrim.stableIndex(two, 17.5f))
        val one = listOf(p(0f, 0f))
        assertSame(one, MarkerTrim.trim(one, 17.5f))
    }

    @Test
    fun `a sample exactly half the width away is outside the zone`() {
        val pts = listOf(p(0f, 0f), p(50f, 0f), p(82.5f, 0f), p(100f, 0f))
        assertSame(pts, MarkerTrim.trim(pts, 17.5f))
    }

    // ── The nib (0.1.72) ──

    @Test
    fun `the nib is an upright square on the first point, on whole pixels`() {
        val n = MarkerTrim.nib(p(100.3f, 200.4f), 17.7f)
        assertEquals(MarkerTrim.Nib(83, 183, 35), n)
        assertEquals(118, n.right)
        assertEquals(218, n.bottom)
        assertEquals(1, MarkerTrim.nib(p(4f, 5f), 0.1f).across)
    }

    @Test
    fun `a mark is only its nib until a sample leaves the start's zone, and never again`() {
        assertTrue(MarkerTrim.onlyNib(listOf(p(4f, 5f)), 17.5f))
        assertTrue(MarkerTrim.onlyNib(listOf(p(0f, 0f), p(8f, 2f), p(-4f, 6f), p(0.5f, 0f)), 17.5f))
        assertFalse(MarkerTrim.onlyNib(listOf(p(0f, 0f), p(20f, 0f)), 17.5f))
        assertFalse(MarkerTrim.onlyNib(listOf(p(0f, 0f), p(20f, 0f), p(1f, 0f)), 17.5f))
    }

    @Test
    fun `out and back again keeps where it had been`() {
        val pts = listOf(p(0f, 0f), p(25f, 0f), p(12f, 0f), p(1f, 0f))
        assertEquals(listOf(p(0f, 0f), p(25f, 0f), p(1f, 0f)), MarkerTrim.trim(pts, 17.5f))
    }

    @Test
    fun `a curving start does not swing once there is a finish beyond it`() {
        val half = 17.5f
        val pts = (0..60).map { val a = it / 20f; p(60f * kotlin.math.sin(a), 60f * (1f - kotlin.math.cos(a))) }
        val firsts = (3..pts.size).map { MarkerTrim.trim(pts.subList(0, it), half) }.filter { it.size > 2 }.map { it[1] }
        assertTrue(firsts.size > 40)
        assertEquals(1, firsts.toSet().size)
    }

    @Test
    fun `a fast stroke whose samples sit in the end zones is a straight mark`() {
        val pts = listOf(p(0f, 0f), p(5f, 0f), p(200f, 0f))
        assertEquals(listOf(p(0f, 0f), p(200f, 0f)), MarkerTrim.trim(pts, half = 17.5f))
    }

    @Test
    fun `the start is unsettled until a sample other than the newest leaves its zone`() {
        assertTrue(MarkerTrim.startUnsettled(listOf(p(0f, 0f), p(30f, 0f)), 17.5f))
        assertTrue(MarkerTrim.startUnsettled(listOf(p(0f, 0f), p(3f, 0f), p(40f, 0f)), 17.5f))
        assertFalse(MarkerTrim.startUnsettled(listOf(p(0f, 0f), p(30f, 0f), p(60f, 0f), p(90f, 0f)), 17.5f))
    }
}

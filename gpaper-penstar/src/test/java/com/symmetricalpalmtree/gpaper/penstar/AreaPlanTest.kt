package com.symmetricalpalmtree.gpaper.penstar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AreaPlanTest {
    private val view = Box(0, 0, 1404, 1872)

    @Test fun `no chrome leaves the whole view and no hole`() {
        val p = AreaPlan.of(view, emptyList())
        assertEquals(view, p.area)
        assertNull(p.hole)
    }

    @Test fun `bars along the edges make the area smaller`() {
        val p = AreaPlan.of(view, listOf(Box(0, 0, 1404, 100), Box(0, 1800, 1404, 1872), Box(0, 100, 80, 1800)))
        assertEquals(Box(80, 100, 1404, 1800), p.area)
        assertNull(p.hole)
    }

    @Test fun `a bar brought to the edge by another is taken off too`() {
        val p = AreaPlan.of(view, listOf(Box(0, 100, 1404, 160), Box(0, 0, 1404, 100)))
        assertEquals(Box(0, 160, 1404, 1872), p.area)
        assertNull(p.hole)
    }

    @Test fun `the hole goes round all floating chrome`() {
        val p = AreaPlan.of(view, listOf(Box(100, 100, 200, 200), Box(1000, 1500, 1200, 1700)))
        assertEquals(view, p.area)
        assertEquals(Box(100, 100, 1200, 1700), p.hole)
        assertTrue(p.inks(50, 50))
        assertFalse(p.inks(150, 150))
        assertFalse("between two pieces is the window's", p.inks(600, 800))
        assertFalse(p.inks(2000, 50))
    }

    @Test fun `chrome past the edge is cut to the area, and outside it is dropped`() {
        val p = AreaPlan.of(view, listOf(Box(1300, 50, 1500, 90), Box(1500, 0, 1600, 50)))
        assertEquals(Box(1300, 50, 1404, 90), p.hole)
    }

    @Test fun `chrome over everything leaves nothing`() {
        assertNull(AreaPlan.of(view, listOf(Box(-5, -5, 2000, 2000))).area)
        assertNull(AreaPlan.of(Box(0, 0, 0, 0), emptyList()).area)
    }

    @Test fun `the panel mapping goes there and back`() {
        assertEquals(Box(0, 0, 1872, 1404), PanelMap.toPanel(view, 1872))
        val panel = PanelMap.toPanel(Box(10, 20, 30, 50), 1872)
        assertEquals(Box(1822, 10, 1852, 30), panel)
        assertEquals(10f, PanelMap.screenX(panel.top.toFloat()))
        assertEquals(20f, PanelMap.screenY(panel.right.toFloat(), 1872))
    }
}

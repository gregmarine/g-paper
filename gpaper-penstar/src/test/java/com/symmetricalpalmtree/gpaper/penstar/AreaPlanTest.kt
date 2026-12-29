package com.symmetricalpalmtree.gpaper.penstar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AreaPlanTest {
    private val view = Box(0, 0, 1404, 1872)

    @Test fun `no chrome leaves the whole view and no hole`() {
        val p = AreaPlan.of(view, emptyList())
        assertEquals(view, p.area)
        assertNull(p.holeNear(10, 10))
    }

    @Test fun `bars along the edges make the area smaller`() {
        val p = AreaPlan.of(view, listOf(Box(0, 0, 1404, 100), Box(0, 1800, 1404, 1872), Box(0, 100, 80, 1800)))
        assertEquals(Box(80, 100, 1404, 1800), p.area)
        assertTrue(p.holes.isEmpty())
    }

    @Test fun `a bar brought to the edge by another is taken off too`() {
        val p = AreaPlan.of(view, listOf(Box(0, 100, 1404, 160), Box(0, 0, 1404, 100)))
        assertEquals(Box(0, 160, 1404, 1872), p.area)
        assertTrue(p.holes.isEmpty())
    }

    @Test fun `floating chrome is a hole, and the nearest one is chosen`() {
        val a = Box(100, 100, 200, 200)
        val b = Box(1000, 1500, 1200, 1700)
        val p = AreaPlan.of(view, listOf(a, b))
        assertEquals(view, p.area)
        assertEquals(a, p.holeNear(300, 150))
        assertEquals(b, p.holeNear(900, 1400))
        assertEquals(b, p.holeNear(1100, 1600))
    }

    @Test fun `chrome past the edge is cut to the area, and outside it is dropped`() {
        val p = AreaPlan.of(view, listOf(Box(1300, 50, 1500, 90), Box(1500, 0, 1600, 50)))
        assertEquals(listOf(Box(1300, 50, 1404, 90)), p.holes)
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

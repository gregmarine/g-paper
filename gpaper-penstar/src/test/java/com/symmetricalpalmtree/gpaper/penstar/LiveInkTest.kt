package com.symmetricalpalmtree.gpaper.penstar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveInkTest {
    private fun grey(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    @Test fun `a grey takes the nearest pattern`() {
        assertEquals(LiveInk.BLACK, LiveInk.of(grey(0)))
        assertEquals(LiveInk.HALF, LiveInk.of(grey(0x50)))
        assertEquals(LiveInk.HALF, LiveInk.of(grey(0xA0)))
        assertEquals(LiveInk.QUARTER, LiveInk.of(grey(0xAA)))
        assertEquals(LiveInk.QUARTER, LiveInk.of(grey(0xDD)))
    }

    @Test fun `white and see-through ink are the window's`() {
        assertNull(LiveInk.of(grey(0xFF)))
        assertNull(LiveInk.of(0x80000000.toInt()))
    }

    @Test fun `a colour goes by its brightness`() {
        assertEquals(LiveInk.HALF, LiveInk.of(0xFFFF0000.toInt()))
        assertEquals(LiveInk.BLACK, LiveInk.of(0xFF0000FF.toInt()))
    }
}

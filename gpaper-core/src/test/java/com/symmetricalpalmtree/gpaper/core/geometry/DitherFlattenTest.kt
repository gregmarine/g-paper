package com.symmetricalpalmtree.gpaper.core.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The flatten, and the one property the whole direct path rests on: **what the panel is
 * painted under the nib is what the window shows after the bake.**
 *
 * The live half flattens the page images against a live alpha layer and sends the result to
 * the panel; the display half flattens the page images alone, after the mark has been baked
 * into the graphite image, and draws the result into the window. If those two ever disagreed
 * about a pixel, every mark would change the moment the pen left the paper — quietly, by one
 * dot here and there, on a device and never in a test. So the agreement is asserted here, on
 * the arithmetic, rather than hoped for.
 */
class DitherFlattenTest {

    private val transparent = 0

    /** The two bytes the band kernel writes — the display rebuild passes `ALPHA_8`'s own
     *  opaque/clear. */
    private val ON: Byte = -1
    private val OFF: Byte = 0
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun `bare paper is white and never black`() {
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                assertEquals(255, DitherFlatten.luma(transparent, 0, black, transparent))
                assertTrue(!DitherFlatten.black(transparent, 0, black, transparent, x, y))
            }
        }
    }

    @Test
    fun `solid black graphite is black everywhere`() {
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                assertEquals(0, DitherFlatten.luma(black, 0, black, transparent))
                assertTrue(DitherFlatten.black(black, 0, black, transparent, x, y))
            }
        }
    }

    @Test
    fun `a grey lead lays that fraction of dots`() {
        // #999999 — the shade the second walk's density curve was arguing about. It should
        // read as itself: a flat 0x99 of white over a tile, not a thinner mark.
        val lead = 0xFF999999.toInt()
        var white = 0
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                if (!DitherFlatten.black(lead, 0, black, transparent, x, y)) white++
            }
        }
        val fraction = white / 4096.0
        assertTrue("laid $fraction white for #999999", kotlin.math.abs(fraction - 0x99 / 255.0) <= 0.01)
    }

    @Test
    fun `ink sits over graphite - a white pen covers a black pencil`() {
        // SRC_OVER, ink on top (0.1.44): the ink side wins wherever it is opaque, lighter or
        // darker, and a pale graphite never shows through a dark ink.
        assertEquals(0, DitherFlatten.luma(transparent, 0, black, black))
        assertEquals(255, DitherFlatten.luma(black, 0, black, white))
        assertEquals(255, DitherFlatten.luma(white, 0, black, transparent))
        val grey = 0xFF808080.toInt()
        assertEquals(0x80, DitherFlatten.luma(grey, 0, black, transparent))
        assertEquals(0x80, DitherFlatten.luma(transparent, 0, black, grey))
        // Not order-independent any more: the ink side is on top either way round.
        val dark = 0xFF303030.toInt()
        assertEquals(0x80, DitherFlatten.luma(dark, 0, black, grey))
        assertEquals(0x30, DitherFlatten.luma(grey, 0, black, dark))
        // Half-transparent ink blends over the graphite, not over white.
        val halfBlack = 0x80000000.toInt()
        assertEquals(0x80 * (255 - 0x80) / 255, DitherFlatten.luma(grey, 0, black, halfBlack))
    }

    @Test
    fun `the live layer paints the lead over the page`() {
        val lead = 0xFF808080.toInt()
        // Full alpha: the pixel is the lead.
        assertEquals(128, DitherFlatten.luma(transparent, 255, lead, transparent))
        // No alpha: the page, untouched.
        assertEquals(255, DitherFlatten.luma(transparent, 0, lead, transparent))
        // Half alpha over white paper: halfway there.
        val half = DitherFlatten.luma(transparent, 128, lead, transparent)
        assertTrue("half-alpha grey lead came out $half", half in 188..196)
    }

    @Test
    fun `black is the flatten through the dither`() {
        for (g in intArrayOf(0, 40, 128, 200, 255)) {
            val pixel = 0xFF000000.toInt() or (g shl 16) or (g shl 8) or g
            for (y in intArrayOf(0, 5, 63, 200)) {
                for (x in intArrayOf(0, 7, 63, 511)) {
                    val luma = DitherFlatten.luma(pixel, 0, black, transparent)
                    assertEquals(
                        Dither.black(luma, x, y),
                        DitherFlatten.black(pixel, 0, black, transparent, x, y),
                    )
                }
            }
        }
    }

    /**
     * **The mirror.** For a synthetic rect of page pixels and a synthetic live mark over
     * it, the live half's answer and the display half's answer — the display half reading
     * the graphite image the bake will have left behind — are the same black-and-white
     * picture, pixel for pixel.
     *
     * **The bake is [DitherFlatten.srcOver] itself** (Phase 29) — the same function the
     * engine composites the live layer into the page image with — so this is no longer a
     * model of the bake standing in for it, it is the bake. A `Canvas` works in
     * premultiplied pixels and may round a channel a hair differently, and that is the one
     * remaining difference: a device question, as it always was.
     */
    @Test
    fun `the live pixel and the baked pixel dither identically`() {
        val leads = intArrayOf(0xFF000000.toInt(), 0xFF555555.toInt(), 0xFF999999.toInt(), 0xFFDDDDDD.toInt())
        val pageGreys = intArrayOf(0, 0xFF404040.toInt(), 0xFFB0B0B0.toInt(), 0x80202020.toInt())
        val inks = intArrayOf(0, 0xFF000000.toInt(), 0x60000000)
        var compared = 0
        for (lead in leads) {
            for (page in pageGreys) {
                for (ink in inks) {
                    for (alpha in intArrayOf(0, 1, 37, 128, 200, 254, 255)) {
                        for (y in intArrayOf(0, 13, 64, 1871)) {
                            for (x in intArrayOf(0, 29, 64, 1403)) {
                                val live = DitherFlatten.black(page, alpha, lead, ink, x, y)
                                val baked = DitherFlatten.black(
                                    DitherFlatten.srcOver(page, lead, alpha), 0, lead, ink, x, y,
                                )
                                assertEquals(
                                    "lead=${Integer.toHexString(lead)} page=${Integer.toHexString(page)} " +
                                        "ink=${Integer.toHexString(ink)} a=$alpha at ($x,$y)",
                                    live,
                                    baked,
                                )
                                compared++
                            }
                        }
                    }
                }
            }
        }
        assertTrue(compared > 5000)
    }

    /**
     * The same mirror for the **pen** (Phase 29): a live ink layer flattened over the ink
     * image, against the ink image the same layer will have been composited into. The gel
     * pen previews through the panel now, and it is the same bargain the pencil struck —
     * what is painted under the nib is what the page will hold.
     */
    @Test
    fun `the live ink pixel and the baked ink pixel dither identically`() {
        val pens = intArrayOf(0xFF000000.toInt(), 0xFF303030.toInt(), 0xFF808080.toInt())
        val pageInks = intArrayOf(0, 0xFF000000.toInt(), 0x90404040.toInt())
        val graphites = intArrayOf(0, 0xFF707070.toInt(), 0x40101010)
        var compared = 0
        for (pen in pens) {
            for (page in pageInks) {
                for (graphite in graphites) {
                    for (alpha in intArrayOf(0, 1, 37, 128, 200, 254, 255)) {
                        for (y in intArrayOf(0, 13, 64, 1871)) {
                            for (x in intArrayOf(0, 29, 64, 1403)) {
                                val live = DitherFlatten.black(graphite, 0, 0, page, alpha, pen, x, y)
                                val baked = DitherFlatten.black(
                                    graphite, 0, 0, DitherFlatten.srcOver(page, pen, alpha), 0, 0, x, y,
                                )
                                assertEquals(
                                    "pen=${Integer.toHexString(pen)} ink=${Integer.toHexString(page)} " +
                                        "graphite=${Integer.toHexString(graphite)} a=$alpha at ($x,$y)",
                                    live,
                                    baked,
                                )
                                compared++
                            }
                        }
                    }
                }
            }
        }
        assertTrue(compared > 3000)
    }

    @Test
    fun `a live layer on one side never touches the other`() {
        // One contact is one tool and one layer: the pen's live ink may not lighten or
        // darken the graphite half, and the pencil's flecks may not reach the ink half.
        val pen = 0xFF000000.toInt()
        val lead = 0xFF808080.toInt()
        val graphite = 0xFF909090.toInt()
        // Live ink over bare ink paper: on top of the graphite side.
        assertEquals(0, DitherFlatten.luma(graphite, 0, lead, 0, 255, pen))
        // …and with no live ink at all the graphite side stands alone.
        assertEquals(
            DitherFlatten.luma(graphite, 0, lead, 0),
            DitherFlatten.luma(graphite, 0, lead, 0, 0, pen),
        )
        // A live fleck on the graphite side, with ink present, still goes under the ink.
        val ink = 0xFFC0C0C0.toInt()
        assertEquals(
            DitherFlatten.luma(0xFF404040.toInt(), 0, lead, ink),
            DitherFlatten.luma(0, 255, 0xFF404040.toInt(), ink, 0, pen),
        )
    }

    @Test
    fun `src over is the composite the flatten assumes`() {
        val black = 0xFF000000.toInt()
        // The ends: nothing, and everything.
        assertEquals(0xFF808080.toInt(), DitherFlatten.srcOver(0xFF808080.toInt(), black, 0))
        assertEquals(black, DitherFlatten.srcOver(0, black, 255))
        // Onto bare paper (alpha 0) the result carries the source's own alpha.
        val half = DitherFlatten.srcOver(0, black, 128)
        assertEquals(128, half ushr 24)
        assertEquals(0, half and 0xFF)
        // And it never lightens an opaque black page.
        assertEquals(black, DitherFlatten.srcOver(black, 0xFFFFFFFF.toInt(), 0))
    }

    // ── The band kernel: the same picture, a page at a time ─────────────────

    @Test
    fun `the band kernel is the per-pixel answer, pixel for pixel`() {
        // The whole of the fast path's licence to exist. [DitherFlatten.band] hoists the
        // blue-noise row, tables the gamma and writes the flatten out longhand to make a
        // page turn under 100 ms instead of 500; none of that is allowed to change a
        // single pixel, and a pixel changed here would show as a page that shifts tone the
        // moment it is turned to.
        val w = 71 // not a multiple of the 64-wide matrix, on purpose
        val h = 37
        val graphite = IntArray(w * h)
        val ink = IntArray(w * h)
        var seed = 0x5ee7
        fun next(): Int {
            seed = seed * 1103515245 + 12345
            return seed ushr 8
        }
        for (i in 0 until w * h) {
            // A real page: mostly bare paper, some opaque ink, plenty of part-covered
            // flecks at every shade, and a few pixels with colour under zero alpha.
            graphite[i] = when (next() % 5) {
                0 -> 0
                1 -> 0xFF000000.toInt() or (next() and 0xFFFFFF)
                2 -> ((next() and 0xFF) shl 24) or (next() and 0xFFFFFF)
                3 -> (next() and 0xFFFFFF)
                else -> 0
            }
            ink[i] = when (next() % 6) {
                0 -> 0xFF000000.toInt()
                1 -> ((next() and 0xFF) shl 24) or (next() and 0xFFFFFF)
                else -> 0
            }
        }
        // An offset origin, an output stride wider than the band, and a non-zero offset:
        // the whole-page rebuild writes the bitmap's own padded rows, so all three are
        // shapes the caller really uses.
        val x0 = 813
        val y0 = 251
        val stride = w + 5
        val offset = stride * 2 + 3
        val out = ByteArray(offset + stride * h)
        DitherFlatten.band(
            graphite, true, ink, true, x0, y0, w, h, out, offset, stride, ON, OFF,
        )
        for (y in 0 until h) {
            for (x in 0 until w) {
                val expected = DitherFlatten.coverage(
                    graphite[y * w + x], 0, 0, ink[y * w + x], 0, 0, x0 + x, y0 + y,
                )
                assertEquals(
                    "pixel ($x, $y)",
                    expected.toByte(),
                    out[offset + y * stride + x],
                )
            }
        }
        // Phase 46: the same band with a sheet under it — mostly transparent, some
        // opaque, some part-covered — against the per-pixel answer with the same sheet,
        // settled and not.
        val sheet = IntArray(w * h) {
            when (next() % 4) {
                0 -> 0xFF000000.toInt() or (next() and 0xFFFFFF)
                1 -> ((next() and 0xFF) shl 24) or (next() and 0xFFFFFF)
                else -> 0
            }
        }
        for (settled in listOf(true, false)) {
            val withSheet = ByteArray(offset + stride * h)
            DitherFlatten.band(
                graphite, true, ink, true, x0, y0, w, h, withSheet, offset, stride, ON, OFF,
                settled, sheet, true,
            )
            val sheetIgnored = ByteArray(offset + stride * h)
            DitherFlatten.band(
                graphite, true, ink, true, x0, y0, w, h, sheetIgnored, offset, stride, ON, OFF,
                settled, sheet, false,
            )
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val i = y * w + x
                    val expected = DitherFlatten.coverage(
                        graphite[i], 0, 0, ink[i], 0, 0, x0 + x, y0 + y, settled, sheet[i],
                    )
                    assertEquals("sheet pixel ($x, $y) settled=$settled", expected.toByte(), withSheet[offset + y * stride + x])
                    val bare = DitherFlatten.coverage(
                        graphite[i], 0, 0, ink[i], 0, 0, x0 + x, y0 + y, settled,
                    )
                    assertEquals("hasSheet=false ($x, $y) settled=$settled", bare.toByte(), sheetIgnored[offset + y * stride + x])
                }
            }
        }
    }

    @Test
    fun `an opaque committed page - white and all - is the per-pixel answer too`() {
        // Phase 42's flatten base is opaque everywhere, and the band kernel answers
        // opaque white without flattening it. That short cut must be invisible: the
        // per-pixel rule for opaque white is blank in both display modes, and every other
        // opaque pixel still goes the long way.
        val w = 67
        val h = 23
        val page = IntArray(w * h)
        var seed = 0x42
        fun next(): Int {
            seed = seed * 1103515245 + 12345
            return seed ushr 8
        }
        for (i in 0 until w * h) {
            page[i] = when (next() % 3) {
                0 -> -1 // opaque white, most of a written page
                1 -> 0xFF000000.toInt() or (next() and 0xFFFFFF)
                else -> 0xFF000000.toInt() or ((next() and 0xFF) * 0x010101) // a grey
            }
        }
        val none = IntArray(0)
        for (settled in listOf(false, true)) {
            val out = ByteArray(w * h)
            DitherFlatten.band(page, true, none, false, 3, 5, w, h, out, 0, w, ON, OFF, settled)
            for (y in 0 until h) for (x in 0 until w) {
                val expected = DitherFlatten.coverage(page[y * w + x], 0, 0, 0, 0, 0, 3 + x, 5 + y, settled)
                assertEquals("pixel ($x, $y) settled=$settled", expected.toByte(), out[y * w + x])
                if (page[y * w + x] == -1) assertEquals(OFF, out[y * w + x])
            }
        }
    }

    @Test
    fun `settled marks show their true tone, live marks and unsettled ones dither`() {
        // Phases 31 and 34: a settled pixel either image covers answers 255 − luma; a live
        // mark, and anything not yet settled, is one of the two dither ends, exactly as
        // `black` says.
        val greyInk = 0xFF808080.toInt()
        val greyLead = 0xFF808080.toInt()
        for (y in intArrayOf(0, 5, 63)) for (x in intArrayOf(0, 7, 511)) {
            assertEquals(255 - 0x80, DitherFlatten.coverage(transparent, 0, 0, greyInk, 0, 0, x, y))
            assertEquals(255, DitherFlatten.coverage(transparent, 0, 0, black, 0, 0, x, y))
            assertEquals(0, DitherFlatten.coverage(transparent, 0, 0, white, 0, 0, x, y))
            // Ink over graphite: the ink's tone, the graphite under it hidden.
            assertEquals(255 - 0x80, DitherFlatten.coverage(black, 0, 0, greyInk, 0, 0, x, y))
            // Half-transparent ink over black graphite blends toward the graphite.
            val half = DitherFlatten.coverage(black, 0, 0, 0x80808080.toInt(), 0, 0, x, y)
            assertTrue("edge pixel $half", half in 190..200)
            // Live ink dithers, whatever its colour.
            val live = DitherFlatten.coverage(transparent, 0, 0, transparent, 255, greyInk, x, y)
            assertTrue(live == 0 || live == 255)
            assertEquals(if (DitherFlatten.black(transparent, 0, 0, transparent, 255, greyInk, x, y)) 255 else 0, live)
            // Settled graphite shows its tone too (Phase 34): a fleck at half alpha in a
            // black lead is a mid grey, grain in grey rather than grain in dots.
            assertEquals(255 - 0x80, DitherFlatten.coverage(greyLead, 0, 0, transparent, 0, 0, x, y))
            val fleck = DitherFlatten.coverage(0x80000000.toInt(), 0, 0, transparent, 0, 0, x, y)
            assertTrue("half-alpha fleck $fleck", fleck in 126..130)
            // A live fleck dithers, whatever is baked under it.
            val liveFleck = DitherFlatten.coverage(transparent, 255, black, greyInk, 0, 0, x, y)
            assertTrue(liveFleck == 0 || liveFleck == 255)
            // A mark not yet settled (Phase 32) dithers exactly as `black` says.
            val waiting = DitherFlatten.coverage(transparent, 0, 0, greyInk, 0, 0, x, y, settled = false)
            assertEquals(if (Dither.black(0x80, x, y)) 255 else 0, waiting)
            val waitingLead = DitherFlatten.coverage(greyLead, 0, 0, transparent, 0, 0, x, y, settled = false)
            assertEquals(if (Dither.black(0x80, x, y)) 255 else 0, waitingLead)
        }
    }

    @Test
    fun `the band kernel dithers unsettled marks`() {
        val w = 64
        val h = 4
        val ink = IntArray(w * h) { 0xFF808080.toInt() }
        val blank = IntArray(w * h)
        val out = ByteArray(w * h)
        DitherFlatten.band(blank, false, ink, true, 0, 0, w, h, out, 0, w, ON, OFF, settled = false)
        for (i in 0 until w * h) {
            assertEquals(if (Dither.black(0x80, i % w, i / w)) ON else OFF, out[i])
        }
        DitherFlatten.band(blank, false, ink, true, 0, 0, w, h, out, 0, w, ON, OFF, settled = true)
        assertTrue(out.all { it == (255 - 0x80).toByte() })
    }

    @Test
    fun `an absent layer is not read, and bare paper is white`() {
        // A pencil page has no ink image at all, and most of a page has nothing on either
        // layer. Both must be answered without touching the array that is not there — the
        // arrays below are deliberately full of black, so a kernel that read one would
        // paint the page solid.
        val w = 64
        val h = 8
        val poison = IntArray(w * h) { 0xFF000000.toInt() }
        val blank = IntArray(w * h)
        val out = ByteArray(w * h)
        DitherFlatten.band(poison, false, poison, false, 0, 0, w, h, out, 0, w, ON, OFF)
        assertTrue(out.all { it == OFF })
        DitherFlatten.band(blank, true, poison, false, 0, 0, w, h, out, 0, w, ON, OFF)
        assertTrue(out.all { it == OFF })
        // And a band whose pixels are all transparent is the same answer as no band.
        DitherFlatten.band(blank, true, blank, true, 0, 0, w, h, out, 0, w, ON, OFF)
        assertTrue(out.all { it == OFF })
        // An absent sheet is not read either (Phase 46), and a transparent one is bare paper.
        DitherFlatten.band(blank, true, blank, true, 0, 0, w, h, out, 0, w, ON, OFF, true, poison, false)
        assertTrue(out.all { it == OFF })
        DitherFlatten.band(poison, false, poison, false, 0, 0, w, h, out, 0, w, ON, OFF, true, blank, true)
        assertTrue(out.all { it == OFF })
    }

    @Test
    fun `the band kernel agrees with itself whatever the banding`() {
        // A whole page is rebuilt in horizontal bands and a rect in one; the seam between
        // two bands is where a row-keyed threshold would go wrong, and it would look like
        // a faint stripe across the page rather than like a bug.
        val w = 40
        val h = 32
        val graphite = IntArray(w * h) { (0xFF000000.toInt() or (it * 7 and 0xFFFFFF)) }
        val ink = IntArray(w * h)
        val whole = ByteArray(w * h)
        DitherFlatten.band(graphite, true, ink, false, 5, 9, w, h, whole, 0, w, ON, OFF)
        val banded = ByteArray(w * h)
        var top = 0
        while (top < h) {
            val bottom = minOf(top + 7, h)
            val rows = bottom - top
            val g = IntArray(w * rows)
            System.arraycopy(graphite, top * w, g, 0, w * rows)
            DitherFlatten.band(
                g, true, ink, false, 5, 9 + top, w, rows, banded, top * w, w, ON, OFF,
            )
            top = bottom
        }
        assertTrue(whole.contentEquals(banded))
        // And with a sheet under it (Phase 46): a grey ramp, half of it part-transparent.
        val sheet = IntArray(w * h) { ((if (it % 3 == 0) 0x80 else 0xFF) shl 24) or ((it * 5 and 0xFF) * 0x010101) }
        val sparse = IntArray(w * h) { if (it % 4 == 0) graphite[it] else 0 }
        for (settled in listOf(false, true)) {
            val wholeS = ByteArray(w * h)
            DitherFlatten.band(sparse, true, ink, false, 5, 9, w, h, wholeS, 0, w, ON, OFF, settled, sheet, true)
            val bandedS = ByteArray(w * h)
            var t = 0
            while (t < h) {
                val b = minOf(t + 7, h)
                val rows = b - t
                val g = IntArray(w * rows)
                val sh = IntArray(w * rows)
                System.arraycopy(sparse, t * w, g, 0, w * rows)
                System.arraycopy(sheet, t * w, sh, 0, w * rows)
                DitherFlatten.band(g, true, ink, false, 5, 9 + t, w, rows, bandedS, t * w, w, ON, OFF, settled, sh, true)
                t = b
            }
            assertTrue("settled=$settled", wholeS.contentEquals(bandedS))
        }
    }

    // ── The sheet under the raster page (Phase 46) ──────────────────────────

    private val greys = intArrayOf(0, 0xFF000000.toInt(), 0xFF808080.toInt(), 0x80000000.toInt(), 0xFFFFFFFF.toInt(), 0x40C0C0C0)
    private val points = listOf(0 to 0, 7 to 5, 63 to 63, 511 to 200, 1403 to 1871)

    @Test
    fun `a transparent sheet and a white sheet are no sheet at all`() {
        // The sheet must not move a single pinned answer: transparent is nothing, and
        // opaque white is the paper it lies on.
        for (sheet in intArrayOf(0, white, 0x00123456, 0x80FFFFFF.toInt())) {
            for (g in greys) for (k in greys) {
                assertEquals(DitherFlatten.luma(g, k), DitherFlatten.luma(sheet, g, k))
                for ((x, y) in points) for (settled in listOf(true, false)) {
                    assertEquals(
                        DitherFlatten.coverage(g, 0, 0, k, 0, 0, x, y, settled),
                        DitherFlatten.coverage(g, 0, 0, k, 0, 0, x, y, settled, sheet),
                    )
                }
                // Live layers too: the six-argument luma and black.
                assertEquals(
                    DitherFlatten.luma(g, 37, black, k, 0, 0),
                    DitherFlatten.luma(g, 37, black, k, 0, 0, sheet),
                )
            }
            val w = 64
            val h = 8
            val graphite = IntArray(w * h) { greys[it % greys.size] }
            val ink = IntArray(w * h) { greys[(it / 3) % greys.size] }
            val sh = IntArray(w * h) { sheet }
            for (settled in listOf(true, false)) {
                val without = ByteArray(w * h)
                DitherFlatten.band(graphite, true, ink, true, 3, 4, w, h, without, 0, w, ON, OFF, settled)
                val with = ByteArray(w * h)
                DitherFlatten.band(graphite, true, ink, true, 3, 4, w, h, with, 0, w, ON, OFF, settled, sh, true)
                assertTrue("sheet=${Integer.toHexString(sheet)} settled=$settled", without.contentEquals(with))
            }
        }
    }

    @Test
    fun `an opaque black sheet is black everywhere`() {
        for ((x, y) in points) for (settled in listOf(true, false)) {
            assertEquals(0, DitherFlatten.luma(black, transparent, transparent))
            assertEquals(255, DitherFlatten.coverage(transparent, 0, 0, transparent, 0, 0, x, y, settled, black))
            assertTrue(DitherFlatten.black(transparent, 0, 0, transparent, 0, 0, x, y, black))
        }
        val w = 64
        val h = 8
        val none = IntArray(0)
        val sheet = IntArray(w * h) { black }
        for (settled in listOf(true, false)) {
            val out = ByteArray(w * h)
            DitherFlatten.band(none, false, none, false, 0, 0, w, h, out, 0, w, ON, OFF, settled, sheet, true)
            assertTrue(out.all { it == ON })
        }
    }

    @Test
    fun `a grey sheet dithers as its grey and is never a settled tone`() {
        val grey = 0xFF808080.toInt()
        for (y in 0 until 64) for (x in 0 until 64) {
            val want = if (Dither.black(0x80, x, y)) 255 else 0
            // Settled or not, the sheet alone is not a mark: it dithers.
            assertEquals(want, DitherFlatten.coverage(transparent, 0, 0, transparent, 0, 0, x, y, true, grey))
            assertEquals(want, DitherFlatten.coverage(transparent, 0, 0, transparent, 0, 0, x, y, false, grey))
        }
        // Half-alpha black over white paper is the same over() the graphite uses: mid grey.
        val half = DitherFlatten.luma(0x80000000.toInt(), transparent, transparent)
        assertEquals((255 * (255 - 0x80)) / 255, half)
        assertEquals(DitherFlatten.luma(0x80000000.toInt(), transparent), half)
    }

    @Test
    fun `ink covers the sheet, and a white pen covers it whole`() {
        val sheet = 0xFF303030.toInt()
        assertEquals(0, DitherFlatten.luma(sheet, transparent, black))
        assertEquals(255, DitherFlatten.luma(sheet, transparent, white))
        assertEquals(0x80, DitherFlatten.luma(sheet, transparent, 0xFF808080.toInt()))
        for ((x, y) in points) {
            // A white pen over a black sheet: blank paper on the glass.
            assertEquals(0, DitherFlatten.coverage(transparent, 0, 0, white, 0, 0, x, y, false, black))
            assertEquals(0, DitherFlatten.coverage(transparent, 0, 0, white, 0, 0, x, y, true, black))
            // A live white pen too.
            assertTrue(!DitherFlatten.black(transparent, 0, 0, transparent, 255, white, x, y, black))
        }
        // Half-transparent ink blends over the sheet, not over white.
        assertEquals(0x30 * (255 - 0x80) / 255, DitherFlatten.luma(sheet, transparent, 0x80000000.toInt()))
    }

    @Test
    fun `graphite lies over the sheet and under the ink`() {
        val sheet = 0xFFC0C0C0.toInt()
        // Opaque graphite hides the sheet; the ink hides both.
        assertEquals(0x40, DitherFlatten.luma(sheet, 0xFF404040.toInt(), transparent))
        assertEquals(0x80, DitherFlatten.luma(sheet, 0xFF404040.toInt(), 0xFF808080.toInt()))
        // Part-covered graphite blends over the sheet's grey, not over white.
        val g = 0x80000000.toInt()
        assertEquals(0xC0 * (255 - 0x80) / 255, DitherFlatten.luma(sheet, g, transparent))
        // A live fleck lands over the sheet exactly as the baked one does.
        for ((x, y) in points) for (a in intArrayOf(1, 64, 200, 255)) {
            assertEquals(
                DitherFlatten.black(transparent, a, black, transparent, 0, 0, x, y, sheet),
                DitherFlatten.black(DitherFlatten.srcOver(transparent, black, a), 0, 0, transparent, 0, 0, x, y, sheet),
            )
        }
    }

    /**
     * [DitherFlatten.srcOver] against an independent floating-point `SRC_OVER`, within
     * **±1/255 per channel** — the tolerance the integer form is allowed and no more.
     *
     * This is where the composite the direct bake performs would be pinned against a
     * `Canvas` if a `Canvas` could be driven here. It cannot: an Android module's unit
     * tests compile against the `android.jar` stub whose every method throws, and
     * Robolectric is a dependency this repo does not have (the same wall
     * `PencilRenderHarness` documents). So what is pinned is the arithmetic against the
     * definition of the operator, and the remaining question — whether Skia rounds a
     * channel the same way in premultiplied pixels — stays a device question, exactly as
     * it was when the mirror above modelled the bake rather than performing it.
     */
    @Test
    fun `a live pixel is the baked pixel, before either is dithered`() {
        // The mirror one level below the dither: not "the same dot" but the same *grey*.
        // It holds because there is only one flatten — the live half composites with
        // [DitherFlatten.srcOver] and then asks the display half — so this is the wiring
        // being pinned, not an arithmetic coincidence.
        val lead = 0xFF555555.toInt()
        val pen = 0xFF000000.toInt()
        var seed = 0x7ea1
        fun next(): Int {
            seed = seed * 1103515245 + 12345
            return (seed ushr 8) and 0xFF
        }
        repeat(3000) {
            val page = (next() shl 24) or (next() shl 16) or (next() shl 8) or next()
            val ink = (next() shl 24) or (next() shl 16) or (next() shl 8) or next()
            val a = next()
            assertEquals(
                DitherFlatten.luma(page, a, lead, ink),
                DitherFlatten.luma(DitherFlatten.srcOver(page, lead, a), ink),
            )
            assertEquals(
                DitherFlatten.luma(page, 0, lead, ink, a, pen),
                DitherFlatten.luma(page, DitherFlatten.srcOver(ink, pen, a)),
            )
        }
    }

    /**
     * [DitherFlatten.srcOver] against an independent floating-point `SRC_OVER`, within
     * **±1/255** — measured **premultiplied**, which is the only form anything here reads.
     *
     * The unpremultiplied channel of a nearly-transparent pixel is the composite's
     * numerator divided by an alpha that has itself been rounded to a byte, so it can sit
     * two or three parts in 255 off the real answer while contributing a fraction of one
     * part to anything that looks at it — and everything that looks at a page pixel looks
     * at it through its own alpha (the flatten over white, a `Canvas` blit, an export).
     * So the bound is stated where the error can be seen.
     */
    @Test
    fun `the integer composite is src over, within one part in 255`() {
        var seed = 0x51ce
        fun next(): Int {
            seed = seed * 1103515245 + 12345
            return (seed ushr 8) and 0xFF
        }
        var checked = 0
        for (round in 0 until 4000) {
            val dst = (next() shl 24) or (next() shl 16) or (next() shl 8) or next()
            val src = 0xFF000000.toInt() or (next() shl 16) or (next() shl 8) or next()
            val a = next()
            val got = DitherFlatten.srcOver(dst, src, a)
            val sa = a / 255.0
            val da = (dst ushr 24) / 255.0
            val outA = sa + da * (1 - sa)
            assertEquals("alpha (round $round)", outA * 255, (got ushr 24).toDouble(), 1.0)
            for (shift in intArrayOf(0, 8, 16)) {
                val s = (src ushr shift and 0xFF) / 255.0
                val d = (dst ushr shift and 0xFF) / 255.0
                // Premultiplied: colour × the alpha it will always be read through.
                val premul = s * sa + d * da * (1 - sa)
                val gotPremul = (got ushr shift and 0xFF) / 255.0 * ((got ushr 24) / 255.0)
                assertEquals(
                    "channel $shift (round $round, dst=${Integer.toHexString(dst)}, " +
                        "src=${Integer.toHexString(src)}, a=$a)",
                    premul * 255,
                    gotPremul * 255,
                    1.0,
                )
                checked++
            }
        }
        assertTrue(checked > 10000)
    }

    // ── The marker, Phase 51 (0.1.68): a third image on top, translucent, a mark ──────

    /** The renderer's 45 % of an opaque colour, as the live mask holds it. */
    private val markerAlpha = 114

    @Test
    fun `no marker is the two-image answer`() {
        val leads = listOf(transparent, black, white, 0xFF999999.toInt(), 0x80505050.toInt())
        val inks = listOf(transparent, black, 0xFF777777.toInt(), 0x40FFFFFF)
        val sheets = listOf(0, 0xFFCCCCCC.toInt(), 0x80000000.toInt())
        val poison = IntArray(64 * 4) { 0xFF123456.toInt() }
        for (s in sheets) for (g in leads) for (k in inks) {
            assertEquals(DitherFlatten.luma(s, g, k), DitherFlatten.flatten(s, g, k, 0))
            for (y in 0 until 4) for (x in 0 until 64) {
                assertEquals(
                    DitherFlatten.coverage(g, 0, black, k, 0, black, x, y, true, s),
                    DitherFlatten.coverage(g, 0, black, k, 0, black, x, y, true, s, 0, black, 0),
                )
                assertEquals(
                    DitherFlatten.black(g, 0, black, k, 0, black, x, y, s),
                    DitherFlatten.black(g, 0, black, k, 0, black, x, y, s, 0, black, 0),
                )
            }
            val graphite = IntArray(64 * 4) { g }
            val ink = IntArray(64 * 4) { k }
            val sheet = IntArray(64 * 4) { s }
            val before = ByteArray(64 * 4)
            val after = ByteArray(64 * 4)
            DitherFlatten.band(graphite, true, ink, true, 0, 0, 64, 4, before, 0, 64, ON, OFF, true, sheet, true)
            DitherFlatten.band(graphite, true, ink, true, 0, 0, 64, 4, after, 0, 64, ON, OFF, true, sheet, true, poison, false)
            assertTrue(before.contentEquals(after))
        }
    }

    @Test
    fun `the marker lies over the ink and the graphite, and never hides them`() {
        val liveBlack = 0x72000000.toInt()   // black at the marker's 114
        // Black marker over white paper: 45 % of the way to black.
        assertEquals(141, DitherFlatten.flatten(0, transparent, transparent, liveBlack))
        // Over black ink nothing can get darker.
        assertEquals(0, DitherFlatten.flatten(0, transparent, black, liveBlack))
        // A grey marker over black ink lightens it by the marker's 45 %: 0x80 × 114 / 255.
        val grey = 0x72808080.toInt()
        val lifted = DitherFlatten.flatten(0, transparent, black, grey)
        assertTrue("grey marker over black ink should lighten it a little, got $lifted", lifted in 50..60)
        // Over a grey lead the lead still shows: darker than bare marker, lighter than black.
        val lead = 0xFF999999.toInt()
        val overLead = DitherFlatten.flatten(0, lead, transparent, liveBlack)
        assertTrue(overLead < 141 && overLead > 0)
        // An opaque marker pixel is its own colour, whatever lies under it.
        assertEquals(DitherFlatten.luma(0, transparent, 0xFF808080.toInt()), DitherFlatten.flatten(0, black, black, 0xFF808080.toInt()))
    }

    @Test
    fun `the live marker pixel and the baked marker pixel dither identically`() {
        val leads = listOf(transparent, 0xFF505050.toInt(), 0x80999999.toInt())
        val inks = listOf(transparent, black, 0x40FFFFFF)
        val pages = listOf(transparent, 0x72000000.toInt(), 0x90808080.toInt())
        val alphas = listOf(0, 1, 37, 114, 200, 255)
        for (g in leads) for (k in inks) for (m in pages) for (a in alphas) {
            val baked = DitherFlatten.srcOver(m, black, a)
            assertEquals(
                DitherFlatten.luma(g, 0, black, k, 0, black, 0, a, black, m),
                DitherFlatten.luma(g, 0, black, k, 0, black, 0, 0, black, baked),
            )
            for (y in 0 until 8) for (x in 0 until 64) {
                assertEquals(
                    DitherFlatten.black(g, 0, black, k, 0, black, x, y, 0, a, black, m),
                    DitherFlatten.black(g, 0, black, k, 0, black, x, y, 0, 0, black, baked),
                )
            }
        }
    }

    @Test
    fun `a live marker never touches the other two`() {
        // A marker alpha with the marker image transparent is only the marker: the graphite
        // and ink sides are read as they are, and the result is the flatten of the three.
        val g = 0xFF999999.toInt()
        val k = 0x80000000.toInt()
        val expected = DitherFlatten.flatten(0, g, k, DitherFlatten.srcOver(0, black, markerAlpha))
        assertEquals(expected, DitherFlatten.luma(g, 0, black, k, 0, black, 0, markerAlpha, black, 0))
    }

    @Test
    fun `settled marker marks show their true tone, live ones dither`() {
        val m = 0x72000000.toInt()
        val settledTone = DitherFlatten.coverage(transparent, 0, black, transparent, 0, black, 3, 5, true, 0, 0, black, m)
        assertEquals(255 - 141, settledTone)
        var seen = HashSet<Int>()
        for (y in 0 until 16) for (x in 0 until 64) {
            seen.add(DitherFlatten.coverage(transparent, 0, black, transparent, 0, black, x, y, true, 0, markerAlpha, black, 0))
        }
        assertEquals(setOf(0, 255), seen)
    }

    @Test
    fun `the band kernel is the per-pixel answer with a marker too`() {
        val w = 64
        val h = 6
        val rnd = java.util.Random(51)
        val graphite = IntArray(w * h) { if (rnd.nextInt(3) == 0) (rnd.nextInt(256) shl 24) or (rnd.nextInt(256) * 0x010101) else 0 }
        val ink = IntArray(w * h) { if (rnd.nextInt(4) == 0) black else 0 }
        val marker = IntArray(w * h) {
            when (rnd.nextInt(5)) {
                0 -> (markerAlpha shl 24)
                1 -> (rnd.nextInt(115) shl 24) or (rnd.nextInt(256) * 0x010101)
                2 -> 0xFF000000.toInt() or (rnd.nextInt(256) * 0x010101)
                else -> 0
            }
        }
        val sheet = IntArray(w * h) { if (rnd.nextInt(2) == 0) 0xFFCCCCCC.toInt() else 0 }
        for (settled in listOf(true, false)) for (withSheet in listOf(false, true)) {
            val out = ByteArray(w * h)
            DitherFlatten.band(graphite, true, ink, true, 7, 3, w, h, out, 0, w, ON, OFF, settled, sheet, withSheet, marker, true)
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                val expected = DitherFlatten.coverage(
                    graphite[i], 0, black, ink[i], 0, black, 7 + x, 3 + y, settled,
                    if (withSheet) sheet[i] else 0, 0, black, marker[i],
                )
                assertEquals("pixel $x,$y settled=$settled sheet=$withSheet", expected.toByte(), out[i])
            }
        }
    }

    @Test
    fun `an absent marker is not read, and a marker over opaque white is not paper`() {
        val w = 64
        val poison = IntArray(w) { 0xFF000000.toInt() }
        val out = ByteArray(w)
        DitherFlatten.band(IntArray(w) { white }, true, IntArray(w), false, 0, 0, w, 1, out, 0, w, ON, OFF, true, marker = poison, hasMarker = false)
        for (x in 0 until w) assertEquals(OFF, out[x])
        // The opaque-white short cut must not swallow a marker lying over the white.
        val marker = IntArray(w) { 0x72000000.toInt() }
        DitherFlatten.band(IntArray(w) { white }, true, IntArray(w), false, 0, 0, w, 1, out, 0, w, ON, OFF, true, marker = marker, hasMarker = true)
        for (x in 0 until w) assertEquals((255 - 141).toByte(), out[x])
    }

    // ── The marker's own screen (0.1.72) ──

    private fun markerBand(x0: Int, y0: Int, w: Int, h: Int, argb: Int, screened: Boolean): ByteArray {
        val out = ByteArray(w * h)
        DitherFlatten.band(
            IntArray(0), false, IntArray(0), false, x0, y0, w, h, out, 0, w, 1, 0, settled = false,
            marker = IntArray(w * h) { argb }, hasMarker = true, screenMarker = screened,
        )
        return out
    }

    @Test
    fun `a flat marker on its screen shuts no white pixel in up to five in nine, and is as dark as asked`() {
        val w = 194
        for (alpha in 1..255) {
            val out = markerBand(0, 0, w, w, alpha shl 24, screened = true)
            var shutIn = 0
            for (y in 1 until w - 1) for (x in 1 until w - 1) {
                if (out[y * w + x].toInt() != 0) continue
                if (out[y * w + x - 1] + out[y * w + x + 1] + out[(y - 1) * w + x] + out[(y + 1) * w + x] >= 3) shutIn++
            }
            if (alpha <= 141) assertEquals("alpha $alpha", 0, shutIn)
            assertEquals("alpha $alpha", alpha / 255.0, out.sum() / (w * w).toDouble(), 0.01)
        }
    }

    @Test
    fun `one coat of black and two are as dark as the blue noise makes them`() {
        for (alpha in listOf(115, 178)) {
            val on = markerBand(0, 0, 192, 192, alpha shl 24, screened = true).sum() / 36864.0
            val off = markerBand(0, 0, 192, 192, alpha shl 24, screened = false).sum() / 36864.0
            assertEquals(off, on, 0.012)
        }
    }

    @Test
    fun `a darker tone never turns a black pixel white again`() {
        for (y in 0 until 192) for (x in 0 until 192) {
            var was = false
            for (grey in 255 downTo 0) {
                val now = MarkerScreen.black(grey, x, y)
                assertTrue("$x $y $grey", now || !was)
                was = now
            }
            assertTrue(was)
            assertFalse(MarkerScreen.black(255, x, y))
        }
    }

    @Test
    fun `the screen is the page's, wherever the band begins`() {
        for (alpha in listOf(115, 178)) {
            val whole = markerBand(0, 0, 64, 64, alpha shl 24, screened = true)
            val part = markerBand(7, 5, 20, 20, alpha shl 24, screened = true)
            for (y in 0 until 20) for (x in 0 until 20) assertEquals(whole[(y + 5) * 64 + x + 7], part[y * 20 + x])
        }
    }
}

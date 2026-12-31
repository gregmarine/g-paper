package com.symmetricalpalmtree.gpaper.penstar

import com.symmetricalpalmtree.gpaper.core.model.StrokePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class ServiceStrokeTest {
    private val same = { x: Float, y: Float -> x to y }

    private fun raw(vararg p: Pair<Float, Float>) =
        floatArrayOf(p.size.toFloat()) + p.flatMap { listOf(it.first, it.second, 6f) }.toFloatArray()

    private val line = List(101) { StrokePoint(it.toFloat(), 0f, pressure = it / 100f, timeMillis = 1000L + it * 4) }

    @Test fun `the service's path is kept with the captured pressure and time`() {
        val m = ServiceStroke.merge(raw(0f to 1f, 30f to 1f, 60f to 1f, 100f to 1f), line, same)!!
        assertEquals(listOf(0f, 30f, 60f, 100f), m.map { it.x })
        assertTrue(m.all { it.y == 1f })
        assertEquals(listOf(0f, .3f, .6f, 1f), m.map { it.pressure })
        assertEquals(listOf(1000L, 1120L, 1240L, 1400L), m.map { it.timeMillis })
    }

    @Test fun `an empty, short or foreign answer is refused`() {
        assertNull(ServiceStroke.merge(FloatArray(0), line, same))
        assertNull(ServiceStroke.merge(floatArrayOf(0f), line, same))
        assertNull(ServiceStroke.merge(floatArrayOf(5f, 1f, 1f, 6f), line, same))
        assertNull(ServiceStroke.merge(raw(400f to 0f, 500f to 0f), line, same))
    }

    @Test fun `a stroke the service stopped part way is refused`() {
        assertNull(ServiceStroke.merge(raw(0f to 0f, 50f to 0f), line, same))
    }

    @Test fun `a dot is a stroke`() {
        val dot = listOf(StrokePoint(5f, 5f, pressure = .4f))
        assertEquals(1, ServiceStroke.merge(raw(6f to 5f), dot, same)!!.size)
    }

    @Test fun `times never run backwards where a stroke crosses itself`() {
        fun eight(n: Int) = List(n) {
            val t = 2 * PI * it / (n - 1)
            (300 * sin(t)).toFloat() to (150 * sin(2 * t) * cos(0.0)).toFloat()
        }
        val captured = eight(200).mapIndexed { i, p -> StrokePoint(p.first, p.second, timeMillis = i * 4L) }
        val m = ServiceStroke.merge(raw(*eight(60).toTypedArray()), captured, same)!!
        assertTrue(m.zipWithNext().all { (a, b) -> a.timeMillis <= b.timeMillis })
        for ((i, p) in m.withIndex()) assertEquals(796f * i / 59, p.timeMillis.toFloat(), 16f)
    }
}

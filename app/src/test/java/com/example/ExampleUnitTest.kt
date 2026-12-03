package com.example

import com.example.ai.DunkShotShapeDetector
import com.example.physics.NormalizedPoint
import com.example.physics.OverlaySettings
import com.example.physics.TrajectorySolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun trajectorySolver_hitsTargetHoopAndPeaksAboveBoth() {
        val ball = NormalizedPoint(0.25f, 0.72f)
        val hoop = NormalizedPoint(0.75f, 0.38f)
        val solution = TrajectorySolver.solve(
            ball = ball,
            hoop = hoop,
            hoopAngleDeg = 0f,
            settings = OverlaySettings(),
            sampleCount = 32
        )

        assertEquals(33, solution.points.size)
        val start = solution.points.first()
        val end = solution.points.last()
        assertEquals(ball.x, start.x, 0.01f)
        assertEquals(ball.y, start.y, 0.01f)
        assertEquals(hoop.x, end.x, 0.02f)
        assertTrue(solution.apexPoint.y < hoop.y)
        assertTrue(solution.pullBackPoint.x < ball.x)
        assertTrue(solution.pullBackPoint.y > ball.y)
    }

    @Test
    fun shapeDetector_locatesBallAndRedOrangeHoop() {
        val gw = 180
        val gh = 360
        val bg = (0xFF shl 24) or (236 shl 16) or (236 shl 8) or 236
        val pixels = IntArray(gw * gh) { bg }

        fun paintDisc(cx: Float, cy: Float, rx: Float, ry: Float, argb: Int) {
            for (y in 0 until gh) {
                for (x in 0 until gw) {
                    val dx = (x - cx) / rx
                    val dy = (y - cy) / ry
                    if (dx * dx + dy * dy <= 1f) {
                        pixels[y * gw + x] = argb
                    }
                }
            }
        }

        // Source gray rim + orange basketball at (0.28, 0.65)
        val gray = (0xFF shl 24) or (155 shl 16) or (155 shl 8) or 155
        val ballOrange = (0xFF shl 24) or (245 shl 16) or (130 shl 8) or 22
        paintDisc(gw * 0.28f, gh * 0.65f, 16f, 6f, gray)
        paintDisc(gw * 0.28f, gh * 0.65f, 9f, 9f, ballOrange)

        // Target red-orange oval rim at (0.74, 0.45)
        val redRim = (0xFF shl 24) or (235 shl 16) or (78 shl 8) or 46
        paintDisc(gw * 0.74f, gh * 0.45f, 18f, 5f, redRim)

        val result = DunkShotShapeDetector.detectFromGrid(pixels, gw, gh)
        assertNotNull(result)
        assertTrue(result!!.gameDetected)
        assertEquals(0.28f, result.ballX, 0.04f)
        assertEquals(0.65f, result.ballY, 0.04f)
        assertEquals(0.74f, result.hoopX, 0.04f)
        assertEquals(0.45f, result.hoopY, 0.04f)
    }
}

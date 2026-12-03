package com.example

import com.example.physics.NormalizedPoint
import com.example.physics.OverlaySettings
import com.example.physics.TrajectorySolver
import org.junit.Assert.assertEquals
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
        // Pull-back point should be behind and below the ball when shooting up-right
        assertTrue(solution.pullBackPoint.x < ball.x)
        assertTrue(solution.pullBackPoint.y > ball.y)
    }
}

package com.supernova.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageFlingSettleTest {

    private val page = 1080

    private fun settle(distance: Int, velocity: Float) = PageFlingSettle.of(distance, page, velocity)

    private fun speedAt(plan: PageFlingSettle.Settle, distance: Int, tFraction: Float): Float {
        val dt = 0.0005f
        val t0 = (tFraction - dt).coerceAtLeast(0f)
        val t1 = (tFraction + dt).coerceAtMost(1f)
        val df = plan.interpolator.getInterpolation(t1) - plan.interpolator.getInterpolation(t0)
        return df * distance / ((t1 - t0) * plan.durationMs / 1000f)
    }

    @Test
    fun aQuickFlickSettlesWellUnderTheOldCeiling() {
        // 700px flicked in 80ms leaves ~380px at ~9000px/s.
        val ms = settle(380, 9000f).durationMs
        assertTrue("was $ms", ms in 150..250)
    }

    @Test
    fun fasterFlingsSettleSooner() {
        assertTrue(settle(380, 15000f).durationMs < settle(380, 6000f).durationMs)
    }

    @Test
    fun aSlowReleaseStartsAtFingerSpeedWithoutJumping() {
        val distance = 540
        val standstill = settle(distance, 0f)
        assertTrue("unexpected duration: ${standstill.durationMs}", standstill.durationMs in 420..480)
        assertTrue(speedAt(standstill, distance, 0f) < 100f)

        val slow = settle(distance, 500f)
        assertEquals(500f, speedAt(slow, distance, 0f), 100f)
    }

    @Test
    fun slowSnapPeakSpeedIsReduced() {
        val distance = 540
        val standstill = settle(distance, 0f)
        var peakSpeed = 0f
        for (i in 0..100) {
            val speed = speedAt(standstill, distance, i / 100f)
            if (speed > peakSpeed) peakSpeed = speed
        }
        // Old 300ms QuinticOut jumped to 9000 px/s; 450ms SwipeSettle peaks at ~3400 px/s.
        assertTrue("peak speed was $peakSpeed", peakSpeed < 3800f)
    }

    @Test
    fun allCurvesStartAtZeroEndAtOneAndStayMonotonic() {
        for (velocity in listOf(-500f, 0f, 800f, 3000f, 9000f, 15000f)) {
            val plan = settle(480, velocity)
            assertEquals(0f, plan.interpolator.getInterpolation(0f), 0.0001f)
            assertEquals(1f, plan.interpolator.getInterpolation(1f), 0.0001f)
            var last = 0f
            for (i in 1..100) {
                val now = plan.interpolator.getInterpolation(i / 100f)
                assertTrue("backwards at $i for $velocity", now >= last - 0.0001f)
                assertTrue("past end at $i for $velocity", now <= 1.0001f)
                last = now
            }
        }
    }

    @Test
    fun nothingLeftMeansNoSettle() {
        assertEquals(0, settle(0, 9000f).durationMs)
        assertEquals(0, PageFlingSettle.of(100, 0, 9000f).durationMs)
    }
}

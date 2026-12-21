package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RailStatsMetricBarTest {

    @Test
    fun returnsZeroWhenCurrentOrAllTimeIsNonPositive() {
        assertEquals(0f, computeMetricBarFraction(0.0, 5301.0), 0.0001f)
        assertEquals(0f, computeMetricBarFraction(-5.0, 5301.0), 0.0001f)
        assertEquals(0f, computeMetricBarFraction(100.0, 0.0), 0.0001f)
        assertEquals(0f, computeMetricBarFraction(100.0, -10.0), 0.0001f)
    }

    @Test
    fun returnsProportionalShareForCurrentTimetableAndFullForAllTime() {
        assertEquals(1f, computeMetricBarFraction(5301.0, 5301.0), 0.0001f)
        assertEquals(653f / 5301f, computeMetricBarFraction(653.0, 5301.0), 0.0001f)
        assertEquals(9f / 75f, computeMetricBarFraction(9.0, 75.0), 0.0001f)
        assertEquals(81.3f / 726.9f, computeMetricBarFraction(81.3, 726.9), 0.0001f)
    }

    @Test
    fun clampsFractionAtOneWhenCurrentExceedsAllTime() {
        assertEquals(1f, computeMetricBarFraction(150.0, 100.0), 0.0001f)
    }
}

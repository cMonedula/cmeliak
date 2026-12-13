package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryReliabilityTest {

    @Test
    fun xiaomiAndAggressiveOemDetectionCoversXiaomiRedmiPocoAndExcludesSamsungPixel() {
        assertTrue(BatteryReliabilityHelper.isXiaomiFamily("Xiaomi", "Xiaomi"))
        assertTrue(BatteryReliabilityHelper.isXiaomiFamily("Xiaomi", "Redmi"))
        assertTrue(BatteryReliabilityHelper.isXiaomiFamily("Xiaomi", "POCO"))
        assertTrue(BatteryReliabilityHelper.defaultAlarmClockMode("Xiaomi", "Redmi"))

        assertTrue(BatteryReliabilityHelper.isAggressiveOem("OnePlus", "OnePlus"))
        assertFalse(BatteryReliabilityHelper.isXiaomiFamily("OnePlus", "OnePlus"))

        assertFalse(BatteryReliabilityHelper.isXiaomiFamily("samsung", "samsung"))
        assertFalse(BatteryReliabilityHelper.isAggressiveOem("samsung", "samsung"))
        assertFalse(BatteryReliabilityHelper.isAggressiveOem("Google", "google"))
        assertFalse(BatteryReliabilityHelper.defaultAlarmClockMode("Google", "Pixel"))
    }

    @Test
    fun chooseAlarmStrategyUsesAlarmClockForArrivalWakeupAndRespectsToggleForDeparture() {
        assertEquals(
            AlarmSchedulingStrategy.INEXACT_IDLE,
            BatteryReliabilityHelper.chooseAlarmStrategy(
                kind = TripAlarmKind.ARRIVAL_WAKEUP,
                canScheduleExact = false,
                alarmClockModeEnabled = true
            )
        )
        assertEquals(
            AlarmSchedulingStrategy.ALARM_CLOCK,
            BatteryReliabilityHelper.chooseAlarmStrategy(
                kind = TripAlarmKind.ARRIVAL_WAKEUP,
                canScheduleExact = true,
                alarmClockModeEnabled = false
            )
        )
        assertEquals(
            AlarmSchedulingStrategy.EXACT_IDLE,
            BatteryReliabilityHelper.chooseAlarmStrategy(
                kind = TripAlarmKind.DEPARTURE_REMINDER,
                canScheduleExact = true,
                alarmClockModeEnabled = false
            )
        )
        assertEquals(
            AlarmSchedulingStrategy.ALARM_CLOCK,
            BatteryReliabilityHelper.chooseAlarmStrategy(
                kind = TripAlarmKind.DEPARTURE_REMINDER,
                canScheduleExact = true,
                alarmClockModeEnabled = true
            )
        )
    }

    @Test
    fun nextNotificationMilestoneEpochMsTracksStopsTransfersDelaysAndCleanup() {
        val base = 1_700_000_000_000L
        val m = 60_000L
        val spec = LiveTripSpec(
            originName = "Lučenec",
            destinationName = "Banská Bystrica",
            segments = listOf(
                LiveSegment("R 916", "Lučenec", "Zvolen os.st.", base, base + 60 * m, 0xFFE8540D.toInt(), false),
                LiveSegment("Prestup", "Zvolen os.st.", "Zvolen os.st.", base + 60 * m, base + 80 * m, 0xFF78909C.toInt(), true),
                LiveSegment("Os 7320", "Zvolen os.st.", "Banská Bystrica", base + 80 * m, base + 120 * m, 0xFF2E7D32.toInt(), false)
            ),
            stops = listOf(
                LiveStopEvent("Lučenec", base, "R 916", base, isBoardStop = true, segmentIndex = 0),
                LiveStopEvent("Detva", base + 30 * m, "R 916", base + 31 * m, segmentIndex = 0),
                LiveStopEvent("Zvolen os.st.", base + 60 * m, "R 916", base + 60 * m, segmentIndex = 0),
                LiveStopEvent("Zvolen os.st.", base + 80 * m, "Os 7320", base + 80 * m, isBoardStop = true, segmentIndex = 2),
                LiveStopEvent("Banská Bystrica", base + 120 * m, "Os 7320", base + 120 * m, segmentIndex = 2)
            ),
            segmentDelays = mapOf(0 to 5)
        )

        // Before departure (+5m delay shifts dep from +0m to +5m -> next milestone is +5m)
        val rBefore = LiveTripTimeline.resolve(spec, base - 10 * m)
        assertEquals(base + 5 * m, LiveTripTimeline.nextNotificationMilestoneEpochMs(rBefore, base - 10 * m))

        // On Train 1 before Detva (shifted to +35m) -> next milestone is Detva at +35m
        val rOnTrain1 = LiveTripTimeline.resolve(spec, base + 20 * m)
        assertEquals(base + 35 * m, LiveTripTimeline.nextNotificationMilestoneEpochMs(rOnTrain1, base + 20 * m))

        // After final arrival (+120m), before +10m cleanup (+130m) -> next milestone is +130m
        val rArrived = LiveTripTimeline.resolve(spec, base + 121 * m)
        assertEquals(
            base + 120 * m + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS,
            LiveTripTimeline.nextNotificationMilestoneEpochMs(rArrived, base + 121 * m)
        )

        // After cleanup window -> null
        val rPast = LiveTripTimeline.resolve(spec, base + 135 * m)
        assertNull(LiveTripTimeline.nextNotificationMilestoneEpochMs(rPast, base + 135 * m))
    }
}

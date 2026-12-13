package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.trip.ScheduledTripAlarm
import sk.cmeliak.app.trip.TripAlarmKind
import sk.cmeliak.app.trip.TripAlarmLogic
import java.time.LocalDate
import java.time.ZonedDateTime

class ItineraryAlarmResolverTest {

    private val zone = TripAlarmLogic.BRATISLAVA_ZONE

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun legModel(
        train: String,
        from: String,
        to: String,
        dep: String,
        arr: String,
        durMin: Int
    ): ItineraryLegModel = ItineraryLegModel(
        trainCode = train,
        trainName = "",
        agencyName = "ZSSK",
        fromName = from,
        toName = to,
        depTime = dep,
        arrTime = arr,
        durationMinutes = durMin,
        subtitleInfo = "",
        finalTerminal = to,
        allStops = emptyList()
    )

    @Test
    fun resolvesDistinctPerSegmentTargetsWithTransferFlagsAndIds() {
        val date = LocalDate.of(2026, 12, 25)
        val model = ItineraryModel(
            routeTitle = "Bratislava, MS – Hronov",
            dateDisplay = "25. 12. 2026",
            summaryLeft = "2× prestup",
            summaryRight = "12:40 → 18:08",
            legs = listOf(
                legModel("RJ 1048", "Bratislava, MS", "Pardubice, MS", "12:40", "15:51", 191),
                legModel("Os 6246", "Pardubice hl.n.", "Hradec Králové hl.n.", "16:32", "16:55", 23),
                legModel("Sp 2090", "Hradec Králové hl.n.", "Hronov", "17:04", "18:08", 64)
            ),
            tripDate = date,
            departureEpochMs = epoch(2026, 12, 25, 12, 40),
            arrivalEpochMs = epoch(2026, 12, 25, 18, 8)
        )

        val targets = ItineraryAlarmResolver.resolveSegmentTargets(model, zone)
        assertEquals(3, targets.size)

        // Segment 0: start of trip -> transfer arrival at Pardubice
        assertFalse(targets[0].isTransferBefore)
        assertTrue(targets[0].isTransferAfter)
        assertEquals(epoch(2026, 12, 25, 12, 40), targets[0].departureEpochMs)
        assertEquals(epoch(2026, 12, 25, 15, 51), targets[0].arrivalEpochMs)
        assertTrue(targets[0].isTransferEvent(TripAlarmKind.ARRIVAL_WAKEUP))
        assertFalse(targets[0].isTransferEvent(TripAlarmKind.DEPARTURE_REMINDER))

        // Segment 1: middle segment (transfer departure + transfer arrival)
        assertTrue(targets[1].isTransferBefore)
        assertTrue(targets[1].isTransferAfter)
        assertEquals(epoch(2026, 12, 25, 16, 32), targets[1].departureEpochMs)
        assertEquals(epoch(2026, 12, 25, 16, 55), targets[1].arrivalEpochMs)

        // Segment 2: transfer departure -> final destination
        assertTrue(targets[2].isTransferBefore)
        assertFalse(targets[2].isTransferAfter)
        assertEquals(epoch(2026, 12, 25, 17, 4), targets[2].departureEpochMs)
        assertEquals(epoch(2026, 12, 25, 18, 8), targets[2].arrivalEpochMs)
        assertFalse(targets[2].isTransferEvent(TripAlarmKind.ARRIVAL_WAKEUP))
        assertTrue(targets[2].isTransferEvent(TripAlarmKind.DEPARTURE_REMINDER))

        // Distinct alarm IDs across all 3 segments
        val arrIds = targets.map { ItineraryAlarmResolver.alarmIdFor(it, TripAlarmKind.ARRIVAL_WAKEUP, model.routeTitle) }
        val depIds = targets.map { ItineraryAlarmResolver.alarmIdFor(it, TripAlarmKind.DEPARTURE_REMINDER, model.routeTitle) }
        assertEquals(3, arrIds.distinct().size)
        assertEquals(3, depIds.distinct().size)
        assertNotEquals(arrIds[0], depIds[0])
    }

    @Test
    fun handlesOvernightRolloverAcrossTransferSegments() {
        val date = LocalDate.of(2026, 12, 25)
        val model = ItineraryModel(
            routeTitle = "Bratislava – Košice",
            dateDisplay = "25. 12. 2026",
            summaryLeft = "1× prestup",
            summaryRight = "23:30 → 03:05",
            legs = listOf(
                legModel("EN 442", "Bratislava", "Žilina", "23:30", "01:15", 105),
                legModel("R 601", "Žilina", "Košice", "01:40", "03:05", 85)
            ),
            tripDate = date,
            departureEpochMs = epoch(2026, 12, 25, 23, 30),
            arrivalEpochMs = epoch(2026, 12, 26, 3, 5)
        )

        val targets = ItineraryAlarmResolver.resolveSegmentTargets(model, zone)
        assertEquals(2, targets.size)
        assertEquals(epoch(2026, 12, 25, 23, 30), targets[0].departureEpochMs)
        assertEquals(epoch(2026, 12, 26, 1, 15), targets[0].arrivalEpochMs)
        assertEquals(epoch(2026, 12, 26, 1, 40), targets[1].departureEpochMs)
        assertEquals(epoch(2026, 12, 26, 3, 5), targets[1].arrivalEpochMs)
    }

    @Test
    fun defaultSelectedSegmentSkipsAlreadySetOrPastSegments() {
        val date = LocalDate.of(2026, 12, 25)
        val model = ItineraryModel(
            routeTitle = "A – C",
            dateDisplay = "25. 12. 2026",
            summaryLeft = "1× prestup",
            summaryRight = "10:00 → 14:00",
            legs = listOf(
                legModel("R 1", "A", "B", "10:00", "11:30", 90),
                legModel("R 2", "B", "C", "12:00", "14:00", 120)
            ),
            tripDate = date
        )
        val targets = ItineraryAlarmResolver.resolveSegmentTargets(model, zone)
        val firstArrId = ItineraryAlarmResolver.alarmIdFor(targets[0], TripAlarmKind.ARRIVAL_WAKEUP, model.routeTitle)
        val active = listOf(
            ScheduledTripAlarm(
                id = firstArrId,
                requestCode = 20001,
                kind = TripAlarmKind.ARRIVAL_WAKEUP,
                triggerAtMillis = epoch(2026, 12, 25, 11, 15),
                targetEventMillis = epoch(2026, 12, 25, 11, 30),
                leadMinutes = 15,
                routeTitle = model.routeTitle,
                stationName = "B",
                trainCode = "R 1",
                title = "",
                body = "",
                createdAtMillis = 1L
            )
        )

        // When leg 0 already has an active alarm, default picks leg 1 automatically
        val picked = ItineraryAlarmResolver.defaultSelectedSegmentIndex(
            targets = targets,
            kind = TripAlarmKind.ARRIVAL_WAKEUP,
            routeTitle = model.routeTitle,
            activeAlarms = active,
            nowMs = epoch(2026, 12, 25, 9, 0)
        )
        assertEquals(1, picked)
    }

    @Test
    fun findsWeatherTargetsOnlyForLayoversLongerThanOneHour() {
        val stopsB = listOf(
            ItineraryStopPoint("B", "11:00", "11:00", 49.22, 18.74, true, false, true)
        )
        val stopsC = listOf(
            ItineraryStopPoint("C", "14:00", "14:00", 48.71, 21.26, true, false, true)
        )
        val date = LocalDate.of(2026, 12, 25)
        val model = ItineraryModel(
            routeTitle = "A – D",
            dateDisplay = "25. 12. 2026",
            summaryLeft = "2× prestup",
            summaryRight = "10:00 → 16:30",
            legs = listOf(
                legModel("R 1", "A", "B", "10:00", "11:00", 60)
                    .copy(allStops = stopsB, transferWaitMinutesAfter = 60),
                legModel("R 2", "B", "C", "12:00", "13:30", 90)
                    .copy(allStops = stopsC, transferWaitMinutesAfter = 90),
                legModel("R 3", "C", "D", "15:00", "16:30", 90)
            ),
            tripDate = date
        )

        val targets = ItineraryWeatherResolver.findLongLayoverTargets(model, zone)
        // Only the 90-minute layover at C (> 60 min) is included; the 60-minute layover at B is excluded
        assertEquals(1, targets.size)
        val target = targets.single()
        assertEquals(1, target.legIndex)
        assertEquals("C", target.stationName)
        assertEquals(48.71, target.lat, 0.001)
        assertEquals(21.26, target.lon, 0.001)
        // Midpoint between 13:30 and 15:00 is 14:15 -> hour 14 on same date
        assertEquals(date, target.date)
        assertEquals(14, target.hour)
        assertEquals("13:30", target.arrivalTimeDisplay)
        assertEquals("15:00", target.nextDepartureTimeDisplay)
    }

    @Test
    fun handlesOvernightMidpointForLongLayoverWeather() {
        val stopsHub = listOf(
            ItineraryStopPoint("Žilina", "23:30", "23:30", 49.22, 18.74, true, false, true)
        )
        val date = LocalDate.of(2026, 12, 25)
        val model = ItineraryModel(
            routeTitle = "Bratislava – Košice",
            dateDisplay = "25. 12. 2026",
            summaryLeft = "1× prestup",
            summaryRight = "21:30 → 04:00",
            legs = listOf(
                legModel("Ex 1", "Bratislava", "Žilina", "21:30", "23:30", 120)
                    .copy(allStops = stopsHub, transferWaitMinutesAfter = 120),
                legModel("R 2", "Žilina", "Košice", "01:30", "04:00", 150)
            ),
            tripDate = date
        )

        val targets = ItineraryWeatherResolver.findLongLayoverTargets(model, zone)
        assertEquals(1, targets.size)
        // 23:30 + 60 min midpoint = 00:30 on Dec 26
        assertEquals(LocalDate.of(2026, 12, 26), targets.single().date)
        assertEquals(0, targets.single().hour)
    }
}

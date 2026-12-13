package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.tickets.FrozenStopPoint
import sk.cmeliak.app.tickets.FrozenTicketLeg
import sk.cmeliak.app.tickets.FrozenTicketRouteSnapshot
import sk.cmeliak.app.tickets.ParsedTicketLeg
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.tickets.TicketTripGroup
import sk.cmeliak.app.trip.PersonalStatEvent
import sk.cmeliak.app.trip.PersonalStatEventKind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime

class CmeliakWrappedEngineTest {

    private val zone = CmeliakWrappedEngine.BRATISLAVA_ZONE

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun frozenLeg(
        trainCode: String,
        trainName: String,
        from: String,
        to: String,
        depTime: String,
        arrTime: String,
        durMin: Int,
        agencyName: String = "ZSSK",
        fromLat: Double = 48.57,
        fromLon: Double = 19.12,
        toLat: Double = 49.22,
        toLon: Double = 18.74
    ): FrozenTicketLeg = FrozenTicketLeg(
        trainCode = trainCode,
        trainName = trainName,
        agencyName = agencyName,
        fromName = from,
        toName = to,
        depTime = depTime,
        arrTime = arrTime,
        durationMinutes = durMin,
        subtitleInfo = "",
        finalTerminal = to,
        stops = listOf(
            FrozenStopPoint(from, depTime, depTime, fromLat, fromLon, true, true, false),
            FrozenStopPoint(to, arrTime, arrTime, toLat, toLon, true, false, true)
        )
    )

    private fun sampleTicket(
        id: String,
        depMs: Long,
        arrMs: Long,
        origin: String,
        dest: String,
        km: Int,
        legs: List<FrozenTicketLeg>,
        isSeatReservation: Boolean = false,
        carrierId: String = "zssk",
        travelClass: String = "",
        priceDisplay: String = "",
        tariff: String = ""
    ): StoredTicket = StoredTicket(
        id = id,
        title = "$origin → $dest",
        matrixSize = 23,
        matrixBitsBase64 = "AA==",
        addedAtMillis = 1L,
        origin = origin,
        destination = dest,
        departureEpochMillis = depMs,
        arrivalEpochMillis = arrMs,
        travelClass = travelClass,
        priceDisplay = priceDisplay,
        tariff = tariff,
        carrierId = carrierId,
        legs = legs.mapIndexed { idx, it ->
            ParsedTicketLeg(it.fromName, it.toName, it.trainCode, if (idx == 0) "Km: $km" else "")
        },
        frozenRoute = FrozenTicketRouteSnapshot(
            feedVersion = "test",
            frozenAtMillis = depMs,
            estimatedKm = km,
            legs = legs
        ),
        isSeatReservation = isSeatReservation
    )

    @Test
    fun filtersStrictGvd2025To2026WindowAndExcludesSeatReservations() {
        val beforeBoundary = sampleTicket(
            "before",
            epoch(2025, 12, 13, 18, 0),
            epoch(2025, 12, 13, 19, 0),
            "Zvolen", "Lučenec", 55,
            listOf(frozenLeg("R 935", "GEMERAN", "Zvolen", "Lučenec", "18:00", "19:00", 60))
        )
        val startBoundary = sampleTicket(
            "start",
            epoch(2025, 12, 14, 10, 0),
            epoch(2025, 12, 14, 11, 0),
            "Zvolen", "Banská Bystrica", 22,
            listOf(frozenLeg("R 936", "FATRAN", "Zvolen", "Banská Bystrica", "10:00", "11:00", 60))
        )
        val endBoundary = sampleTicket(
            "end",
            epoch(2026, 12, 12, 15, 0),
            epoch(2026, 12, 12, 19, 0),
            "Bratislava hl.st.", "Košice", 443,
            listOf(frozenLeg("Ex 611", "TATRAN", "Bratislava hl.st.", "Košice", "15:00", "19:00", 240))
        )
        val afterBoundary = sampleTicket(
            "after",
            epoch(2026, 12, 13, 8, 0),
            epoch(2026, 12, 13, 9, 0),
            "Žilina", "Poprad-Tatry", 140,
            listOf(frozenLeg("Ex 601", "TATRAN", "Žilina", "Poprad-Tatry", "08:00", "09:00", 60))
        )
        val seatRes = sampleTicket(
            "seat",
            epoch(2026, 12, 12, 15, 0),
            epoch(2026, 12, 12, 19, 0),
            "Bratislava hl.st.", "Košice", 443,
            listOf(frozenLeg("Ex 611", "TATRAN", "Bratislava hl.st.", "Košice", "15:00", "19:00", 240)),
            isSeatReservation = true
        )

        val stats = CmeliakWrappedEngine.compute(
            tickets = listOf(beforeBoundary, startBoundary, endBoundary, afterBoundary, seatRes),
            tripGroups = emptyList(),
            graph = null,
            period = WrappedPeriod.GVD_2025_2026
        )

        assertEquals(2, stats.totalJourneys)
        assertEquals(2, stats.totalTickets)
        assertEquals(465, stats.totalKm)
        assertEquals(300, stats.onTrainMinutes)
        assertEquals(0, stats.waitingMinutes)

        val nextStats = CmeliakWrappedEngine.compute(
            tickets = listOf(beforeBoundary, startBoundary, endBoundary, afterBoundary, seatRes),
            tripGroups = emptyList(),
            graph = null,
            period = WrappedPeriod.GVD_2026_2027
        )
        assertEquals(1, nextStats.totalJourneys)
        assertEquals(140, nextStats.totalKm)
    }

    @Test
    fun mergesTripGroupsSplitsTrainAndWaitingTimeAndRanksTopStationsTrainsWeekdays() {
        // Friday merged trip: Bratislava -> Pardubice (RJ 1048, 12:40->15:51, 191 min, 260 km)
        // + Pardubice -> Hronov (Os 6246, 16:32->17:20, 48 min, 52 km) -> 41 min wait at Pardubice
        val t1 = sampleTicket(
            "t1",
            epoch(2026, 5, 8, 12, 40),
            epoch(2026, 5, 8, 15, 51),
            "Bratislava hl.st.", "Pardubice hl.n.", 260,
            listOf(frozenLeg("RJ 1048", "", "Bratislava hl.st.", "Pardubice hl.n.", "12:40", "15:51", 191))
        )
        val t2 = sampleTicket(
            "t2",
            epoch(2026, 5, 8, 16, 32),
            epoch(2026, 5, 8, 17, 20),
            "Pardubice hl.n.", "Hronov", 52,
            listOf(frozenLeg("Os 6246", "", "Pardubice hl.n.", "Hronov", "16:32", "17:20", 48))
        )
        val group = ResolvedTripGroup(
            group = TicketTripGroup("g1", listOf("t1", "t2"), 1L),
            tickets = listOf(t1, t2),
            layoverMinutesBetweenTickets = listOf(41)
        )

        // Friday standalone return: Bratislava -> Trnava (46 km, 35 min)
        val t3 = sampleTicket(
            "t3",
            epoch(2026, 5, 15, 8, 0),
            epoch(2026, 5, 15, 8, 35),
            "Bratislava hl.st.", "Trnava", 46,
            listOf(frozenLeg("R 933", "", "Bratislava hl.st.", "Trnava", "08:00", "08:35", 35))
        )
        // Monday standalone trip: Bratislava -> Nitra (90 km, 85 min)
        val t4 = sampleTicket(
            "t4",
            epoch(2026, 5, 18, 9, 0),
            epoch(2026, 5, 18, 10, 25),
            "Bratislava hl.st.", "Nitra", 90,
            listOf(frozenLeg("R 933", "", "Bratislava hl.st.", "Nitra", "09:00", "10:25", 85))
        )

        val personal = listOf(
            PersonalStatEvent("delay:x", PersonalStatEventKind.ARRIVAL_DELAY, 20260508, 17),
            PersonalStatEvent("alarm:y", PersonalStatEventKind.ARRIVAL_ALARM, 20260508, 1),
            PersonalStatEvent("alarm:z", PersonalStatEventKind.DEPARTURE_REMINDER, 20260515, 1)
        )

        val stats = CmeliakWrappedEngine.compute(
            tickets = listOf(t1, t2, t3, t4),
            tripGroups = listOf(group),
            graph = null,
            period = WrappedPeriod.GVD_2025_2026,
            personalEvents = personal
        )

        assertEquals(3, stats.totalJourneys)
        assertEquals(4, stats.totalTickets)
        assertEquals(260 + 52 + 46 + 90, stats.totalKm)
        assertEquals(191 + 48 + 35 + 85, stats.onTrainMinutes)
        assertEquals(41, stats.waitingMinutes)
        assertEquals(stats.onTrainMinutes + stats.waitingMinutes, stats.totalTravelMinutes)

        // Longest vs shortest journey
        assertNotNull(stats.longestJourney)
        assertEquals(312, stats.longestJourney?.distanceKm)
        assertEquals("Bratislava hl.st. → Hronov", stats.longestJourney?.routeTitle)
        assertNotNull(stats.shortestJourney)
        assertEquals(46, stats.shortestJourney?.distanceKm)
        assertEquals("Bratislava hl.st. → Trnava", stats.shortestJourney?.routeTitle)

        // Top station & train
        assertTrue(stats.topStations.size <= 5)
        assertEquals("Bratislava hl.st.", stats.topStations.first().label)
        assertEquals(3, stats.topStations.first().count)
        // Pardubice transfer hub must only count once in the merged group
        val pardubice = stats.topStations.firstOrNull { it.label.startsWith("Pardubice") }
        assertEquals(1, pardubice?.count)

        assertEquals("R 933", stats.topTrains.first().label)
        assertEquals(2, stats.topTrains.first().count)

        // Busiest weekday: Friday (May 8 & May 15 = 2 journeys; Monday May 18 = 1)
        assertEquals(7, stats.weekdayStats.size)
        assertEquals(DayOfWeek.FRIDAY, stats.busiestWeekday?.dayOfWeek)
        assertEquals(2, stats.busiestWeekday?.journeyCount)

        // Personal stats
        assertEquals(17, stats.personalStats.totalDelayMinutes)
        assertEquals(1, stats.personalStats.arrivalAlarmsCount)
        assertEquals(1, stats.personalStats.departureRemindersCount)
    }

    @Test
    fun singleJourneyHasNullShortestHighlight() {
        val t = sampleTicket(
            "only",
            epoch(2026, 6, 1, 10, 0),
            epoch(2026, 6, 1, 11, 30),
            "Zvolen osob.st.", "Banská Bystrica", 22,
            listOf(frozenLeg("R 936", "FATRAN", "Zvolen osob.st.", "Banská Bystrica", "10:00", "11:30", 90))
        )
        val stats = CmeliakWrappedEngine.compute(
            tickets = listOf(t),
            tripGroups = emptyList(),
            graph = null,
            period = WrappedPeriod.GVD_2025_2026
        )
        assertNotNull(stats.longestJourney)
        assertNull(stats.shortestJourney)
    }

    @Test
    fun wrappedAvailabilityWindowSpansOneMonthBeforeToOneMonthAfterTimetableEnd() {
        // GVD 2025/2026: 14. 12. 2025 – 12. 12. 2026 -> Wrapped open 12. 11. 2026 .. 12. 1. 2027
        assertEquals(LocalDate.of(2025, 12, 14), WrappedPeriod.GVD_2025_2026.startDate)
        assertEquals(LocalDate.of(2026, 12, 12), WrappedPeriod.GVD_2025_2026.endDate)

        assertNull(WrappedPeriod.activeWrappedPeriod(LocalDate.of(2026, 11, 11)))
        assertEquals(WrappedPeriod.GVD_2025_2026, WrappedPeriod.activeWrappedPeriod(LocalDate.of(2026, 11, 12)))
        assertEquals(WrappedPeriod.GVD_2025_2026, WrappedPeriod.activeWrappedPeriod(LocalDate.of(2026, 12, 13)))
        assertEquals(WrappedPeriod.GVD_2025_2026, WrappedPeriod.activeWrappedPeriod(LocalDate.of(2027, 1, 12)))
        assertNull(WrappedPeriod.activeWrappedPeriod(LocalDate.of(2027, 1, 13)))
        assertNull(WrappedPeriod.activeWrappedPeriod(LocalDate.of(2027, 6, 15)))
        assertEquals(WrappedPeriod.GVD_2026_2027, WrappedPeriod.activeWrappedPeriod(LocalDate.of(2027, 11, 11)))

        assertEquals(WrappedPeriod.GVD_2025_2026, WrappedPeriod.currentTimetable(LocalDate.of(2026, 12, 12)))
        assertEquals(WrappedPeriod.GVD_2026_2027, WrappedPeriod.currentTimetable(LocalDate.of(2026, 12, 13)))
    }

    @Test
    fun computeRailStatsScopesAllRecordedVersusCurrentTimetable() {
        val oldTicket = sampleTicket(
            "old",
            epoch(2026, 12, 12, 10, 0),
            epoch(2026, 12, 12, 12, 0),
            "Zvolen", "Lučenec", 55,
            listOf(frozenLeg("R 935", "GEMERAN", "Zvolen", "Lučenec", "10:00", "12:00", 120))
        )
        val newTicket = sampleTicket(
            "new",
            epoch(2026, 12, 13, 14, 0),
            epoch(2026, 12, 13, 16, 0),
            "Žilina", "Košice", 242,
            listOf(frozenLeg("Ex 611", "TATRAN", "Žilina", "Košice", "14:00", "16:00", 120))
        )
        val seatTicket = sampleTicket(
            "seat",
            epoch(2026, 12, 13, 14, 0),
            epoch(2026, 12, 13, 16, 0),
            "Žilina", "Košice", 242,
            listOf(frozenLeg("Ex 611", "TATRAN", "Žilina", "Košice", "14:00", "16:00", 120)),
            isSeatReservation = true
        )

        val allStats = computeRailStats(listOf(oldTicket, newTicket, seatTicket), graph = null, period = null)
        assertEquals(2, allStats.totalTickets)
        assertEquals(297, allStats.totalKm)

        val currentGvdStats = computeRailStats(
            listOf(oldTicket, newTicket, seatTicket),
            graph = null,
            period = WrappedPeriod.GVD_2026_2027
        )
        assertEquals(1, currentGvdStats.totalTickets)
        assertEquals(242, currentGvdStats.totalKm)
    }

    @Test
    fun posterLogicEnforces9By16DimensionsAndPrivacyByDefault() {
        assertEquals(1080, WrappedPosterLogic.POSTER_WIDTH)
        assertEquals(1920, WrappedPosterLogic.POSTER_HEIGHT)
        assertEquals(
            WrappedPosterLogic.POSTER_WIDTH * 16,
            WrappedPosterLogic.POSTER_HEIGHT * 9
        )

        assertEquals("42 km", WrappedPosterLogic.formatKmSk(42))
        assertEquals("1\u00A0420 km", WrappedPosterLogic.formatKmSk(1420))
        assertEquals("cmeliak_wrapped_gvd_2025_2026.png", WrappedPosterLogic.buildExportFileName(WrappedPeriod.GVD_2025_2026))

        val t = sampleTicket(
            "t",
            epoch(2026, 6, 1, 10, 0),
            epoch(2026, 6, 1, 12, 0),
            "Zvolen", "Žilina", 110,
            listOf(frozenLeg("R 936", "FATRAN", "Zvolen", "Žilina", "10:00", "12:00", 120))
        )
        val personal = listOf(
            PersonalStatEvent("delay:t:0", PersonalStatEventKind.ARRIVAL_DELAY, 20260601, 14),
            PersonalStatEvent("alarm:a1", PersonalStatEventKind.ARRIVAL_ALARM, 20260601, 1)
        )
        val stats = CmeliakWrappedEngine.compute(
            tickets = listOf(t),
            tripGroups = emptyList(),
            graph = null,
            period = WrappedPeriod.GVD_2025_2026,
            personalEvents = personal
        )
        assertTrue(WrappedPosterLogic.hasPersonalStatsData(stats))
        assertNull(WrappedPosterLogic.buildBottomPersonalSummary(stats, includePersonalStats = false))
        val summary = WrappedPosterLogic.buildBottomPersonalSummary(stats, includePersonalStats = true)
        assertNotNull(summary)
        assertTrue(summary!!.contains("14 min"))
        assertTrue(summary.contains("Budíky: 1"))
    }

    @Test
    fun computesExpandedWrappedInsightsAndCrossBorderSpending() {
        val czechPolygon = CountryPolygon(
            code = "CZ",
            name = "Česko",
            rings = listOf(
                listOf(
                    17.5 to 49.6,
                    19.0 to 49.6,
                    19.0 to 50.2,
                    17.5 to 50.2,
                    17.5 to 49.6
                )
            )
        )

        val t1 = sampleTicket(
            id = "j1",
            depMs = epoch(2026, 4, 10, 5, 15),
            arrMs = epoch(2026, 4, 10, 7, 15),
            origin = "Košice",
            dest = "Žilina",
            km = 242,
            legs = listOf(
                frozenLeg(
                    "Ex 601", "TATRAN", "Košice", "Žilina",
                    "05:15", "07:15", 120,
                    fromLat = 48.72, fromLon = 21.27,
                    toLat = 49.22, toLon = 18.74
                )
            ),
            carrierId = "zssk",
            travelClass = "1. trieda",
            priceDisplay = "12,50 EUR"
        )
        val t2 = sampleTicket(
            id = "j2",
            depMs = epoch(2026, 4, 10, 8, 0),
            arrMs = epoch(2026, 4, 10, 10, 45),
            origin = "Žilina",
            dest = "Ostrava hl.n.",
            km = 180,
            legs = listOf(
                frozenLeg(
                    "Ex 142", "OSTRAVAN", "Žilina", "Bohumín",
                    "08:00", "09:45", 105,
                    agencyName = "ČD",
                    fromLat = 49.22, fromLon = 18.74,
                    toLat = 49.90, toLon = 18.35
                ),
                frozenLeg(
                    "Os 3108", "", "Bohumín", "Ostrava hl.n.",
                    "10:35", "10:45", 10,
                    agencyName = "ČD",
                    fromLat = 49.90, fromLon = 18.35,
                    toLat = 49.85, toLon = 18.27
                )
            ),
            carrierId = "cd",
            travelClass = "2. trieda",
            priceDisplay = "350 Kč"
        )
        val t3 = sampleTicket(
            id = "j3",
            depMs = epoch(2026, 5, 5, 22, 40),
            arrMs = epoch(2026, 5, 6, 0, 25),
            origin = "Zvolen osob.st.",
            dest = "Bratislava hl.st.",
            km = 200,
            legs = listOf(
                frozenLeg(
                    "R 815", "", "Zvolen osob.st.", "Bratislava hl.st.",
                    "22:40", "00:25", 105,
                    fromLat = 48.57, fromLon = 19.12,
                    toLat = 48.16, toLon = 17.11
                )
            ),
            carrierId = "zssk",
            travelClass = "2. trieda",
            priceDisplay = "0,00 €",
            tariff = "Bezplatná preprava"
        )

        val stats = CmeliakWrappedEngine.compute(
            tickets = listOf(t1, t2, t3),
            tripGroups = emptyList(),
            graph = null,
            period = WrappedPeriod.GVD_2025_2026,
            neighborCountries = listOf(czechPolygon)
        )

        assertEquals(3, stats.totalJourneys)
        assertNotNull(stats.busiestMonth)
        assertEquals(2026, stats.busiestMonth!!.yearMonth.year)
        assertEquals(4, stats.busiestMonth!!.yearMonth.monthValue)
        assertEquals(2, stats.busiestMonth!!.journeyCount)
        assertEquals(422, stats.busiestMonth!!.distanceKm)

        assertNotNull(stats.recordDay)
        assertEquals(LocalDate.of(2026, 4, 10), stats.recordDay!!.date)
        assertEquals(2, stats.recordDay!!.journeyCount)
        assertEquals(422, stats.recordDay!!.distanceKm)

        assertEquals(TimeOfDayBucket.MORNING, stats.dominantTimeOfDay?.bucket)
        assertEquals("05:15", stats.earliestDeparture?.timeDisplay)
        assertEquals("00:25", stats.latestArrival?.timeDisplay)

        // Unique stations: Košice, Žilina, Bohumín, Ostrava hl.n., Zvolen osob.st., Bratislava hl.st. = 6
        assertEquals(6, stats.uniqueStationsCount)
        assertEquals("Bohumín", stats.geoExtremes?.north?.name)
        assertEquals("Bratislava hl.st.", stats.geoExtremes?.south?.name)
        assertEquals("Bratislava hl.st.", stats.geoExtremes?.west?.name)
        assertEquals("Košice", stats.geoExtremes?.east?.name)

        assertEquals(2, stats.directJourneysCount)
        assertEquals(1, stats.transferJourneysCount)
        assertEquals(1, stats.totalTransfersCount)
        assertEquals("Bohumín", stats.longestLayover?.stationName)
        assertEquals(50, stats.longestLayover?.waitMinutes)

        assertEquals(207, stats.avgJourneyKm)
        assertEquals(110, stats.avgSpeedKmh)

        assertEquals(1, stats.crossBorderJourneysCount)
        assertEquals(listOf("Slovensko", "Česko"), stats.visitedCountries)

        assertEquals(12.50, stats.spending.totalEur, 0.01)
        assertEquals(350.0, stats.spending.totalCzk, 0.01)
        assertEquals(1, stats.spending.freeTicketsCount)
        assertEquals(2, stats.spending.paidTicketsCount)

        assertTrue(stats.trainCategoryBreakdown.any { it.label == "Ex" && it.count == 2 })
        assertTrue(stats.carrierBreakdown.any { it.label == "ZSSK" })
        assertTrue(stats.travelClassBreakdown.any { it.label == "2. trieda" && it.count == 2 })
    }

    @Test
    fun posterLayoutRespectsStoriesSafeZonesCentersShortLayoutsAndCapsAtFourBlocks() {
        assertTrue(WrappedPosterLogic.SAFE_TOP >= 240f)
        assertTrue(WrappedPosterLogic.POSTER_HEIGHT - WrappedPosterLogic.SAFE_BOTTOM >= 250f)

        val combinations = listOf(
            emptyList(),
            listOf(WrappedPosterBlock.SPENDING),
            listOf(WrappedPosterBlock.TIME_AND_PACE, WrappedPosterBlock.RECORDS_AND_WEEKDAYS),
            listOf(
                WrappedPosterBlock.TIME_AND_PACE,
                WrappedPosterBlock.TOP_PLACES_AND_TRAINS,
                WrappedPosterBlock.ROUTE_MAP
            ),
            listOf(
                WrappedPosterBlock.TIME_AND_PACE,
                WrappedPosterBlock.TOP_PLACES_AND_TRAINS,
                WrappedPosterBlock.ROUTE_MAP,
                WrappedPosterBlock.RECORDS_AND_WEEKDAYS
            )
        )

        for (combo in combinations) {
            val plan = WrappedPosterLogic.computeLayout(combo)
            assertTrue("headerTop >= SAFE_TOP", plan.headerTop >= WrappedPosterLogic.SAFE_TOP - 0.01f)
            assertTrue("headerBottom < heroTop", plan.headerBottom < plan.heroTop)
            assertEquals(combo.size, plan.blocks.size)

            var prevBottom = plan.heroBottom
            for ((_, bounds) in plan.blocks) {
                assertTrue("non-overlapping top", bounds.first >= prevBottom + WrappedPosterLogic.SECTION_GAP - 0.01f)
                assertTrue("positive height", bounds.second > bounds.first)
                assertTrue("inside SAFE_BOTTOM", bounds.second <= WrappedPosterLogic.SAFE_BOTTOM + 0.01f)
                prevBottom = bounds.second
            }
            assertTrue("hero fits in safe bottom", plan.heroBottom <= WrappedPosterLogic.SAFE_BOTTOM + 0.01f)
        }

        // Single small block should be vertically centered inside SAFE_TOP..SAFE_BOTTOM
        val centeredPlan = WrappedPosterLogic.computeLayout(listOf(WrappedPosterBlock.SPENDING))
        assertTrue(centeredPlan.headerTop > WrappedPosterLogic.SAFE_TOP + 100f)

        // Default blocks omit personal stats; toggle enforces MAX_SELECTED_BLOCKS = 4 & canonical order
        val t = sampleTicket(
            "t_block",
            epoch(2026, 6, 1, 10, 0),
            epoch(2026, 6, 1, 12, 0),
            "Zvolen", "Žilina", 110,
            listOf(frozenLeg("R 936", "FATRAN", "Zvolen", "Žilina", "10:00", "12:00", 120)),
            priceDisplay = "5,50 €"
        )
        val personal = listOf(PersonalStatEvent("delay:t:0", PersonalStatEventKind.ARRIVAL_DELAY, 20260601, 14))
        val stats = CmeliakWrappedEngine.compute(
            tickets = listOf(t),
            tripGroups = emptyList(),
            graph = null,
            period = WrappedPeriod.GVD_2025_2026,
            personalEvents = personal
        )
        val avail = WrappedPosterLogic.availableBlocks(stats)
        assertTrue(WrappedPosterBlock.PERSONAL_STATS in avail)
        val defaults = WrappedPosterLogic.defaultBlocks(stats)
        assertTrue(WrappedPosterBlock.PERSONAL_STATS !in defaults)

        var chosen = defaults
        chosen = WrappedPosterLogic.toggleBlock(chosen, WrappedPosterBlock.MONTHLY_ACTIVITY, avail)
        assertEquals(4, chosen.size)
        // Adding a 5th block is ignored once at MAX_SELECTED_BLOCKS
        chosen = WrappedPosterLogic.toggleBlock(chosen, WrappedPosterBlock.PERSONAL_STATS, avail)
        assertEquals(4, chosen.size)
        assertTrue(WrappedPosterBlock.PERSONAL_STATS !in chosen)
        // Canonical order matches WrappedPosterBlock.entries
        assertEquals(WrappedPosterBlock.entries.filter { it in chosen }, chosen)
        // Removing an existing block and adding PERSONAL_STATS succeeds
        chosen = WrappedPosterLogic.toggleBlock(chosen, chosen.first(), avail)
        chosen = WrappedPosterLogic.toggleBlock(chosen, WrappedPosterBlock.PERSONAL_STATS, avail)
        assertTrue(WrappedPosterBlock.PERSONAL_STATS in chosen)
    }

    @Test
    fun posterThemesAchieveWcagAaContrastOnCardsAndZsskRed() {
        for (theme in WrappedPosterTheme.entries) {
            val cardSurface = WrappedPosterLogic.blendOverOpaque(theme.cardFill, theme.bgMid)
            val primaryRatio = WrappedPosterLogic.contrastRatio(theme.textPrimary, cardSurface)
            val mutedRatio = WrappedPosterLogic.contrastRatio(theme.textMuted, cardSurface)
            val accentTextRatio = WrappedPosterLogic.contrastRatio(theme.accentText, cardSurface)

            assertTrue("${theme.label} textPrimary contrast=$primaryRatio", primaryRatio >= 4.5)
            assertTrue("${theme.label} textMuted contrast=$mutedRatio", mutedRatio >= 4.5)
            assertTrue("${theme.label} accentText contrast=$accentTextRatio", accentTextRatio >= 4.5)
        }
    }

    @Test
    fun wrappedGradientMaintainsContrastAcrossBrightDynamicStopsInDarkAndLightMode() {
        val darkSpec = WrappedGradientLogic.resolve(
            primaryContainerArgb = 0xFF2F4C67.toInt(),
            tertiaryContainerArgb = 0xFFD8C8FF.toInt(),
            isDark = true
        )
        assertTrue(darkSpec.startArgb != darkSpec.endArgb)
        assertTrue(WrappedPosterLogic.contrastRatio(darkSpec.primaryTextArgb, darkSpec.startArgb) >= 7.0)
        assertTrue(WrappedPosterLogic.contrastRatio(darkSpec.primaryTextArgb, darkSpec.endArgb) >= 7.0)
        assertTrue(WrappedPosterLogic.contrastRatio(darkSpec.secondaryTextArgb, darkSpec.startArgb) >= 5.0)
        assertTrue(WrappedPosterLogic.contrastRatio(darkSpec.secondaryTextArgb, darkSpec.endArgb) >= 5.0)

        val lightSpec = WrappedGradientLogic.resolve(
            primaryContainerArgb = 0xFF1B4332.toInt(),
            tertiaryContainerArgb = 0xFFCBD9FF.toInt(),
            isDark = false
        )
        assertTrue(lightSpec.startArgb != lightSpec.endArgb)
        assertTrue(WrappedPosterLogic.contrastRatio(lightSpec.primaryTextArgb, lightSpec.startArgb) >= 7.0)
        assertTrue(WrappedPosterLogic.contrastRatio(lightSpec.primaryTextArgb, lightSpec.endArgb) >= 7.0)
        assertTrue(WrappedPosterLogic.contrastRatio(lightSpec.secondaryTextArgb, lightSpec.startArgb) >= 5.0)
        assertTrue(WrappedPosterLogic.contrastRatio(lightSpec.secondaryTextArgb, lightSpec.endArgb) >= 5.0)
    }

    @Test
    fun computesEnglishLabelsCountriesAndClassesWhenWrappedStringsEnPassed() {
        val czechPolygon = CountryPolygon(
            code = "CZ",
            name = "Česko",
            rings = listOf(
                listOf(17.5 to 49.6, 19.0 to 49.6, 19.0 to 50.2, 17.5 to 50.2, 17.5 to 49.6)
            )
        )
        val t1 = sampleTicket(
            id = "en1",
            depMs = epoch(2026, 4, 10, 8, 0),
            arrMs = epoch(2026, 4, 10, 10, 0),
            origin = "Žilina",
            dest = "Ostrava hl.n.",
            km = 180,
            legs = listOf(
                frozenLeg(
                    "Ex 142", "", "Žilina", "Ostrava hl.n.",
                    "08:00", "10:00", 120,
                    agencyName = "ČD",
                    fromLat = 49.22, fromLon = 18.74,
                    toLat = 49.85, toLon = 18.27
                )
            ),
            carrierId = "cd",
            travelClass = "1. trieda"
        )
        val t2 = sampleTicket(
            id = "en2",
            depMs = epoch(2026, 4, 17, 14, 0),
            arrMs = epoch(2026, 4, 17, 15, 0),
            origin = "Zvolen",
            dest = "Banská Bystrica",
            km = 22,
            legs = listOf(frozenLeg("R 936", "", "Zvolen", "Banská Bystrica", "14:00", "15:00", 60)),
            carrierId = "zssk",
            travelClass = "2. trieda"
        )

        val stats = CmeliakWrappedEngine.compute(
            tickets = listOf(t1, t2),
            tripGroups = emptyList(),
            graph = null,
            period = WrappedPeriod.GVD_2025_2026,
            neighborCountries = listOf(czechPolygon),
            strings = WrappedStrings.EN
        )

        assertEquals(listOf("Slovakia", "Czechia"), stats.visitedCountries)
        assertEquals("Friday", stats.busiestWeekday?.fullLabel)
        assertEquals("Fri", stats.busiestWeekday?.shortLabel)
        assertEquals("April 2026", stats.busiestMonth?.fullLabel)
        assertTrue(stats.travelClassBreakdown.any { it.label == "1st class" && it.count == 1 })
        assertTrue(stats.travelClassBreakdown.any { it.label == "2nd class" && it.count == 1 })
    }

    @Test
    fun excludesBreaksOver90MinAndReturnTurnaroundsFromWaitingAndTransfers() {
        // 1) Merged day commute with 6 h work gap: 06:30->08:30 (120m) + 14:30->16:30 (120m)
        val outMorning = sampleTicket(
            "w1",
            epoch(2026, 5, 10, 6, 30),
            epoch(2026, 5, 10, 8, 30),
            "Žilina", "Bratislava hl.st.", 200,
            listOf(frozenLeg("Ex 654", "", "Žilina", "Bratislava hl.st.", "06:30", "08:30", 120))
        )
        val backEvening = sampleTicket(
            "w2",
            epoch(2026, 5, 10, 14, 30),
            epoch(2026, 5, 10, 16, 30),
            "Bratislava hl.st.", "Žilina", 200,
            listOf(frozenLeg("Ex 627", "", "Bratislava hl.st.", "Žilina", "14:30", "16:30", 120))
        )
        val groupWork = ResolvedTripGroup(
            group = TicketTripGroup("g_work", listOf("w1", "w2"), 1L),
            tickets = listOf(outMorning, backEvening),
            layoverMinutesBetweenTickets = listOf(360)
        )

        // 2) Short return trip (45 min turnaround) ZA -> BB and BB -> ZA
        val shortOut = sampleTicket(
            "r1",
            epoch(2026, 5, 12, 9, 0),
            epoch(2026, 5, 12, 10, 0),
            "Žilina", "Banská Bystrica", 90,
            listOf(frozenLeg("R 933", "", "Žilina", "Banská Bystrica", "09:00", "10:00", 60))
        )
        val shortBack = sampleTicket(
            "r2",
            epoch(2026, 5, 12, 10, 45),
            epoch(2026, 5, 12, 11, 45),
            "Banská Bystrica", "Žilina", 90,
            listOf(frozenLeg("R 934", "", "Banská Bystrica", "Žilina", "10:45", "11:45", 60))
        )
        val groupReturn = ResolvedTripGroup(
            group = TicketTripGroup("g_ret", listOf("r1", "r2"), 2L),
            tickets = listOf(shortOut, shortBack),
            layoverMinutesBetweenTickets = listOf(45)
        )

        // 3) Merged continuation with a 95 min break (>= 90 min threshold -> treated as Break, not Wait)
        val contA = sampleTicket(
            "b1",
            epoch(2026, 5, 14, 10, 0),
            epoch(2026, 5, 14, 11, 0),
            "Žilina", "Vrútky", 20,
            listOf(frozenLeg("Os 3411", "", "Žilina", "Vrútky", "10:00", "11:00", 60))
        )
        val contB = sampleTicket(
            "b2",
            epoch(2026, 5, 14, 12, 35),
            epoch(2026, 5, 14, 13, 35),
            "Vrútky", "Košice", 220,
            listOf(frozenLeg("Ex 605", "", "Vrútky", "Košice", "12:35", "13:35", 60))
        )
        val groupBreak95 = ResolvedTripGroup(
            group = TicketTripGroup("g_95", listOf("b1", "b2"), 3L),
            tickets = listOf(contA, contB),
            layoverMinutesBetweenTickets = listOf(95)
        )

        val stats = CmeliakWrappedEngine.compute(
            tickets = listOf(outMorning, backEvening, shortOut, shortBack, contA, contB),
            tripGroups = listOf(groupWork, groupReturn, groupBreak95),
            graph = null,
            period = WrappedPeriod.GVD_2025_2026
        )

        assertEquals(0, stats.waitingMinutes)
        assertEquals(null, stats.longestLayover)
        assertEquals(0, stats.totalTransfersCount)
        assertEquals(3, stats.directJourneysCount)
        assertEquals(480, stats.onTrainMinutes)
        assertEquals(480, stats.totalTravelMinutes)
    }
}

package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.trip.Carrier
import sk.cmeliak.app.ui.ItineraryBuilder
import sk.cmeliak.app.ui.ItineraryLegModel
import sk.cmeliak.app.ui.ItineraryModel
import sk.cmeliak.app.ui.ItineraryStopPoint
import java.time.LocalDate

class RouteOverrideEngineTest {

    private fun sampleModel(): ItineraryModel {
        val leg1Stops = listOf(
            ItineraryStopPoint("Lučenec", "13:00", "13:00", 48.33, 19.67, true, true, false),
            ItineraryStopPoint("Detva", "13:30", "13:31", 48.55, 19.42, true, false, false),
            ItineraryStopPoint("Zvolen os.st.", "13:55", "13:55", 48.57, 19.12, true, false, true)
        )
        val leg2Stops = listOf(
            ItineraryStopPoint("Zvolen os.st.", "14:10", "14:10", 48.57, 19.12, true, true, false),
            ItineraryStopPoint("Sliač", "14:20", "14:21", 48.61, 19.14, true, false, false),
            ItineraryStopPoint("Banská Bystrica", "14:35", "14:35", 48.73, 19.15, true, false, true)
        )
        return ItineraryModel(
            routeTitle = "Lučenec – Banská Bystrica",
            dateDisplay = "01.06.2026",
            summaryLeft = "1× prestup",
            summaryRight = "13:00 → 14:35",
            legs = listOf(
                ItineraryLegModel("R 916", "Gemeran", "ZSSK", "Lučenec", "Zvolen os.st.", "13:00", "13:55", 55, "", "Zvolen os.st.", leg1Stops, 15, Carrier.ZSSK),
                ItineraryLegModel("Os 7320", "", "ZSSK", "Zvolen os.st.", "Banská Bystrica", "14:10", "14:35", 25, "", "Banská Bystrica", leg2Stops, null, Carrier.ZSSK)
            ),
            tripDate = LocalDate.of(2026, 6, 1)
        )
    }

    @Test
    fun shortensLegStopsAndDisablesOverlappingLeg() {
        val base = sampleModel()
        val ov = TripRouteOverride(
            routeKey = "t1|t2",
            legOverrides = listOf(
                LegRouteOverride(legIndex = 0, enabled = true, customBoardStopName = "Detva", customAlightStopName = "Zvolen os.st."),
                LegRouteOverride(legIndex = 1, enabled = false)
            )
        )
        val result = RouteOverrideEngine.applyOverrides(base, ov, null)
        assertEquals(1, result.legs.size)
        assertEquals("Detva", result.legs[0].fromName)
        assertEquals("Zvolen os.st.", result.legs[0].toName)
        assertEquals("13:31", result.legs[0].depTime)
        assertEquals("13:55", result.legs[0].arrTime)
        assertEquals("Detva – Zvolen os.st.", result.routeTitle)
    }

    @Test
    fun replacesLegWithAlternativeTrainWithoutModifyingBase() {
        val base = sampleModel()
        val ov = TripRouteOverride(
            routeKey = "t1|t2",
            legOverrides = listOf(
                LegRouteOverride(legIndex = 0, enabled = true),
                LegRouteOverride(
                    legIndex = 1,
                    enabled = true,
                    replacementTrainCode = "R 935",
                    replacementFromName = "Zvolen os.st.",
                    replacementToName = "Banská Bystrica",
                    replacementDepTime = "14:40",
                    replacementArrTime = "15:02"
                )
            )
        )
        val result = RouteOverrideEngine.applyOverrides(base, ov, null)
        assertEquals(2, result.legs.size)
        assertEquals("R 935", result.legs[1].trainCode)
        assertEquals("14:40", result.legs[1].depTime)
        assertEquals("15:02", result.legs[1].arrTime)
        assertEquals(45, result.legs[0].transferWaitMinutesAfter)
        assertEquals("Os 7320", base.legs[1].trainCode)
    }

    @Test
    fun detectsDuplicateRouteOverlapBetweenTickets() {
        val t1 = StoredTicket(
            id = "1",
            title = "Lučenec → Zvolen",
            matrixSize = 10,
            matrixBitsBase64 = "AA==",
            addedAtMillis = 1L,
            origin = "Lučenec",
            destination = "Zvolen",
            trainsSummary = "R 916"
        )
        val t2 = StoredTicket(
            id = "2",
            title = "Lučenec → Zvolen",
            matrixSize = 10,
            matrixBitsBase64 = "AA==",
            addedAtMillis = 2L,
            origin = "Lučenec",
            destination = "Zvolen",
            trainsSummary = "R 918"
        )
        val overlap = RouteOverrideEngine.detectOverlap(listOf(t1, t2), null)
        assertNotNull(overlap)
    }

    @Test
    fun ignoresSameDayRoundTripWithSharedCorridorStops() {
        val zaBaStops = listOf(
            FrozenStopPoint("Žilina", "06:32", "06:32", 49.22, 18.74, true, true, false),
            FrozenStopPoint("Považská Bystrica", "06:49", "06:50", 49.12, 18.45, true, false, false),
            FrozenStopPoint("Trenčín", "07:19", "07:20", 48.89, 18.04, true, false, false),
            FrozenStopPoint("Bratislava hl.st.", "08:44", "08:44", 48.16, 17.11, true, false, true)
        )
        val baZaStops = listOf(
            FrozenStopPoint("Bratislava hl.st.", "16:16", "16:16", 48.16, 17.11, true, true, false),
            FrozenStopPoint("Trenčín", "17:40", "17:41", 48.89, 18.04, true, false, false),
            FrozenStopPoint("Považská Bystrica", "18:08", "18:09", 49.12, 18.45, true, false, false),
            FrozenStopPoint("Žilina", "18:27", "18:27", 49.22, 18.74, true, false, true)
        )
        val outbound = StoredTicket(
            id = "out",
            title = "Žilina → Bratislava hl.st.",
            matrixSize = 10,
            matrixBitsBase64 = "AA==",
            addedAtMillis = 1L,
            origin = "Žilina",
            destination = "Bratislava hl.st.",
            trainsSummary = "Ex 654",
            frozenRoute = FrozenTicketRouteSnapshot(
                feedVersion = "test",
                frozenAtMillis = 1L,
                estimatedKm = 200,
                legs = listOf(
                    FrozenTicketLeg(
                        "Ex 654", "", "ZSSK", "Žilina", "Bratislava hl.st.",
                        "06:32", "08:44", 132, "", "Bratislava hl.st.", zaBaStops
                    )
                )
            )
        )
        val inbound = StoredTicket(
            id = "in",
            title = "Bratislava hl.st. → Žilina",
            matrixSize = 10,
            matrixBitsBase64 = "AA==",
            addedAtMillis = 2L,
            origin = "Bratislava hl.st.",
            destination = "Žilina",
            trainsSummary = "Ex 627",
            frozenRoute = FrozenTicketRouteSnapshot(
                feedVersion = "test",
                frozenAtMillis = 2L,
                estimatedKm = 200,
                legs = listOf(
                    FrozenTicketLeg(
                        "Ex 627", "", "ZSSK", "Bratislava hl.st.", "Žilina",
                        "16:16", "18:27", 131, "", "Žilina", baZaStops
                    )
                )
            )
        )
        assertNull(RouteOverrideEngine.detectOverlap(listOf(outbound, inbound), null))
    }

    @Test
    fun ignoresSameDirectionTripsSeparatedByBreakButFlagsCloseDuplicate() {
        val morningStops = listOf(
            FrozenStopPoint("Žilina", "06:32", "06:32", 49.22, 18.74, true, true, false),
            FrozenStopPoint("Považská Bystrica", "06:49", "06:50", 49.12, 18.45, true, false, false),
            FrozenStopPoint("Bratislava hl.st.", "08:44", "08:44", 48.16, 17.11, true, false, true)
        )
        val afternoonStops = listOf(
            FrozenStopPoint("Žilina", "16:16", "16:16", 49.22, 18.74, true, true, false),
            FrozenStopPoint("Považská Bystrica", "16:33", "16:34", 49.12, 18.45, true, false, false),
            FrozenStopPoint("Bratislava hl.st.", "18:27", "18:27", 48.16, 17.11, true, false, true)
        )
        val closeDuplicateStops = listOf(
            FrozenStopPoint("Žilina", "07:00", "07:00", 49.22, 18.74, true, true, false),
            FrozenStopPoint("Považská Bystrica", "07:17", "07:18", 49.12, 18.45, true, false, false),
            FrozenStopPoint("Bratislava hl.st.", "09:12", "09:12", 48.16, 17.11, true, false, true)
        )

        fun mkTicket(id: String, code: String, dep: String, arr: String, stops: List<FrozenStopPoint>) = StoredTicket(
            id = id,
            title = "Žilina → Bratislava hl.st.",
            matrixSize = 10,
            matrixBitsBase64 = "AA==",
            addedAtMillis = 1L,
            origin = "Žilina",
            destination = "Bratislava hl.st.",
            trainsSummary = code,
            frozenRoute = FrozenTicketRouteSnapshot(
                feedVersion = "test",
                frozenAtMillis = 1L,
                estimatedKm = 200,
                legs = listOf(
                    FrozenTicketLeg(code, "", "ZSSK", "Žilina", "Bratislava hl.st.", dep, arr, 132, "", "Bratislava hl.st.", stops)
                )
            )
        )

        val tMorning = mkTicket("m", "Ex 654", "06:32", "08:44", morningStops)
        val tAfternoon = mkTicket("a", "Ex 664", "16:16", "18:27", afternoonStops)
        val tClose = mkTicket("c", "Ex 656", "07:00", "09:12", closeDuplicateStops)

        assertNull(RouteOverrideEngine.detectOverlap(listOf(tMorning, tAfternoon), null))
        assertNotNull(RouteOverrideEngine.detectOverlap(listOf(tMorning, tClose), null))
    }

    @Test
    fun detectsBreakBetweenTicketsByThresholdOrReturnTrip() {
        fun ticket(id: String, origin: String, destination: String) = StoredTicket(
            id = id,
            title = "$origin → $destination",
            matrixSize = 10,
            matrixBitsBase64 = "AA==",
            addedAtMillis = 1L,
            origin = origin,
            destination = destination
        )

        val legOut = ticket("1", "Žilina", "Bratislava hl.st.")
        val legContinue = ticket("2", "Bratislava hl.st.", "Wien Hbf")
        val legReturn = ticket("3", "Bratislava hl.", "Žilina")
        val legSuburbanReturn = ticket("4", "Bratislava-Vinohrady", "Žilina")

        assertFalse(ItineraryBuilder.isBreakBetweenTickets(legOut, legContinue, 89))
        assertTrue(ItineraryBuilder.isBreakBetweenTickets(legOut, legContinue, 90))
        assertTrue(ItineraryBuilder.isBreakBetweenTickets(legOut, legReturn, 45))
        assertTrue(ItineraryBuilder.isBreakBetweenTickets(legOut, legReturn, null))
        assertFalse(ItineraryBuilder.isBreakBetweenTickets(legOut, legSuburbanReturn, 45))
    }

    @Test
    fun buildsCompactPreviewMatchingEditedMultiLegGroup() {
        val baseModel = ItineraryModel(
            routeTitle = "Lučenec – Žilina",
            dateDisplay = "29. 11. 2026",
            summaryLeft = "3× prestup",
            summaryRight = "13:47 → 18:01",
            legs = listOf(
                ItineraryLegModel(
                    trainCode = "R 916",
                    trainName = "GEMERAN",
                    agencyName = "ZSSK",
                    fromName = "Lučenec",
                    toName = "Zvolen osob.st.",
                    depTime = "13:47",
                    arrTime = "14:30",
                    durationMinutes = 43,
                    subtitleInfo = "",
                    finalTerminal = "Zvolen osob.st.",
                    allStops = emptyList(),
                    transferWaitMinutesAfter = 5,
                    carrier = Carrier.ZSSK
                ),
                ItineraryLegModel(
                    trainCode = "Os 7320",
                    trainName = "",
                    agencyName = "ZSSK",
                    fromName = "Zvolen osob.st.",
                    toName = "Zvolen mesto",
                    depTime = "14:35",
                    arrTime = "14:37",
                    durationMinutes = 2,
                    subtitleInfo = "",
                    finalTerminal = "Zvolen mesto",
                    allStops = emptyList(),
                    transferWaitMinutesAfter = 29,
                    carrier = Carrier.ZSSK
                ),
                ItineraryLegModel(
                    trainCode = "R 837",
                    trainName = "URPÍN",
                    agencyName = "ZSSK",
                    fromName = "Zvolen osob.st.",
                    toName = "Zvolen mesto",
                    depTime = "15:06",
                    arrTime = "15:09",
                    durationMinutes = 3,
                    subtitleInfo = "",
                    finalTerminal = "Zvolen mesto",
                    allStops = emptyList(),
                    transferWaitMinutesAfter = 60,
                    carrier = Carrier.ZSSK
                ),
                ItineraryLegModel(
                    trainCode = "R 942",
                    trainName = "FATRAN",
                    agencyName = "ZSSK",
                    fromName = "Zvolen mesto",
                    toName = "Žilina",
                    depTime = "16:09",
                    arrTime = "18:01",
                    durationMinutes = 112,
                    subtitleInfo = "",
                    finalTerminal = "Žilina",
                    allStops = emptyList(),
                    transferWaitMinutesAfter = null,
                    carrier = Carrier.ZSSK
                )
            ),
            tripDate = LocalDate.of(2026, 11, 29)
        )
        val override = TripRouteOverride(
            routeKey = "t1|t2|t3",
            legOverrides = listOf(
                LegRouteOverride(legIndex = 0, enabled = true),
                LegRouteOverride(legIndex = 1, enabled = false),
                LegRouteOverride(legIndex = 2, enabled = true),
                LegRouteOverride(legIndex = 3, enabled = true)
            )
        )

        val applied = RouteOverrideEngine.applyOverrides(baseModel, override, null)
        val preview = RouteOverrideEngine.buildCompactPreview(applied)

        assertNotNull(preview)
        preview!!
        assertEquals("Lučenec", preview.origin)
        assertEquals("Žilina", preview.destination)
        assertEquals(listOf("Zvolen osob.st.", "Zvolen mesto"), preview.viaHubs)
        assertEquals(listOf("R 916", "R 837", "R 942"), preview.legs.map { it.trainCode })
        assertEquals("Zvolen osob.st.", preview.legs[0].toName)
        assertEquals(36, preview.legs[0].waitMinutesAfter)
        assertFalse(preview.legs[0].isBreakAfter)
        assertEquals(60, preview.legs[1].waitMinutesAfter)
        assertFalse(preview.legs[1].isBreakAfter)
        assertEquals("29. 11. 2026 13:47", preview.firstDepartureDisplay)

        val resolved = ResolvedTripGroup(
            group = TicketTripGroup("g1", listOf("t1", "t2", "t3"), 1L),
            tickets = emptyList(),
            overridePreview = preview
        )
        assertEquals("Lučenec → Žilina", resolved.combinedTitle)
        assertEquals("cez Zvolen osob.st., Zvolen mesto", resolved.viaHubsSummary)
    }
}

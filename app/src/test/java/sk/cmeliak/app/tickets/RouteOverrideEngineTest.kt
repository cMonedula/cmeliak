package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import sk.cmeliak.app.trip.Carrier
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
}

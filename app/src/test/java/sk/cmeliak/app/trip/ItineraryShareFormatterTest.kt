package sk.cmeliak.app.trip

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.ui.ItineraryLegModel
import sk.cmeliak.app.ui.ItineraryModel
import java.time.LocalDate

class ItineraryShareFormatterTest {

    private fun sampleModel() = ItineraryModel(
        routeTitle = "Žilina → Košice",
        dateDisplay = "18. 12. 2026",
        summaryLeft = "4 h 10 min • 242 km",
        summaryRight = "1× prestup",
        legs = listOf(
            ItineraryLegModel(
                trainCode = "R 933",
                trainName = "Fatran",
                agencyName = "ZSSK",
                fromName = "Žilina",
                toName = "Vrútky",
                depTime = "07:50",
                arrTime = "08:11",
                durationMinutes = 21,
                subtitleInfo = "",
                finalTerminal = "Banská Bystrica",
                allStops = emptyList(),
                transferWaitMinutesAfter = 14
            ),
            ItineraryLegModel(
                trainCode = "Ex 605",
                trainName = "Tatran",
                agencyName = "ZSSK",
                fromName = "Vrútky",
                toName = "Košice",
                depTime = "08:25",
                arrTime = "12:00",
                durationMinutes = 215,
                subtitleInfo = "2. tr.",
                finalTerminal = "Košice",
                allStops = emptyList()
            )
        ),
        tripDate = LocalDate.of(2026, 12, 18)
    )

    @Test
    fun formatsCompactDetailedAndMarkdownWithoutEmdashes() {
        val model = sampleModel()

        val compact = ItineraryShareFormatter.format(model, ItineraryShareFormat.COMPACT, delayMinutes = 0)
        assertTrue(compact.contains("Žilina → Košice (18. 12. 2026)"))
        assertTrue(compact.contains("07:50 → 12:00"))
        assertTrue(compact.contains("R 933 → Ex 605"))
        assertFalse(compact.contains('—'))

        val detailed = ItineraryShareFormatter.format(model, ItineraryShareFormat.DETAILED, delayMinutes = 12)
        assertTrue(detailed.contains("1. R 933 Fatran (ZSSK)"))
        assertTrue(detailed.contains("Prestup v stanici Vrútky: 14 min"))
        assertTrue(detailed.contains("+12 min meškanie"))
        assertFalse(detailed.contains('—'))

        val markdown = ItineraryShareFormatter.format(model, ItineraryShareFormat.MARKDOWN, delayMinutes = 5)
        assertTrue(markdown.startsWith("### Žilina → Košice"))
        assertTrue(markdown.contains("- **R 933** Fatran (ZSSK)"))
        assertTrue(markdown.contains("*Prestup v stanici Vrútky: 14 min*"))
        assertTrue(markdown.contains("+5 min meškanie"))
        assertFalse(markdown.contains('—'))
    }

    @Test
    fun validatesCoordinatesForStationNavigation() {
        assertTrue(StationNavigationHelper.hasValidCoordinates(49.2231, 18.7394))
        assertFalse(StationNavigationHelper.hasValidCoordinates(0.0, 0.0))
        assertFalse(StationNavigationHelper.hasValidCoordinates(Double.NaN, 18.7))
        assertFalse(StationNavigationHelper.hasValidCoordinates(95.0, 18.7))
        assertTrue(
            StationNavigationHelper.buildOsmFallbackUrl(49.2231, 18.7394)
                .contains("49.223100")
        )
    }

    @Test
    fun formatsEnglishOutputWhenEnglishStringsProvided() {
        val enStrings = ItineraryShareStrings(
            delaySuffix = { d -> "+$d min delay" },
            trainsPrefix = "Trains: ",
            transferWait = { st, w -> "Transfer at $st: $w min" },
            transferPlain = { st -> "Transfer at $st" },
            currentDelay = { d -> "Current delay: +$d min" },
            summaryLabel = "Summary:",
            durationHm = { h, m -> "$h h $m min" },
            durationM = { m -> "$m min" }
        )
        val model = sampleModel()
        val compact = ItineraryShareFormatter.format(model, ItineraryShareFormat.COMPACT, delayMinutes = 10, strings = enStrings)
        assertTrue(compact.contains("Trains: R 933 → Ex 605"))
        assertTrue(compact.contains("+10 min delay"))

        val detailed = ItineraryShareFormatter.format(model, ItineraryShareFormat.DETAILED, delayMinutes = 12, strings = enStrings)
        assertTrue(detailed.contains("Transfer at Vrútky: 14 min"))
        assertTrue(detailed.contains("Current delay: +12 min"))

        val markdown = ItineraryShareFormatter.format(model, ItineraryShareFormat.MARKDOWN, delayMinutes = 5, strings = enStrings)
        assertTrue(markdown.contains("**Summary:**"))
        assertTrue(markdown.contains("*Transfer at Vrútky: 14 min*"))
        assertTrue(markdown.contains("+5 min delay"))
    }
}

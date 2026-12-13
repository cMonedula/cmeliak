package sk.cmeliak.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.gtfs.IntermediateStop
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.RouteInfo
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.TripInfo
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.tickets.FrozenStopPoint
import sk.cmeliak.app.tickets.FrozenTicketLeg
import sk.cmeliak.app.tickets.FrozenTicketRouteSnapshot
import sk.cmeliak.app.tickets.StoredTicket
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class PlannedClosuresTest {

    private val skZone = ZoneId.of("Europe/Bratislava")

    @Test
    fun parsesPlannedClosuresJsonAndFormatsSchedule() {
        val json = """
            {
              "schemaVersion": 1,
              "items": [
                {
                  "id": "zsr:1048:sabinov-velky-saris:2026-12-08:465",
                  "carrier": "ŽSR Plán výluk",
                  "severity": "NAD",
                  "planned": true,
                  "minorTrackWork": false,
                  "text": "Plánovaná výluka Sabinov - Veľký Šariš (8. 12. 2026, 07:45 - 13:10). Náhradná autobusová doprava (NAD).",
                  "endpoints": ["Sabinov", "Veľký Šariš"],
                  "windows": [{"date": "2026-12-08", "startMin": 465, "endMin": 790}],
                  "validFromMs": 1796712300000,
                  "validUntilMs": 1796731800000,
                  "trains": [],
                  "epochMs": 1796600000000,
                  "link": "https://www.zsr.sk/files/povolene-50.pdf"
                },
                {
                  "id": "zsr:10125:svit-poprad-tatry:2026-12-08:450",
                  "carrier": "ŽSR Plán výluk",
                  "severity": "INFO",
                  "planned": true,
                  "minorTrackWork": true,
                  "text": "Plánovaná výluka Svit - Poprad-Tatry (8. 12. 2026, 07:30 - 12:30). Práce na trati bez NAD.",
                  "endpoints": ["Svit", "Poprad-Tatry"],
                  "windows": [{"date": "2026-12-08", "startMin": 450, "endMin": 750}],
                  "validFromMs": 1796711400000,
                  "validUntilMs": 1796729400000,
                  "trains": [],
                  "epochMs": 1796600000000,
                  "link": "https://www.zsr.sk/files/povolene-50.pdf"
                }
              ]
            }
        """.trimIndent()

        val parsed = DisruptionParser.parsePayload(json, DisruptionSourceSlot.ZSR_PLANNED)
        assertEquals(2, parsed.size)

        val nadItem = parsed[0]
        assertTrue(nadItem.isPlannedClosure)
        assertFalse(nadItem.isMinorTrackWork)
        assertEquals("Plánovaná výluka (NAD)", nadItem.shortBadge())
        assertEquals(listOf("Sabinov", "Veľký Šariš"), nadItem.affectedEndpoints)
        assertEquals(1, nadItem.activeWindows.size)

        val sched = formatDisruptionScheduleOrTimestampSk(nadItem)
        assertEquals("8. 12. 2026 • 07:45 – 13:10", sched)
        assertFalse(sched.contains('—'))

        val minorItem = parsed[1]
        assertTrue(minorItem.isPlannedClosure)
        assertTrue(minorItem.isMinorTrackWork)
        assertEquals("Práce na jednej koľaji", minorItem.shortBadge())

        // Cross-year all-day closure omits 00:00 - 24:00 and shows full end year from validUntilEpochMs.
        val validFromCross = LocalDateTime.of(2026, 12, 13, 0, 0).atZone(skZone).toInstant().toEpochMilli()
        val validUntilCross = LocalDateTime.of(2027, 12, 11, 23, 59).atZone(skZone).toInstant().toEpochMilli()
        val plannedInfo = TrainDisruption(
            id = "zssk:kuty-skalica",
            text = "Plánovaná výluka Kúty - Skalica na Slovensku (13. 12. 2026 - 11. 12. 2027). " +
                "NÁSTUP A VÝSTUP NA OPAČNEJ STRANE Kúty - Skalica 13. 12. – 11. 12. 2027 " +
                "Pre spoľahlivejšiu a bezpečnejšiu dopravu bude na trati Kúty - Skalica prebiehať úprava infraštruktúry. " +
                "V dôsledku výlukových prác sa bude na železničnej stanici: · Gbely v čase od 08:00 hod. nastupovať na opačnej strane.",
            publishedEpochMs = validFromCross,
            trainNumbers = setOf("2401"),
            trainLabels = listOf("OS 2401"),
            delayMinutes = null,
            severity = DisruptionSeverity.INFO,
            sourceId = DisruptionSourceSlot.ZSR_PLANNED.id,
            sourceLabel = DisruptionSourceSlot.ZSR_PLANNED.label,
            isPlannedClosure = true,
            isMinorTrackWork = false,
            affectedEndpoints = listOf("Kúty", "Skalica na Slovensku"),
            activeWindows = listOf(
                PlannedClosureWindow("2026-12-13", 0, 1440),
                PlannedClosureWindow("2027-02-10", 0, 1440)
            ),
            validFromEpochMs = validFromCross,
            validUntilEpochMs = validUntilCross
        )
        assertEquals("Plánovaná výluka", plannedInfo.shortBadge())
        assertEquals("13. 12. 2026 – 11. 12. 2027", formatDisruptionScheduleOrTimestampSk(plannedInfo))
        assertEquals("Os 2401", formatTrainLabelForDisplay("OS 2401"))
        assertEquals("EC 184", formatTrainLabelForDisplay("EC 184"))

        val cleanBody = formatDisruptionBodyForDisplay(plannedInfo, includeSectionPrefix = false)
        assertFalse(cleanBody.startsWith("Plánovaná výluka"))
        assertFalse(cleanBody.contains("Pre spoľahlivejšiu"))
        assertFalse(cleanBody.contains("hod."))
        assertEquals(
            "V dôsledku výlukových prác sa bude na železničnej stanici Gbely v čase od 08:00 nastupovať na opačnej strane.",
            cleanBody
        )
    }

    @Test
    fun matchesJourneyAndTicketOnlyWhenDateAndTimeWindowOverlap() {
        // Published 3 days earlier: live 6h cutoff must NOT drop planned closures.
        val closureDay = LocalDate.of(2026, 12, 18)
        val publishedMs = LocalDateTime.of(2026, 12, 10, 16, 30).atZone(skZone).toInstant().toEpochMilli()
        val nowMs = LocalDateTime.of(2026, 12, 14, 9, 0).atZone(skZone).toInstant().toEpochMilli()

        val planned = TrainDisruption(
            id = "zsr:1048:sabinov-velky-saris:2026-12-18",
            text = "Plánovaná výluka Sabinov - Veľký Šariš (18. 12. 2026, 07:45 - 13:10). Náhradná autobusová doprava (NAD).",
            publishedEpochMs = publishedMs,
            trainNumbers = emptySet(),
            trainLabels = emptyList(),
            delayMinutes = null,
            severity = DisruptionSeverity.NAD,
            sourceId = DisruptionSourceSlot.ZSR_PLANNED.id,
            sourceLabel = DisruptionSourceSlot.ZSR_PLANNED.label,
            isPlannedClosure = true,
            isMinorTrackWork = false,
            affectedEndpoints = listOf("Sabinov", "Veľký Šariš"),
            activeWindows = listOf(PlannedClosureWindow("2026-12-18", startMin = 465, endMin = 790))
        )

        val lipany = Stop(0, "LI", "Lipany", normalizeSk("Lipany"), 49.15, 20.96)
        val sabinov = Stop(1, "SB", "Sabinov", normalizeSk("Sabinov"), 49.10, 21.10)
        val velkySaris = Stop(2, "VS", "Veľký Šariš", normalizeSk("Veľký Šariš"), 49.04, 21.20)
        val presov = Stop(3, "PO", "Prešov", normalizeSk("Prešov"), 48.99, 21.24)
        val route = RouteInfo("r1", "ZSSK", "ZSSK", "Os 8712", "Os 8712", "", "", "")
        val trip = TripInfo(0, "t1", route, "DAILY", "Prešov", "8712")

        fun makeJourney(d: LocalDate, depHour: Int, arrHour: Int) = Journey(
            date = d,
            legs = listOf(
                JourneyLeg.TrainLeg(
                    trip = trip,
                    fromStop = lipany,
                    toStop = presov,
                    depSec = depHour * 3600,
                    arrSec = arrHour * 3600,
                    intermediateStops = listOf(
                        IntermediateStop(sabinov, depHour * 3600 + 900, depHour * 3600 + 900),
                        IntermediateStop(velkySaris, depHour * 3600 + 1800, depHour * 3600 + 1800)
                    )
                )
            )
        )

        // Matching date + overlapping morning window (08:00 - 09:00 vs 07:45 - 13:10)
        assertEquals(1, DisruptionMatcher.matchForJourney(makeJourney(closureDay, 8, 9), listOf(planned), nowMs).size)

        // Matching date but evening train outside closure hours (16:00 - 17:00)
        assertTrue(DisruptionMatcher.matchForJourney(makeJourney(closureDay, 16, 17), listOf(planned), nowMs).isEmpty())

        // Non-matching date at same morning hour
        assertTrue(DisruptionMatcher.matchForJourney(makeJourney(closureDay.plusDays(1), 8, 9), listOf(planned), nowMs).isEmpty())

        // Ticket with intermediate stops in frozenRoute matches cleanly on overlapping window
        val ticketDepMs = LocalDateTime.of(2026, 12, 18, 9, 10).atZone(skZone).toInstant().toEpochMilli()
        val ticketArrMs = LocalDateTime.of(2026, 12, 18, 10, 0).atZone(skZone).toInstant().toEpochMilli()
        val ticket = StoredTicket(
            id = "tk1",
            title = "Lipany → Prešov",
            matrixSize = 1,
            matrixBitsBase64 = "",
            addedAtMillis = nowMs,
            origin = "Lipany",
            destination = "Prešov",
            departureEpochMillis = ticketDepMs,
            arrivalEpochMillis = ticketArrMs,
            trainsSummary = "Os 8712",
            frozenRoute = FrozenTicketRouteSnapshot(
                feedVersion = "test",
                frozenAtMillis = nowMs,
                estimatedKm = 30,
                legs = listOf(
                    FrozenTicketLeg(
                        trainCode = "Os 8712",
                        trainName = "",
                        agencyName = "ZSSK",
                        fromName = "Lipany",
                        toName = "Prešov",
                        depTime = "09:10",
                        arrTime = "10:00",
                        durationMinutes = 50,
                        subtitleInfo = "",
                        finalTerminal = "Prešov",
                        stops = listOf(
                            FrozenStopPoint("Lipany", "", "09:10", 49.15, 20.96, true, true, false),
                            FrozenStopPoint("Sabinov", "09:25", "09:26", 49.10, 21.10, true, false, false),
                            FrozenStopPoint("Veľký Šariš", "09:42", "09:43", 49.04, 21.20, true, false, false),
                            FrozenStopPoint("Prešov", "10:00", "", 48.99, 21.24, true, false, true)
                        )
                    )
                )
            )
        )
        assertEquals(1, DisruptionMatcher.matchForTicket(ticket, listOf(planned), nowMs).size)

        // Timeline analyzer highlights only Sabinov..Veľký Šariš stops (indices 1..2)
        val overlay = DisruptionTimelineAnalyzer.analyzeLeg(
            legTrainCode = "Os 8712",
            stopNames = listOf("Lipany", "Sabinov", "Veľký Šariš", "Prešov"),
            activeStopIndices = setOf(0, 1, 2, 3),
            allDisruptions = listOf(planned),
            nowMs = nowMs,
            tripDate = closureDay,
            depTime = "09:10",
            arrTime = "10:00"
        )
        assertNotNull(overlay)
        assertEquals(StopSegmentDisruptionKind.NAD, overlay!!.primaryKind)
        assertEquals(setOf(1, 2), overlay.affectedStopIndices)
    }
}

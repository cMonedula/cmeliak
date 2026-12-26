package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.trip.Carrier
import java.time.LocalDate

class RouteBannerCatalogTest {

    private fun sampleModel(
        routeTitle: String = "Zvolen -> Žilina",
        date: LocalDate = LocalDate.of(2026, 12, 2),
        trainCode: String = "R 837",
        depTime: String = "14:15",
        arrivalHour: Int = 16,
        fromName: String = routeTitle.substringBefore("->").trim(),
        toName: String = routeTitle.substringAfter("->", "Žilina").trim(),
        durationMinutes: Int = 120,
        carrier: Carrier = Carrier.ZSSK
    ): ItineraryModel = ItineraryModel(
        routeTitle = routeTitle,
        dateDisplay = "Streda",
        summaryLeft = "2 h",
        summaryRight = "140 km",
        legs = listOf(
            ItineraryLegModel(
                trainCode = trainCode,
                trainName = "",
                agencyName = "ZSSK",
                fromName = fromName,
                toName = toName,
                depTime = depTime,
                arrTime = "16:15",
                durationMinutes = durationMinutes,
                subtitleInfo = "",
                finalTerminal = toName,
                allStops = emptyList(),
                carrier = carrier
            )
        ),
        tripDate = date,
        arrivalHour = arrivalHour
    )

    @Test
    fun `catalog contains 38 unique banners covering all three main seasons`() {
        val entries = RouteBannerCatalog.entries
        assertEquals(38, entries.size)
        assertEquals(entries.size, entries.map { it.id }.distinct().size)
        assertEquals(entries.size, entries.map { it.drawableRes }.distinct().size)
        val seasons = entries.map { it.season }.toSet()
        assertTrue(BannerSeason.WINTER in seasons)
        assertTrue(BannerSeason.SPRING_AUTUMN in seasons)
        assertTrue(BannerSeason.SUMMER in seasons)
        val times = entries.map { it.timeOfDay }.toSet()
        assertTrue(BannerTimeOfDay.DAY in times)
        assertTrue(BannerTimeOfDay.SUNSET_TWILIGHT in times)
        assertTrue(BannerTimeOfDay.NIGHT in times)
    }

    @Test
    fun `selectBanner is deterministic for identical trip models`() {
        val model = sampleModel()
        val first = RouteBannerCatalog.selectBanner(model)
        val second = RouteBannerCatalog.selectBanner(model)
        assertEquals(first, second)
    }

    @Test
    fun `small pool mode distributes distinct routes across all available banners`() {
        val smallPool = RouteBannerCatalog.entries.take(2)
        val selectedIds = (1..25).map { idx ->
            RouteBannerCatalog.selectBannerFromPool(
                sampleModel(
                    routeTitle = "Stanica A$idx -> Stanica B$idx",
                    date = LocalDate.of(2026, 12, 1 + (idx % 20)),
                    trainCode = "Os ${6000 + idx}"
                ),
                smallPool
            ).id
        }.toSet()
        assertEquals(smallPool.map { it.id }.toSet(), selectedIds)
    }

    @Test
    fun `38-banner bank selects seasonal matches while rotating distinct routes`() {
        val winterPicks = (1..20).map { i ->
            RouteBannerCatalog.selectBanner(
                sampleModel(
                    routeTitle = "Stanica W$i -> Zvolen",
                    date = LocalDate.of(2026, 1, 5 + (i % 20)),
                    trainCode = "Os ${6200 + i}",
                    depTime = "10:15"
                )
            )
        }
        assertTrue(winterPicks.all { it.season == BannerSeason.WINTER })
        assertTrue(winterPicks.map { it.id }.distinct().size >= 2)

        val summerPicks = (1..20).map { i ->
            RouteBannerCatalog.selectBanner(
                sampleModel(
                    routeTitle = "Stanica S$i -> Brezno",
                    date = LocalDate.of(2026, 7, 3 + (i % 20)),
                    trainCode = "Os ${7200 + i}",
                    depTime = "11:30"
                )
            )
        }
        assertTrue(summerPicks.all { it.season == BannerSeason.SUMMER })
        assertTrue(summerPicks.map { it.id }.distinct().size >= 2)

        val autumnExpressPicks = (1..20).map { i ->
            RouteBannerCatalog.selectBanner(
                sampleModel(
                    routeTitle = "Bratislava $i -> Košice",
                    date = LocalDate.of(2026, 10, 1 + (i % 20)),
                    trainCode = "Ex ${600 + i}",
                    depTime = "11:27"
                )
            )
        }
        assertTrue(autumnExpressPicks.all { it.season == BannerSeason.SPRING_AUTUMN && it.timeOfDay == BannerTimeOfDay.DAY })
        assertTrue(autumnExpressPicks.any { it.traction == BannerTraction.ELECTRIC })
        assertTrue(autumnExpressPicks.map { it.id }.distinct().size >= 3)
    }

    @Test
    fun `night and sunset departures select matching twilight or night banners`() {
        val nightPick = RouteBannerCatalog.selectBanner(
            sampleModel(
                routeTitle = "Žilina -> Košice",
                date = LocalDate.of(2026, 12, 2),
                trainCode = "EN 443",
                depTime = "22:30",
                arrivalHour = 2
            )
        )
        assertEquals(BannerTimeOfDay.NIGHT, nightPick.timeOfDay)

        val nightElectricPicks = (1..25).map { i ->
            RouteBannerCatalog.selectBanner(
                sampleModel(
                    routeTitle = "Žilina $i -> Košice",
                    date = LocalDate.of(2026, 11, 1 + (i % 20)),
                    trainCode = "EN ${440 + i}",
                    depTime = "22:30",
                    arrivalHour = 2
                )
            )
        }
        assertTrue(nightElectricPicks.all { it.timeOfDay == BannerTimeOfDay.NIGHT })
        assertTrue(nightElectricPicks.map { it.id }.distinct().size >= 3)

        val sunsetPick = RouteBannerCatalog.selectBanner(
            sampleModel(
                routeTitle = "Zvolen -> Banská Bystrica",
                date = LocalDate.of(2026, 10, 18),
                trainCode = "Os 7321",
                depTime = "17:35",
                arrivalHour = 18
            )
        )
        assertEquals(BannerTimeOfDay.SUNSET_TWILIGHT, sunsetPick.timeOfDay)
    }

    @Test
    fun `stableHash always produces non-negative 31-bit integer including empty seed`() {
        assertTrue(RouteBannerCatalog.stableHash("") >= 0)
        assertTrue(RouteBannerCatalog.stableHash("Bratislava hl. st. -> Košice|2026-12-02|Ex 601") >= 0)
    }

    @Test
    fun `rural village Os never picks mainline electric express across any season or hour`() {
        val allowed = setOf(
            BannerServiceClass.LOCAL_BRANCH,
            BannerServiceClass.DIESEL_LOCO,
            BannerServiceClass.NEUTRAL
        )
        val hours = listOf("05:40", "10:15", "17:45", "22:30")
        for (month in 1..12) {
            for (dep in hours) {
                val pick = RouteBannerCatalog.selectBanner(
                    sampleModel(
                        routeTitle = "Detva -> Zvolen",
                        date = LocalDate.of(2026, month, 10),
                        trainCode = "Os 6208",
                        depTime = dep,
                        durationMinutes = 25
                    )
                )
                assertTrue(
                    "Unexpected banner ${pick.id} (${pick.serviceClass}) for rural Os in month=$month dep=$dep",
                    pick.serviceClass in allowed
                )
                assertFalse(pick.serviceClass == BannerServiceClass.EXPRESS_CORRIDOR)
                assertFalse(pick.serviceClass == BannerServiceClass.ELECTRIC_MAINLINE)
            }
        }
    }

    @Test
    fun `mainline Ex and electric R never pick rural motorak or diesel locomotive even in winter`() {
        val allowed = setOf(
            BannerServiceClass.EXPRESS_CORRIDOR,
            BannerServiceClass.ELECTRIC_MAINLINE,
            BannerServiceClass.NEUTRAL
        )
        val hours = listOf("05:50", "12:15", "17:55", "23:10")
        for (train in listOf("Ex 605", "R 703")) {
            for (month in 1..12) {
                for (dep in hours) {
                    val pick = RouteBannerCatalog.selectBanner(
                        sampleModel(
                            routeTitle = "Bratislava hl. st. -> Žilina",
                            date = LocalDate.of(2026, month, 13),
                            trainCode = train,
                            depTime = dep,
                            durationMinutes = 150
                        )
                    )
                    assertTrue(
                        "Unexpected banner ${pick.id} (${pick.serviceClass}) for $train in month=$month dep=$dep",
                        pick.serviceClass in allowed
                    )
                    assertFalse(pick.serviceClass == BannerServiceClass.LOCAL_BRANCH)
                    assertFalse(pick.serviceClass == BannerServiceClass.DIESEL_LOCO)
                }
            }
        }
    }

    @Test
    fun `diesel corridor R selects diesel locomotive rather than rural motorak or electric express`() {
        for (month in listOf(1, 5, 7, 10)) {
            val pick = RouteBannerCatalog.selectBanner(
                sampleModel(
                    routeTitle = "Zvolen os. st. -> Banská Bystrica",
                    date = LocalDate.of(2026, month, 15),
                    trainCode = "R 837",
                    depTime = "14:15",
                    durationMinutes = 35
                )
            )
            assertEquals(BannerServiceClass.DIESEL_LOCO, pick.serviceClass)
        }

        val nightDieselPick = RouteBannerCatalog.selectBanner(
            sampleModel(
                routeTitle = "Zvolen os. st. -> Banská Bystrica",
                date = LocalDate.of(2026, 10, 15),
                trainCode = "R 839",
                depTime = "22:30",
                arrivalHour = 23,
                durationMinutes = 35
            )
        )
        assertEquals("okuliarnik_757_night_dispatch", nightDieselPick.id)
    }

    @Test
    fun `multi-leg trip with short Os feeder and long Ex mainline uses dominant Ex leg`() {
        val model = ItineraryModel(
            routeTitle = "Detva -> Bratislava hl. st.",
            dateDisplay = "Nedeľa",
            summaryLeft = "3 h 10 min",
            summaryRight = "235 km",
            legs = listOf(
                ItineraryLegModel(
                    trainCode = "Os 6204",
                    trainName = "",
                    agencyName = "ZSSK",
                    fromName = "Detva",
                    toName = "Zvolen os. st.",
                    depTime = "08:10",
                    arrTime = "08:35",
                    durationMinutes = 25,
                    subtitleInfo = "",
                    finalTerminal = "Zvolen os. st.",
                    allStops = emptyList()
                ),
                ItineraryLegModel(
                    trainCode = "Ex 604",
                    trainName = "Tatran",
                    agencyName = "ZSSK",
                    fromName = "Zvolen os. st.",
                    toName = "Bratislava hl. st.",
                    depTime = "09:00",
                    arrTime = "11:30",
                    durationMinutes = 150,
                    subtitleInfo = "",
                    finalTerminal = "Bratislava hl. st.",
                    allStops = emptyList()
                )
            ),
            tripDate = LocalDate.of(2026, 12, 13),
            arrivalHour = 11
        )
        val pick = RouteBannerCatalog.selectBanner(model)
        assertTrue(
            pick.serviceClass == BannerServiceClass.EXPRESS_CORRIDOR ||
                pick.serviceClass == BannerServiceClass.ELECTRIC_MAINLINE
        )
    }

    @Test
    fun `historic and regular banner pools are strictly separated`() {
        val expectedHistoricIds = setOf(
            "bardotky_winter",
            "gorge_frost",
            "zehlicka_210_yard",
            "historic_zehlicka_city",
            "okuliarnik_753_stone_bridge",
            "okuliarnik_753_rural_branch"
        )
        assertEquals(expectedHistoricIds, RouteBannerCatalog.historicEntries.map { it.id }.toSet())
        assertEquals(32, RouteBannerCatalog.regularEntries.size)
        assertTrue(RouteBannerCatalog.regularEntries.none { it.isHistoric })
        assertTrue(RouteBannerCatalog.historicEntries.all { it.isHistoric })

        // Regular trips across all months, hours, and categories never pick historic banners
        val regularTrains = listOf("Os 6208", "R 837", "Ex 605", "EN 443")
        val hours = listOf("05:40", "11:15", "17:45", "22:30")
        for (train in regularTrains) {
            for (month in 1..12) {
                for (dep in hours) {
                    val pick = RouteBannerCatalog.selectBanner(
                        sampleModel(
                            routeTitle = "Zvolen os. st. -> Bratislava hl. st.",
                            date = LocalDate.of(2026, month, 12),
                            trainCode = train,
                            depTime = dep
                        )
                    )
                    assertFalse(
                        "Regular trip $train (m=$month, dep=$dep) must not pick historic banner ${pick.id}",
                        pick.isHistoric
                    )
                }
            }
        }

        // Historic winter trip selects only from winter historic diesel banners
        val winterHistoric = RouteBannerCatalog.selectBanner(
            sampleModel(
                routeTitle = "Vrútky -> Kraľovany",
                date = LocalDate.of(2027, 1, 10),
                trainCode = "MOs 30200",
                depTime = "10:00",
                carrier = Carrier.HISTORIC
            )
        )
        assertTrue(winterHistoric.isHistoric)
        assertTrue(winterHistoric.id in setOf("bardotky_winter", "gorge_frost"))

        // Electric historic trip (TREŽ / Kométa) selects electric historic banners
        val trezHistoric = RouteBannerCatalog.selectBanner(
            sampleModel(
                routeTitle = "Trenčianska Teplá -> Trenčianske Teplice",
                date = LocalDate.of(2027, 7, 12),
                trainCode = "Os 1",
                depTime = "11:00",
                carrier = Carrier.TREZ
            )
        )
        assertTrue(trezHistoric.isHistoric)
        assertTrue(trezHistoric.id in setOf("historic_zehlicka_city", "zehlicka_210_yard"))

        // Regular KŽC PID S34 stays in regular banner pool
        val kzcRegular = sampleModel(
            routeTitle = "Praha Masarykovo nádraží -> Praha-Čakovice",
            date = LocalDate.of(2026, 7, 12),
            trainCode = "S34",
            depTime = "11:00",
            carrier = Carrier.KZC
        )
        assertFalse(RouteBannerCatalog.isHistoricItinerary(kzcRegular))
        assertFalse(RouteBannerCatalog.selectBanner(kzcRegular).isHistoric)
    }
}

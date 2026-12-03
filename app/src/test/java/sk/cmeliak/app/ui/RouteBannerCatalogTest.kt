package sk.cmeliak.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RouteBannerCatalogTest {

    private fun sampleModel(
        routeTitle: String = "Zvolen -> Žilina",
        date: LocalDate = LocalDate.of(2026, 12, 2),
        trainCode: String = "R 837",
        depTime: String = "14:15",
        arrivalHour: Int = 16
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
                fromName = "Zvolen os. st.",
                toName = "Žilina",
                depTime = depTime,
                arrTime = "16:15",
                durationMinutes = 120,
                subtitleInfo = "",
                finalTerminal = "Žilina",
                allStops = emptyList()
            )
        ),
        tripDate = date,
        arrivalHour = arrivalHour
    )

    @Test
    fun `catalog contains 24 unique banners covering all three main seasons`() {
        val entries = RouteBannerCatalog.entries
        assertEquals(24, entries.size)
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
    fun `24-banner bank selects seasonal matches while rotating distinct routes`() {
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
}

package sk.cmeliak.app.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.tickets.TicketRepository

class AppIconManagerTest {

    @Test
    fun `resolveActiveOption returns default 770 classic when all aliases are default`() {
        val states = AppIconOption.entries.associateWith { AppIconManager.STATE_DEFAULT }
        assertEquals(
            AppIconOption.CMELIAK_770_CLASSIC,
            AppIconManager.resolveActiveOption(states, savedId = null)
        )
    }

    @Test
    fun `resolveActiveOption prefers explicitly enabled alias over default`() {
        val states = mapOf(
            AppIconOption.CMELIAK_770_CLASSIC to AppIconManager.STATE_DISABLED,
            AppIconOption.CMELIAK_770_INDUSTRIAL to AppIconManager.STATE_ENABLED,
            AppIconOption.CMELIAK_771_SIDE to AppIconManager.STATE_DISABLED,
            AppIconOption.LEGACY_CLASSIC to AppIconManager.STATE_DISABLED
        )
        assertEquals(
            AppIconOption.CMELIAK_770_INDUSTRIAL,
            AppIconManager.resolveActiveOption(states, savedId = null)
        )
    }

    @Test
    fun `resolveActiveOption honors saved preference when enabled flag not set explicitly`() {
        val states = mapOf(
            AppIconOption.CMELIAK_770_CLASSIC to AppIconManager.STATE_DISABLED,
            AppIconOption.LEGACY_CLASSIC to AppIconManager.STATE_DEFAULT
        )
        assertEquals(
            AppIconOption.LEGACY_CLASSIC,
            AppIconManager.resolveActiveOption(states, savedId = AppIconOption.LEGACY_CLASSIC.id)
        )
    }

    @Test
    fun `fromId resolves known IDs and falls back to default for unknown inputs`() {
        assertEquals(
            AppIconOption.CMELIAK_771_SIDE,
            AppIconOption.fromId("cmeliak_771_side")
        )
        assertEquals(
            AppIconOption.LEGACY_CLASSIC,
            AppIconOption.fromId("  LEGACY_CLASSIC ")
        )
        assertEquals(
            AppIconOption.CMELIAK_770_CLASSIC,
            AppIconOption.fromId("nonexistent_icon")
        )
        assertEquals(
            AppIconOption.CMELIAK_770_CLASSIC,
            AppIconOption.fromId(null)
        )
    }

    @Test
    fun `all icon entries have unique IDs, unique aliases, and single manifest default`() {
        val entries = AppIconOption.entries
        assertEquals(entries.size, entries.map { it.id }.distinct().size)
        assertEquals(entries.size, entries.map { it.aliasClassName }.distinct().size)
        assertEquals(1, entries.count { it.isManifestDefault })
        assertTrue(entries.all { it.aliasClassName.startsWith("sk.cmeliak.app.Launcher") })
    }

    @Test
    fun `TicketRepository notifyDataChanged monotonically increments dataVersion`() {
        val before = TicketRepository.dataVersion.value
        TicketRepository.notifyDataChanged()
        val after = TicketRepository.dataVersion.value
        assertEquals(before + 1L, after)
    }
}

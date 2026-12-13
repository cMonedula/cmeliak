package sk.cmeliak.app.trip

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarExporterTest {

    @Test
    fun deduplicateCalendarAppsKeepsBothXiaomiAndGoogleAndFiltersSystemNoise() {
        val candidates = listOf(
            CalendarAppCandidate(
                packageName = "sk.cmeliak.app",
                activityName = "sk.cmeliak.app.MainActivity",
                label = "Čmeliak",
                action = Intent.ACTION_INSERT,
                useContentUri = true
            ),
            CalendarAppCandidate(
                packageName = "android",
                activityName = "com.android.internal.app.ResolverActivity",
                label = "Android",
                action = Intent.ACTION_INSERT,
                useContentUri = true
            ),
            CalendarAppCandidate(
                packageName = "com.xiaomi.calendar",
                activityName = "com.android.calendar.event.EditEventActivity",
                label = "Kalendár",
                action = Intent.ACTION_INSERT,
                useContentUri = true
            ),
            CalendarAppCandidate(
                packageName = "com.xiaomi.calendar",
                activityName = "com.android.calendar.event.SecondaryEditActivity",
                label = "Kalendár",
                action = Intent.ACTION_EDIT,
                useContentUri = false
            ),
            CalendarAppCandidate(
                packageName = "com.google.android.calendar",
                activityName = "com.google.android.calendar.event.EditEventActivity",
                label = "Kalendár Google",
                action = Intent.ACTION_INSERT,
                useContentUri = true
            )
        )

        val apps = CalendarExporter.deduplicateCalendarApps(
            candidates = candidates,
            ownPackageName = "sk.cmeliak.app"
        )

        assertEquals(2, apps.size)
        assertEquals("com.xiaomi.calendar", apps[0].packageName)
        assertEquals("com.android.calendar.event.EditEventActivity", apps[0].activityName)
        assertEquals(Intent.ACTION_INSERT, apps[0].action)
        assertTrue(apps[0].useContentUri)
        assertFalse(apps[0].useSamsungIcs)

        assertEquals("com.google.android.calendar", apps[1].packageName)
        assertFalse(apps[1].useSamsungIcs)
    }

    @Test
    fun deduplicateCalendarAppsMarksSamsungIcsWithoutHidingGoogleCalendar() {
        val candidates = listOf(
            CalendarAppCandidate(
                packageName = CalendarExporter.SAMSUNG_CALENDAR_PACKAGE,
                activityName = "com.samsung.android.app.calendar.activity.EventEditorActivity",
                label = "Kalendár",
                action = Intent.ACTION_INSERT,
                useContentUri = true
            ),
            CalendarAppCandidate(
                packageName = "com.google.android.calendar",
                activityName = "com.google.android.calendar.event.EditEventActivity",
                label = "Kalendár Google",
                action = Intent.ACTION_INSERT,
                useContentUri = true
            )
        )

        val apps = CalendarExporter.deduplicateCalendarApps(
            candidates = candidates,
            ownPackageName = "sk.cmeliak.app"
        )

        assertEquals(2, apps.size)
        val samsung = apps.first { it.packageName == CalendarExporter.SAMSUNG_CALENDAR_PACKAGE }
        val google = apps.first { it.packageName == "com.google.android.calendar" }
        assertTrue(samsung.useSamsungIcs)
        assertFalse(google.useSamsungIcs)

        // When Samsung Calendar is installed but wasn't returned by intent query, still offer it cleanly
        val withInjectedSamsung = CalendarExporter.deduplicateCalendarApps(
            candidates = listOf(candidates[1]),
            ownPackageName = "sk.cmeliak.app",
            samsungCalendarLabel = "Kalendár"
        )
        assertEquals(2, withInjectedSamsung.size)
        assertTrue(withInjectedSamsung.any { it.packageName == CalendarExporter.SAMSUNG_CALENDAR_PACKAGE && it.useSamsungIcs })
    }

    @Test
    fun providerHintForPackageIdentifiesMajorProvidersAndDuplicateUnknowns() {
        assertEquals("Google", CalendarExporter.providerHintForPackage("com.google.android.calendar", hasDuplicateLabel = false))
        assertEquals("Xiaomi", CalendarExporter.providerHintForPackage("com.xiaomi.calendar", hasDuplicateLabel = false))
        assertEquals("Samsung", CalendarExporter.providerHintForPackage(CalendarExporter.SAMSUNG_CALENDAR_PACKAGE, hasDuplicateLabel = false))
        assertNull(CalendarExporter.providerHintForPackage("org.example.cal", hasDuplicateLabel = false))
        assertEquals("org.example.cal", CalendarExporter.providerHintForPackage("org.example.cal", hasDuplicateLabel = true))
    }

    @Test
    fun preferredCalendarSelectionAndDisplayLabelFormattingHandleAskAndUninstalledGracefully() {
        val xiaomi = CalendarAppOption(
            packageName = "com.xiaomi.calendar",
            activityName = "com.android.calendar.EditEventActivity",
            label = "Kalendár"
        )
        val google = CalendarAppOption(
            packageName = "com.google.android.calendar",
            activityName = "com.google.android.calendar.EditEventActivity",
            label = "Kalendár Google"
        )
        val proton = CalendarAppOption(
            packageName = "me.proton.android.calendar",
            activityName = "me.proton.android.calendar.MainActivity",
            label = "Proton Calendar"
        )
        val custom = CalendarAppOption(
            packageName = "org.example.cal",
            activityName = "org.example.cal.Edit",
            label = "Môj kalendár"
        )
        val apps = listOf(xiaomi, google, proton, custom)

        assertNull(CalendarExporter.selectPreferredCalendarApp(apps, null))
        assertNull(CalendarExporter.selectPreferredCalendarApp(apps, "   "))
        assertNull(CalendarExporter.selectPreferredCalendarApp(apps, "com.removed.calendar"))
        assertEquals(google, CalendarExporter.selectPreferredCalendarApp(apps, " com.google.android.calendar "))

        assertEquals("Kalendár (Xiaomi)", CalendarExporter.formatCalendarOptionLabel(xiaomi, hasDuplicateLabel = false))
        assertEquals("Kalendár Google", CalendarExporter.formatCalendarOptionLabel(google, hasDuplicateLabel = false))
        assertEquals("Proton Calendar", CalendarExporter.formatCalendarOptionLabel(proton, hasDuplicateLabel = false))
        assertEquals("Môj kalendár", CalendarExporter.formatCalendarOptionLabel(custom, hasDuplicateLabel = false))
        assertEquals("Môj kalendár (org.example.cal)", CalendarExporter.formatCalendarOptionLabel(custom, hasDuplicateLabel = true))
    }
}

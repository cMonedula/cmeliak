package sk.cmeliak.app.trip

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.provider.CalendarContract
import androidx.core.content.FileProvider
import sk.cmeliak.app.R
import sk.cmeliak.app.ui.ItineraryModel
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

data class CalendarAppOption(
    val packageName: String,
    val activityName: String,
    val label: String,
    val action: String = Intent.ACTION_INSERT,
    val useContentUri: Boolean = true,
    val useSamsungIcs: Boolean = false
)

data class CalendarAppCandidate(
    val packageName: String,
    val activityName: String,
    val label: String,
    val action: String,
    val useContentUri: Boolean
)

object CalendarExporter {
    const val SAMSUNG_CALENDAR_PACKAGE = "com.samsung.android.calendar"
    const val EVENT_MIME_TYPE = "vnd.android.cursor.item/event"
    private const val PREFS_NAME = "cmeliak_calendar_prefs"
    private const val KEY_PREFERRED_PACKAGE = "preferred_calendar_package"
    private const val SAMSUNG_TRAIN_STICKER = "emoji.TravelAndPlacesEmoji/🚂/TypeEmoji"

    private val ICS_LOCAL_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val ICS_UTC_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

    fun isSamsungCalendarInstalled(context: Context): Boolean {
        return context.packageManager.getLaunchIntentForPackage(SAMSUNG_CALENDAR_PACKAGE) != null
    }

    fun deduplicateCalendarApps(
        candidates: List<CalendarAppCandidate>,
        ownPackageName: String,
        samsungCalendarLabel: String? = null
    ): List<CalendarAppOption> {
        val byPackage = LinkedHashMap<String, CalendarAppOption>()
        for (c in candidates) {
            val pkg = c.packageName.trim()
            if (pkg.isBlank() || pkg == ownPackageName || pkg == "android") continue
            if (c.activityName.contains("ResolverActivity", ignoreCase = true)) continue
            if (pkg in byPackage) continue
            val cleanLabel = c.label.trim().ifBlank { pkg }
            byPackage[pkg] = CalendarAppOption(
                packageName = pkg,
                activityName = c.activityName.trim(),
                label = cleanLabel,
                action = c.action,
                useContentUri = c.useContentUri,
                useSamsungIcs = pkg == SAMSUNG_CALENDAR_PACKAGE
            )
        }
        val samsungLabelClean = samsungCalendarLabel?.trim()?.takeIf { it.isNotBlank() }
        if (samsungLabelClean != null && SAMSUNG_CALENDAR_PACKAGE !in byPackage) {
            byPackage[SAMSUNG_CALENDAR_PACKAGE] = CalendarAppOption(
                packageName = SAMSUNG_CALENDAR_PACKAGE,
                activityName = "",
                label = samsungLabelClean,
                action = Intent.ACTION_VIEW,
                useContentUri = false,
                useSamsungIcs = true
            )
        }
        return byPackage.values.sortedWith(
            compareBy<CalendarAppOption> { it.label.lowercase() }.thenBy { it.packageName }
        )
    }

    fun providerHintForPackage(
        packageName: String,
        hasDuplicateLabel: Boolean,
        context: Context? = null
    ): String? = when (packageName) {
        "com.google.android.calendar" -> "Google"
        "com.xiaomi.calendar" -> "Xiaomi"
        SAMSUNG_CALENDAR_PACKAGE -> "Samsung"
        "com.android.calendar" -> context?.getString(R.string.calendar_provider_system) ?: "Systémový kalendár"
        "me.proton.android.calendar" -> "Proton"
        "com.microsoft.office.outlook" -> "Outlook"
        "org.fossify.calendar" -> "Fossify"
        "com.simplemobiletools.calendar.pro" -> "Simple Calendar"
        else -> if (hasDuplicateLabel) packageName else null
    }

    fun getPreferredCalendarPackage(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_PREFERRED_PACKAGE, null)?.trim()?.takeIf { it.isNotBlank() }
    }

    fun setPreferredCalendarPackage(context: Context, packageName: String?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val clean = packageName?.trim()?.takeIf { it.isNotBlank() }
        prefs.edit().apply {
            if (clean != null) {
                putString(KEY_PREFERRED_PACKAGE, clean)
            } else {
                remove(KEY_PREFERRED_PACKAGE)
            }
        }.apply()
    }

    fun selectPreferredCalendarApp(
        apps: List<CalendarAppOption>,
        preferredPackage: String?
    ): CalendarAppOption? {
        val clean = preferredPackage?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return apps.firstOrNull { it.packageName == clean }
    }

    fun formatCalendarOptionLabel(
        app: CalendarAppOption,
        hasDuplicateLabel: Boolean,
        context: Context? = null
    ): String {
        val hint = providerHintForPackage(app.packageName, hasDuplicateLabel, context)
        return if (hint != null && !app.label.contains(hint, ignoreCase = true)) {
            "${app.label} ($hint)"
        } else {
            app.label
        }
    }

    fun resolveCalendarApps(context: Context): List<CalendarAppOption> {
        val pm = context.packageManager
        val specs = listOf(
            Triple(
                Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI),
                Intent.ACTION_INSERT,
                true
            ),
            Triple(
                Intent(Intent.ACTION_INSERT).setType(EVENT_MIME_TYPE),
                Intent.ACTION_INSERT,
                false
            ),
            Triple(
                Intent(Intent.ACTION_EDIT).setType(EVENT_MIME_TYPE),
                Intent.ACTION_EDIT,
                false
            )
        )
        val candidates = ArrayList<CalendarAppCandidate>()
        for ((intent, action, useContentUri) in specs) {
            val resolved = queryActivitiesCompat(pm, intent)
            for (ri in resolved) {
                val ai = ri.activityInfo ?: continue
                if (!ai.exported || !ai.enabled) continue
                val appLabel = runCatching {
                    pm.getApplicationLabel(ai.applicationInfo).toString()
                }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
                val fallbackLabel = runCatching {
                    ri.loadLabel(pm).toString()
                }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
                candidates.add(
                    CalendarAppCandidate(
                        packageName = ai.packageName,
                        activityName = ai.name,
                        label = appLabel ?: fallbackLabel ?: ai.packageName,
                        action = action,
                        useContentUri = useContentUri
                    )
                )
            }
        }
        val samsungFallback = context.getString(R.string.calendar_samsung_fallback)
        val samsungLabel = if (isSamsungCalendarInstalled(context)) {
            runCatching {
                val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(SAMSUNG_CALENDAR_PACKAGE, PackageManager.ApplicationInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(SAMSUNG_CALENDAR_PACKAGE, 0)
                }
                pm.getApplicationLabel(appInfo).toString().trim().ifBlank { samsungFallback }
            }.getOrDefault(samsungFallback)
        } else {
            null
        }
        return deduplicateCalendarApps(
            candidates = candidates,
            ownPackageName = context.packageName,
            samsungCalendarLabel = samsungLabel
        )
    }

    private fun queryActivitiesCompat(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            }
        }.getOrDefault(emptyList())
    }

    fun exportToCalendar(context: Context, model: ItineraryModel) {
        val apps = resolveCalendarApps(context)
        val preferred = selectPreferredCalendarApp(apps, getPreferredCalendarPackage(context))
        when {
            preferred != null -> exportToCalendarApp(context, model, preferred)
            apps.size == 1 -> exportToCalendarApp(context, model, apps.first())
            else -> exportWithSystemChooser(context, model)
        }
    }

    fun exportToCalendarApp(context: Context, model: ItineraryModel, app: CalendarAppOption) {
        if (app.useSamsungIcs && model.departureEpochMs > 0L) {
            if (tryExportSamsungIcs(context, model)) return
        }
        if (app.activityName.isNotBlank()) {
            val explicitIntent = buildEventIntent(model, app.action, app.useContentUri).apply {
                component = ComponentName(app.packageName, app.activityName)
            }
            if (runCatching { context.startActivity(explicitIntent) }.isSuccess) return
        }
        val packageIntent = buildEventIntent(model, app.action, app.useContentUri).apply {
            setPackage(app.packageName)
        }
        if (runCatching { context.startActivity(packageIntent) }.isSuccess) return
        exportWithSystemChooser(context, model)
    }

    fun exportWithSystemChooser(context: Context, model: ItineraryModel) {
        val baseIntent = buildEventIntent(model, Intent.ACTION_INSERT, useContentUri = true)
        val chooser = Intent.createChooser(baseIntent, context.getString(R.string.calendar_chooser_title))
        if (runCatching { context.startActivity(chooser) }.isFailure) {
            runCatching { context.startActivity(baseIntent) }
        }
    }

    private fun buildEventIntent(
        model: ItineraryModel,
        action: String,
        useContentUri: Boolean
    ): Intent {
        val description = model.legs.joinToString("\n") {
            "${it.trainCode}: ${it.fromName} (${it.depTime}) → ${it.toName} (${it.arrTime})"
        }
        val originLocation = model.legs.firstOrNull()?.fromName.orEmpty()
        return Intent(action).apply {
            if (useContentUri) {
                data = CalendarContract.Events.CONTENT_URI
            } else {
                type = EVENT_MIME_TYPE
            }
            putExtra(CalendarContract.Events.TITLE, model.routeTitle)
            putExtra(CalendarContract.Events.DESCRIPTION, description)
            if (originLocation.isNotBlank()) {
                putExtra(CalendarContract.Events.EVENT_LOCATION, originLocation)
            }
            if (model.departureEpochMs > 0L) {
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, model.departureEpochMs)
            }
            if (model.arrivalEpochMs > model.departureEpochMs) {
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, model.arrivalEpochMs)
            }
        }
    }

    private fun tryExportSamsungIcs(context: Context, model: ItineraryModel): Boolean {
        val description = model.legs.joinToString("\n") {
            "${it.trainCode}: ${it.fromName} (${it.depTime}) → ${it.toName} (${it.arrTime})"
        }
        val originLocation = model.legs.firstOrNull()?.fromName.orEmpty()
        return runCatching {
            val icsContent = buildSamsungIcs(
                title = model.routeTitle,
                description = description,
                location = originLocation,
                startEpochMs = model.departureEpochMs,
                endEpochMs = if (model.arrivalEpochMs > model.departureEpochMs) {
                    model.arrivalEpochMs
                } else {
                    model.departureEpochMs + 30 * 60_000L
                },
                alarmDesc = context.getString(R.string.calendar_alarm_desc)
            )
            val dir = File(context.cacheDir, "calendar").apply { mkdirs() }
            val file = File(dir, "cmeliak_trip.ics")
            file.writeText(icsContent, Charsets.UTF_8)

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "text/calendar")
                setPackage(SAMSUNG_CALENDAR_PACKAGE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun buildSamsungIcs(
        title: String,
        description: String,
        location: String,
        startEpochMs: Long,
        endEpochMs: Long,
        alarmDesc: String = "Odchod vlaku"
    ): String {
        val zone = ZoneId.of("Europe/Bratislava")
        val nowUtc = Instant.now().atOffset(ZoneOffset.UTC).format(ICS_UTC_FMT)
        val dtStart = Instant.ofEpochMilli(startEpochMs).atZone(zone).format(ICS_LOCAL_FMT)
        val dtEnd = Instant.ofEpochMilli(endEpochMs).atZone(zone).format(ICS_LOCAL_FMT)
        val uid = "$nowUtc-${UUID.randomUUID()}@cmeliak.sk"

        return buildString {
            appendLine("BEGIN:VCALENDAR")
            appendLine("PRODID:-//GALAXY CALENDAR//Calendar//EN")
            appendLine("VERSION:2.0")
            appendLine("CALSCALE:GREGORIAN")
            appendLine("BEGIN:VTIMEZONE")
            appendLine("TZID:Europe/Bratislava")
            appendLine("X-LIC-LOCATION:Europe/Bratislava")
            appendLine("BEGIN:DAYLIGHT")
            appendLine("TZOFFSETFROM:+0100")
            appendLine("TZOFFSETTO:+0200")
            appendLine("TZNAME:CEST")
            appendLine("DTSTART:19810329T020000")
            appendLine("RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU")
            appendLine("END:DAYLIGHT")
            appendLine("BEGIN:STANDARD")
            appendLine("TZOFFSETFROM:+0200")
            appendLine("TZOFFSETTO:+0100")
            appendLine("TZNAME:CET")
            appendLine("DTSTART:19961027T030000")
            appendLine("RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU")
            appendLine("END:STANDARD")
            appendLine("END:VTIMEZONE")
            appendLine("BEGIN:VEVENT")
            appendLine("DTSTAMP:$nowUtc")
            appendLine("UID:$uid")
            appendLine("CREATED:$nowUtc")
            appendLine("SUMMARY:${escapeIcs(title)}")
            if (description.isNotBlank()) {
                appendLine("DESCRIPTION:${escapeIcs(description)}")
            }
            if (location.isNotBlank()) {
                appendLine("LOCATION:${escapeIcs(location)}")
            }
            appendLine("STATUS:CONFIRMED")
            appendLine("TRANSP:OPAQUE")
            appendLine("DTSTART;TZID=Europe/Bratislava;VALUE=DATE-TIME:$dtStart")
            appendLine("DTEND;TZID=Europe/Bratislava;VALUE=DATE-TIME:$dtEnd")
            appendLine("X-GALAXY-LUNAR:0")
            appendLine("X-GALAXY-EXTRA-4:$SAMSUNG_TRAIN_STICKER")
            appendLine("BEGIN:VALARM")
            appendLine("TRIGGER:-PT15M")
            appendLine("ACTION:DISPLAY")
            appendLine("DESCRIPTION:${escapeIcs(alarmDesc)}")
            appendLine("END:VALARM")
            appendLine("END:VEVENT")
            appendLine("END:VCALENDAR")
        }.replace("\n", "\r\n")
    }

    private fun escapeIcs(raw: String): String {
        return raw
            .replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")
    }
}

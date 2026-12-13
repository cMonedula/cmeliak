package sk.cmeliak.app.trip

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import java.util.Locale

enum class AlarmSchedulingStrategy {
    ALARM_CLOCK,
    EXACT_IDLE,
    INEXACT_IDLE
}

data class NotificationReliabilityStatus(
    val ignoringBatteryOptimizations: Boolean,
    val canScheduleExactAlarms: Boolean,
    val isXiaomiFamily: Boolean,
    val isAggressiveOem: Boolean,
    val alarmClockModeEnabled: Boolean
)

/**
 * Diagnostics, alarm scheduling strategy selection, and OEM battery/autostart shortcuts
 * to improve reliability on devices with aggressive background restrictions (e.g. Xiaomi MIUI/HyperOS).
 */
object BatteryReliabilityHelper {
    private const val PREFS_NAME = "cmeliak_battery_reliability_prefs"
    private const val KEY_ALARM_CLOCK_MODE = "alarm_clock_mode"

    private val XIAOMI_BRANDS = setOf("xiaomi", "redmi", "poco", "blackshark")
    private val AGGRESSIVE_OEMS = XIAOMI_BRANDS + setOf(
        "huawei", "honor", "oppo", "realme", "oneplus", "vivo", "iqoo", "meizu", "tecno", "infinix"
    )

    fun isXiaomiFamily(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty()
    ): Boolean {
        val m = manufacturer.trim().lowercase(Locale.ROOT)
        val b = brand.trim().lowercase(Locale.ROOT)
        return XIAOMI_BRANDS.any { it in m || it in b }
    }

    fun isAggressiveOem(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty()
    ): Boolean {
        val m = manufacturer.trim().lowercase(Locale.ROOT)
        val b = brand.trim().lowercase(Locale.ROOT)
        return AGGRESSIVE_OEMS.any { it in m || it in b }
    }

    fun defaultAlarmClockMode(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty()
    ): Boolean = isAggressiveOem(manufacturer, brand)

    fun chooseAlarmStrategy(
        kind: TripAlarmKind,
        canScheduleExact: Boolean,
        alarmClockModeEnabled: Boolean
    ): AlarmSchedulingStrategy {
        if (!canScheduleExact) return AlarmSchedulingStrategy.INEXACT_IDLE
        if (kind == TripAlarmKind.ARRIVAL_WAKEUP || alarmClockModeEnabled) {
            return AlarmSchedulingStrategy.ALARM_CLOCK
        }
        return AlarmSchedulingStrategy.EXACT_IDLE
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val appCtx = context.applicationContext
        val pm = appCtx.getSystemService(PowerManager::class.java) ?: return true
        return runCatching {
            pm.isIgnoringBatteryOptimizations(appCtx.packageName)
        }.getOrDefault(false)
    }

    fun isAlarmClockModeEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_ALARM_CLOCK_MODE)) {
            prefs.getBoolean(KEY_ALARM_CLOCK_MODE, false)
        } else {
            defaultAlarmClockMode()
        }
    }

    fun setAlarmClockModeEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ALARM_CLOCK_MODE, enabled)
            .apply()
    }

    fun inspect(context: Context): NotificationReliabilityStatus {
        val appCtx = context.applicationContext
        return NotificationReliabilityStatus(
            ignoringBatteryOptimizations = isIgnoringBatteryOptimizations(appCtx),
            canScheduleExactAlarms = TripAlarmReceiver.canScheduleExactAlarms(appCtx),
            isXiaomiFamily = isXiaomiFamily(),
            isAggressiveOem = isAggressiveOem(),
            alarmClockModeEnabled = isAlarmClockModeEnabled(appCtx)
        )
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val pkg = context.packageName
        if (!isIgnoringBatteryOptimizations(context)) {
            val direct = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$pkg")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (tryStartActivity(context, direct)) return
        }
        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (tryStartActivity(context, listIntent)) return
        openAppDetails(context)
    }

    fun openXiaomiAutostartSettings(context: Context): Boolean {
        val pkg = context.packageName
        val candidates = listOf(
            Intent().apply {
                component = ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            },
            Intent().apply {
                component = ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity"
                )
                putExtra("extra_pkgname", pkg)
            }
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (tryStartActivity(context, intent)) return true
        }
        openAppDetails(context)
        return false
    }

    fun openXiaomiBatterySaverSettings(context: Context): Boolean {
        val pkg = context.packageName
        val candidates = listOf(
            Intent().apply {
                component = ComponentName(
                    "com.miui.powerkeeper",
                    "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
                )
                putExtra("package_name", pkg)
                putExtra("package_label", "Čmeliak")
            },
            Intent().apply {
                component = ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.powercenter.PowerSettings"
                )
            }
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (tryStartActivity(context, intent)) return true
        }
        openBatteryOptimizationSettings(context)
        return false
    }

    fun openAppDetails(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean {
        return runCatching {
            val resolved = intent.resolveActivity(context.packageManager) ?: return false
            if (resolved.packageName.isBlank()) return false
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}

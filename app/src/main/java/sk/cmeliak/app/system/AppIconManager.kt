package sk.cmeliak.app.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import sk.cmeliak.app.R

/** Categories for grouping selectable launcher icons (extensible for future locos or seasonal sets). */
enum class AppIconCategory(val label: String) {
    CMELIAK("Čmeliak 770 / 771"),
    CLASSIC("Klasická"),
}

/** Switchable adaptive launcher icons backed by manifest <activity-alias> entries. */
enum class AppIconOption(
    val id: String,
    val aliasClassName: String,
    val title: String,
    val subtitle: String,
    val category: AppIconCategory,
    @DrawableRes val previewBgRes: Int,
    @DrawableRes val previewFgRes: Int,
    val isManifestDefault: Boolean = false
) {
    CMELIAK_770_CLASSIC(
        id = "cmeliak_770_classic",
        aliasClassName = "sk.cmeliak.app.LauncherCmeliak770",
        title = "Čmeliak 770 / 771",
        subtitle = "Zeleno-krémový (čelo)",
        category = AppIconCategory.CMELIAK,
        previewBgRes = R.drawable.ic_launcher_background,
        previewFgRes = R.drawable.ic_launcher_foreground,
        isManifestDefault = true
    ),
    CMELIAK_770_INDUSTRIAL(
        id = "cmeliak_770_industrial",
        aliasClassName = "sk.cmeliak.app.LauncherCmeliak770Industrial",
        title = "Čmeliak 770 žltý",
        subtitle = "Priemyselný (770 602)",
        category = AppIconCategory.CMELIAK,
        previewBgRes = R.drawable.ic_launcher_industrial_background,
        previewFgRes = R.drawable.ic_launcher_industrial_foreground
    ),
    CMELIAK_771_SIDE(
        id = "cmeliak_771_side",
        aliasClassName = "sk.cmeliak.app.LauncherCmeliak771Side",
        title = "Čmeliak 771 z boku",
        subtitle = "Technický profil Co'Co'",
        category = AppIconCategory.CMELIAK,
        previewBgRes = R.drawable.ic_launcher_side_background,
        previewFgRes = R.drawable.ic_launcher_side_foreground
    ),
    LEGACY_CLASSIC(
        id = "legacy_classic",
        aliasClassName = "sk.cmeliak.app.LauncherLegacy",
        title = "Pôvodná ikonka",
        subtitle = "Prvá verzia Čmeliaka",
        category = AppIconCategory.CLASSIC,
        previewBgRes = R.drawable.ic_launcher_legacy_background,
        previewFgRes = R.drawable.ic_launcher_legacy_foreground
    );

    companion object {
        fun defaultOption(): AppIconOption =
            entries.first { it.isManifestDefault }

        fun fromId(id: String?): AppIconOption =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }
                ?: defaultOption()
    }
}

object AppIconManager {

    private const val PREFS_NAME = "cmeliak_app_icon_prefs"
    private const val KEY_SELECTED_ICON_ID = "selected_icon_id"

    internal const val STATE_DEFAULT = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
    internal const val STATE_ENABLED = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    internal const val STATE_DISABLED = PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    /** Resolves active launcher icon purely from alias enabled states and saved preference ID. */
    internal fun resolveActiveOption(
        states: Map<AppIconOption, Int>,
        savedId: String?
    ): AppIconOption {
        AppIconOption.entries.firstOrNull { states[it] == STATE_ENABLED }?.let { return it }
        if (!savedId.isNullOrBlank()) {
            val saved = AppIconOption.fromId(savedId)
            if (states[saved] != STATE_DISABLED) {
                return saved
            }
        }
        return AppIconOption.entries.firstOrNull {
            it.isManifestDefault && states[it] != STATE_DISABLED
        } ?: AppIconOption.defaultOption()
    }

    fun getActiveIcon(context: Context): AppIconOption {
        val pm = context.packageManager
        val states = AppIconOption.entries.associateWith { option ->
            runCatching {
                pm.getComponentEnabledSetting(ComponentName(context.packageName, option.aliasClassName))
            }.getOrDefault(STATE_DEFAULT)
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedId = prefs.getString(KEY_SELECTED_ICON_ID, null)
        return resolveActiveOption(states, savedId)
    }

    fun getActiveComponentName(context: Context): ComponentName {
        return ComponentName(context.packageName, getActiveIcon(context).aliasClassName)
    }

    fun createMainLaunchIntent(context: Context): Intent {
        return Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = getActiveComponentName(context)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
    }

    /** Switches active launcher alias safely: enables target first before disabling previous aliases. */
    fun selectIcon(context: Context, option: AppIconOption): Boolean {
        return runCatching {
            val pm = context.packageManager
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_SELECTED_ICON_ID, option.id).apply()

            pm.setComponentEnabledSetting(
                ComponentName(context.packageName, option.aliasClassName),
                STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )

            AppIconOption.entries
                .filter { it != option }
                .forEach { other ->
                    pm.setComponentEnabledSetting(
                        ComponentName(context.packageName, other.aliasClassName),
                        STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            true
        }.getOrDefault(false)
    }
}

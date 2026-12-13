package sk.cmeliak.app.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import sk.cmeliak.app.R
import java.time.LocalDate
import java.time.Month

/** Categories for grouping selectable launcher icons (extensible for future locos or seasonal sets). */
enum class AppIconCategory(
    @StringRes val labelRes: Int,
    val label: String
) {
    CMELIAK(R.string.icon_cat_cmeliak, "Čmeliak 770 / 771"),
    CLASSIC(R.string.icon_cat_classic, "Klasická"),
}

/** Switchable adaptive launcher icons backed by manifest <activity-alias> entries. */
enum class AppIconOption(
    val id: String,
    val aliasClassName: String,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    val title: String,
    val subtitle: String,
    val category: AppIconCategory,
    @DrawableRes val previewBgRes: Int,
    @DrawableRes val previewFgRes: Int,
    val isManifestDefault: Boolean = false,
    val isWinterOnly: Boolean = false
) {
    CMELIAK_770_CLASSIC(
        id = "cmeliak_770_classic",
        aliasClassName = "sk.cmeliak.app.LauncherCmeliak770",
        titleRes = R.string.icon_770_classic_title,
        subtitleRes = R.string.icon_770_classic_sub,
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
        titleRes = R.string.icon_770_industrial_title,
        subtitleRes = R.string.icon_770_industrial_sub,
        title = "Čmeliak 770 žltý",
        subtitle = "Priemyselný (770 602)",
        category = AppIconCategory.CMELIAK,
        previewBgRes = R.drawable.ic_launcher_industrial_background,
        previewFgRes = R.drawable.ic_launcher_industrial_foreground
    ),
    CMELIAK_771_SIDE(
        id = "cmeliak_771_side",
        aliasClassName = "sk.cmeliak.app.LauncherCmeliak771Side",
        titleRes = R.string.icon_771_side_title,
        subtitleRes = R.string.icon_771_side_sub,
        title = "Čmeliak 771 z boku",
        subtitle = "Technický profil Co'Co'",
        category = AppIconCategory.CMELIAK,
        previewBgRes = R.drawable.ic_launcher_side_background,
        previewFgRes = R.drawable.ic_launcher_side_foreground
    ),
    CMELIAK_770_WINTER(
        id = "cmeliak_770_winter",
        aliasClassName = "sk.cmeliak.app.LauncherCmeliak770Winter",
        titleRes = R.string.icon_770_winter_title,
        subtitleRes = R.string.icon_770_winter_sub,
        title = "Vianočný Čmeliak",
        subtitle = "Zimná edícia (dec – feb)",
        category = AppIconCategory.CMELIAK,
        previewBgRes = R.drawable.ic_launcher_winter_background,
        previewFgRes = R.drawable.ic_launcher_winter_foreground,
        isWinterOnly = true
    ),
    LEGACY_CLASSIC(
        id = "legacy_classic",
        aliasClassName = "sk.cmeliak.app.LauncherLegacy",
        titleRes = R.string.icon_legacy_title,
        subtitleRes = R.string.icon_legacy_sub,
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

        fun availableOptions(date: LocalDate = LocalDate.now()): List<AppIconOption> =
            entries.filter { !it.isWinterOnly || AppIconManager.isWinterSeason(date) }
    }
}

object AppIconManager {

    private const val PREFS_NAME = "cmeliak_app_icon_prefs"
    private const val KEY_SELECTED_ICON_ID = "selected_icon_id"

    internal const val STATE_DEFAULT = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
    internal const val STATE_ENABLED = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    internal const val STATE_DISABLED = PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    /** Winter edition applies from December 1 through the end of February. */
    fun isWinterSeason(date: LocalDate = LocalDate.now()): Boolean =
        date.month == Month.DECEMBER || date.month == Month.JANUARY || date.month == Month.FEBRUARY

    /** Resolves raw active alias without seasonal filtering. */
    private fun resolveRawActiveOption(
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

    /** Resolves active launcher icon from alias enabled states, saved ID, and seasonal availability. */
    internal fun resolveActiveOption(
        states: Map<AppIconOption, Int>,
        savedId: String?,
        date: LocalDate = LocalDate.now()
    ): AppIconOption {
        val raw = resolveRawActiveOption(states, savedId)
        return if (raw.isWinterOnly && !isWinterSeason(date)) {
            AppIconOption.defaultOption()
        } else {
            raw
        }
    }

    /** Reverts a seasonal winter icon back to default outside Dec 1 – end of Feb. */
    fun enforceSeasonalIconAvailability(
        context: Context,
        date: LocalDate = LocalDate.now()
    ): Boolean {
        if (isWinterSeason(date)) return false
        val pm = context.packageManager
        val states = AppIconOption.entries.associateWith { option ->
            runCatching {
                pm.getComponentEnabledSetting(ComponentName(context.packageName, option.aliasClassName))
            }.getOrDefault(STATE_DEFAULT)
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedId = prefs.getString(KEY_SELECTED_ICON_ID, null)
        val raw = resolveRawActiveOption(states, savedId)
        val savedIsWinter = !savedId.isNullOrBlank() && AppIconOption.fromId(savedId).isWinterOnly
        if (raw.isWinterOnly || savedIsWinter) {
            return selectIcon(context, AppIconOption.defaultOption())
        }
        return false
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
        if (option.isWinterOnly && !isWinterSeason()) {
            return false
        }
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

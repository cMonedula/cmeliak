package sk.cmeliak.app.system

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsAutoCheckPolicy
import sk.cmeliak.app.gtfs.GtfsRepository
import sk.cmeliak.app.gtfs.HistoricCarrierScope
import sk.cmeliak.app.gtfs.ZsskDiscountProfile
import sk.cmeliak.app.security.BoundedIo
import sk.cmeliak.app.tickets.RailCardRepository
import sk.cmeliak.app.tickets.TicketRepository
import sk.cmeliak.app.trip.AutoNowBarScheduler
import sk.cmeliak.app.trip.CommuterTrainStore
import sk.cmeliak.app.trip.LiveNotificationPrefs
import sk.cmeliak.app.trip.NowBarAccentMode
import sk.cmeliak.app.trip.PersonalStatsStore
import sk.cmeliak.app.trip.SmartDelayPrefs
import sk.cmeliak.app.ui.FavoriteRoutesStore
import sk.cmeliak.app.ui.theme.AppUiStyle
import java.time.Instant

data class BackupRestoreSummary(
    val ticketsAdded: Int,
    val tripGroupsAdded: Int,
    val favoriteRoutesAdded: Int,
    val settingsRestored: Boolean
)

/**
 * Portable JSON backup & restore for Čmeliak:
 * exports tickets (compact vector Aztec matrices + metadata + history for RailStats),
 * merged trip groups, favorite routes, and non-sensitive user preferences.
 * Never exports ZSSK login credentials.
 */
object CmeliakBackupManager {

    private const val BACKUP_FORMAT = "cmeliak-backup"
    private const val BACKUP_VERSION = 1
    private const val MAX_BACKUP_IMPORT_BYTES = 10 * 1024 * 1024

    suspend fun exportToUri(
        context: Context,
        uri: Uri,
        ticketRepo: TicketRepository,
        favoritesStore: FavoriteRoutesStore,
        railCardRepo: RailCardRepository? = null,
        commuterTrainStore: CommuterTrainStore? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val (ticketsArr, groupsArr) = ticketRepo.exportRawBackupPair()
            val favsArr = runCatching { JSONArray(favoritesStore.exportRawJson()) }.getOrDefault(JSONArray())
            val railCardsArr = railCardRepo?.exportRawJsonArray()
            val commuterArr = commuterTrainStore?.exportRawJsonArray()
            val settingsObj = JSONObject().apply {
                put("uiStyle", AppUiStyle.load(context).name)
                put("appIcon", AppIconManager.getActiveIcon(context).id)
                put("discountProfile", ZsskDiscountProfile.load(context).id)
                put("autoPinNowBar", AutoNowBarScheduler.isEnabled(context))
                put("smartDelayGps", SmartDelayPrefs.isEnabled(context))
                put("smartDelayExactAlarms", SmartDelayPrefs.isExactAlarmsEnabled(context))
                put("smartDelayAllowInPowerSave", SmartDelayPrefs.isAllowInPowerSave(context))
                put("smartDelayExactInPowerSave", SmartDelayPrefs.isExactAlarmsInPowerSave(context))
                put("smartDelayMinConfidence", SmartDelayPrefs.getMinConfidencePercent(context))
                put("smartDelayMinDelayMinutes", SmartDelayPrefs.getMinDelayMinutes(context))
                put("lockscreenPublic", LiveNotificationPrefs.isLockscreenPublic(context))
                put("showCarrierLinkInNowBar", LiveNotificationPrefs.isShowCarrierLink(context))
                put("nowBarAccentMode", LiveNotificationPrefs.getAccentMode(context).id)
                put("nowBarCmeliakSwatchIndex", LiveNotificationPrefs.getCmeliakSwatchIndex(context))
                put("showHeaderZsskButton", AppUiStyle.isShowHeaderZsskButton(context))
                put("showWebShopTab", AppUiStyle.isShowWebShopTab(context))
                put("showPerLegAlarmButtons", AppUiStyle.isShowPerLegAlarmButtons(context))
                put("showStationNavigationButtons", AppUiStyle.isShowStationNavigationButtons(context))
                put("showAlightingConnections", AppUiStyle.isShowAlightingConnections(context))
                put("blockAutoGtfsUpdateOnMobileData", GtfsRepository.isBlockAutoUpdateOnMobileData(context))
                put("gtfsAutoCheckPolicy", GtfsRepository.getAutoCheckPolicy(context).id)
                put("slovakRailEnabled", GtfsRepository.isSlovakRailEnabled(context))
                put("historicCarrierScope", GtfsRepository.getHistoricCarrierScope(context).name)
                put("personalStatsEnabled", PersonalStatsStore.isEnabled(context))
            }

            val personalEventsArr = PersonalStatsStore.exportRawEventsJsonArray(context)
            val root = JSONObject().apply {
                put("format", BACKUP_FORMAT)
                put("version", BACKUP_VERSION)
                put("exportedAt", Instant.now().toString())
                put("tickets", ticketsArr)
                put("tripGroups", groupsArr)
                put("favoriteRoutes", favsArr)
                if (railCardsArr != null) put("railCards", railCardsArr)
                if (commuterArr != null) put("commuterTrains", commuterArr)
                if (personalEventsArr.length() > 0) put("personalStatsEvents", personalEventsArr)
                put("settings", settingsObj)
            }

            val out = context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException(context.getString(R.string.backup_error_open_write))
            out.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(root.toString(2))
            }
            ticketsArr.length()
        }
    }

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        ticketRepo: TicketRepository,
        favoritesStore: FavoriteRoutesStore,
        railCardRepo: RailCardRepository? = null,
        commuterTrainStore: CommuterTrainStore? = null
    ): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException(context.getString(R.string.backup_error_open_read))
            val raw = input.use { BoundedIo.readTextLimited(it, MAX_BACKUP_IMPORT_BYTES, Charsets.UTF_8) }
            val root = JSONObject(raw)
            if (root.optString("format") != BACKUP_FORMAT) {
                throw IllegalArgumentException(context.getString(R.string.backup_error_invalid_format))
            }

            val (ticketsAdded, groupsAdded) = ticketRepo.importFromBackupPair(
                ticketsArr = root.optJSONArray("tickets"),
                groupsArr = root.optJSONArray("tripGroups")
            )
            railCardRepo?.importFromBackupArray(root.optJSONArray("railCards"))
            commuterTrainStore?.importFromBackupArray(root.optJSONArray("commuterTrains"))
            PersonalStatsStore.importRawEventsMerge(context, root.optJSONArray("personalStatsEvents"))
            val favsArr = root.optJSONArray("favoriteRoutes")
            val favsAdded = if (favsArr != null) {
                favoritesStore.importRawJsonMerge(favsArr.toString())
            } else 0

            val settingsObj = root.optJSONObject("settings")
            var settingsRestored = false
            if (settingsObj != null) {
                settingsObj.optString("discountProfile").takeIf { it.isNotBlank() }?.let {
                    ZsskDiscountProfile.save(context, ZsskDiscountProfile.fromId(it))
                }
                if (settingsObj.has("autoPinNowBar")) {
                    AutoNowBarScheduler.setEnabled(context, settingsObj.optBoolean("autoPinNowBar", false))
                }
                if (settingsObj.has("smartDelayGps")) {
                    SmartDelayPrefs.setEnabled(context, settingsObj.optBoolean("smartDelayGps", false))
                }
                if (settingsObj.has("smartDelayExactAlarms")) {
                    SmartDelayPrefs.setExactAlarmsEnabled(context, settingsObj.optBoolean("smartDelayExactAlarms", false))
                }
                if (settingsObj.has("smartDelayAllowInPowerSave")) {
                    SmartDelayPrefs.setAllowInPowerSave(context, settingsObj.optBoolean("smartDelayAllowInPowerSave", false))
                }
                if (settingsObj.has("smartDelayExactInPowerSave")) {
                    SmartDelayPrefs.setExactAlarmsInPowerSave(context, settingsObj.optBoolean("smartDelayExactInPowerSave", false))
                }
                if (settingsObj.has("smartDelayMinConfidence")) {
                    SmartDelayPrefs.setMinConfidencePercent(
                        context,
                        settingsObj.optInt("smartDelayMinConfidence", SmartDelayPrefs.DEFAULT_MIN_CONFIDENCE_PERCENT)
                    )
                }
                if (settingsObj.has("smartDelayMinDelayMinutes")) {
                    SmartDelayPrefs.setMinDelayMinutes(
                        context,
                        settingsObj.optInt("smartDelayMinDelayMinutes", SmartDelayPrefs.DEFAULT_MIN_DELAY_MINUTES)
                    )
                }
                if (settingsObj.has("lockscreenPublic")) {
                    LiveNotificationPrefs.setLockscreenPublic(context, settingsObj.optBoolean("lockscreenPublic", false))
                }
                if (settingsObj.has("showCarrierLinkInNowBar")) {
                    LiveNotificationPrefs.setShowCarrierLink(context, settingsObj.optBoolean("showCarrierLinkInNowBar", true))
                }
                settingsObj.optString("nowBarAccentMode").takeIf { it.isNotBlank() }?.let {
                    LiveNotificationPrefs.setAccentMode(context, NowBarAccentMode.fromId(it))
                }
                if (settingsObj.has("nowBarCmeliakSwatchIndex")) {
                    LiveNotificationPrefs.setCmeliakSwatchIndex(context, settingsObj.optInt("nowBarCmeliakSwatchIndex", 0))
                }
                if (settingsObj.has("showHeaderZsskButton")) {
                    AppUiStyle.setShowHeaderZsskButton(context, settingsObj.optBoolean("showHeaderZsskButton", true))
                }
                if (settingsObj.has("showWebShopTab")) {
                    AppUiStyle.setShowWebShopTab(context, settingsObj.optBoolean("showWebShopTab", true))
                }
                if (settingsObj.has("showPerLegAlarmButtons")) {
                    AppUiStyle.setShowPerLegAlarmButtons(
                        context,
                        settingsObj.optBoolean("showPerLegAlarmButtons", true)
                    )
                }
                if (settingsObj.has("showStationNavigationButtons")) {
                    AppUiStyle.setShowStationNavigationButtons(
                        context,
                        settingsObj.optBoolean("showStationNavigationButtons", true)
                    )
                }
                if (settingsObj.has("showAlightingConnections")) {
                    AppUiStyle.setShowAlightingConnections(
                        context,
                        settingsObj.optBoolean("showAlightingConnections", true)
                    )
                }
                if (settingsObj.has("gtfsAutoCheckPolicy")) {
                    GtfsRepository.setAutoCheckPolicy(
                        context,
                        GtfsAutoCheckPolicy.fromId(settingsObj.optString("gtfsAutoCheckPolicy"))
                    )
                } else if (settingsObj.has("blockAutoGtfsUpdateOnMobileData")) {
                    GtfsRepository.setBlockAutoUpdateOnMobileData(
                        context,
                        settingsObj.optBoolean("blockAutoGtfsUpdateOnMobileData", true)
                    )
                }
                if (settingsObj.has("historicCarrierScope")) {
                    GtfsRepository.setHistoricCarrierScope(
                        context,
                        HistoricCarrierScope.fromPref(settingsObj.optString("historicCarrierScope"))
                    )
                }
                if (settingsObj.has("slovakRailEnabled")) {
                    val wantSk = settingsObj.optBoolean("slovakRailEnabled", true)
                    val canDisableSk = (GtfsRepository.isCzechRailEnabled(context) &&
                        GtfsRepository.hasDownloadedCzechRail(context)) ||
                        (GtfsRepository.isHistoricRailEnabled(context) &&
                            GtfsRepository.hasDownloadedHistoricRail(context))
                    GtfsRepository.setSlovakRailEnabled(context, wantSk || !canDisableSk)
                }
                if (settingsObj.has("personalStatsEnabled")) {
                    PersonalStatsStore.setEnabled(
                        context,
                        settingsObj.optBoolean("personalStatsEnabled", false)
                    )
                }
                settingsObj.optString("appIcon").takeIf { it.isNotBlank() }?.let { iconId ->
                    val target = AppIconOption.fromId(iconId)
                    if (target != AppIconManager.getActiveIcon(context)) {
                        AppIconManager.selectIcon(context, target)
                    }
                }
                settingsRestored = true
            }

            BackupRestoreSummary(
                ticketsAdded = ticketsAdded,
                tripGroupsAdded = groupsAdded,
                favoriteRoutesAdded = favsAdded,
                settingsRestored = settingsRestored
            )
        }
    }
}

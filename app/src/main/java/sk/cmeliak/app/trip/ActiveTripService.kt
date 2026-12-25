package sk.cmeliak.app.trip

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.gtfs.parseGtfsTimeToSec
import sk.cmeliak.app.system.AppIconManager
import sk.cmeliak.app.system.AppIconOption
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.RouteOverrideEngine
import sk.cmeliak.app.tickets.RouteOverrideStore
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.ui.ItineraryBuilder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class NowBarAccentMode(val id: String, @StringRes val labelRes: Int) {
    SYSTEM_PRIMARY("system_primary", R.string.nowbar_accent_system_primary),
    SYSTEM_SECONDARY("system_secondary", R.string.nowbar_accent_system_secondary),
    CARRIER("carrier", R.string.nowbar_accent_carrier),
    CMELIAK_ICON("cmeliak_icon", R.string.nowbar_accent_cmeliak);

    companion object {
        fun fromId(id: String?): NowBarAccentMode =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: SYSTEM_PRIMARY
    }
}

data class NowBarAccentSwatch(
    @StringRes val labelRes: Int,
    val colorInt: Int
)

object NowBarAccentPalette {
    private const val FALLBACK_SYSTEM_PRIMARY = 0xFF0381FE.toInt()
    private const val FALLBACK_SYSTEM_SECONDARY = 0xFF5B8A9C.toInt()

    fun swatchesForIcon(icon: AppIconOption): List<NowBarAccentSwatch> = when (icon) {
        AppIconOption.CMELIAK_770_CLASSIC -> listOf(
            NowBarAccentSwatch(R.string.nowbar_swatch_green, 0xFF178E57.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_red, 0xFFD8321E.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_cream, 0xFFD4BE78.toInt())
        )
        AppIconOption.CMELIAK_770_INDUSTRIAL -> listOf(
            NowBarAccentSwatch(R.string.nowbar_swatch_green, 0xFF178D55.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_yellow, 0xFFE5B617.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_steel, 0xFF4E5861.toInt())
        )
        AppIconOption.CMELIAK_771_SIDE -> listOf(
            NowBarAccentSwatch(R.string.nowbar_swatch_green, 0xFF1A965B.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_red, 0xFFD8321E.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_cream, 0xFFD4BE78.toInt())
        )
        AppIconOption.CMELIAK_770_WINTER -> listOf(
            NowBarAccentSwatch(R.string.nowbar_swatch_ice_blue, 0xFF5B9BB8.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_red, 0xFFD8321E.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_green, 0xFF178E57.toInt())
        )
        AppIconOption.LEGACY_CLASSIC -> listOf(
            NowBarAccentSwatch(R.string.nowbar_swatch_forest, 0xFF2D6A4F.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_amber, 0xFFFFB703.toInt()),
            NowBarAccentSwatch(R.string.nowbar_swatch_mint, 0xFF40916C.toInt())
        )
    }

    fun resolveColorInt(
        mode: NowBarAccentMode,
        swatchIndex: Int,
        activeIcon: AppIconOption,
        carrierColorInt: Int,
        systemPrimaryColorInt: Int,
        systemSecondaryColorInt: Int
    ): Int = when (mode) {
        NowBarAccentMode.SYSTEM_PRIMARY -> systemPrimaryColorInt
        NowBarAccentMode.SYSTEM_SECONDARY -> systemSecondaryColorInt
        NowBarAccentMode.CARRIER -> carrierColorInt
        NowBarAccentMode.CMELIAK_ICON -> {
            val swatches = swatchesForIcon(activeIcon)
            swatches[swatchIndex.coerceIn(0, swatches.lastIndex)].colorInt
        }
    }

    fun resolveForContext(context: Context, carrierColorInt: Int): Int {
        val mode = LiveNotificationPrefs.getAccentMode(context)
        val swatchIdx = LiveNotificationPrefs.getCmeliakSwatchIndex(context)
        val activeIcon = AppIconManager.getActiveIcon(context)
        val sysPrimary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { ContextCompat.getColor(context, android.R.color.system_accent1_500) }
                .getOrDefault(FALLBACK_SYSTEM_PRIMARY)
        } else {
            FALLBACK_SYSTEM_PRIMARY
        }
        val sysSecondary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { ContextCompat.getColor(context, android.R.color.system_accent2_500) }
                .getOrDefault(FALLBACK_SYSTEM_SECONDARY)
        } else {
            FALLBACK_SYSTEM_SECONDARY
        }
        return resolveColorInt(
            mode = mode,
            swatchIndex = swatchIdx,
            activeIcon = activeIcon,
            carrierColorInt = carrierColorInt,
            systemPrimaryColorInt = sysPrimary,
            systemSecondaryColorInt = sysSecondary
        )
    }
}

object LiveNotificationPrefs {
    private const val PREFS_NAME = "cmeliak_live_notif_prefs"
    private const val KEY_LOCKSCREEN_PUBLIC = "lockscreen_public"
    private const val KEY_SHOW_CARRIER_LINK = "show_carrier_link"
    private const val KEY_ACCENT_MODE = "nowbar_accent_mode"
    private const val KEY_CMELIAK_SWATCH_INDEX = "nowbar_cmeliak_swatch_index"

    fun isLockscreenPublic(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LOCKSCREEN_PUBLIC, false)
    }

    fun setLockscreenPublic(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LOCKSCREEN_PUBLIC, enabled)
            .apply()
    }

    fun isShowCarrierLink(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHOW_CARRIER_LINK, true)
    }

    fun setShowCarrierLink(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHOW_CARRIER_LINK, enabled)
            .apply()
    }

    fun getAccentMode(context: Context): NowBarAccentMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACCENT_MODE, null)
        return NowBarAccentMode.fromId(raw)
    }

    fun setAccentMode(context: Context, mode: NowBarAccentMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACCENT_MODE, mode.id)
            .apply()
    }

    fun getCmeliakSwatchIndex(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_CMELIAK_SWATCH_INDEX, 0)
            .coerceAtLeast(0)
    }

    fun setCmeliakSwatchIndex(context: Context, index: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_CMELIAK_SWATCH_INDEX, index.coerceAtLeast(0))
            .apply()
    }
}

data class PromotedNotificationStatus(
    val apiSupported: Boolean,
    val canPostPromoted: Boolean,
    val hasPromotableStructure: Boolean?
)

data class ActiveTripSnapshot(
    val label: String,
    val firstTrainStartEpochMs: Long,
    val delayMinutes: Int,
    val delayTrainLabel: String?,
    val isDemo: Boolean = false,
    val canAdjustDelay: Boolean = true,
    val ticketIds: Set<String> = emptySet(),
    val tripKey: String = ""
) {
    fun matchesTickets(ids: Collection<String>): Boolean {
        if (isDemo || ids.isEmpty() || ticketIds.isEmpty()) return false
        return ids.toSet() == ticketIds
    }

    fun matchesTripKey(key: String): Boolean {
        if (isDemo || key.isBlank() || tripKey.isBlank()) return false
        return tripKey == key
    }
}

object ActiveTripStateStore {
    private const val PREFS_NAME = "cmeliak_active_trip_state"
    private const val KEY_SPEC_JSON = "spec_json"

    fun save(context: Context, spec: LiveTripSpec) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SPEC_JSON, spec.toJson())
            .apply()
    }

    fun load(context: Context): LiveTripSpec? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SPEC_JSON, null)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return LiveTripSpec.fromJson(raw)
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SPEC_JSON)
            .apply()
    }
}

data class LiveSegment(
    val trainLabel: String,
    val fromName: String,
    val toName: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val colorInt: Int,
    val isTransfer: Boolean,
    val carrierId: String = Carrier.ZSSK.id
)

data class LiveStopEvent(
    val name: String,
    val epochMs: Long,
    val trainLabel: String,
    val departureEpochMs: Long = epochMs,
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val isBoardStop: Boolean = false,
    val segmentIndex: Int = -1
)

data class LiveTripSpec(
    val originName: String,
    val destinationName: String,
    val segments: List<LiveSegment>,
    val stops: List<LiveStopEvent>,
    val ticketIds: List<String> = emptyList(),
    val isDemo: Boolean = false,
    /** Per-train-segment delay in minutes (key = train segment index in [segments]). Never carries over! */
    val segmentDelays: Map<Int, Int> = emptyMap(),
    val seatNote: String = ""
) {
    fun toJson(): String {
        val segArr = JSONArray()
        for (s in segments) {
            segArr.put(
                JSONObject().apply {
                    put("train", s.trainLabel)
                    put("from", s.fromName)
                    put("to", s.toName)
                    put("start", s.startEpochMs)
                    put("end", s.endEpochMs)
                    put("color", s.colorInt)
                    put("transfer", s.isTransfer)
                    put("carrier", s.carrierId)
                }
            )
        }
        val stopArr = JSONArray()
        for (st in stops) {
            stopArr.put(
                JSONObject().apply {
                    put("name", st.name)
                    put("time", st.epochMs)
                    put("depTime", st.departureEpochMs)
                    put("train", st.trainLabel)
                    put("lat", st.lat)
                    put("lon", st.lon)
                    put("board", st.isBoardStop)
                    put("segIdx", st.segmentIndex)
                }
            )
        }
        val tArr = JSONArray()
        ticketIds.forEach { tArr.put(it) }
        val delaysObj = JSONObject()
        segmentDelays.forEach { (k, v) -> if (v > 0) delaysObj.put(k.toString(), v) }
        return JSONObject().apply {
            put("origin", originName)
            put("dest", destinationName)
            put("segments", segArr)
            put("stops", stopArr)
            put("ticketIds", tArr)
            put("demo", isDemo)
            put("segmentDelays", delaysObj)
            put("seatNote", seatNote)
        }.toString()
    }

    companion object {
        fun fromJson(raw: String): LiveTripSpec? = runCatching {
            val o = JSONObject(raw)
            val segArr = o.getJSONArray("segments")
            val segs = buildList(segArr.length()) {
                for (i in 0 until segArr.length()) {
                    val s = segArr.getJSONObject(i)
                    add(
                        LiveSegment(
                            trainLabel = s.getString("train"),
                            fromName = s.getString("from"),
                            toName = s.getString("to"),
                            startEpochMs = s.getLong("start"),
                            endEpochMs = s.getLong("end"),
                            colorInt = s.getInt("color"),
                            isTransfer = s.optBoolean("transfer", false),
                            carrierId = s.optString("carrier", Carrier.ZSSK.id)
                        )
                    )
                }
            }
            val stopArr = o.getJSONArray("stops")
            val stops = buildList(stopArr.length()) {
                for (i in 0 until stopArr.length()) {
                    val st = stopArr.getJSONObject(i)
                    val tMs = st.getLong("time")
                    add(
                        LiveStopEvent(
                            name = st.getString("name"),
                            epochMs = tMs,
                            trainLabel = st.getString("train"),
                            departureEpochMs = st.optLong("depTime", tMs),
                            lat = st.optDouble("lat", 0.0),
                            lon = st.optDouble("lon", 0.0),
                            isBoardStop = st.optBoolean("board", false),
                            segmentIndex = st.optInt("segIdx", -1)
                        )
                    )
                }
            }
            val tArr = o.optJSONArray("ticketIds") ?: JSONArray()
            val tids = buildList(tArr.length()) {
                for (i in 0 until tArr.length()) add(tArr.getString(i))
            }
            val parsedDelays = LinkedHashMap<Int, Int>()
            val delaysObj = o.optJSONObject("segmentDelays")
            if (delaysObj != null) {
                val keys = delaysObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val segIdx = k.toIntOrNull()
                    val mins = delaysObj.optInt(k, 0)
                    if (segIdx != null && mins > 0) parsedDelays[segIdx] = mins
                }
            } else {
                val legacyDelay = o.optInt("delayMinutes", 0)
                if (legacyDelay > 0) {
                    val firstTrain = segs.indexOfFirst { !it.isTransfer }
                    if (firstTrain >= 0) parsedDelays[firstTrain] = legacyDelay
                }
            }
            LiveTripSpec(
                originName = o.getString("origin"),
                destinationName = o.getString("dest"),
                segments = segs,
                stops = stops,
                ticketIds = tids,
                isDemo = o.optBoolean("demo", false),
                segmentDelays = parsedDelays,
                seatNote = o.optString("seatNote", "")
            )
        }.getOrNull()
    }
}

/**
 * Rich Android 16/17 Live Updates + One UI 9 Now Bar foreground service.
 * Features color-coded train segments, transfer milestone points, moving Čmeliak tracker icon,
 * 30s live stop ticker, non-truncating concise titles, and direct Doklad / ZSSK actions.
 */
class ActiveTripService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickerJob: Job? = null
    private var disruptionCheckJob: Job? = null
    private var restoreJob: Job? = null
    private var activeSpec: LiveTripSpec? = null
    private val recentDismissTimestamps = ArrayList<Long>()
    private val checkedStopKeys = HashSet<String>()
    private val retriedTunnelKeys = HashSet<String>()
    private val lastConfirmedAnchors = HashMap<Int, TrackAnchor>()
    private val notifiedMissedConnKeys = HashSet<String>()
    private val gpsCheckMutex = Mutex()
    private var isScreenWakeRegistered = false

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action != Intent.ACTION_SCREEN_ON && action != Intent.ACTION_USER_PRESENT) return
            val current = activeSpec ?: return
            val now = System.currentTimeMillis()
            val resolved = LiveTripTimeline.resolve(current, now)
            if (now > resolved.tripEndMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS) {
                finishExpiredTrip(now)
                return
            }
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildRichNotification(current, now))
            scheduleNextMilestoneAlarm(current, now)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        tickerJob?.cancel()
        disruptionCheckJob?.cancel()
        restoreJob?.cancel()
        recentDismissTimestamps.clear()
        cancelGpsAlarm()
        cancelMilestoneAlarm()
        unregisterScreenWakeReceiver()
        isRunning = false
        if (activeSpec == null) {
            _activeTripSnapshot.value = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val recoveredSpec = activeSpec ?: ActiveTripStateStore.load(this)?.also { activeSpec = it }
        when (intent?.action) {
                ACTION_STOP -> {
                recoveredSpec?.let { spec ->
                    val now = System.currentTimeMillis()
                    recordArrivedSegmentDelays(
                        spec = spec,
                        resolved = LiveTripTimeline.resolve(spec, now),
                        nowMs = now,
                        manualStop = true
                    )
                }
                tickerJob?.cancel()
                disruptionCheckJob?.cancel()
                restoreJob?.cancel()
                recentDismissTimestamps.clear()
                cancelGpsAlarm()
                cancelMilestoneAlarm()
                unregisterScreenWakeReceiver()
                activeSpec = null
                checkedStopKeys.clear()
                retriedTunnelKeys.clear()
                lastConfirmedAnchors.clear()
                notifiedMissedConnKeys.clear()
                ActiveTripStateStore.clear(this)
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(NOTIFICATION_ID)
                nm.cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                nm.cancel(MISSED_CONNECTION_NOTIFICATION_ID)
                stopForeground(STOP_FOREGROUND_REMOVE)
                markStoppedAndEmit()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SHIFT_DELAY -> {
                val delta = intent.getIntExtra(EXTRA_DELAY_DELTA, 0)
                val current = recoveredSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                val (updated, _) = LiveTripTimeline.withShiftedDelay(current, now, delta)
                activeSpec = updated
                ActiveTripStateStore.save(this, updated)
                _preAnnouncedDelayPrompt.value = null
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                nm.notify(NOTIFICATION_ID, buildRichNotification(updated, now))
                scheduleNextGpsAlarm(updated, now)
                scheduleNextMilestoneAlarm(updated, now)
                return START_REDELIVER_INTENT
            }
            ACTION_SET_DELAY -> {
                val exactDelay = intent.getIntExtra(EXTRA_DELAY_MINUTES, 0)
                    .coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES)
                val explicitSegIdx = intent.getIntExtra(EXTRA_DELAY_SEGMENT_INDEX, -1).takeIf { it >= 0 }
                val current = recoveredSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                val (updated, _) = LiveTripTimeline.withDelayForCurrentOrTarget(
                    spec = current,
                    nowMs = now,
                    exactMinutes = exactDelay,
                    explicitSegmentIndex = explicitSegIdx
                )
                activeSpec = updated
                ActiveTripStateStore.save(this, updated)
                _preAnnouncedDelayPrompt.value = null
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                nm.notify(NOTIFICATION_ID, buildRichNotification(updated, now))
                scheduleNextGpsAlarm(updated, now)
                scheduleNextMilestoneAlarm(updated, now)
                return START_REDELIVER_INTENT
            }
            ACTION_RESET_DELAY -> {
                val current = recoveredSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                val (updated, _) = LiveTripTimeline.withDelayForCurrentOrTarget(current, now, 0)
                activeSpec = updated
                ActiveTripStateStore.save(this, updated)
                _preAnnouncedDelayPrompt.value = null
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                nm.notify(NOTIFICATION_ID, buildRichNotification(updated, now))
                scheduleNextGpsAlarm(updated, now)
                scheduleNextMilestoneAlarm(updated, now)
                return START_REDELIVER_INTENT
            }
            ACTION_DISMISS_DELAY_SUGGESTION -> {
                _preAnnouncedDelayPrompt.value = null
                getSystemService(NotificationManager::class.java).cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                return START_REDELIVER_INTENT
            }
            ACTION_GPS_CHECK_TICK -> {
                val current = recoveredSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildRichNotification(current, now))
                if (!current.isDemo) {
                    serviceScope.launch {
                        maybeRunScheduledGpsDelayCheck(current, System.currentTimeMillis())
                    }
                }
                return START_REDELIVER_INTENT
            }
            ACTION_LIVE_MILESTONE_TICK -> {
                val current = recoveredSpec ?: return START_NOT_STICKY
                val pm = getSystemService(PowerManager::class.java)
                val wl = runCatching {
                    pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cmeliak:MilestoneTick")?.apply {
                        setReferenceCounted(false)
                        acquire(5_000L)
                    }
                }.getOrNull()
                try {
                    val now = System.currentTimeMillis()
                    val resolved = LiveTripTimeline.resolve(current, now)
                    if (now > resolved.tripEndMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS) {
                        finishExpiredTrip(now)
                        return START_NOT_STICKY
                    }
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, buildRichNotification(current, now))
                    scheduleNextMilestoneAlarm(current, now)
                    return START_REDELIVER_INTENT
                } finally {
                    if (wl?.isHeld == true) runCatching { wl.release() }
                }
            }
            ACTION_REFRESH_NOTIFICATION -> {
                val current = recoveredSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildRichNotification(current, now))
                scheduleNextMilestoneAlarm(current, now)
                return START_STICKY
            }
            ACTION_REFRESH_GPS_TRACKING -> {
                val current = recoveredSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                startForegroundCompat(buildRichNotification(current, now))
                if (!current.isDemo) {
                    scheduleNextGpsAlarm(current, now)
                }
                return START_REDELIVER_INTENT
            }
            ACTION_NOTIFICATION_DISMISSED -> {
                val current = recoveredSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                val resolved = LiveTripTimeline.resolve(current, now)
                val isExpired = now > resolved.tripEndMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS
                if (isExpired) {
                    finishExpiredTrip(now)
                    return START_NOT_STICKY
                }
                val nm = getSystemService(NotificationManager::class.java)
                val channelEnabled = nm?.getNotificationChannel(CHANNEL_ID)?.importance !=
                    NotificationManager.IMPORTANCE_NONE
                val notificationsEnabled = nm?.areNotificationsEnabled() == true && channelEnabled
                val decision = evaluateSwipeRestore(
                    recentDismissMs = recentDismissTimestamps,
                    nowMs = now,
                    isTripActive = activeSpec != null || recoveredSpec != null,
                    isTripExpired = false,
                    wasRecentlyStopped = wasRecentlyStopped(now),
                    notificationsEnabled = notificationsEnabled
                )
                recentDismissTimestamps.clear()
                recentDismissTimestamps.addAll(decision.prunedHistory)
                if (!decision.shouldRestore) {
                    return START_REDELIVER_INTENT
                }
                restoreJob?.cancel()
                restoreJob = serviceScope.launch {
                    delay(decision.delayMs)
                    val specNow = activeSpec ?: return@launch
                    val postNow = System.currentTimeMillis()
                    if (wasRecentlyStopped(postNow)) return@launch
                    val resolvedNow = LiveTripTimeline.resolve(specNow, postNow)
                    if (postNow > resolvedNow.tripEndMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS) {
                        finishExpiredTrip(postNow)
                        return@launch
                    }
                    val rebuilt = buildRichNotification(specNow, postNow, silentRepost = true)
                    if (isRunning) {
                        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, rebuilt)
                    } else {
                        startForegroundCompat(rebuilt)
                    }
                }
                return START_REDELIVER_INTENT
            }
        }

        val isRestoreAction = intent?.action == ACTION_RESTORE_PERSISTED
        val fromBackgroundRestore = intent?.getBooleanExtra(EXTRA_FROM_BACKGROUND_RESTORE, false) == true
        val specJson = intent?.getStringExtra(EXTRA_SPEC_JSON)
        val parsedFromIntent = specJson?.let { LiveTripSpec.fromJson(it) }
        val spec = parsedFromIntent ?: recoveredSpec
        if (spec == null || spec.segments.isEmpty()) {
            ActiveTripStateStore.clear(this)
            markStoppedAndEmit()
            stopSelf()
            return START_NOT_STICKY
        }

        val nowStart = System.currentTimeMillis()
        if (parsedFromIntent == null || isRestoreAction) {
            val resolvedRestored = LiveTripTimeline.resolve(spec, nowStart)
            if (nowStart > resolvedRestored.tripEndMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS) {
                ActiveTripStateStore.clear(this)
                activeSpec = null
                markStoppedAndEmit(nowStart)
                stopSelf()
                return START_NOT_STICKY
            }
        }

        clearRecentStopMarker()
        disruptionCheckJob?.cancel()
        restoreJob?.cancel()
        recentDismissTimestamps.clear()
        _preAnnouncedDelayPrompt.value = null
        activeSpec = spec
        isRunning = true
        ActiveTripStateStore.save(this, spec)
        checkedStopKeys.clear()
        retriedTunnelKeys.clear()
        lastConfirmedAnchors.clear()
        notifiedMissedConnKeys.clear()
        _missedConnectionAlert.value = null
        ensureChannel()
        val initialNotification = buildRichNotification(spec, nowStart, silentRepost = isRestoreAction)
        startForegroundCompat(initialNotification, allowLocationType = !fromBackgroundRestore)
        registerScreenWakeReceiver()
        if (!spec.isDemo) {
            scheduleNextGpsAlarm(spec, nowStart)
            scheduleNextMilestoneAlarm(spec, nowStart)
        }
        if (parsedFromIntent != null && !isRestoreAction && !spec.isDemo) {
            disruptionCheckJob = serviceScope.launch {
                val disruptions = runCatching {
                    DisruptionRepository(applicationContext).fetchLatest(force = false)
                }.getOrDefault(emptyList())
                if (activeSpec !== spec) return@launch
                val match = DisruptionMatcher.matchPreAnnouncedDelayForSegments(
                    segments = spec.segments,
                    disruptions = disruptions,
                    nowMs = System.currentTimeMillis()
                ) ?: return@launch
                if ((spec.segmentDelays[match.segmentIndex] ?: 0) > 0) return@launch
                _preAnnouncedDelayPrompt.value = match
                postPreAnnouncedDelayNotification(match)
            }
        }

        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            val nm = getSystemService(NotificationManager::class.java)
            // Battery-friendly 60s tick (SystemUI ticks chronometer seconds natively without waking the app)
            val tickMs = if (spec.isDemo) 5_000L else 60_000L
            while (isActive) {
                delay(tickMs)
                val current = activeSpec ?: break
                val now = System.currentTimeMillis()
                val updated = buildRichNotification(current, now)
                nm.notify(NOTIFICATION_ID, updated)

                if (!current.isDemo) {
                    maybeRunScheduledGpsDelayCheck(current, now)
                }

                val resolved = LiveTripTimeline.resolve(current, now)
                if (now > resolved.tripEndMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS) {
                    finishExpiredTrip(now)
                    break
                }
            }
        }
        return START_REDELIVER_INTENT
    }

    private fun finishExpiredTrip(nowMs: Long) {
        activeSpec?.let { spec ->
            recordArrivedSegmentDelays(spec, LiveTripTimeline.resolve(spec, nowMs), nowMs)
        }
        tickerJob?.cancel()
        restoreJob?.cancel()
        recentDismissTimestamps.clear()
        cancelGpsAlarm()
        cancelMilestoneAlarm()
        unregisterScreenWakeReceiver()
        activeSpec = null
        checkedStopKeys.clear()
        retriedTunnelKeys.clear()
        lastConfirmedAnchors.clear()
        notifiedMissedConnKeys.clear()
        ActiveTripStateStore.clear(this)
        getSystemService(NotificationManager::class.java)?.apply {
            cancel(NOTIFICATION_ID)
            cancel(DELAY_SUGGEST_NOTIFICATION_ID)
            cancel(MISSED_CONNECTION_NOTIFICATION_ID)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        markStoppedAndEmit(nowMs)
        stopSelf()
    }

    private fun registerScreenWakeReceiver() {
        if (isScreenWakeRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenWakeReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isScreenWakeRegistered = true
        }
    }

    private fun unregisterScreenWakeReceiver() {
        if (!isScreenWakeRegistered) return
        runCatching { unregisterReceiver(screenWakeReceiver) }
        isScreenWakeRegistered = false
    }

    private fun scheduleNextMilestoneAlarm(spec: LiveTripSpec, nowMs: Long) {
        if (spec.isDemo) {
            cancelMilestoneAlarm()
            return
        }
        val resolved = LiveTripTimeline.resolve(spec, nowMs)
        val nextMs = LiveTripTimeline.nextNotificationMilestoneEpochMs(resolved, nowMs)
        if (nextMs == null) {
            cancelMilestoneAlarm()
            return
        }
        val am = getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getService(
            this,
            LIVE_MILESTONE_REQ_CODE,
            Intent(this, ActiveTripService::class.java).apply { action = ACTION_LIVE_MILESTONE_TICK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = nextMs.coerceAtLeast(nowMs + 1_000L)
        if (TripAlarmReceiver.canScheduleExactAlarms(this)) {
            val exactOk = runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                true
            }.getOrDefault(false)
            if (exactOk) return
        }
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    private fun cancelMilestoneAlarm() {
        val am = getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getService(
            this,
            LIVE_MILESTONE_REQ_CODE,
            Intent(this, ActiveTripService::class.java).apply { action = ACTION_LIVE_MILESTONE_TICK },
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            am.cancel(pi)
            pi.cancel()
        }
    }

    private fun startForegroundCompat(notification: Notification, allowLocationType: Boolean = true) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val wantLocation = allowLocationType &&
                SmartDelayPrefs.isEnabled(this) &&
                SmartDelayPrefs.hasFineLocation(this)
            val fgsType = if (wantLocation) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            try {
                startForeground(NOTIFICATION_ID, notification, fgsType)
                startedWithoutLocationType = !wantLocation && !allowLocationType
            } catch (_: Exception) {
                startedWithoutLocationType = true
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            }
        } else {
            startedWithoutLocationType = false
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_live_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notif_channel_live_desc)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)

        val suggestChannel = NotificationChannel(
            CHANNEL_DELAY_SUGGEST,
            getString(R.string.notif_channel_delay_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.notif_channel_delay_desc)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(suggestChannel)

        val missedConnChannel = NotificationChannel(
            CHANNEL_MISSED_CONNECTION,
            getString(R.string.notif_channel_missed_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.notif_channel_missed_desc)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(missedConnChannel)
    }

    private fun scheduleNextGpsAlarm(spec: LiveTripSpec, nowMs: Long) {
        if (spec.isDemo || !SmartDelayPrefs.isEnabled(this) || !SmartDelayPrefs.hasAllRequiredPermissions(this)) {
            cancelGpsAlarm()
            return
        }
        val minDelayMinutes = SmartDelayPrefs.getMinDelayMinutes(this)
        val nextCheck = SmartDelayEstimator.buildCheckSchedule(spec, minDelayMinutes)
            .firstOrNull { ch -> ch.key !in checkedStopKeys && ch.triggerEpochMs > nowMs - 240_000L }
        if (nextCheck == null) {
            cancelGpsAlarm()
            return
        }

        val am = getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getService(
            this,
            GPS_ALARM_REQ_CODE,
            Intent(this, ActiveTripService::class.java).apply { action = ACTION_GPS_CHECK_TICK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = nextCheck.triggerEpochMs.coerceAtLeast(nowMs + 1_000L)
        val isPowerSave = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        val useExact = SmartDelayEstimator.shouldUseExactAlarm(
            exactAlarmsEnabled = SmartDelayPrefs.isExactAlarmsEnabled(this),
            canScheduleExactAlarms = canExact,
            isPowerSaveMode = isPowerSave,
            allowExactInPowerSave = SmartDelayPrefs.isExactAlarmsInPowerSave(this)
        )
        runCatching {
            if (useExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        }
    }

    private fun scheduleSingleGpsRetryAlarm(triggerAtMs: Long) {
        val am = getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getService(
            this,
            GPS_ALARM_REQ_CODE,
            Intent(this, ActiveTripService::class.java).apply { action = ACTION_GPS_CHECK_TICK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val clampedTrigger = triggerAtMs.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val isPowerSave = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        val useExact = SmartDelayEstimator.shouldUseExactAlarm(
            exactAlarmsEnabled = SmartDelayPrefs.isExactAlarmsEnabled(this),
            canScheduleExactAlarms = canExact,
            isPowerSaveMode = isPowerSave,
            allowExactInPowerSave = SmartDelayPrefs.isExactAlarmsInPowerSave(this)
        )
        runCatching {
            if (useExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, clampedTrigger, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, clampedTrigger, pi)
            }
        }
    }

    private fun cancelGpsAlarm() {
        val am = getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getService(
            this,
            GPS_ALARM_REQ_CODE,
            Intent(this, ActiveTripService::class.java).apply { action = ACTION_GPS_CHECK_TICK },
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            am.cancel(pi)
            pi.cancel()
        }
    }

    /**
     * Wakes CPU + GPS briefly on scheduled arrival and departure times of each stop
     * when Smart GPS Delay checks are enabled with Precise + Always Background Location,
     * respecting the user's Battery Saver policy.
     */
    private suspend fun maybeRunScheduledGpsDelayCheck(spec: LiveTripSpec, nowMs: Long) {
        gpsCheckMutex.withLock {
            val latestSpec = activeSpec ?: spec
            if (!SmartDelayPrefs.isEnabled(this) || !SmartDelayPrefs.hasAllRequiredPermissions(this)) {
                cancelGpsAlarm()
                return
            }
            val pm = getSystemService(PowerManager::class.java)
            val isPowerSave = pm?.isPowerSaveMode == true
            val allowPowerSave = SmartDelayPrefs.isAllowInPowerSave(this)
            if (!SmartDelayEstimator.shouldRunGpsCheck(
                    gpsEnabled = true,
                    hasPermissions = true,
                    isPowerSaveMode = isPowerSave,
                    allowGpsInPowerSave = allowPowerSave
                )
            ) {
                scheduleNextGpsAlarm(latestSpec, nowMs)
                return
            }

            val minDelayMinutes = SmartDelayPrefs.getMinDelayMinutes(this)
            val minConfidencePercent = SmartDelayPrefs.getMinConfidencePercent(this)
            val schedule = SmartDelayEstimator.buildCheckSchedule(latestSpec, minDelayMinutes)
            val dueCheck = schedule.firstOrNull { ch ->
                ch.key !in checkedStopKeys && nowMs in ch.triggerEpochMs..(ch.triggerEpochMs + 240_000L)
            }
            if (dueCheck == null) {
                scheduleNextGpsAlarm(latestSpec, nowMs)
                return
            }

            checkedStopKeys.add(dueCheck.key)
            val legStopsRaw = latestSpec.stops.filter {
                LiveTripTimeline.resolveStopSegmentIndex(it, latestSpec.segments) == dueCheck.segmentIndex &&
                    it.lat != 0.0 && it.lon != 0.0
            }
            if (dueCheck.stopIndexInLeg !in legStopsRaw.indices) {
                scheduleNextGpsAlarm(latestSpec, System.currentTimeMillis())
                return
            }

            val wl = runCatching {
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cmeliak:GpsDelayCheck")?.apply {
                    setReferenceCounted(false)
                    acquire(30_000L)
                }
            }.getOrNull()

            var scheduledTunnelRetry = false
            try {
                val loc = requestSingleLocationFix(timeoutMs = 20_000L)
                if (loc == null) {
                    val retryPowerAllowed = pm?.isPowerSaveMode != true || SmartDelayPrefs.isAllowInPowerSave(this)
                    if (dueCheck.key !in retriedTunnelKeys && retryPowerAllowed) {
                        retriedTunnelKeys.add(dueCheck.key)
                        checkedStopKeys.remove(dueCheck.key)
                        scheduleSingleGpsRetryAlarm(System.currentTimeMillis() + 120_000L)
                        scheduledTunnelRetry = true
                    }
                    return
                }
                val ageMs = ((SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos) / 1_000_000L)
                    .coerceAtLeast(0L)
                val sample = GpsSample(
                    lat = loc.latitude,
                    lon = loc.longitude,
                    accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else 100f,
                    speedMps = if (loc.hasSpeed()) loc.speed else null,
                    ageMs = ageMs,
                    bearingDegrees = if (loc.hasBearing()) loc.bearing else null
                )
                val legDelayMin = (latestSpec.segmentDelays[dueCheck.segmentIndex] ?: 0)
                    .coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES)
                val segmentPolylines = withContext(Dispatchers.Default) {
                    val rail = RailTrackNetwork.load(this@ActiveTripService)
                    if (rail != null && legStopsRaw.size >= 2) {
                        List(legStopsRaw.lastIndex) { i ->
                            val a = legStopsRaw[i]
                            val b = legStopsRaw[i + 1]
                            rail.routeSegment(a.lat, a.lon, b.lat, b.lon)
                        }
                    } else null
                }
                val outcome = SmartDelayEstimator.estimateDetailed(
                    stops = legStopsRaw,
                    targetStopIndex = dueCheck.stopIndexInLeg,
                    nowMs = System.currentTimeMillis(),
                    currentAppliedDelayMinutes = legDelayMin,
                    gps = sample,
                    phase = dueCheck.phase,
                    minDelayMinutes = minDelayMinutes,
                    minConfidencePercent = minConfidencePercent,
                    segmentPolylines = segmentPolylines,
                    lastAnchor = lastConfirmedAnchors[dueCheck.segmentIndex]
                )
                outcome.updatedAnchor?.let { anchor ->
                    lastConfirmedAnchors[dueCheck.segmentIndex] = anchor.copy(segmentIndex = dueCheck.segmentIndex)
                }
                val estimate = outcome.estimate ?: return

                postDelayApprovalNotification(estimate, dueCheck.segmentIndex)
            } finally {
                if (wl?.isHeld == true) {
                    runCatching { wl.release() }
                }
                if (!scheduledTunnelRetry) {
                    scheduleNextGpsAlarm(activeSpec ?: latestSpec, System.currentTimeMillis())
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingleLocationFix(timeoutMs: Long): Location? {
        val lm = getSystemService(LocationManager::class.java) ?: return null
        val gpsEnabled = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val secondaryProvider = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false) ->
                LocationManager.FUSED_PROVIDER
            runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
                LocationManager.NETWORK_PROVIDER
            else -> null
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (gpsEnabled || secondaryProvider != null)) {
            val liveFix = coroutineScope {
                val gpsDeferred = if (gpsEnabled) {
                    async { querySingleProviderFix(lm, LocationManager.GPS_PROVIDER, timeoutMs) }
                } else null
                val fallbackDeferred = if (secondaryProvider != null) {
                    async { querySingleProviderFix(lm, secondaryProvider, minOf(timeoutMs, 10_000L)) }
                } else null

                val gpsLoc = gpsDeferred?.await()
                if (gpsLoc != null && (!gpsLoc.hasAccuracy() || gpsLoc.accuracy <= 80f)) {
                    fallbackDeferred?.cancel()
                    return@coroutineScope gpsLoc
                }
                val fbLoc = fallbackDeferred?.await()
                when {
                    gpsLoc != null && fbLoc != null ->
                        if (fbLoc.accuracy < gpsLoc.accuracy) fbLoc else gpsLoc
                    else -> gpsLoc ?: fbLoc
                }
            }
            if (liveFix != null) {
                val acc = if (liveFix.hasAccuracy()) liveFix.accuracy else null
                if (SmartDelayEstimator.shouldRefineFix(acc)) {
                    val refineProvider = if (gpsEnabled) LocationManager.GPS_PROVIDER else secondaryProvider
                    if (refineProvider != null) {
                        val refined = querySingleProviderFix(
                            lm,
                            refineProvider,
                            SmartDelayEstimator.COARSE_FIX_REFINE_TIMEOUT_MS
                        )
                        if (refined != null && refined.hasAccuracy() &&
                            (!liveFix.hasAccuracy() || refined.accuracy <= liveFix.accuracy)
                        ) {
                            return refined
                        }
                    }
                }
                return liveFix
            }
        }

        // Last-resort check of recent cached fix (<= 30 s old)
        val nowElapsed = SystemClock.elapsedRealtimeNanos()
        val candidates = listOfNotNull(
            LocationManager.GPS_PROVIDER.takeIf { gpsEnabled },
            secondaryProvider
        ).mapNotNull { prov ->
            runCatching { lm.getLastKnownLocation(prov) }.getOrNull()
        }.filter { loc ->
            ((nowElapsed - loc.elapsedRealtimeNanos) / 1_000_000L) in 0L..30_000L
        }
        return candidates.minByOrNull { if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE }
    }

    @SuppressLint("MissingPermission")
    private suspend fun querySingleProviderFix(
        lm: LocationManager,
        provider: String,
        timeoutMs: Long
    ): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val cs = CancellationSignal()
                cont.invokeOnCancellation { cs.cancel() }
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val req = LocationRequest.Builder(0L)
                            .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                            .setDurationMillis(timeoutMs)
                            .build()
                        lm.getCurrentLocation(provider, req, cs, mainExecutor) { location ->
                            if (cont.isActive) cont.resume(location)
                        }
                    } else {
                        lm.getCurrentLocation(provider, cs, mainExecutor) { location ->
                            if (cont.isActive) cont.resume(location)
                        }
                    }
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private fun postDelayApprovalNotification(estimate: DelayEstimate, targetSegmentIndex: Int) {
        val approvePending = PendingIntent.getService(
            this,
            711,
            Intent(this, ActiveTripService::class.java).apply {
                action = ACTION_SET_DELAY
                putExtra(EXTRA_DELAY_MINUTES, estimate.estimatedTotalDelayMinutes)
                putExtra(EXTRA_DELAY_SEGMENT_INDEX, targetSegmentIndex)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val reasonText = if (estimate.expectedStopName == estimate.nearestActualStopName) {
            getString(R.string.notif_gps_stopped_at, estimate.nearestActualStopName)
        } else {
            getString(R.string.notif_gps_near_instead, estimate.nearestActualStopName, estimate.expectedStopName)
        }
        val adjustPending = PendingIntent.getActivity(
            this,
            712,
            Intent(this, MainActivity::class.java).apply {
                action = ACTION_OPEN_ADJUST_DELAY
                putExtra(EXTRA_DELAY_MINUTES, estimate.estimatedTotalDelayMinutes)
                putExtra(EXTRA_DELAY_CONFIDENCE, estimate.confidencePercent)
                putExtra(EXTRA_DELAY_REASON, reasonText)
                putExtra(EXTRA_DELAY_SEGMENT_INDEX, targetSegmentIndex)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val ignorePending = PendingIntent.getService(
            this,
            713,
            Intent(this, ActiveTripService::class.java).apply {
                action = ACTION_DISMISS_DELAY_SUGGESTION
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_DELAY_SUGGEST)
            .setSmallIcon(R.drawable.ic_stat_cmeliak)
            .setContentTitle(
                getString(
                    R.string.notif_delay_suggest_title,
                    estimate.estimatedTotalDelayMinutes,
                    estimate.confidencePercent
                )
            )
            .setContentText(reasonText)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(getString(R.string.notif_delay_suggest_big, reasonText, estimate.estimatedTotalDelayMinutes))
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(adjustPending)
            .addAction(0, getString(R.string.notif_action_approve_delay, estimate.estimatedTotalDelayMinutes), approvePending)
            .addAction(0, getString(R.string.notif_action_adjust), adjustPending)
            .addAction(0, getString(R.string.notif_action_ignore), ignorePending)
            .build()

        getSystemService(NotificationManager::class.java).notify(DELAY_SUGGEST_NOTIFICATION_ID, notif)
    }

    private fun postPreAnnouncedDelayNotification(match: PreAnnouncedDelayMatch) {
        val approvePending = PendingIntent.getService(
            this,
            721,
            Intent(this, ActiveTripService::class.java).apply {
                action = ACTION_SET_DELAY
                putExtra(EXTRA_DELAY_MINUTES, match.delayMinutes)
                putExtra(EXTRA_DELAY_SEGMENT_INDEX, match.segmentIndex)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val timestamp = formatDisruptionTimestamp(this, match.disruption.publishedEpochMs)
        val reasonText = buildString {
            append(match.disruption.text)
            if (timestamp.isNotBlank()) {
                append("\n($timestamp)")
            }
        }
        val adjustPending = PendingIntent.getActivity(
            this,
            722,
            Intent(this, MainActivity::class.java).apply {
                action = ACTION_OPEN_ADJUST_DELAY
                putExtra(EXTRA_DELAY_MINUTES, match.delayMinutes)
                putExtra(EXTRA_DELAY_CONFIDENCE, -1)
                putExtra(EXTRA_DELAY_REASON, reasonText)
                putExtra(EXTRA_DELAY_SEGMENT_INDEX, match.segmentIndex)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissPending = PendingIntent.getService(
            this,
            723,
            Intent(this, ActiveTripService::class.java).apply {
                action = ACTION_DISMISS_DELAY_SUGGESTION
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_DELAY_SUGGEST)
            .setSmallIcon(R.drawable.ic_stat_cmeliak)
            .setContentTitle(getString(R.string.notif_preannounced_title, match.trainLabel, match.delayMinutes))
            .setContentText(match.disruption.text)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(getString(R.string.notif_preannounced_big, reasonText, match.delayMinutes))
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(adjustPending)
            .addAction(0, getString(R.string.notif_action_yes_delay, match.delayMinutes), approvePending)
            .addAction(0, getString(R.string.notif_action_adjust), adjustPending)
            .addAction(0, getString(R.string.notif_action_no), dismissPending)
            .build()

        getSystemService(NotificationManager::class.java).notify(DELAY_SUGGEST_NOTIFICATION_ID, notif)
    }

    private fun handleMissedConnectionAlert(alert: MissedConnectionAlert?) {
        _missedConnectionAlert.value = alert
        val nm = getSystemService(NotificationManager::class.java)
        if (alert == null) {
            notifiedMissedConnKeys.clear()
            nm.cancel(MISSED_CONNECTION_NOTIFICATION_ID)
            return
        }
        if (!notifiedMissedConnKeys.add(alert.key)) return
        if (activeSpec?.isDemo != true) {
            PersonalStatsStore.recordMissedConnectionAlert(
                context = this,
                alertKey = "missed:${alert.key}",
                detectedAtEpochMs = System.currentTimeMillis()
            )
        }

        val zone = ZoneId.of("Europe/Bratislava")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        val nextDepStr = Instant.ofEpochMilli(alert.nextDepartureEpochMs).atZone(zone).format(timeFmt)
        val searchPending = PendingIntent.getActivity(
            this,
            715,
            Intent(this, MainActivity::class.java).apply {
                action = ACTION_SEARCH_ALTERNATIVE_CONNECTION
                putExtra(EXTRA_ALT_ORIGIN_NAME, alert.hubStationName)
                putExtra(EXTRA_ALT_DEST_NAME, alert.destinationName)
                putExtra(EXTRA_ALT_DEP_EPOCH_MS, alert.delayedArrivalEpochMs + 3 * 60_000L)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val body = getString(
            R.string.notif_missed_body,
            alert.delayMinutes,
            alert.delayedTrainLabel,
            alert.missedTrainLabel,
            alert.hubStationName,
            nextDepStr
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_MISSED_CONNECTION)
            .setSmallIcon(R.drawable.ic_stat_cmeliak)
            .setContentTitle(getString(R.string.notif_missed_title, alert.missedTrainLabel))
            .setContentText(getString(R.string.notif_missed_short))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(searchPending)
            .addAction(0, getString(R.string.notif_missed_action_pick), searchPending)
            .build()

        nm.notify(MISSED_CONNECTION_NOTIFICATION_ID, notif)
    }

    private fun recordArrivedSegmentDelays(
        spec: LiveTripSpec,
        resolved: ResolvedLiveTrip,
        nowMs: Long,
        manualStop: Boolean = false
    ) {
        if (spec.isDemo || !PersonalStatsStore.isEnabled(this)) return
        val firstTrainStart = spec.segments.firstOrNull { !it.isTransfer }?.startEpochMs
            ?: spec.segments.firstOrNull()?.startEpochMs
            ?: 0L
        val baseKey = LiveTripTimeline.buildTripMatchKey(
            originName = spec.originName,
            destinationName = spec.destinationName,
            firstTrainStartEpochMs = firstTrainStart,
            trainLabels = spec.segments.filterNot { it.isTransfer }.map { it.trainLabel }
        )
        resolved.segments.forEachIndexed { idx, seg ->
            val delayMin = (spec.segmentDelays[idx] ?: 0).coerceAtLeast(0)
            if (shouldRecordSegmentArrival(seg, nowMs, delayMin, manualStop)) {
                PersonalStatsStore.recordArrivalOutcome(
                    context = this,
                    legKey = "$baseKey:seg:$idx",
                    arrivalEpochMs = seg.endEpochMs,
                    delayMinutes = delayMin
                )
            }
        }
    }

    private fun buildRichNotification(
        spec: LiveTripSpec,
        nowMs: Long,
        silentRepost: Boolean = false
    ): Notification {
        val zone = ZoneId.of("Europe/Bratislava")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        val resolved = LiveTripTimeline.resolve(spec, nowMs)
        recordArrivedSegmentDelays(spec, resolved, nowMs)
        _liveDelayMinutes.value = resolved.activeDisplayDelayMinutes
        _liveDelayTrainLabel.value = resolved.delayTargetTrainLabel
        _activeTripSnapshot.value = buildSnapshot(spec, nowMs)
        handleMissedConnectionAlert(resolved.missedConnection)

        val shiftedSegments = resolved.segments
        val shiftedStops = resolved.stops

        val tripStartMs = resolved.tripStartMs
        val tripEndMs = resolved.tripEndMs
        val totalDurationMin = ((tripEndMs - tripStartMs) / 60_000L).toInt().coerceAtLeast(1)

        val barLayout = LiveTripTimeline.buildProgressBarLayout(resolved, nowMs)
        val totalUnits = barLayout.totalUnits
        val currentProgressUnits = barLayout.currentProgressUnits

        // Determine current phase for concise, never-truncated title & live subtitle
        val activeSegIdx = resolved.activeSegmentIndex
        val activeSeg = resolved.activeSegment
        val nextSeg = resolved.nextSegment
        val nextStop = if (activeSegIdx != null && activeSeg != null && !activeSeg.isTransfer) {
            shiftedStops.firstOrNull { !it.isBoardStop && it.segmentIndex == activeSegIdx && it.epochMs > nowMs }
        } else null

        val firstTrain = shiftedSegments.firstOrNull { !it.isTransfer }?.trainLabel
            ?: getString(R.string.notif_live_fallback_train)
        val currentDelayMin = resolved.activeDisplayDelayMinutes
        val delaySuffix = if (currentDelayMin > 0) " (+${currentDelayMin}m)" else ""
        val seatSuffix = if (spec.seatNote.isNotBlank()) " • ${spec.seatNote}" else ""
        val title: String
        val subtitle: String
        val compatSubText: String
        val criticalChipText: String
        val countdownTargetMs: Long

        val arrivedChip = getString(R.string.notif_critical_arrived)
        val inMinChip: (Long) -> String = { m -> getString(R.string.notif_critical_min, m.toInt()) }
        val inHourChip: (Long) -> String = { h -> getString(R.string.notif_critical_hour, h.toInt()) }

        when {
            nowMs < tripStartMs -> {
                val minsToDep = ((tripStartMs - nowMs) / 60_000L).coerceAtLeast(1)
                title = "$firstTrain → ${shortenStop(spec.destinationName)}"
                val depStr = Instant.ofEpochMilli(tripStartMs).atZone(zone).format(timeFmt)
                subtitle = getString(
                    R.string.notif_live_dep_subtitle,
                    spec.originName,
                    minsToDep.toInt(),
                    depStr,
                    delaySuffix,
                    seatSuffix
                )
                compatSubText = if (currentDelayMin > 0) {
                    getString(R.string.notif_live_dep_compat_delay, minsToDep.toInt(), currentDelayMin)
                } else {
                    getString(R.string.notif_live_dep_compat, minsToDep.toInt())
                }
                criticalChipText = formatShortCriticalChip(minsToDep, currentDelayMin, isArrived = false, arrivedChip, inMinChip, inHourChip)
                countdownTargetMs = tripStartMs
            }
            activeSeg != null && activeSeg.isTransfer -> {
                val minsLeft = ((activeSeg.endEpochMs - nowMs) / 60_000L).coerceAtLeast(1)
                val nextTrainLabel = nextSeg?.trainLabel ?: getString(R.string.notif_live_next_train_fallback)
                title = getString(R.string.notif_live_transfer_title, shortenStop(activeSeg.fromName))
                subtitle = getString(
                    R.string.notif_live_transfer_subtitle,
                    nextTrainLabel,
                    minsLeft.toInt(),
                    delaySuffix,
                    seatSuffix
                )
                compatSubText = if (currentDelayMin > 0) {
                    getString(R.string.notif_live_transfer_compat_delay, nextTrainLabel, minsLeft.toInt(), currentDelayMin)
                } else {
                    getString(R.string.notif_live_transfer_compat, nextTrainLabel, minsLeft.toInt())
                }
                criticalChipText = formatShortCriticalChip(minsLeft, currentDelayMin, isArrived = false, arrivedChip, inMinChip, inHourChip)
                countdownTargetMs = activeSeg.endEpochMs
            }
            activeSeg != null -> {
                val nextStopName = nextStop?.name ?: activeSeg.toName
                val nextStopEpochMs = nextStop?.epochMs ?: activeSeg.endEpochMs
                val nextStopTimeStr = Instant.ofEpochMilli(nextStopEpochMs).atZone(zone).format(timeFmt)
                val minsToNext = ((nextStopEpochMs - nowMs) / 60_000L).coerceAtLeast(1)

                title = "${activeSeg.trainLabel} • ${shortenStop(nextStopName)}"
                subtitle = getString(
                    R.string.notif_live_stop_subtitle,
                    minsToNext.toInt(),
                    nextStopTimeStr,
                    delaySuffix,
                    shortenStop(activeSeg.toName),
                    seatSuffix
                )
                compatSubText = if (currentDelayMin > 0) {
                    getString(R.string.notif_live_stop_compat_delay, minsToNext.toInt(), currentDelayMin)
                } else {
                    getString(R.string.notif_live_stop_compat, minsToNext.toInt(), nextStopTimeStr)
                }
                criticalChipText = formatShortCriticalChip(minsToNext, currentDelayMin, isArrived = false, arrivedChip, inMinChip, inHourChip)
                countdownTargetMs = nextStopEpochMs
            }
            else -> {
                title = getString(R.string.notif_live_arrived_title, shortenStop(spec.destinationName))
                subtitle = getString(R.string.notif_live_arrived_subtitle, totalDurationMin.toInt())
                compatSubText = getString(R.string.notif_live_arrived_compat)
                criticalChipText = formatShortCriticalChip(0L, 0, isArrived = true, arrivedChip, inMinChip, inHourChip)
                countdownTargetMs = 0L
            }
        }

        // One UI 9 ProgressStyle places the live chronometer directly after contentTitle with zero gap;
        // trailing em-space + non-breaking space keeps clean breathing room without breaking Now Bar promotion.
        val displayTitle = if (countdownTargetMs > nowMs) "$title\u2003" else title

        val openAppIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, ActiveTripService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissRestoreIntent = PendingIntent.getService(
            this,
            DISMISS_RESTORE_REQ_CODE,
            Intent(this, ActiveTripService::class.java).apply { action = ACTION_NOTIFICATION_DISMISSED },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openDokladPending = if (spec.ticketIds.isNotEmpty()) {
            PendingIntent.getActivity(
                this,
                103,
                Intent(this, MainActivity::class.java).apply {
                    action = ACTION_OPEN_TICKETS_FROM_NOW_BAR
                    putStringArrayListExtra(EXTRA_TICKET_IDS, ArrayList(spec.ticketIds))
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else null

        val activeCarrierSegment = when {
            activeSeg != null && !activeSeg.isTransfer -> activeSeg
            nextSeg != null && !nextSeg.isTransfer -> nextSeg
            else -> spec.segments.firstOrNull { !it.isTransfer }
        }
        val activeCarrier = Carrier.fromId(activeCarrierSegment?.carrierId)
        val carrierPending = PendingIntent.getActivity(
            this,
            102 + activeCarrier.ordinal,
            CarrierLauncher.createOpenIntent(this, activeCarrier),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val lockscreenVisibility = if (LiveNotificationPrefs.isLockscreenPublic(this)) {
            Notification.VISIBILITY_PUBLIC
        } else {
            Notification.VISIBILITY_PRIVATE
        }
        val showCarrierLink = LiveNotificationPrefs.isShowCarrierLink(this)
        val carrierAccentColor = activeCarrierSegment?.colorInt ?: COLOR_ZSSK
        val resolvedAccentColor = NowBarAccentPalette.resolveForContext(this, carrierAccentColor)

        // Native Android 16/17 (API 36+) Promoted Ongoing / Live Update with brand-colored Segments, short-transfer Points & Čmeliak tracker
        if (Build.VERSION.SDK_INT >= 36) {
            val segments = barLayout.segments.map { seg ->
                val segColor = if (seg.isTransfer) COLOR_TRANSFER else seg.colorInt
                Notification.ProgressStyle.Segment(seg.length).setColor(segColor)
            }

            // Place milestone points ONLY at short transfers; longer layovers render as grey bars instead
            val points = barLayout.pointPositions.map { pos ->
                Notification.ProgressStyle.Point(pos)
                    .setColor(COLOR_TRANSFER)
            }

            val style = Notification.ProgressStyle()
                .setProgress(currentProgressUnits)
                .setProgressSegments(segments)
                .setProgressPoints(points)
                .setProgressTrackerIcon(Icon.createWithResource(this, R.drawable.ic_stat_cmeliak))
                .setStyledByProgress(true)

            val nb = Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_cmeliak)
                .setColor(resolvedAccentColor)
                .setContentTitle(displayTitle)
                .setContentText(subtitle)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setVisibility(lockscreenVisibility)
                .setContentIntent(openAppIntent)
                .setDeleteIntent(dismissRestoreIntent)
                .setShortCriticalText(criticalChipText)
                .setStyle(style)
                .addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })

            if (silentRepost) {
                nb.setGroup(SILENT_REPOST_GROUP_KEY)
                    .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
            }

            if (lockscreenVisibility == Notification.VISIBILITY_PRIVATE) {
                val publicPlaceholder = Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_cmeliak)
                    .setContentTitle(getString(R.string.notif_live_private_title))
                    .setContentText(getString(R.string.notif_live_private_body))
                    .setOngoing(true)
                    .setCategory(Notification.CATEGORY_TRANSPORT)
                    .build()
                nb.setPublicVersion(publicPlaceholder)
            }

            if (countdownTargetMs > nowMs) {
                nb.setWhen(countdownTargetMs)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
            }
            if (openDokladPending != null) {
                nb.addAction(Notification.Action.Builder(null, getString(R.string.notif_action_ticket), openDokladPending).build())
            }
            if (showCarrierLink) {
                nb.addAction(Notification.Action.Builder(null, activeCarrier.shortLabel, carrierPending).build())
            }
            nb.addAction(Notification.Action.Builder(null, getString(R.string.notif_action_stop), stopIntent).build())
            val built = nb.build().apply {
                flags = flags or Notification.FLAG_ONGOING_EVENT or Notification.FLAG_NO_CLEAR
            }
            _lastNotificationPromotable.value = built.hasPromotableCharacteristics()
            return built
        }

        // Enhanced fallback for Android 10–15 (Xiaomi HyperOS / MIUI, Pixel, Motorola, older Samsung)
        val pct = ((currentProgressUnits * 100) / totalUnits.coerceAtLeast(1)).coerceIn(0, 100)
        val barSlots = 12
        val filledSlots = ((pct * barSlots) / 100).coerceIn(0, barSlots)
        val textProgressBar = buildString {
            repeat(filledSlots) { append('━') }
            append('●')
            repeat((barSlots - filledSlots).coerceAtLeast(0)) { append('─') }
            append("  $pct %")
        }
        val expandedBody = buildString {
            append(subtitle)
            append('\n')
            append(textProgressBar)
            if (spec.segments.size > 1) {
                val routeFlow = spec.segments.filterNot { it.isTransfer }.joinToString(" › ") { it.trainLabel }
                if (routeFlow.isNotBlank()) {
                    append('\n')
                    append(routeFlow)
                }
            }
        }
        val compatVisibility = if (lockscreenVisibility == Notification.VISIBILITY_PUBLIC) {
            NotificationCompat.VISIBILITY_PUBLIC
        } else {
            NotificationCompat.VISIBILITY_PRIVATE
        }
        val publicPlaceholder = if (compatVisibility == NotificationCompat.VISIBILITY_PRIVATE) {
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_cmeliak)
                .setContentTitle(getString(R.string.notif_live_private_title))
                .setContentText(getString(R.string.notif_live_private_body))
                .setOngoing(true)
                .build()
        } else null

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cmeliak)
            .setColor(resolvedAccentColor)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedBody))
            .setSubText(compatSubText)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(compatVisibility)
            .setContentIntent(openAppIntent)
            .setDeleteIntent(dismissRestoreIntent)
            .setProgress(totalUnits, currentProgressUnits, false)

        if (silentRepost) {
            builder.setSilent(true)
        }

        if (publicPlaceholder != null) {
            builder.setPublicVersion(publicPlaceholder)
        }

        if (countdownTargetMs > nowMs) {
            builder.setWhen(countdownTargetMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }
        if (openDokladPending != null) builder.addAction(0, getString(R.string.notif_action_ticket), openDokladPending)
        if (showCarrierLink) builder.addAction(0, activeCarrier.shortLabel, carrierPending)
        builder.addAction(0, getString(R.string.notif_action_stop), stopIntent)
        return builder.build().apply {
            flags = flags or Notification.FLAG_ONGOING_EVENT or Notification.FLAG_NO_CLEAR
        }
    }

    private fun shortenStop(name: String): String {
        return name
            .replace(" hl.st.", "")
            .replace(" os.st.", "")
            .replace(" osob.st.", "")
            .take(18)
    }

    companion object {
        private const val CHANNEL_ID = "cmeliak_live_trip"
        private const val CHANNEL_DELAY_SUGGEST = "cmeliak_delay_suggest"
        private const val CHANNEL_MISSED_CONNECTION = "cmeliak_missed_connection"
        private const val NOTIFICATION_ID = 7701
        private const val DELAY_SUGGEST_NOTIFICATION_ID = 7702
        private const val MISSED_CONNECTION_NOTIFICATION_ID = 7703
        private const val GPS_ALARM_REQ_CODE = 7709
        private const val LIVE_MILESTONE_REQ_CODE = 7710
        private const val DISMISS_RESTORE_REQ_CODE = 7711
        private const val SILENT_REPOST_GROUP_KEY = "cmeliak_live_trip_silent"
        const val ACTION_STOP = "sk.cmeliak.app.trip.STOP"
        const val ACTION_RESTORE_PERSISTED = "sk.cmeliak.app.trip.RESTORE_PERSISTED"
        private const val EXTRA_FROM_BACKGROUND_RESTORE = "from_background_restore"
        const val ACTION_NOTIFICATION_DISMISSED = "sk.cmeliak.app.trip.NOTIFICATION_DISMISSED"
        const val ACTION_SHIFT_DELAY = "sk.cmeliak.app.trip.SHIFT_DELAY"
        const val ACTION_SET_DELAY = "sk.cmeliak.app.trip.SET_DELAY"
        const val ACTION_RESET_DELAY = "sk.cmeliak.app.trip.RESET_DELAY"
        const val ACTION_DISMISS_DELAY_SUGGESTION = "sk.cmeliak.app.trip.DISMISS_DELAY"
        const val ACTION_GPS_CHECK_TICK = "sk.cmeliak.app.trip.GPS_CHECK_TICK"
        const val ACTION_LIVE_MILESTONE_TICK = "sk.cmeliak.app.trip.LIVE_MILESTONE_TICK"
        const val ACTION_REFRESH_GPS_TRACKING = "sk.cmeliak.app.trip.REFRESH_GPS_TRACKING"
        const val ACTION_REFRESH_NOTIFICATION = "sk.cmeliak.app.trip.REFRESH_NOTIFICATION"
        const val ACTION_OPEN_ADJUST_DELAY = "sk.cmeliak.app.trip.OPEN_ADJUST_DELAY"
        const val ACTION_SEARCH_ALTERNATIVE_CONNECTION = "sk.cmeliak.app.trip.SEARCH_ALT_CONN"
        const val EXTRA_ALT_ORIGIN_NAME = "alt_origin_name"
        const val EXTRA_ALT_DEST_NAME = "alt_dest_name"
        const val EXTRA_ALT_DEP_EPOCH_MS = "alt_dep_epoch_ms"
        const val EXTRA_DELAY_DELTA = "delay_delta"
        const val EXTRA_DELAY_MINUTES = "delay_minutes"
        const val EXTRA_DELAY_SEGMENT_INDEX = "delay_segment_index"
        const val EXTRA_DELAY_CONFIDENCE = "delay_confidence"
        const val EXTRA_DELAY_REASON = "delay_reason"
        const val ACTION_OPEN_TICKETS_FROM_NOW_BAR = "sk.cmeliak.app.trip.OPEN_TICKETS"
        internal const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
        internal const val MAX_SHORT_CRITICAL_TEXT_LEN = 7

        private val _liveDelayMinutes = MutableStateFlow(0)
        val liveDelayMinutes: StateFlow<Int> = _liveDelayMinutes.asStateFlow()
        private val _liveDelayTrainLabel = MutableStateFlow<String?>(null)
        val liveDelayTrainLabel: StateFlow<String?> = _liveDelayTrainLabel.asStateFlow()
        private val _missedConnectionAlert = MutableStateFlow<MissedConnectionAlert?>(null)
        val missedConnectionAlert: StateFlow<MissedConnectionAlert?> = _missedConnectionAlert.asStateFlow()
        private val _preAnnouncedDelayPrompt = MutableStateFlow<PreAnnouncedDelayMatch?>(null)
        val preAnnouncedDelayPrompt: StateFlow<PreAnnouncedDelayMatch?> = _preAnnouncedDelayPrompt.asStateFlow()
        private val _lastNotificationPromotable = MutableStateFlow<Boolean?>(null)
        val lastNotificationPromotable: StateFlow<Boolean?> = _lastNotificationPromotable.asStateFlow()
        private val _activeTripSnapshot = MutableStateFlow<ActiveTripSnapshot?>(null)
        val activeTripSnapshot: StateFlow<ActiveTripSnapshot?> = _activeTripSnapshot.asStateFlow()
        private val _stopVersion = MutableStateFlow(0L)
        val stopVersion: StateFlow<Long> = _stopVersion.asStateFlow()
        internal const val RECENT_STOP_GRACE_MS = 2_500L
        internal const val MANUAL_STOP_ARRIVAL_GRACE_MS = 10 * 60_000L

        internal fun shouldRecordSegmentArrival(
            seg: LiveSegment,
            nowMs: Long,
            delayMinutes: Int,
            manualStop: Boolean
        ): Boolean {
            if (seg.isTransfer) return false
            if (nowMs >= seg.endEpochMs) return true
            if (!manualStop || nowMs < seg.startEpochMs) return false
            val remainingMs = seg.endEpochMs - nowMs
            if (remainingMs <= MANUAL_STOP_ARRIVAL_GRACE_MS) return true
            val durationMs = (seg.endEpochMs - seg.startEpochMs).coerceAtLeast(1L)
            return delayMinutes > 0 && nowMs >= seg.startEpochMs + durationMs / 2L
        }
        internal const val RESTORE_POST_DELAY_MS = 250L
        internal const val RESTORE_THROTTLE_DELAY_MS = 800L
        internal const val RESTORE_RAPID_GAP_MS = 1_500L
        internal const val RESTORE_WINDOW_MS = 15_000L
        internal const val MAX_RESTORES_IN_WINDOW = 4

        internal data class SwipeRestoreDecision(
            val shouldRestore: Boolean,
            val delayMs: Long,
            val prunedHistory: List<Long>
        )

        internal fun evaluateSwipeRestore(
            recentDismissMs: List<Long>,
            nowMs: Long,
            isTripActive: Boolean,
            isTripExpired: Boolean,
            wasRecentlyStopped: Boolean,
            notificationsEnabled: Boolean
        ): SwipeRestoreDecision {
            val pruned = recentDismissMs.filter { ts -> ts <= nowMs && (nowMs - ts) <= RESTORE_WINDOW_MS }
            if (!isTripActive || isTripExpired || wasRecentlyStopped || !notificationsEnabled) {
                return SwipeRestoreDecision(shouldRestore = false, delayMs = 0L, prunedHistory = pruned)
            }
            if (pruned.size >= MAX_RESTORES_IN_WINDOW) {
                return SwipeRestoreDecision(shouldRestore = false, delayMs = 0L, prunedHistory = pruned)
            }
            val isRapid = pruned.lastOrNull()?.let { (nowMs - it) < RESTORE_RAPID_GAP_MS } == true
            val delayMs = if (isRapid) RESTORE_THROTTLE_DELAY_MS else RESTORE_POST_DELAY_MS
            return SwipeRestoreDecision(
                shouldRestore = true,
                delayMs = delayMs,
                prunedHistory = pruned + nowMs
            )
        }
        @Volatile
        private var lastStoppedAtMs: Long = 0L
        @Volatile
        var isRunning: Boolean = false
            private set
        @Volatile
        var startedWithoutLocationType: Boolean = false
            private set

        internal fun isPersistedTripRestorable(
            spec: LiveTripSpec,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean {
            if (spec.isDemo || spec.segments.isEmpty()) return false
            val resolved = LiveTripTimeline.resolve(spec, nowMs)
            return nowMs <= resolved.tripEndMs + LiveTripTimeline.AUTO_STOP_AFTER_ARRIVAL_MS
        }

        fun restoreIfPersisted(
            context: Context,
            fromBackgroundBroadcast: Boolean = false,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean {
            val appCtx = context.applicationContext
            if (isRunning && isNotificationCurrentlyPosted(appCtx)) return true
            if (wasRecentlyStopped(nowMs)) return false
            val savedSpec = ActiveTripStateStore.load(appCtx) ?: return false
            if (!isPersistedTripRestorable(savedSpec, nowMs)) {
                ActiveTripStateStore.clear(appCtx)
                return false
            }
            val nm = appCtx.getSystemService(NotificationManager::class.java)
            if (nm?.areNotificationsEnabled() == false) return false
            clearRecentStopMarker()
            val intent = Intent(appCtx, ActiveTripService::class.java).apply {
                action = ACTION_RESTORE_PERSISTED
                putExtra(EXTRA_SPEC_JSON, savedSpec.toJson())
                putExtra(EXTRA_FROM_BACKGROUND_RESTORE, fromBackgroundBroadcast)
            }
            val started = runCatching {
                appCtx.startForegroundService(intent)
                true
            }.getOrDefault(false)
            if (started) {
                _activeTripSnapshot.value = buildSnapshot(savedSpec, nowMs, appCtx)
            }
            return started
        }

        fun wasRecentlyStopped(nowMs: Long = System.currentTimeMillis()): Boolean {
            val stoppedAt = lastStoppedAtMs
            return stoppedAt > 0L && (nowMs - stoppedAt) in 0L..RECENT_STOP_GRACE_MS
        }

        internal fun clearRecentStopMarker() {
            lastStoppedAtMs = 0L
        }

        internal fun clearPreAnnouncedDelayPrompt() {
            _preAnnouncedDelayPrompt.value = null
        }

        internal fun markStoppedAndEmit(nowMs: Long = System.currentTimeMillis()) {
            isRunning = false
            startedWithoutLocationType = false
            lastStoppedAtMs = nowMs
            _liveDelayMinutes.value = 0
            _liveDelayTrainLabel.value = null
            _missedConnectionAlert.value = null
            _preAnnouncedDelayPrompt.value = null
            _lastNotificationPromotable.value = null
            _activeTripSnapshot.value = null
            _stopVersion.value += 1L
        }

        internal fun formatShortCriticalChip(
            minutesLeft: Long,
            delayMinutes: Int,
            isArrived: Boolean,
            arrivedLabel: String = "V cieli",
            inMinLabel: (Long) -> String = { m -> "o ${m}m" },
            inHourLabel: (Long) -> String = { h -> "o ${h}h" }
        ): String {
            if (isArrived) return arrivedLabel.take(MAX_SHORT_CRITICAL_TEXT_LEN)
            val safeMins = minutesLeft.coerceAtLeast(1L)
            if (delayMinutes > 0) {
                val timeCandidates = if (safeMins < 60L) {
                    listOf("${safeMins}m")
                } else {
                    val h = safeMins / 60L
                    val m = safeMins % 60L
                    buildList {
                        if (m > 0L && safeMins < 100L) add("${safeMins}m")
                        add("${h}h")
                    }
                }
                val delayCandidates = listOf("+${delayMinutes}m", "+$delayMinutes")
                for (timePart in timeCandidates) {
                    for (delayPart in delayCandidates) {
                        val spaced = "$timePart $delayPart"
                        if (spaced.length <= MAX_SHORT_CRITICAL_TEXT_LEN) return spaced
                        val compact = "$timePart$delayPart"
                        if (compact.length <= MAX_SHORT_CRITICAL_TEXT_LEN) return compact
                    }
                }
            }
            return when {
                safeMins < 60L -> inMinLabel(safeMins)
                safeMins % 60L == 0L -> inHourLabel(safeMins / 60L)
                else -> {
                    val hm = "${safeMins / 60L}h ${safeMins % 60L}m"
                    if (hm.length <= MAX_SHORT_CRITICAL_TEXT_LEN) hm else inHourLabel(safeMins / 60L)
                }
            }.take(MAX_SHORT_CRITICAL_TEXT_LEN)
        }

        fun inspectPromotedStatus(context: Context): PromotedNotificationStatus {
            if (Build.VERSION.SDK_INT < 36) {
                return PromotedNotificationStatus(
                    apiSupported = false,
                    canPostPromoted = false,
                    hasPromotableStructure = null
                )
            }
            val canPost = runCatching {
                context.getSystemService(NotificationManager::class.java)
                    ?.canPostPromotedNotifications() == true
            }.getOrDefault(false)
            val structOk = _lastNotificationPromotable.value ?: probePromotableCharacteristics(context)
            return PromotedNotificationStatus(
                apiSupported = true,
                canPostPromoted = canPost,
                hasPromotableStructure = structOk
            )
        }

        private fun probePromotableCharacteristics(context: Context): Boolean? {
            if (Build.VERSION.SDK_INT < 36) return null
            return runCatching {
                val style = Notification.ProgressStyle()
                    .setProgress(50)
                    .setProgressSegments(listOf(Notification.ProgressStyle.Segment(100).setColor(COLOR_ZSSK)))
                    .setProgressTrackerIcon(Icon.createWithResource(context, R.drawable.ic_stat_cmeliak))
                Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_cmeliak)
                    .setContentTitle(context.getString(R.string.app_name))
                    .setContentText(context.getString(R.string.notif_critical_probe_body))
                    .setOngoing(true)
                    .setCategory(Notification.CATEGORY_TRANSPORT)
                    .setShortCriticalText(context.getString(R.string.notif_critical_probe_chip))
                    .setStyle(style)
                    .addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
                    .build()
                    .hasPromotableCharacteristics()
            }.getOrNull()
        }

        fun openPromotedNotificationSettings(context: Context) {
            if (Build.VERSION.SDK_INT >= 36) {
                val launched = runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                }.isSuccess
                if (launched) return
            }
            val openedAppNotifs = runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }.isSuccess
            if (openedAppNotifs) return
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

        fun isNotificationCurrentlyPosted(context: Context): Boolean {
            return runCatching {
                context.getSystemService(NotificationManager::class.java)
                    ?.activeNotifications
                    ?.any { it.id == NOTIFICATION_ID } == true
            }.getOrDefault(false)
        }

        fun buildSnapshot(
            spec: LiveTripSpec,
            nowMs: Long = System.currentTimeMillis(),
            context: Context? = null
        ): ActiveTripSnapshot {
            val resolved = LiveTripTimeline.resolve(spec, nowMs)
            val firstTrainStartMs = spec.segments.firstOrNull { !it.isTransfer }?.startEpochMs
                ?: resolved.tripStartMs
            val label = if (spec.isDemo) {
                context?.getString(R.string.notif_demo_label) ?: "Demo: R 916 → Os 7320"
            } else if (spec.originName.isNotBlank() && spec.destinationName.isNotBlank()) {
                val depStr = Instant.ofEpochMilli(firstTrainStartMs)
                    .atZone(ZoneId.of("Europe/Bratislava"))
                    .format(DateTimeFormatter.ofPattern("HH:mm"))
                "${spec.originName} → ${spec.destinationName} ($depStr)"
            } else {
                spec.segments.firstOrNull { !it.isTransfer }?.trainLabel
                    ?: context?.getString(R.string.notif_snapshot_active_fallback)
                    ?: "Aktívna cesta"
            }
            val trainLabels = spec.segments.filterNot { it.isTransfer }.map { it.trainLabel }
            return ActiveTripSnapshot(
                label = label,
                firstTrainStartEpochMs = firstTrainStartMs,
                delayMinutes = resolved.activeDisplayDelayMinutes,
                delayTrainLabel = resolved.delayTargetTrainLabel,
                isDemo = spec.isDemo,
                canAdjustDelay = LiveTripTimeline.shouldShowDelayControls(
                    firstTrainStartEpochMs = firstTrainStartMs,
                    nowMs = nowMs,
                    isDemo = spec.isDemo
                ),
                ticketIds = spec.ticketIds.toSet(),
                tripKey = LiveTripTimeline.buildTripMatchKey(
                    originName = spec.originName,
                    destinationName = spec.destinationName,
                    firstTrainStartEpochMs = firstTrainStartMs,
                    trainLabels = trainLabels
                )
            )
        }

        fun refreshGpsTracking(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, ActiveTripService::class.java).apply {
                action = ACTION_REFRESH_GPS_TRACKING
            }
            runCatching { context.startService(intent) }
        }

        fun refreshNotification(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, ActiveTripService::class.java).apply {
                action = ACTION_REFRESH_NOTIFICATION
            }
            runCatching { context.startService(intent) }
        }
        const val EXTRA_TICKET_IDS = "ticket_ids"
        private const val EXTRA_SPEC_JSON = "spec_json"

        internal const val COLOR_TRANSFER_INT = 0xFF90A4AE.toInt()
        internal const val COLOR_ZSSK_INT = 0xFFFF671F.toInt()
        private val COLOR_TRANSFER = COLOR_TRANSFER_INT
        private val COLOR_ZSSK = COLOR_ZSSK_INT

        internal fun colorForTrain(
            code: String = "",
            hexFallback: String? = null,
            carrier: Carrier = Carrier.ZSSK
        ): Int {
            return if (carrier == Carrier.ZSSK) COLOR_ZSSK else carrier.brandBgColorInt
        }

        fun startForJourney(context: Context, journey: Journey) {
            val zone = ZoneId.of("Europe/Bratislava")
            val dayStart = journey.date.atStartOfDay(zone).toInstant().toEpochMilli()

            val trainLegs = journey.legs.filterIsInstance<JourneyLeg.TrainLeg>()
            val segments = ArrayList<LiveSegment>()
            val stops = ArrayList<LiveStopEvent>()

            trainLegs.forEachIndexed { idx, leg ->
                val startMs = dayStart + leg.depSec * 1000L
                val endMs = dayStart + leg.arrSec * 1000L
                val carrier = Carrier.detect(leg.trip.route, leg.trainLabel, leg.trip.headsign)
                val trainSegIdx = segments.size
                segments.add(
                    LiveSegment(
                        trainLabel = leg.trainLabel,
                        fromName = leg.fromStop.name,
                        toName = leg.toStop.name,
                        startEpochMs = startMs,
                        endEpochMs = endMs,
                        colorInt = colorForTrain(leg.trainLabel, leg.trip.route.colorHex, carrier),
                        isTransfer = false,
                        carrierId = carrier.id
                    )
                )
                stops.add(
                    LiveStopEvent(
                        name = leg.fromStop.name,
                        epochMs = startMs,
                        trainLabel = leg.trainLabel,
                        departureEpochMs = startMs,
                        lat = leg.fromStop.lat,
                        lon = leg.fromStop.lon,
                        isBoardStop = true,
                        segmentIndex = trainSegIdx
                    )
                )
                leg.intermediateStops.forEach { st ->
                    stops.add(
                        LiveStopEvent(
                            name = st.stop.name,
                            epochMs = dayStart + st.arrivalSec * 1000L,
                            trainLabel = leg.trainLabel,
                            departureEpochMs = dayStart + st.departureSec * 1000L,
                            lat = st.stop.lat,
                            lon = st.stop.lon,
                            isBoardStop = false,
                            segmentIndex = trainSegIdx
                        )
                    )
                }
                if (idx < trainLegs.lastIndex) {
                    val nextLeg = trainLegs[idx + 1]
                    val nextStartMs = dayStart + nextLeg.depSec * 1000L
                    if (nextStartMs > endMs) {
                        segments.add(
                            LiveSegment(
                                trainLabel = "Prestup",
                                fromName = leg.toStop.name,
                                toName = nextLeg.fromStop.name,
                                startEpochMs = endMs,
                                endEpochMs = nextStartMs,
                                colorInt = COLOR_TRANSFER,
                                isTransfer = true
                            )
                        )
                    }
                }
            }

            val spec = LiveTripSpec(
                originName = journey.origin.name,
                destinationName = journey.destination.name,
                segments = segments,
                stops = stops
            )
            launchService(context, spec)
        }

        fun startForParsedTickets(
            context: Context,
            tickets: List<StoredTicket>,
            graph: GtfsGraph?
        ) {
            if (tickets.isEmpty()) return
            val baseModel = ItineraryBuilder.fromTickets(tickets, graph, context = context)
            val routeKey = RouteOverrideStore.routeKeyForTickets(tickets)
            val override = RouteOverrideStore(context).load(routeKey)
            val model = RouteOverrideEngine.applyOverrides(baseModel, override, graph)
            val zone = ZoneId.of("Europe/Bratislava")
            val baseDayStart = if (tickets.first().departureEpochMillis > 0L) {
                Instant.ofEpochMilli(tickets.first().departureEpochMillis)
                    .atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
            } else {
                Instant.now().atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
            }

            val segments = ArrayList<LiveSegment>()
            val stops = ArrayList<LiveStopEvent>()
            var fallbackCursor = System.currentTimeMillis() + 5 * 60_000L

            model.legs.forEachIndexed { idx, leg ->
                var startMs = if (leg.depTime.contains(':')) {
                    baseDayStart + parseGtfsTimeToSec(leg.depTime) * 1000L
                } else fallbackCursor
                while (idx > 0 && startMs < fallbackCursor - 12 * 3600_000L) {
                    startMs += 86_400_000L
                }
                var endMs = if (leg.arrTime.contains(':')) {
                    baseDayStart + parseGtfsTimeToSec(leg.arrTime) * 1000L
                } else startMs + ((leg.durationMinutes ?: 30) * 60_000L)
                while (endMs < startMs) {
                    endMs += 86_400_000L
                }
                fallbackCursor = endMs

                val trainSegIdx = segments.size
                segments.add(
                    LiveSegment(
                        trainLabel = leg.trainCode,
                        fromName = leg.fromName,
                        toName = leg.toName,
                        startEpochMs = startMs,
                        endEpochMs = endMs.coerceAtLeast(startMs + 60_000L),
                        colorInt = colorForTrain(leg.trainCode, carrier = leg.carrier),
                        isTransfer = false,
                        carrierId = leg.carrier.id
                    )
                )
                leg.allStops.filter { it.isActiveSegment }.forEach { st ->
                    val arrStr = st.arrivalTime.ifBlank { st.departureTime }
                    val depStr = st.departureTime.ifBlank { st.arrivalTime }
                    if (arrStr.contains(':')) {
                        var arrMs = baseDayStart + parseGtfsTimeToSec(arrStr) * 1000L
                        while (arrMs < startMs - 6 * 3600_000L) {
                            arrMs += 86_400_000L
                        }
                        var depMs = if (depStr.contains(':')) baseDayStart + parseGtfsTimeToSec(depStr) * 1000L else arrMs
                        while (depMs < arrMs) {
                            depMs += 86_400_000L
                        }
                        stops.add(
                            LiveStopEvent(
                                name = st.name,
                                epochMs = arrMs,
                                trainLabel = leg.trainCode,
                                departureEpochMs = depMs.coerceAtLeast(arrMs),
                                lat = st.lat,
                                lon = st.lon,
                                isBoardStop = st.isBoardStop,
                                segmentIndex = trainSegIdx
                            )
                        )
                    }
                }
                if (idx < model.legs.lastIndex) {
                    val nextLeg = model.legs[idx + 1]
                    var nextStartMs = if (nextLeg.depTime.contains(':')) {
                        baseDayStart + parseGtfsTimeToSec(nextLeg.depTime) * 1000L
                    } else endMs + 5 * 60_000L
                    while (nextStartMs < endMs - 12 * 3600_000L) {
                        nextStartMs += 86_400_000L
                    }
                    if (nextStartMs > endMs) {
                        segments.add(
                            LiveSegment(
                                trainLabel = "Prestup",
                                fromName = leg.toName,
                                toName = nextLeg.fromName,
                                startEpochMs = endMs,
                                endEpochMs = nextStartMs,
                                colorInt = COLOR_TRANSFER,
                                isTransfer = true
                            )
                        )
                    }
                }
            }

            val combinedSeat = tickets.mapNotNull { it.seatNote.takeIf { s -> s.isNotBlank() } }.distinct().joinToString(" / ")
            val spec = LiveTripSpec(
                originName = tickets.first().origin.ifBlank { model.legs.firstOrNull()?.fromName ?: "" },
                destinationName = tickets.last().destination.ifBlank { model.legs.lastOrNull()?.toName ?: "" },
                segments = segments,
                stops = stops,
                ticketIds = tickets.map { it.id },
                seatNote = combinedSeat
            )
            launchService(context, spec)
        }

        fun startForTripGroup(context: Context, resolved: ResolvedTripGroup, graph: GtfsGraph?) {
            startForParsedTickets(context, resolved.tickets, graph)
        }

        /**
         * Rich multi-segment live demo (ZSSK R 916 orange -> Zvolen layover bar -> ZSSK Os 7320 orange)
         * ticking every 5 seconds so One UI 9 Now Bar segments & Čmeliak tracker can be previewed live!
         */
        fun startDemoNowBar(context: Context, sampleTicketIds: List<String> = emptyList()) {
            val now = System.currentTimeMillis()
            val seg1Start = now - 14 * 60_000L
            val seg1End = now + 18 * 60_000L
            val trEnd = seg1End + 5 * 60_000L
            val seg2End = trEnd + 16 * 60_000L

            val spec = LiveTripSpec(
                originName = "Lučenec",
                destinationName = "Zvolen mesto",
                segments = listOf(
                    LiveSegment("R 916", "Lučenec", "Zvolen os.st.", seg1Start, seg1End, COLOR_ZSSK, false),
                    LiveSegment(context.getString(R.string.notif_demo_transfer), "Zvolen os.st.", "Zvolen os.st.", seg1End, trEnd, COLOR_TRANSFER, true),
                    LiveSegment("Os 7320", "Zvolen os.st.", "Zvolen mesto", trEnd, seg2End, COLOR_ZSSK, false)
                ),
                stops = listOf(
                    LiveStopEvent("Kriváň", now + 6 * 60_000L, "R 916", segmentIndex = 0),
                    LiveStopEvent("Detva", now + 11 * 60_000L, "R 916", segmentIndex = 0),
                    LiveStopEvent("Zvolen os.st.", seg1End, "R 916", segmentIndex = 0),
                    LiveStopEvent("Zvolen mesto", seg2End, "Os 7320", segmentIndex = 2)
                ),
                ticketIds = sampleTicketIds,
                isDemo = true
            )
            launchService(context, spec)
        }

        private fun launchService(context: Context, spec: LiveTripSpec) {
            clearRecentStopMarker()
            val intent = Intent(context, ActiveTripService::class.java).apply {
                putExtra(EXTRA_SPEC_JSON, spec.toJson())
            }
            context.startForegroundService(intent)
        }

        fun setDelay(context: Context, minutes: Int, segmentIndex: Int = -1) {
            val intent = Intent(context, ActiveTripService::class.java).apply {
                action = ACTION_SET_DELAY
                putExtra(EXTRA_DELAY_MINUTES, minutes.coerceIn(0, LiveTripTimeline.MAX_DELAY_MINUTES))
                if (segmentIndex >= 0) {
                    putExtra(EXTRA_DELAY_SEGMENT_INDEX, segmentIndex)
                }
            }
            runCatching { context.startService(intent) }
        }

        fun shiftDelay(context: Context, deltaMinutes: Int) {
            val intent = Intent(context, ActiveTripService::class.java).apply {
                action = ACTION_SHIFT_DELAY
                putExtra(EXTRA_DELAY_DELTA, deltaMinutes)
            }
            runCatching { context.startService(intent) }
        }

        fun resetDelay(context: Context) {
            val intent = Intent(context, ActiveTripService::class.java).apply {
                action = ACTION_RESET_DELAY
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            ActiveTripStateStore.clear(context)
            runCatching {
                context.getSystemService(NotificationManager::class.java)?.apply {
                    cancel(NOTIFICATION_ID)
                    cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                    cancel(MISSED_CONNECTION_NOTIFICATION_ID)
                }
            }
            markStoppedAndEmit()
            context.stopService(Intent(context, ActiveTripService::class.java))
        }
    }
}

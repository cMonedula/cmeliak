package sk.cmeliak.app.trip

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.gtfs.parseGtfsTimeToSec
import sk.cmeliak.app.tickets.ResolvedTripGroup
import sk.cmeliak.app.tickets.RouteOverrideEngine
import sk.cmeliak.app.tickets.RouteOverrideStore
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.ui.ItineraryBuilder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object LiveNotificationPrefs {
    private const val PREFS_NAME = "cmeliak_live_notif_prefs"
    private const val KEY_LOCKSCREEN_PUBLIC = "lockscreen_public"

    fun isLockscreenPublic(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LOCKSCREEN_PUBLIC, true)
    }

    fun setLockscreenPublic(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LOCKSCREEN_PUBLIC, enabled)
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
    private var activeSpec: LiveTripSpec? = null
    private val checkedStopKeys = HashSet<String>()
    private val notifiedMissedConnKeys = HashSet<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        tickerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                tickerJob?.cancel()
                activeSpec = null
                _liveDelayMinutes.value = 0
                _liveDelayTrainLabel.value = null
                _missedConnectionAlert.value = null
                notifiedMissedConnKeys.clear()
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                nm.cancel(MISSED_CONNECTION_NOTIFICATION_ID)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SHIFT_DELAY -> {
                val delta = intent.getIntExtra(EXTRA_DELAY_DELTA, 0)
                val current = activeSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                val (updated, _) = LiveTripTimeline.withShiftedDelay(current, now, delta)
                activeSpec = updated
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                nm.notify(NOTIFICATION_ID, buildRichNotification(updated, now))
                return START_REDELIVER_INTENT
            }
            ACTION_SET_DELAY -> {
                val exactDelay = intent.getIntExtra(EXTRA_DELAY_MINUTES, 0).coerceIn(0, 240)
                val explicitSegIdx = intent.getIntExtra(EXTRA_DELAY_SEGMENT_INDEX, -1).takeIf { it >= 0 }
                val current = activeSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                val (updated, _) = LiveTripTimeline.withDelayForCurrentOrTarget(
                    spec = current,
                    nowMs = now,
                    exactMinutes = exactDelay,
                    explicitSegmentIndex = explicitSegIdx
                )
                activeSpec = updated
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                nm.notify(NOTIFICATION_ID, buildRichNotification(updated, now))
                return START_REDELIVER_INTENT
            }
            ACTION_RESET_DELAY -> {
                val current = activeSpec ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                val (updated, _) = LiveTripTimeline.withDelayForCurrentOrTarget(current, now, 0)
                activeSpec = updated
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                nm.notify(NOTIFICATION_ID, buildRichNotification(updated, now))
                return START_REDELIVER_INTENT
            }
            ACTION_DISMISS_DELAY_SUGGESTION -> {
                getSystemService(NotificationManager::class.java).cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                return START_REDELIVER_INTENT
            }
        }

        val specJson = intent?.getStringExtra(EXTRA_SPEC_JSON)
        val spec = specJson?.let { LiveTripSpec.fromJson(it) }
        if (spec == null || spec.segments.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        activeSpec = spec
        checkedStopKeys.clear()
        notifiedMissedConnKeys.clear()
        _missedConnectionAlert.value = null
        ensureChannel()
        val initialNotification = buildRichNotification(spec, System.currentTimeMillis())
        startForeground(NOTIFICATION_ID, initialNotification)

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
                    maybeRunArrivalGpsDelayCheck(current, now)
                }

                val resolved = LiveTripTimeline.resolve(current, now)
                if (now > resolved.tripEndMs + 10 * 60_000L) {
                    nm.cancel(DELAY_SUGGEST_NOTIFICATION_ID)
                    nm.cancel(MISSED_CONNECTION_NOTIFICATION_ID)
                    _liveDelayMinutes.value = 0
                    _liveDelayTrainLabel.value = null
                    _missedConnectionAlert.value = null
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    break
                }
            }
        }
        return START_REDELIVER_INTENT
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Aktuálna jazda vlakom (Now Bar)",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Živý prehľad o polohe vlaku, ďalšej zastávke a prestupoch v Now Bar"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)

        val suggestChannel = NotificationChannel(
            CHANNEL_DELAY_SUGGEST,
            "Návrhy meškania (GPS kontrola)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Upozornenie na zistené meškanie pri očakávanom príchode do zastávky so schválením"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(suggestChannel)

        val missedConnChannel = NotificationChannel(
            CHANNEL_MISSED_CONNECTION,
            "Ohrozený prípoj pri meškaní",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Upozornenie, ak meškanie vlaku ohrozuje nasledujúci prestup s ponukou náhradného spoja"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(missedConnChannel)
    }

    /**
     * Wakes GPS briefly (single fix, 12s timeout) ONLY when crossing a stop's expected arrival time,
     * ONLY if the user enabled Smart GPS Delay checks AND granted BOTH Precise + Always Background Location,
     * and NEVER in Battery Saver mode.
     */
    private suspend fun maybeRunArrivalGpsDelayCheck(spec: LiveTripSpec, nowMs: Long) {
        if (!SmartDelayPrefs.isEnabled(this)) return
        val pm = getSystemService(PowerManager::class.java)
        if (pm?.isPowerSaveMode == true) return
        if (!SmartDelayPrefs.hasAllRequiredPermissions(this)) return

        val resolved = LiveTripTimeline.resolve(spec, nowMs)
        val activeSegIdx = resolved.activeSegmentIndex ?: return
        val activeSeg = resolved.activeSegment ?: return
        if (activeSeg.isTransfer) return

        // Only evaluate stops belonging to the CURRENT train segment (never carry over between trains!)
        val legStopsRaw = spec.stops.filter { LiveTripTimeline.resolveStopSegmentIndex(it, spec.segments) == activeSegIdx }
        if (legStopsRaw.isEmpty()) return

        val legDelayMin = resolved.activeDisplayDelayMinutes
        val legDelayMs = legDelayMin * 60_000L
        val targetIdx = legStopsRaw.indexOfFirst { st ->
            if (st.isBoardStop || st.lat == 0.0 || st.lon == 0.0) return@indexOfFirst false
            val expectedArr = st.epochMs + legDelayMs
            val key = "${activeSegIdx}_${st.trainLabel}_${st.name}_${st.epochMs}"
            key !in checkedStopKeys && nowMs in expectedArr..(expectedArr + 120_000L)
        }
        if (targetIdx < 0) return

        val targetStop = legStopsRaw[targetIdx]
        val stopKey = "${activeSegIdx}_${targetStop.trainLabel}_${targetStop.name}_${targetStop.epochMs}"
        checkedStopKeys.add(stopKey)

        val loc = requestSingleLocationFix(timeoutMs = 12_000L) ?: return
        val ageMs = ((SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos) / 1_000_000L).coerceAtLeast(0L)
        val sample = GpsSample(
            lat = loc.latitude,
            lon = loc.longitude,
            accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else 100f,
            speedMps = if (loc.hasSpeed()) loc.speed else null,
            ageMs = ageMs
        )
        val estimate = SmartDelayEstimator.estimate(
            stops = legStopsRaw,
            targetStopIndex = targetIdx,
            nowMs = System.currentTimeMillis(),
            currentAppliedDelayMinutes = legDelayMin,
            gps = sample
        ) ?: return

        postDelayApprovalNotification(estimate, activeSegIdx)
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingleLocationFix(timeoutMs: Long): Location? {
        val lm = getSystemService(LocationManager::class.java) ?: return null
        val provider = when {
            runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) -> LocationManager.GPS_PROVIDER
            runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) -> LocationManager.NETWORK_PROVIDER
            else -> return null
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    val cs = CancellationSignal()
                    cont.invokeOnCancellation { cs.cancel() }
                    runCatching {
                        lm.getCurrentLocation(provider, cs, mainExecutor) { location ->
                            if (cont.isActive) cont.resume(location)
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }
        return runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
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

        val reasonText = "Podľa GPS si pri stanici ${estimate.nearestActualStopName} namiesto ${estimate.expectedStopName}."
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
            .setContentTitle("Možné meškanie +${estimate.estimatedTotalDelayMinutes} min (istota ${estimate.confidencePercent} %)")
            .setContentText(reasonText)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$reasonText Zapísať meškanie +${estimate.estimatedTotalDelayMinutes} min do Now Bar?")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(adjustPending)
            .addAction(0, "Schváliť (+${estimate.estimatedTotalDelayMinutes}m)", approvePending)
            .addAction(0, "Upraviť", adjustPending)
            .addAction(0, "Ignorovať", ignorePending)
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

        val body = "Meškanie +${alert.delayMinutes} min (${alert.delayedTrainLabel}) sa prekrýva s prípojom " +
            "${alert.missedTrainLabel} z ${alert.hubStationName} ($nextDepStr). " +
            "Informuj sa u vlakvedúceho/sprievodcu, alebo si rovno vyber iný."

        val notif = NotificationCompat.Builder(this, CHANNEL_MISSED_CONNECTION)
            .setSmallIcon(R.drawable.ic_stat_cmeliak)
            .setContentTitle("Stíhaš prípoj ${alert.missedTrainLabel}?")
            .setContentText("Informuj sa u vlakvedúceho/sprievodcu, alebo si rovno vyber iný.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(searchPending)
            .addAction(0, "Vybrať iný prípoj", searchPending)
            .build()

        nm.notify(MISSED_CONNECTION_NOTIFICATION_ID, notif)
    }

    private fun buildRichNotification(spec: LiveTripSpec, nowMs: Long): Notification {
        val zone = ZoneId.of("Europe/Bratislava")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        val resolved = LiveTripTimeline.resolve(spec, nowMs)
        _liveDelayMinutes.value = resolved.activeDisplayDelayMinutes
        _liveDelayTrainLabel.value = resolved.delayTargetTrainLabel
        handleMissedConnectionAlert(resolved.missedConnection)

        val shiftedSegments = resolved.segments
        val shiftedStops = resolved.stops

        val tripStartMs = resolved.tripStartMs
        val tripEndMs = resolved.tripEndMs
        val totalDurationMin = ((tripEndMs - tripStartMs) / 60_000L).toInt().coerceAtLeast(1)

        // Compute proportional segment lengths & transfer milestone points
        val segLengths = shiftedSegments.map { seg ->
            ((seg.endEpochMs - seg.startEpochMs) / 60_000L).toInt().coerceAtLeast(2)
        }
        val totalUnits = segLengths.sum().coerceAtLeast(1)

        val currentProgressUnits: Int = when {
            nowMs <= tripStartMs -> 0
            nowMs >= tripEndMs -> totalUnits
            else -> {
                var acc = 0
                var computed = 0
                for (i in shiftedSegments.indices) {
                    val seg = shiftedSegments[i]
                    val len = segLengths[i]
                    if (nowMs >= seg.endEpochMs) {
                        acc += len
                        computed = acc
                    } else if (nowMs >= seg.startEpochMs) {
                        val frac = (nowMs - seg.startEpochMs).toDouble() /
                            (seg.endEpochMs - seg.startEpochMs).coerceAtLeast(1L).toDouble()
                        computed = acc + (len * frac).toInt()
                        break
                    } else {
                        computed = acc
                        break
                    }
                }
                computed.coerceIn(0, totalUnits)
            }
        }

        // Determine current phase for concise, never-truncated title & live subtitle
        val activeSegIdx = resolved.activeSegmentIndex
        val activeSeg = resolved.activeSegment
        val nextSeg = resolved.nextSegment
        val nextStop = if (activeSegIdx != null && activeSeg != null && !activeSeg.isTransfer) {
            shiftedStops.firstOrNull { !it.isBoardStop && it.segmentIndex == activeSegIdx && it.epochMs > nowMs }
        } else null

        val firstTrain = shiftedSegments.firstOrNull { !it.isTransfer }?.trainLabel ?: "Vlak"
        val currentDelayMin = resolved.activeDisplayDelayMinutes
        val delaySuffix = if (currentDelayMin > 0) " (+${currentDelayMin}m)" else ""
        val seatSuffix = if (spec.seatNote.isNotBlank()) " • 💺 ${spec.seatNote}" else ""
        val title: String
        val subtitle: String
        val shortChip: String
        val countdownTargetMs: Long

        when {
            nowMs < tripStartMs -> {
                val minsToDep = ((tripStartMs - nowMs) / 60_000L).coerceAtLeast(1)
                title = "$firstTrain → ${shortenStop(spec.destinationName)}"
                val depStr = Instant.ofEpochMilli(tripStartMs).atZone(zone).format(timeFmt)
                subtitle = "Odchod z ${spec.originName} o $minsToDep min ($depStr)$delaySuffix$seatSuffix"
                shortChip = if (currentDelayMin > 0) "o ${minsToDep}m (+${currentDelayMin})" else "o ${minsToDep} min"
                countdownTargetMs = tripStartMs
            }
            activeSeg != null && activeSeg.isTransfer -> {
                val minsLeft = ((activeSeg.endEpochMs - nowMs) / 60_000L).coerceAtLeast(1)
                val nextTrainLabel = nextSeg?.trainLabel ?: "ďalší vlak"
                title = "Prestup • ${shortenStop(activeSeg.fromName)}"
                subtitle = "Ďalší spoj $nextTrainLabel o $minsLeft min$delaySuffix$seatSuffix"
                shortChip = if (currentDelayMin > 0) "$nextTrainLabel o ${minsLeft}m (+${currentDelayMin})" else "$nextTrainLabel o ${minsLeft}m"
                countdownTargetMs = activeSeg.endEpochMs
            }
            activeSeg != null -> {
                val nextStopName = nextStop?.name ?: activeSeg.toName
                val nextStopEpochMs = nextStop?.epochMs ?: activeSeg.endEpochMs
                val nextStopTimeStr = Instant.ofEpochMilli(nextStopEpochMs).atZone(zone).format(timeFmt)
                val minsToNext = ((nextStopEpochMs - nowMs) / 60_000L).coerceAtLeast(1)

                title = "${activeSeg.trainLabel} • ${shortenStop(nextStopName)}"
                subtitle = "Ďalšia o $minsToNext min ($nextStopTimeStr)$delaySuffix • cieľ ${shortenStop(activeSeg.toName)}$seatSuffix"
                shortChip = if (currentDelayMin > 0) "o ${minsToNext}m • +${currentDelayMin}m" else "o ${minsToNext}m • $nextStopTimeStr"
                countdownTargetMs = nextStopEpochMs
            }
            else -> {
                title = "Cieľ • ${shortenStop(spec.destinationName)}"
                subtitle = "Cesta bola dokončená (${totalDurationMin} min)"
                shortChip = "V cieli"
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

        // Native Android 16/17 (API 36+) Promoted Ongoing / Live Update with multi-color Segments, Points & Tracker Icon!
        if (Build.VERSION.SDK_INT >= 36) {
            val segments = spec.segments.mapIndexed { i, seg ->
                Notification.ProgressStyle.Segment(segLengths[i]).setColor(seg.colorInt)
            }

            // Place milestone points at every transfer boundary between segments
            val points = ArrayList<Notification.ProgressStyle.Point>()
            var pos = 0
            for (i in 0 until spec.segments.lastIndex) {
                pos += segLengths[i]
                if (!spec.segments[i].isTransfer) {
                    points.add(
                        Notification.ProgressStyle.Point(pos)
                            .setColor(Color.WHITE)
                    )
                }
            }

            val style = Notification.ProgressStyle()
                .setProgress(currentProgressUnits)
                .setProgressSegments(segments)
                .setProgressPoints(points)
                .setProgressTrackerIcon(Icon.createWithResource(this, R.drawable.ic_stat_cmeliak))
                .setStyledByProgress(true)

            val nb = Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_cmeliak)
                .setContentTitle(displayTitle)
                .setContentText(subtitle)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setVisibility(lockscreenVisibility)
                .setContentIntent(openAppIntent)
                .setShortCriticalText(shortChip)
                .setStyle(style)
                .setExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })

            if (countdownTargetMs > nowMs) {
                nb.setWhen(countdownTargetMs)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
            }
            if (openDokladPending != null) {
                nb.addAction(Notification.Action.Builder(null, "Doklad", openDokladPending).build())
            }
            nb.addAction(Notification.Action.Builder(null, activeCarrier.shortLabel, carrierPending).build())
            nb.addAction(Notification.Action.Builder(null, "Ukončiť", stopIntent).build())
            return nb.build()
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
        val accentColor = activeCarrierSegment?.colorInt ?: COLOR_R
        val compatVisibility = if (lockscreenVisibility == Notification.VISIBILITY_PUBLIC) {
            NotificationCompat.VISIBILITY_PUBLIC
        } else {
            NotificationCompat.VISIBILITY_PRIVATE
        }
        val publicPlaceholder = if (compatVisibility == NotificationCompat.VISIBILITY_PRIVATE) {
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_cmeliak)
                .setContentTitle("Čmeliak • Aktívna jazda vlakom")
                .setContentText("Odomkni zariadenie pre detaily trasy")
                .setOngoing(true)
                .build()
        } else null

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cmeliak)
            .setColor(accentColor)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedBody))
            .setSubText(shortChip)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(compatVisibility)
            .setContentIntent(openAppIntent)
            .setProgress(totalUnits, currentProgressUnits, false)

        if (publicPlaceholder != null) {
            builder.setPublicVersion(publicPlaceholder)
        }

        if (countdownTargetMs > nowMs) {
            builder.setWhen(countdownTargetMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }
        if (openDokladPending != null) builder.addAction(0, "Doklad", openDokladPending)
        builder.addAction(0, activeCarrier.shortLabel, carrierPending)
        builder.addAction(0, "Ukončiť", stopIntent)
        return builder.build()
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
        const val ACTION_STOP = "sk.cmeliak.app.trip.STOP"
        const val ACTION_SHIFT_DELAY = "sk.cmeliak.app.trip.SHIFT_DELAY"
        const val ACTION_SET_DELAY = "sk.cmeliak.app.trip.SET_DELAY"
        const val ACTION_RESET_DELAY = "sk.cmeliak.app.trip.RESET_DELAY"
        const val ACTION_DISMISS_DELAY_SUGGESTION = "sk.cmeliak.app.trip.DISMISS_DELAY"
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

        private val _liveDelayMinutes = MutableStateFlow(0)
        val liveDelayMinutes: StateFlow<Int> = _liveDelayMinutes.asStateFlow()
        private val _liveDelayTrainLabel = MutableStateFlow<String?>(null)
        val liveDelayTrainLabel: StateFlow<String?> = _liveDelayTrainLabel.asStateFlow()
        private val _missedConnectionAlert = MutableStateFlow<MissedConnectionAlert?>(null)
        val missedConnectionAlert: StateFlow<MissedConnectionAlert?> = _missedConnectionAlert.asStateFlow()
        const val EXTRA_TICKET_IDS = "ticket_ids"
        private const val EXTRA_SPEC_JSON = "spec_json"

        private val COLOR_TRANSFER = Color.parseColor("#78909C")
        private val COLOR_R = Color.parseColor("#FF671F")
        private val COLOR_OS = Color.parseColor("#2E7D32")
        private val COLOR_EX = Color.parseColor("#1565C0")

        private fun colorForTrain(code: String, hexFallback: String? = null, carrier: Carrier = Carrier.ZSSK): Int {
            if (carrier != Carrier.ZSSK) {
                return carrier.brandBgColorInt
            }
            val upper = code.uppercase()
            return when {
                upper.startsWith("OS") -> COLOR_OS
                upper.startsWith("EX") || upper.startsWith("EC") || upper.startsWith("IC") -> COLOR_EX
                else -> COLOR_R
            }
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
            val baseModel = ItineraryBuilder.fromTickets(tickets, graph)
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
                val startMs = if (leg.depTime.contains(':')) {
                    baseDayStart + parseGtfsTimeToSec(leg.depTime) * 1000L
                } else fallbackCursor
                val endMs = if (leg.arrTime.contains(':')) {
                    baseDayStart + parseGtfsTimeToSec(leg.arrTime) * 1000L
                } else startMs + ((leg.durationMinutes ?: 30) * 60_000L)
                fallbackCursor = endMs + 10 * 60_000L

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
                        val arrMs = baseDayStart + parseGtfsTimeToSec(arrStr) * 1000L
                        val depMs = if (depStr.contains(':')) baseDayStart + parseGtfsTimeToSec(depStr) * 1000L else arrMs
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
                    val nextStartMs = if (nextLeg.depTime.contains(':')) {
                        baseDayStart + parseGtfsTimeToSec(nextLeg.depTime) * 1000L
                    } else endMs + 5 * 60_000L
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
         * Rich multi-segment live demo (R 916 orange -> Zvolen transfer dot -> Os 7320 green)
         * ticking every 5 seconds so One UI 9 Now Bar segments, points & Čmeliak tracker can be previewed live!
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
                    LiveSegment("R 916", "Lučenec", "Zvolen os.st.", seg1Start, seg1End, COLOR_R, false),
                    LiveSegment("Prestup", "Zvolen os.st.", "Zvolen os.st.", seg1End, trEnd, COLOR_TRANSFER, true),
                    LiveSegment("Os 7320", "Zvolen os.st.", "Zvolen mesto", trEnd, seg2End, COLOR_OS, false)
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
            val intent = Intent(context, ActiveTripService::class.java).apply {
                putExtra(EXTRA_SPEC_JSON, spec.toJson())
            }
            context.startForegroundService(intent)
        }

        fun setDelay(context: Context, minutes: Int, segmentIndex: Int = -1) {
            val intent = Intent(context, ActiveTripService::class.java).apply {
                action = ACTION_SET_DELAY
                putExtra(EXTRA_DELAY_MINUTES, minutes.coerceIn(0, 240))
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
            context.stopService(Intent(context, ActiveTripService::class.java))
        }
    }
}

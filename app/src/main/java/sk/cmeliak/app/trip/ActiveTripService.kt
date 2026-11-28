package sk.cmeliak.app.trip

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
import sk.cmeliak.app.tickets.StoredTicket
import sk.cmeliak.app.ui.ItineraryBuilder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
    val trainLabel: String
)

data class LiveTripSpec(
    val originName: String,
    val destinationName: String,
    val segments: List<LiveSegment>,
    val stops: List<LiveStopEvent>,
    val ticketIds: List<String> = emptyList(),
    val isDemo: Boolean = false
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
                    put("train", st.trainLabel)
                }
            )
        }
        val tArr = JSONArray()
        ticketIds.forEach { tArr.put(it) }
        return JSONObject().apply {
            put("origin", originName)
            put("dest", destinationName)
            put("segments", segArr)
            put("stops", stopArr)
            put("ticketIds", tArr)
            put("demo", isDemo)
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
                    add(
                        LiveStopEvent(
                            name = st.getString("name"),
                            epochMs = st.getLong("time"),
                            trainLabel = st.getString("train")
                        )
                    )
                }
            }
            val tArr = o.optJSONArray("ticketIds") ?: JSONArray()
            val tids = buildList(tArr.length()) {
                for (i in 0 until tArr.length()) add(tArr.getString(i))
            }
            LiveTripSpec(
                originName = o.getString("origin"),
                destinationName = o.getString("dest"),
                segments = segs,
                stops = stops,
                ticketIds = tids,
                isDemo = o.optBoolean("demo", false)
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        tickerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            tickerJob?.cancel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val specJson = intent?.getStringExtra(EXTRA_SPEC_JSON)
        val spec = specJson?.let { LiveTripSpec.fromJson(it) }
        if (spec == null || spec.segments.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        activeSpec = spec
        ensureChannel()
        val initialNotification = buildRichNotification(spec, System.currentTimeMillis())
        startForeground(NOTIFICATION_ID, initialNotification)

        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            val nm = getSystemService(NotificationManager::class.java)
            val tickMs = if (spec.isDemo) 5_000L else 30_000L
            while (isActive) {
                delay(tickMs)
                val current = activeSpec ?: break
                val now = System.currentTimeMillis()
                val updated = buildRichNotification(current, now)
                nm.notify(NOTIFICATION_ID, updated)
                val endMs = current.segments.last().endEpochMs
                if (now > endMs + 10 * 60_000L) {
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
    }

    private fun buildRichNotification(spec: LiveTripSpec, nowMs: Long): Notification {
        val zone = ZoneId.of("Europe/Bratislava")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

        val tripStartMs = spec.segments.first().startEpochMs
        val tripEndMs = spec.segments.last().endEpochMs
        val totalDurationMin = ((tripEndMs - tripStartMs) / 60_000L).toInt().coerceAtLeast(1)

        // Compute proportional segment lengths & transfer milestone points
        val segLengths = spec.segments.map { seg ->
            ((seg.endEpochMs - seg.startEpochMs) / 60_000L).toInt().coerceAtLeast(2)
        }
        val totalUnits = segLengths.sum().coerceAtLeast(1)

        val currentProgressUnits: Int = when {
            nowMs <= tripStartMs -> 0
            nowMs >= tripEndMs -> totalUnits
            else -> {
                var acc = 0
                var computed = 0
                for (i in spec.segments.indices) {
                    val seg = spec.segments[i]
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
        val activeSeg = spec.segments.firstOrNull { nowMs in it.startEpochMs..it.endEpochMs }
        val nextSeg = spec.segments.firstOrNull { it.startEpochMs > nowMs }
        val nextStop = spec.stops.firstOrNull { it.epochMs > nowMs }

        val firstTrain = spec.segments.firstOrNull { !it.isTransfer }?.trainLabel ?: "Vlak"
        val title: String
        val subtitle: String
        val shortChip: String
        val countdownTargetMs: Long

        when {
            nowMs < tripStartMs -> {
                val minsToDep = ((tripStartMs - nowMs) / 60_000L).coerceAtLeast(1)
                title = "$firstTrain → ${shortenStop(spec.destinationName)}"
                val depStr = Instant.ofEpochMilli(tripStartMs).atZone(zone).format(timeFmt)
                subtitle = "Odchod z ${spec.originName} o $minsToDep min ($depStr)"
                shortChip = "o ${minsToDep} min"
                countdownTargetMs = tripStartMs
            }
            activeSeg != null && activeSeg.isTransfer -> {
                val minsLeft = ((activeSeg.endEpochMs - nowMs) / 60_000L).coerceAtLeast(1)
                val nextTrainLabel = nextSeg?.trainLabel ?: "ďalší vlak"
                title = "Prestup • ${shortenStop(activeSeg.fromName)}"
                subtitle = "Ďalší spoj $nextTrainLabel o $minsLeft min"
                shortChip = "$nextTrainLabel o ${minsLeft}m"
                countdownTargetMs = activeSeg.endEpochMs
            }
            activeSeg != null -> {
                val nextStopName = nextStop?.name ?: activeSeg.toName
                val nextStopEpochMs = nextStop?.epochMs ?: activeSeg.endEpochMs
                val nextStopTimeStr = Instant.ofEpochMilli(nextStopEpochMs).atZone(zone).format(timeFmt)
                val minsToNext = ((nextStopEpochMs - nowMs) / 60_000L).coerceAtLeast(1)

                title = "${activeSeg.trainLabel} • ${shortenStop(nextStopName)}"
                subtitle = "Ďalšia o $minsToNext min ($nextStopTimeStr) • cieľ ${shortenStop(activeSeg.toName)}"
                shortChip = "o ${minsToNext}m • $nextStopTimeStr"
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
                .setVisibility(Notification.VISIBILITY_PUBLIC)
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

        // Fallback for older Android versions
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cmeliak)
            .setContentTitle(displayTitle)
            .setContentText(subtitle)
            .setSubText(shortChip)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent)
            .setProgress(totalUnits, currentProgressUnits, false)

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
        private const val NOTIFICATION_ID = 7701
        const val ACTION_STOP = "sk.cmeliak.app.trip.STOP"
        const val ACTION_OPEN_TICKETS_FROM_NOW_BAR = "sk.cmeliak.app.trip.OPEN_TICKETS"
        const val EXTRA_TICKET_IDS = "ticket_ids"
        private const val EXTRA_SPEC_JSON = "spec_json"

        private val COLOR_TRANSFER = Color.parseColor("#78909C")
        private val COLOR_R = Color.parseColor("#FF671F")
        private val COLOR_OS = Color.parseColor("#2E7D32")
        private val COLOR_EX = Color.parseColor("#1565C0")

        private fun colorForTrain(code: String, hexFallback: String? = null): Int {
            if (!hexFallback.isNullOrBlank()) {
                runCatching { return Color.parseColor("#${hexFallback.removePrefix("#")}") }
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
                segments.add(
                    LiveSegment(
                        trainLabel = leg.trainLabel,
                        fromName = leg.fromStop.name,
                        toName = leg.toStop.name,
                        startEpochMs = startMs,
                        endEpochMs = endMs,
                        colorInt = colorForTrain(leg.trainLabel, leg.trip.route.colorHex),
                        isTransfer = false,
                        carrierId = carrier.id
                    )
                )
                leg.intermediateStops.forEach { st ->
                    stops.add(LiveStopEvent(st.stop.name, dayStart + st.arrivalSec * 1000L, leg.trainLabel))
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
            val model = ItineraryBuilder.fromTickets(tickets, graph)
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

                segments.add(
                    LiveSegment(
                        trainLabel = leg.trainCode,
                        fromName = leg.fromName,
                        toName = leg.toName,
                        startEpochMs = startMs,
                        endEpochMs = endMs.coerceAtLeast(startMs + 60_000L),
                        colorInt = colorForTrain(leg.trainCode),
                        isTransfer = false,
                        carrierId = leg.carrier.id
                    )
                )
                leg.allStops.filter { it.isActiveSegment && !it.isBoardStop }.forEach { st ->
                    val tStr = st.arrivalTime.ifBlank { st.departureTime }
                    if (tStr.contains(':')) {
                        stops.add(LiveStopEvent(st.name, baseDayStart + parseGtfsTimeToSec(tStr) * 1000L, leg.trainCode))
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

            val spec = LiveTripSpec(
                originName = tickets.first().origin.ifBlank { model.legs.firstOrNull()?.fromName ?: "" },
                destinationName = tickets.last().destination.ifBlank { model.legs.lastOrNull()?.toName ?: "" },
                segments = segments,
                stops = stops,
                ticketIds = tickets.map { it.id }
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
                    LiveStopEvent("Kriváň", now + 6 * 60_000L, "R 916"),
                    LiveStopEvent("Detva", now + 11 * 60_000L, "R 916"),
                    LiveStopEvent("Zvolen os.st.", seg1End, "R 916"),
                    LiveStopEvent("Zvolen mesto", seg2End, "Os 7320")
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

        fun stop(context: Context) {
            context.stopService(Intent(context, ActiveTripService::class.java))
        }
    }
}

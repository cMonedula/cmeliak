package sk.cmeliak.app.ui

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sk.cmeliak.app.R
import sk.cmeliak.app.geo.RailTrackNetwork
import sk.cmeliak.app.gtfs.SlovakDateFormat
import sk.cmeliak.app.system.AppIconManager
import sk.cmeliak.app.system.AppIconOption
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class WrappedPosterTheme(
    val id: String,
    @StringRes val labelRes: Int,
    val label: String,
    val bgTop: Int,
    val bgMid: Int,
    val bgBottom: Int,
    val accentPrimary: Int,
    val accentSecondary: Int,
    val accentText: Int,
    val cardFill: Int,
    val cardStroke: Int,
    val textPrimary: Int,
    val textMuted: Int,
    val badgeText: Int
) {
    CMELIAK_CLASSIC(
        id = "cmeliak_classic",
        labelRes = R.string.wrapped_theme_classic,
        label = "Čmeliak 770",
        bgTop = 0xFF071B14.toInt(),
        bgMid = 0xFF10382B.toInt(),
        bgBottom = 0xFF06130E.toInt(),
        accentPrimary = 0xFFF2E8C4.toInt(),
        accentSecondary = 0xFFEF5350.toInt(),
        accentText = 0xFFF5ECCF.toInt(),
        cardFill = 0xB8071711.toInt(),
        cardStroke = 0x52F2E8C4.toInt(),
        textPrimary = 0xFFFFFFFF.toInt(),
        textMuted = 0xE6DCEAE3.toInt(),
        badgeText = 0xFF071B14.toInt()
    ),
    NIGHT_EXPRESS(
        id = "night_express",
        labelRes = R.string.wrapped_theme_night,
        label = "Nočný rýchlik",
        bgTop = 0xFF090E23.toInt(),
        bgMid = 0xFF162552.toInt(),
        bgBottom = 0xFF070B1A.toInt(),
        accentPrimary = 0xFF38BDF8.toInt(),
        accentSecondary = 0xFFFACC15.toInt(),
        accentText = 0xFFBAE6FD.toInt(),
        cardFill = 0xB8080D1F.toInt(),
        cardStroke = 0x5238BDF8.toInt(),
        textPrimary = 0xFFFFFFFF.toInt(),
        textMuted = 0xE6DCE9FA.toInt(),
        badgeText = 0xFF090E23.toInt()
    ),
    ZSSK_SUNSET(
        id = "zssk_sunset",
        labelRes = R.string.wrapped_theme_zssk,
        label = "ZSSK Červená",
        bgTop = 0xFF19070B.toInt(),
        bgMid = 0xFF360D16.toInt(),
        bgBottom = 0xFF100407.toInt(),
        accentPrimary = 0xFFE53935.toInt(),
        accentSecondary = 0xFFFFD166.toInt(),
        accentText = 0xFFFFE5B4.toInt(),
        cardFill = 0xC814070B.toInt(),
        cardStroke = 0x66FF6B6B.toInt(),
        textPrimary = 0xFFFFFFFF.toInt(),
        textMuted = 0xEBF4E2E4.toInt(),
        badgeText = 0xFFFFFFFF.toInt()
    )
}

enum class WrappedPosterBlock(
    val id: String,
    @StringRes val labelRes: Int,
    val label: String,
    val weight: Float,
    val maxHeight: Float
) {
    TIME_AND_PACE("time", R.string.wrapped_block_time, "Čas na cestách", 0.95f, 240f),
    TOP_PLACES_AND_TRAINS("top", R.string.wrapped_block_top, "Top stanice a spoje", 1.55f, 410f),
    ROUTE_MAP("map", R.string.wrapped_block_map, "Mapa ciest", 1.55f, 460f),
    RECORDS_AND_WEEKDAYS("records", R.string.wrapped_block_records, "Rekordy a dni", 1.35f, 320f),
    MONTHLY_ACTIVITY("monthly", R.string.wrapped_block_monthly, "Mesiace a štýl", 1.25f, 300f),
    SPENDING("spending", R.string.wrapped_block_spending, "Výdavky", 0.85f, 210f),
    PERSONAL_STATS("personal", R.string.wrapped_block_personal, "Meškania a budíky", 0.95f, 230f)
}

data class PosterLayoutPlan(
    val headerTop: Float,
    val headerBottom: Float,
    val heroTop: Float,
    val heroBottom: Float,
    val blocks: List<Pair<WrappedPosterBlock, Pair<Float, Float>>>
)

object WrappedPosterLogic {
    const val POSTER_WIDTH = 1080
    const val POSTER_HEIGHT = 1920

    // Safe zones for Instagram / TikTok / messaging Stories overlays
    const val SAFE_TOP = 250f
    const val SAFE_BOTTOM = 1650f
    const val SAFE_MARGIN_X = 76f
    const val CONTENT_W = POSTER_WIDTH - SAFE_MARGIN_X * 2f
    const val MAX_SELECTED_BLOCKS = 4
    const val HEADER_HEIGHT = 116f
    const val HERO_HEIGHT = 232f
    const val SECTION_GAP = 22f

    fun formatKm(context: Context?, km: Int): String {
        if (context == null) return formatKmSk(km)
        val formatted = NumberFormat.getIntegerInstance(Locale.getDefault()).format(km.coerceAtLeast(0))
        return "$formatted km"
    }

    fun formatKmSk(km: Int): String {
        val safe = km.coerceAtLeast(0)
        val raw = safe.toString()
        if (raw.length <= 3) return "$raw km"
        val sb = StringBuilder(raw.length + 2)
        var rem = raw.length
        for (ch in raw) {
            sb.append(ch)
            rem--
            if (rem > 0 && rem % 3 == 0) {
                sb.append('\u00A0')
            }
        }
        sb.append(" km")
        return sb.toString()
    }

    fun buildExportFileName(period: WrappedPeriod): String {
        val sanitizedId = period.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return "cmeliak_wrapped_${sanitizedId}.png"
    }

    fun hasPersonalStatsData(stats: CmeliakWrappedStats): Boolean {
        val p = stats.personalStats
        return p.totalDelayMinutes > 0 ||
            p.onTimeArrivalsCount > 0 ||
            p.arrivalAlarmsCount > 0 ||
            p.departureRemindersCount > 0 ||
            p.missedConnectionAlertsCount > 0
    }

    fun buildBottomPersonalSummary(
        stats: CmeliakWrappedStats,
        includePersonalStats: Boolean,
        context: Context? = null
    ): String? {
        if (!includePersonalStats || !hasPersonalStatsData(stats)) return null
        val p = stats.personalStats
        if (context == null) {
            val parts = ArrayList<String>()
            p.onTimePercent?.let { parts.add("Načas: $it %") }
            if (p.totalDelayMinutes > 0) parts.add("Meškania: ${formatWrappedDurationSk(p.totalDelayMinutes)}")
            if (p.maxSingleDelayMinutes > 0) parts.add("Rekord: +${p.maxSingleDelayMinutes} min")
            if (p.arrivalAlarmsCount > 0) parts.add("Budíky: ${p.arrivalAlarmsCount}")
            if (p.departureRemindersCount > 0) parts.add("Odchody: ${p.departureRemindersCount}")
            if (p.missedConnectionAlertsCount > 0) parts.add("Ohrozené prestupy: ${p.missedConnectionAlertsCount}")
            return parts.joinToString(" • ").takeIf { it.isNotBlank() }
        }
        val parts = ArrayList<String>()
        p.onTimePercent?.let { parts.add(context.getString(R.string.wrapped_poster_on_time_pill, it)) }
        if (p.totalDelayMinutes > 0) {
            parts.add(context.getString(R.string.wrapped_poster_delays_pill, formatWrappedDuration(context, p.totalDelayMinutes)))
        }
        if (p.maxSingleDelayMinutes > 0) parts.add(context.getString(R.string.wrapped_poster_record_pill, p.maxSingleDelayMinutes))
        if (p.arrivalAlarmsCount > 0) parts.add(context.getString(R.string.wrapped_poster_alarms_pill, p.arrivalAlarmsCount))
        if (p.departureRemindersCount > 0) parts.add(context.getString(R.string.wrapped_poster_deps_pill, p.departureRemindersCount))
        if (p.missedConnectionAlertsCount > 0) {
            parts.add(context.getString(R.string.wrapped_poster_risk_pill, p.missedConnectionAlertsCount))
        }
        return parts.joinToString(" • ").takeIf { it.isNotBlank() }
    }

    fun availableBlocks(stats: CmeliakWrappedStats): List<WrappedPosterBlock> = buildList {
        add(WrappedPosterBlock.TIME_AND_PACE)
        add(WrappedPosterBlock.TOP_PLACES_AND_TRAINS)
        if (stats.routePolylines.isNotEmpty()) add(WrappedPosterBlock.ROUTE_MAP)
        add(WrappedPosterBlock.RECORDS_AND_WEEKDAYS)
        if (stats.busiestMonth != null || stats.trainCategoryBreakdown.isNotEmpty()) {
            add(WrappedPosterBlock.MONTHLY_ACTIVITY)
        }
        if (stats.spending.hasAnyData) add(WrappedPosterBlock.SPENDING)
        if (hasPersonalStatsData(stats)) add(WrappedPosterBlock.PERSONAL_STATS)
    }

    fun defaultBlocks(stats: CmeliakWrappedStats): List<WrappedPosterBlock> {
        val avail = availableBlocks(stats)
        return buildList {
            if (WrappedPosterBlock.TIME_AND_PACE in avail) add(WrappedPosterBlock.TIME_AND_PACE)
            if (WrappedPosterBlock.TOP_PLACES_AND_TRAINS in avail) add(WrappedPosterBlock.TOP_PLACES_AND_TRAINS)
            if (WrappedPosterBlock.ROUTE_MAP in avail) {
                add(WrappedPosterBlock.ROUTE_MAP)
            } else if (WrappedPosterBlock.RECORDS_AND_WEEKDAYS in avail) {
                add(WrappedPosterBlock.RECORDS_AND_WEEKDAYS)
            }
        }
    }

    fun toggleBlock(
        current: List<WrappedPosterBlock>,
        target: WrappedPosterBlock,
        available: List<WrappedPosterBlock>,
        maxBlocks: Int = MAX_SELECTED_BLOCKS
    ): List<WrappedPosterBlock> {
        val next = current.toMutableList()
        if (target in next) {
            next.remove(target)
        } else if (next.size < maxBlocks && target in available) {
            next.add(target)
        }
        return WrappedPosterBlock.entries.filter { it in next }
    }

    fun computeLayout(selectedBlocks: List<WrappedPosterBlock>): PosterLayoutPlan {
        val ordered = selectedBlocks.distinct().take(MAX_SELECTED_BLOCKS)
        val safeSpan = SAFE_BOTTOM - SAFE_TOP
        val fixedHeight = HEADER_HEIGHT + SECTION_GAP + HERO_HEIGHT
        val gapsTotal = fixedHeight + ordered.size * SECTION_GAP
        val remainingBudget = (safeSpan - gapsTotal).coerceAtLeast(0f)

        val blockHeights = if (ordered.isEmpty()) {
            emptyList()
        } else {
            val allocated = FloatArray(ordered.size)
            val locked = BooleanArray(ordered.size)
            var remaining = remainingBudget
            while (remaining > 0.5f) {
                val activeWeight = ordered.indices
                    .filter { !locked[it] }
                    .sumOf { ordered[it].weight.toDouble() }
                    .toFloat()
                if (activeWeight <= 0f) break
                var newlyCapped = false
                var distributed = 0f
                for (i in ordered.indices) {
                    if (locked[i]) continue
                    val share = remaining * (ordered[i].weight / activeWeight)
                    val room = (ordered[i].maxHeight - allocated[i]).coerceAtLeast(0f)
                    if (share >= room) {
                        allocated[i] = ordered[i].maxHeight
                        locked[i] = true
                        distributed += room
                        newlyCapped = true
                    } else {
                        allocated[i] += share
                        distributed += share
                    }
                }
                remaining = (remaining - distributed).coerceAtLeast(0f)
                if (!newlyCapped) break
            }
            allocated.toList()
        }

        val totalUsedHeight = gapsTotal + blockHeights.sum()
        val extraSlack = (safeSpan - totalUsedHeight).coerceAtLeast(0f)
        val startY = SAFE_TOP + extraSlack * 0.5f

        val headerTop = startY
        val headerBottom = headerTop + HEADER_HEIGHT
        val heroTop = headerBottom + SECTION_GAP
        val heroBottom = heroTop + HERO_HEIGHT

        var cursorY = heroBottom + SECTION_GAP
        val positionedBlocks = ordered.mapIndexed { idx, block ->
            val bh = blockHeights[idx]
            val pair = block to (cursorY to (cursorY + bh))
            cursorY += bh + SECTION_GAP
            pair
        }

        return PosterLayoutPlan(
            headerTop = headerTop,
            headerBottom = headerBottom,
            heroTop = heroTop,
            heroBottom = heroBottom,
            blocks = positionedBlocks
        )
    }

    fun blendOverOpaque(fgArgb: Int, bgArgb: Int): Int {
        val alpha = ((fgArgb ushr 24) and 0xFF) / 255.0
        val inv = 1.0 - alpha
        val r = (((fgArgb ushr 16) and 0xFF) * alpha + ((bgArgb ushr 16) and 0xFF) * inv).roundToInt().coerceIn(0, 255)
        val g = (((fgArgb ushr 8) and 0xFF) * alpha + ((bgArgb ushr 8) and 0xFF) * inv).roundToInt().coerceIn(0, 255)
        val b = ((fgArgb and 0xFF) * alpha + (bgArgb and 0xFF) * inv).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun relativeLuminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = channel((argb ushr 16) and 0xFF)
        val g = channel((argb ushr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val fgOpaque = if (((fgArgb ushr 24) and 0xFF) < 255) blendOverOpaque(fgArgb, bgArgb) else fgArgb
        val l1 = relativeLuminance(fgOpaque)
        val l2 = relativeLuminance(bgArgb)
        val bright = maxOf(l1, l2)
        val dark = minOf(l1, l2)
        return (bright + 0.05) / (dark + 0.05)
    }

    fun contrastInkFor(argb: Int): Int =
        if (relativeLuminance(argb) > 0.36) 0xFF0E0E10.toInt() else 0xFFFFFFFF.toInt()
}

object CmeliakWrappedExporter {

    private const val MARGIN_X = WrappedPosterLogic.SAFE_MARGIN_X
    private const val CONTENT_W = WrappedPosterLogic.CONTENT_W

    fun renderStoryBitmap(
        context: Context,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        selectedBlocks: List<WrappedPosterBlock> = WrappedPosterLogic.defaultBlocks(stats),
        mapFocusMode: MapFocusMode = SlovakiaBasemap.activeMapFocusMode(context)
    ): Bitmap {
        val w = WrappedPosterLogic.POSTER_WIDTH
        val h = WrappedPosterLogic.POSTER_HEIGHT
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val layout = WrappedPosterLogic.computeLayout(selectedBlocks)

        drawPosterBackground(canvas, w.toFloat(), h.toFloat(), theme)
        drawPosterHeader(context, canvas, stats, theme, layout.headerTop)
        drawHeroDistanceCard(context, canvas, stats, theme, layout.heroTop, layout.heroBottom)

        for ((block, bounds) in layout.blocks) {
            val rect = RectF(MARGIN_X, bounds.first, MARGIN_X + CONTENT_W, bounds.second)
            when (block) {
                WrappedPosterBlock.TIME_AND_PACE -> drawTimeBreakdownCard(context, canvas, stats, theme, rect)
                WrappedPosterBlock.TOP_PLACES_AND_TRAINS -> drawTopListsRow(context, canvas, stats, theme, rect)
                WrappedPosterBlock.ROUTE_MAP -> drawRouteMapCard(context, canvas, stats, theme, rect, mapFocusMode)
                WrappedPosterBlock.RECORDS_AND_WEEKDAYS -> drawHighlightsAndWeekdayRow(context, canvas, stats, theme, rect)
                WrappedPosterBlock.MONTHLY_ACTIVITY -> drawMonthlyActivityCard(context, canvas, stats, theme, rect)
                WrappedPosterBlock.SPENDING -> drawSpendingCard(context, canvas, stats, theme, rect)
                WrappedPosterBlock.PERSONAL_STATS -> drawPersonalStatsCard(context, canvas, stats, theme, rect)
            }
        }

        return bmp
    }

    suspend fun shareStoryImage(
        context: Context,
        bitmap: Bitmap,
        period: WrappedPeriod
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "wrapped").apply { mkdirs() }
            val outFile = File(dir, WrappedPosterLogic.buildExportFileName(period))
            FileOutputStream(outFile).use { fos ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                    error(context.getString(R.string.wrapped_exporter_save_png_err))
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(context.getString(R.string.wrapped_title), uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, context.getString(R.string.wrapped_exporter_share_title)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }

    suspend fun saveStoryImageToGallery(
        context: Context,
        bitmap: Bitmap,
        period: WrappedPeriod
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = "Cmeliak_Wrapped_${period.id}_${System.currentTimeMillis() / 1000L}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Čmeliak")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error(context.getString(R.string.wrapped_exporter_gallery_insert_err))
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        error(context.getString(R.string.wrapped_exporter_write_err))
                    }
                } ?: error(context.getString(R.string.wrapped_exporter_stream_err))
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
            fileName
        }
    }

    private fun makePaint(
        color: Int,
        textSize: Float = 0f,
        bold: Boolean = false
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        if (textSize > 0f) this.textSize = textSize
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun ellipsizeText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val ellW = paint.measureText(ellipsis)
        val count = paint.breakText(text, true, (maxWidth - ellW).coerceAtLeast(10f), null)
        return if (count <= 0) ellipsis else text.substring(0, count).trimEnd() + ellipsis
    }

    private fun drawGlassCard(canvas: Canvas, rect: RectF, radius: Float, theme: WrappedPosterTheme) {
        val fillPaint = makePaint(theme.cardFill)
        val strokePaint = makePaint(theme.cardStroke).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
    }

    private fun drawPosterBackground(canvas: Canvas, w: Float, h: Float, theme: WrappedPosterTheme) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.2f, h,
                intArrayOf(theme.bgTop, theme.bgMid, theme.bgBottom),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val topGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.85f, h * 0.14f, 460f,
                intArrayOf(withAlpha(theme.accentPrimary, 46), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(w * 0.85f, h * 0.14f, 460f, topGlow)

        val lowGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.15f, h * 0.80f, 520f,
                intArrayOf(withAlpha(theme.accentSecondary, 40), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(w * 0.15f, h * 0.80f, 520f, lowGlow)

        val railPaint = makePaint(withAlpha(theme.accentText, 20)).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        for (i in 0..3) {
            val offset = i * 28f
            canvas.drawLine(760f + offset, 0f, 1080f, 320f - offset, railPaint)
        }
    }

    private fun drawPosterHeader(
        context: Context,
        canvas: Canvas,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        headerTop: Float
    ) {
        val badgeRect = RectF(MARGIN_X, headerTop + 6f, MARGIN_X + 352f, headerTop + 62f)
        canvas.drawRoundRect(badgeRect, 28f, 28f, makePaint(theme.accentPrimary))

        val badgeTextPaint = makePaint(theme.badgeText, 25f, bold = true)
        canvas.drawText(context.getString(R.string.wrapped_exporter_banner_title), MARGIN_X + 30f, headerTop + 43f, badgeTextPaint)

        val dateRange = "${stats.period.label} • ${SlovakDateFormat.formatDate(stats.period.startDate)} – ${SlovakDateFormat.formatDate(stats.period.endDate)}"
        val subtitlePaint = makePaint(theme.textMuted, 27f, bold = false)
        canvas.drawText(ellipsizeText(dateRange, subtitlePaint, CONTENT_W - 140f), MARGIN_X, headerTop + 104f, subtitlePaint)

        val iconSize = 112f
        val iconRect = RectF(
            MARGIN_X + CONTENT_W - iconSize,
            headerTop + 2f,
            MARGIN_X + CONTENT_W,
            headerTop + 2f + iconSize
        )
        drawFullCmeliakAppIcon(context, canvas, iconRect, theme)
    }

    private fun drawFullCmeliakAppIcon(
        context: Context,
        canvas: Canvas,
        rect: RectF,
        theme: WrappedPosterTheme
    ) {
        val iconOpt = runCatching { AppIconManager.getActiveIcon(context) }.getOrNull()
            ?: AppIconOption.defaultOption()
        val bgDrawable = runCatching { ContextCompat.getDrawable(context, iconOpt.previewBgRes) }.getOrNull()
        val fgDrawable = runCatching { ContextCompat.getDrawable(context, iconOpt.previewFgRes) }.getOrNull()

        canvas.save()
        val clipPath = Path().apply { addRoundRect(rect, 28f, 28f, Path.Direction.CW) }
        canvas.clipPath(clipPath)

        // Expand adaptive icon bounds (~1.44x) so the 66dp safe-zone locomotive fills the squircle cleanly
        val expand = rect.width() * 0.22f
        val left = (rect.left - expand).roundToInt()
        val top = (rect.top - expand).roundToInt()
        val right = (rect.right + expand).roundToInt()
        val bottom = (rect.bottom + expand).roundToInt()

        bgDrawable?.apply {
            setBounds(left, top, right, bottom)
            draw(canvas)
        }
        fgDrawable?.apply {
            setBounds(left, top, right, bottom)
            draw(canvas)
        }
        canvas.restore()

        val borderPaint = makePaint(withAlpha(theme.cardStroke, 190)).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        canvas.drawRoundRect(rect, 28f, 28f, borderPaint)
    }

    private fun drawHeroDistanceCard(
        context: Context,
        canvas: Canvas,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        heroTop: Float,
        heroBottom: Float
    ) {
        val cardRect = RectF(MARGIN_X, heroTop, MARGIN_X + CONTENT_W, heroBottom)
        drawGlassCard(canvas, cardRect, 32f, theme)

        val kpiTitlePaint = makePaint(theme.textMuted, 24f, bold = true)
        canvas.drawText(context.getString(R.string.wrapped_exporter_hero_header), MARGIN_X + 34f, heroTop + 48f, kpiTitlePaint)

        val kmStr = WrappedPosterLogic.formatKm(context, stats.totalKm)
        var kmSize = 98f
        val kmPaint = makePaint(theme.textPrimary, kmSize, bold = true)
        while (kmPaint.measureText(kmStr) > CONTENT_W - 68f && kmSize > 66f) {
            kmSize -= 6f
            kmPaint.textSize = kmSize
        }
        canvas.drawText(kmStr, MARGIN_X + 32f, heroTop + 144f, kmPaint)

        val thirdPill = stats.avgSpeedKmh?.let { context.getString(R.string.wrapped_exporter_avg_speed, it) }
            ?: context.getString(R.string.wrapped_hero_co2, String.format(Locale.getDefault(), "%.1f", stats.co2SavedKg))
        val uniqueCount = stats.uniqueStationsCount.coerceAtLeast(stats.topStations.size)
        val pillTexts = listOf(
            context.resources.getQuantityString(R.plurals.common_trip_count, stats.totalJourneys, stats.totalJourneys),
            context.resources.getQuantityString(R.plurals.common_station_count, uniqueCount, uniqueCount),
            thirdPill
        )
        val pillGap = 14f
        val pillW = (CONTENT_W - 68f - pillGap * 2f) / 3f
        val pillTop = heroBottom - 66f
        val pillBot = heroBottom - 20f
        val pillPaint = makePaint(withAlpha(theme.bgBottom, 175))
        val pillBorder = makePaint(theme.cardStroke).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val pillTextPaint = makePaint(theme.textPrimary, 25f, bold = true).apply {
            textAlign = Paint.Align.CENTER
        }
        pillTexts.forEachIndexed { idx, txt ->
            val px = MARGIN_X + 34f + idx * (pillW + pillGap)
            val r = RectF(px, pillTop, px + pillW, pillBot)
            canvas.drawRoundRect(r, 23f, 23f, pillPaint)
            canvas.drawRoundRect(r, 23f, 23f, pillBorder)
            canvas.drawText(ellipsizeText(txt, pillTextPaint, pillW - 18f), px + pillW * 0.5f, pillTop + 31f, pillTextPaint)
        }
    }

    private fun drawTimeBreakdownCard(
        context: Context,
        canvas: Canvas,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        rect: RectF
    ) {
        drawGlassCard(canvas, rect, 28f, theme)
        val h = rect.height()
        val padX = 32f
        val labelPaint = makePaint(theme.textMuted, 23f, bold = true)
        val titleY = rect.top + 42f
        canvas.drawText(context.getString(R.string.wrapped_exporter_time_header), rect.left + padX, titleY, labelPaint)

        stats.dominantTimeOfDay?.let { dom ->
            val personaText = context.getString(dom.bucket.personaLabelRes).uppercase(Locale.getDefault())
            val pInk = WrappedPosterLogic.contrastInkFor(theme.accentSecondary)
            val pTextP = makePaint(pInk, 20f, bold = true).apply { textAlign = Paint.Align.CENTER }
            val pw = (pTextP.measureText(personaText) + 32f).coerceAtLeast(140f)
            val pr = RectF(rect.right - padX - pw, rect.top + 16f, rect.right - padX, rect.top + 54f)
            canvas.drawRoundRect(pr, 19f, 19f, makePaint(theme.accentSecondary))
            canvas.drawText(personaText, pr.centerX(), rect.top + 42f, pTextP)
        }

        val totalStr = formatWrappedDuration(context, stats.totalTravelMinutes)
        val valSize = if (h >= 210f) 50f else 42f
        val valPaint = makePaint(theme.textPrimary, valSize, bold = true)
        val valY = rect.top + (if (h >= 210f) 104f else 94f)
        canvas.drawText(totalStr, rect.left + padX, valY, valPaint)

        val barLeft = rect.left + padX
        val barRight = rect.right - padX
        val barW = barRight - barLeft
        val barTop = valY + 18f
        val barBot = barTop + 14f
        canvas.drawRoundRect(RectF(barLeft, barTop, barRight, barBot), 7f, 7f, makePaint(withAlpha(theme.textPrimary, 40)))

        val safeTotal = stats.totalTravelMinutes.coerceAtLeast(1)
        val trainRatio = (stats.onTrainMinutes.toFloat() / safeTotal).coerceIn(0f, 1f)
        if (stats.totalTravelMinutes > 0) {
            val trainEnd = barLeft + (barW * trainRatio).coerceAtLeast(18f)
            canvas.drawRoundRect(RectF(barLeft, barTop, trainEnd.coerceAtMost(barRight), barBot), 7f, 7f, makePaint(theme.accentPrimary))
            if (stats.waitingMinutes > 0 && trainEnd < barRight - 8f) {
                canvas.drawRoundRect(RectF((trainEnd + 4f).coerceAtMost(barRight), barTop, barRight, barBot), 7f, 7f, makePaint(theme.accentSecondary))
            }
        }

        val legendY = barBot + 28f
        val subPaint = makePaint(theme.textMuted, 23f, bold = false)
        canvas.drawCircle(barLeft + 8f, legendY - 7f, 6.5f, makePaint(theme.accentPrimary))
        canvas.drawText(
            context.getString(R.string.wrapped_exporter_on_train, formatWrappedDuration(context, stats.onTrainMinutes)),
            barLeft + 22f,
            legendY,
            subPaint
        )

        val waitText = context.getString(R.string.wrapped_exporter_waiting, formatWrappedDuration(context, stats.waitingMinutes))
        val waitSubRight = makePaint(theme.textMuted, 23f, bold = false).apply { textAlign = Paint.Align.RIGHT }
        val waitW = subPaint.measureText(waitText)
        canvas.drawCircle((barRight - waitW - 16f).coerceAtLeast(barLeft + 320f), legendY - 7f, 6.5f, makePaint(theme.accentSecondary))
        canvas.drawText(waitText, barRight, legendY, waitSubRight)

        if (h >= 216f && (stats.earliestDeparture != null || stats.latestArrival != null)) {
            val extremeText = buildList {
                stats.earliestDeparture?.let { add(context.getString(R.string.wrapped_exporter_earliest_dep, it.timeDisplay)) }
                stats.latestArrival?.let { add(context.getString(R.string.wrapped_exporter_latest_arr, it.timeDisplay)) }
            }.joinToString(" • ")
            val exPaint = makePaint(theme.accentText, 21f, bold = true)
            canvas.drawText(ellipsizeText(extremeText, exPaint, barW), barLeft, rect.bottom - 18f, exPaint)
        }
    }

    private fun drawTopListsRow(
        context: Context,
        canvas: Canvas,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        rect: RectF
    ) {
        val gap = 22f
        val colW = (rect.width() - gap) / 2f
        val leftRect = RectF(rect.left, rect.top, rect.left + colW, rect.bottom)
        val rightRect = RectF(rect.left + colW + gap, rect.top, rect.right, rect.bottom)
        drawGlassCard(canvas, leftRect, 28f, theme)
        drawGlassCard(canvas, rightRect, 28f, theme)

        val maxItems = when {
            rect.height() >= 355f -> 5
            rect.height() >= 295f -> 4
            else -> 3
        }

        drawTopColumn(
            context = context,
            canvas = canvas,
            rect = leftRect,
            title = context.getString(R.string.wrapped_exporter_top_stations, maxItems),
            items = stats.topStations,
            maxItems = maxItems,
            barColor = theme.accentPrimary,
            theme = theme
        )
        drawTopColumn(
            context = context,
            canvas = canvas,
            rect = rightRect,
            title = context.getString(R.string.wrapped_exporter_top_trains, maxItems),
            items = stats.topTrains,
            maxItems = maxItems,
            barColor = theme.accentSecondary,
            theme = theme
        )
    }

    private fun drawTopColumn(
        context: Context,
        canvas: Canvas,
        rect: RectF,
        title: String,
        items: List<RankedStatItem>,
        maxItems: Int,
        barColor: Int,
        theme: WrappedPosterTheme
    ) {
        val pad = 26f
        val titlePaint = makePaint(theme.textMuted, 22f, bold = true)
        canvas.drawText(title, rect.left + pad, rect.top + 42f, titlePaint)

        val shown = items.take(maxItems)
        if (shown.isEmpty()) {
            val emptyPaint = makePaint(theme.textMuted, 23f)
            canvas.drawText(context.getString(R.string.wrapped_exporter_no_data_yet), rect.left + pad, rect.top + 96f, emptyPaint)
            return
        }

        val maxCount = shown.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
        val itemPaint = makePaint(theme.textPrimary, 24f, bold = true)
        val countPaint = makePaint(theme.accentText, 24f, bold = true).apply { textAlign = Paint.Align.RIGHT }
        val rankPaint = makePaint(WrappedPosterLogic.contrastInkFor(barColor), 19f, bold = true).apply {
            textAlign = Paint.Align.CENTER
        }
        val barTrackPaint = makePaint(withAlpha(theme.textPrimary, 36))
        val barFillPaint = makePaint(barColor)

        val headerSpace = 76f
        val footerSpace = 20f
        val usableH = (rect.height() - headerSpace - footerSpace).coerceAtLeast(120f)
        val stepY = (usableH / shown.size.coerceAtLeast(1)).coerceAtMost(66f)
        val startY = rect.top + headerSpace + (stepY * 0.25f)
        val maxTextW = rect.width() - pad * 2f - 88f

        shown.forEachIndexed { idx, item ->
            val cy = startY + idx * stepY
            canvas.drawCircle(rect.left + pad + 13f, cy - 7f, 13f, barFillPaint)
            canvas.drawText("${idx + 1}", rect.left + pad + 13f, cy, rankPaint)

            val clipped = ellipsizeText(item.label, itemPaint, maxTextW)
            canvas.drawText(clipped, rect.left + pad + 34f, cy, itemPaint)
            canvas.drawText("${item.count}×", rect.right - pad, cy, countPaint)

            val ratio = (item.count.toFloat() / maxCount).coerceIn(0.14f, 1f)
            val barLeft = rect.left + pad + 34f
            val barRight = rect.right - pad
            val tr = RectF(barLeft, cy + 10f, barRight, cy + 16f)
            canvas.drawRoundRect(tr, 3f, 3f, barTrackPaint)
            val fillR = RectF(barLeft, cy + 10f, barLeft + (barRight - barLeft) * ratio, cy + 16f)
            canvas.drawRoundRect(fillR, 3f, 3f, barFillPaint)
        }
    }

    private fun drawRouteMapCard(
        context: Context,
        canvas: Canvas,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        rect: RectF,
        mapFocusMode: MapFocusMode
    ) {
        drawGlassCard(canvas, rect, 28f, theme)
        if (stats.routePolylines.isEmpty()) {
            val emptyP = makePaint(theme.textMuted, 24f).apply { textAlign = Paint.Align.CENTER }
            canvas.drawText(context.getString(R.string.wrapped_exporter_no_map_route), rect.centerX(), rect.centerY() + 8f, emptyP)
            return
        }

        val mapRect = RectF(rect.left + 16f, rect.top + 16f, rect.right - 16f, rect.bottom - 16f)
        drawPosterMiniMap(context, canvas, mapRect, stats.routePolylines, theme, mapFocusMode)

        val badgeParts = buildList {
            if (stats.visitedCountries.isNotEmpty()) {
                add(stats.visitedCountries.joinToString(", "))
            }
            if (stats.uniqueStationsCount > 0) {
                add(context.resources.getQuantityString(R.plurals.common_station_count, stats.uniqueStationsCount, stats.uniqueStationsCount))
            }
        }
        if (badgeParts.isNotEmpty()) {
            val label = badgeParts.joinToString(" • ")
            val badgeTextP = makePaint(theme.textPrimary, 21f, bold = true)
            val tw = badgeTextP.measureText(label).coerceAtMost(mapRect.width() - 40f)
            val pillRect = RectF(mapRect.left + 14f, mapRect.top + 14f, mapRect.left + tw + 40f, mapRect.top + 54f)
            canvas.drawRoundRect(pillRect, 20f, 20f, makePaint(withAlpha(theme.bgBottom, 215)))
            canvas.drawRoundRect(
                pillRect, 20f, 20f,
                makePaint(theme.cardStroke).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
            )
            canvas.drawText(ellipsizeText(label, badgeTextP, tw), pillRect.left + 14f, pillRect.top + 28f, badgeTextP)
        }
    }

    private fun drawHighlightsAndWeekdayRow(
        context: Context,
        canvas: Canvas,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        rect: RectF
    ) {
        val gap = 22f
        val leftW = rect.width() * 0.56f
        val leftRect = RectF(rect.left, rect.top, rect.left + leftW, rect.bottom)
        val rightRect = RectF(rect.left + leftW + gap, rect.top, rect.right, rect.bottom)
        drawGlassCard(canvas, leftRect, 28f, theme)
        drawGlassCard(canvas, rightRect, 28f, theme)

        val h = rect.height()
        val labelPaint = makePaint(theme.textMuted, 21f, bold = true)
        val routePaint = makePaint(theme.textPrimary, 25f, bold = true)
        val metaPaint = makePaint(theme.accentText, 21f, bold = false)
        val textMaxW = leftRect.width() - 52f
        val midY = rect.top + h * 0.48f

        canvas.drawText(context.getString(R.string.wrapped_exporter_longest_hdr), leftRect.left + 26f, rect.top + 42f, labelPaint)
        val longest = stats.longestJourney
        if (longest != null) {
            canvas.drawText(ellipsizeText(longest.routeTitle, routePaint, textMaxW), leftRect.left + 26f, rect.top + 76f, routePaint)
            val meta = "${longest.distanceKm} km • ${formatWrappedDuration(context, longest.totalMinutes)} • ${SlovakDateFormat.formatDate(longest.date)}"
            canvas.drawText(ellipsizeText(meta, metaPaint, textMaxW), leftRect.left + 26f, rect.top + 108f, metaPaint)
        } else {
            canvas.drawText("—", leftRect.left + 26f, rect.top + 76f, routePaint)
        }

        val dividerPaint = makePaint(withAlpha(theme.textPrimary, 42)).apply { strokeWidth = 2f }
        canvas.drawLine(leftRect.left + 26f, midY, leftRect.right - 26f, midY, dividerPaint)

        canvas.drawText(context.getString(R.string.wrapped_exporter_shortest_hdr), leftRect.left + 26f, midY + 34f, labelPaint)
        val shortest = stats.shortestJourney
        if (shortest != null) {
            canvas.drawText(ellipsizeText(shortest.routeTitle, routePaint, textMaxW), leftRect.left + 26f, midY + 68f, routePaint)
            val meta = "${shortest.distanceKm} km • ${formatWrappedDuration(context, shortest.totalMinutes)} • ${SlovakDateFormat.formatDate(shortest.date)}"
            canvas.drawText(ellipsizeText(meta, metaPaint, textMaxW), leftRect.left + 26f, midY + 100f, metaPaint)
        } else {
            val singleMeta = context.getString(
                if (stats.totalJourneys == 1) R.string.wrapped_exporter_only_one_trip else R.string.wrapped_exporter_insufficient_data
            )
            canvas.drawText(singleMeta, leftRect.left + 26f, midY + 68f, metaPaint)
        }

        canvas.drawText(context.getString(R.string.wrapped_exporter_busiest_day_hdr), rightRect.left + 24f, rect.top + 42f, labelPaint)
        val busiest = stats.busiestWeekday
        val busiestPaint = makePaint(theme.textPrimary, 30f, bold = true)
        canvas.drawText(busiest?.fullLabel ?: context.getString(R.string.wrapped_exporter_no_trips), rightRect.left + 24f, rect.top + 82f, busiestPaint)

        val maxW = stats.weekdayStats.maxOfOrNull { it.journeyCount }?.coerceAtLeast(1) ?: 1
        val chartLeft = rightRect.left + 22f
        val chartRight = rightRect.right - 22f
        val barSlotW = (chartRight - chartLeft) / 7f
        val barW = barSlotW * 0.56f
        val baselineY = rect.bottom - 48f
        val maxBarH = (baselineY - (rect.top + 114f)).coerceIn(48f, 118f)
        val dayLblPaint = makePaint(theme.textMuted, 19f, bold = true).apply { textAlign = Paint.Align.CENTER }
        val cntPaint = makePaint(theme.textPrimary, 19f, bold = true).apply { textAlign = Paint.Align.CENTER }

        stats.weekdayStats.forEachIndexed { i, day ->
            val cx = chartLeft + barSlotW * (i + 0.5f)
            val isPeak = busiest != null && day.dayOfWeek == busiest.dayOfWeek
            val ratio = if (day.journeyCount == 0) 0.1f else (day.journeyCount.toFloat() / maxW).coerceIn(0.2f, 1f)
            val bh = maxBarH * ratio
            val barColor = when {
                isPeak -> theme.accentSecondary
                day.journeyCount > 0 -> theme.accentPrimary
                else -> withAlpha(theme.textPrimary, 42)
            }
            val barRect = RectF(cx - barW / 2f, baselineY - bh, cx + barW / 2f, baselineY)
            canvas.drawRoundRect(barRect, 7f, 7f, makePaint(barColor))
            if (day.journeyCount > 0) {
                canvas.drawText("${day.journeyCount}", cx, baselineY - bh - 8f, cntPaint)
            }
            canvas.drawText(day.shortLabel, cx, baselineY + 26f, dayLblPaint)
        }
    }

    private fun drawMonthlyActivityCard(
        context: Context,
        canvas: Canvas,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        rect: RectF
    ) {
        drawGlassCard(canvas, rect, 28f, theme)
        val pad = 28f
        val labelPaint = makePaint(theme.textMuted, 21f, bold = true)
        canvas.drawText(context.getString(R.string.wrapped_exporter_busiest_month_hdr), rect.left + pad, rect.top + 42f, labelPaint)

        val busiest = stats.busiestMonth
        val valPaint = makePaint(theme.textPrimary, 32f, bold = true)
        canvas.drawText(
            busiest?.fullLabel ?: context.getString(R.string.wrapped_exporter_no_data),
            rect.left + pad,
            rect.top + 82f,
            valPaint
        )

        stats.recordDay?.let { rec ->
            val recLabel = context.getString(
                R.string.wrapped_exporter_record_day_line,
                SlovakDateFormat.formatDate(rec.date),
                WrappedPosterLogic.formatKm(context, rec.distanceKm)
            )
            val recPaint = makePaint(theme.accentText, 21f, bold = true).apply { textAlign = Paint.Align.RIGHT }
            canvas.drawText(ellipsizeText(recLabel, recPaint, rect.width() * 0.52f), rect.right - pad, rect.top + 42f, recPaint)
        }

        val months = stats.monthlyStats
        if (months.isNotEmpty()) {
            val maxM = months.maxOfOrNull { it.distanceKm.coerceAtLeast(it.journeyCount) }?.coerceAtLeast(1) ?: 1
            val chartLeft = rect.left + pad
            val chartRight = rect.right - pad
            val slotW = (chartRight - chartLeft) / months.size
            val barW = slotW * 0.54f
            val baselineY = rect.bottom - 68f
            val maxBarH = (baselineY - (rect.top + 104f)).coerceIn(36f, 96f)
            val mPaint = makePaint(theme.textMuted, 17f, bold = true).apply { textAlign = Paint.Align.CENTER }

            months.forEachIndexed { idx, m ->
                val cx = chartLeft + slotW * (idx + 0.5f)
                val isPeak = busiest != null && m.yearMonth == busiest.yearMonth
                val metric = if (m.distanceKm > 0) m.distanceKm else m.journeyCount
                val ratio = if (m.journeyCount == 0) 0.1f else (metric.toFloat() / maxM).coerceIn(0.2f, 1f)
                val bh = maxBarH * ratio
                val c = when {
                    isPeak -> theme.accentSecondary
                    m.journeyCount > 0 -> theme.accentPrimary
                    else -> withAlpha(theme.textPrimary, 40)
                }
                canvas.drawRoundRect(RectF(cx - barW / 2f, baselineY - bh, cx + barW / 2f, baselineY), 6f, 6f, makePaint(c))
                canvas.drawText(m.shortLabel, cx, baselineY + 22f, mPaint)
            }
        }

        val styleLine = buildList {
            if (stats.directJourneysCount + stats.transferJourneysCount > 0) {
                add(context.getString(R.string.wrapped_exporter_style_direct_transfer, stats.directJourneysCount, stats.transferJourneysCount))
            }
            stats.carrierBreakdown.firstOrNull()?.let {
                add(context.getString(R.string.wrapped_exporter_style_carrier, it.label, it.count))
            }
            stats.trainCategoryBreakdown.firstOrNull()?.let {
                add(context.getString(R.string.wrapped_exporter_style_category, it.label))
            }
        }.joinToString(" • ")
        if (styleLine.isNotBlank()) {
            val sPaint = makePaint(theme.accentText, 20f, bold = false)
            canvas.drawText(ellipsizeText(styleLine, sPaint, rect.width() - pad * 2f), rect.left + pad, rect.bottom - 18f, sPaint)
        }
    }

    private fun drawSpendingCard(
        context: Context,
        canvas: Canvas,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        rect: RectF
    ) {
        drawGlassCard(canvas, rect, 28f, theme)
        val pad = 32f
        val s = stats.spending
        canvas.drawText(context.getString(R.string.wrapped_exporter_spending_hdr), rect.left + pad, rect.top + 42f, makePaint(theme.textMuted, 22f, bold = true))

        val columns = buildList {
            if (s.totalEur > 0.0) {
                add(context.getString(R.string.wrapped_exporter_total_eur) to String.format(Locale.getDefault(), "%.2f €", s.totalEur))
            }
            if (s.totalCzk > 0.0) {
                add(context.getString(R.string.wrapped_exporter_total_czk) to String.format(Locale.getDefault(), "%.0f Kč", s.totalCzk))
            }
            if (s.paidTicketsCount > 0) {
                add(context.getString(R.string.wrapped_exporter_paid_tickets) to "${s.paidTicketsCount}")
            }
            if (s.freeTicketsCount > 0) {
                add(context.getString(R.string.wrapped_exporter_free_tickets) to "${s.freeTicketsCount}")
            }
        }.ifEmpty {
            listOf(context.getString(R.string.wrapped_exporter_docs) to context.getString(R.string.wrapped_exporter_no_price_data))
        }

        val colW = (rect.width() - pad * 2f) / columns.size
        val titleP = makePaint(theme.accentText, 19f, bold = true)
        val valP = makePaint(theme.textPrimary, 36f, bold = true)
        val cy = rect.centerY() + 18f
        columns.forEachIndexed { idx, (lbl, value) ->
            val x = rect.left + pad + idx * colW
            canvas.drawText(lbl, x, cy - 34f, titleP)
            canvas.drawText(ellipsizeText(value, valP, colW - 14f), x, cy + 12f, valP)
        }
    }

    private fun drawPersonalStatsCard(
        context: Context,
        canvas: Canvas,
        stats: CmeliakWrappedStats,
        theme: WrappedPosterTheme,
        rect: RectF
    ) {
        drawGlassCard(canvas, rect, 28f, theme)
        val pad = 32f
        val p = stats.personalStats
        canvas.drawText(context.getString(R.string.wrapped_exporter_personal_hdr), rect.left + pad, rect.top + 42f, makePaint(theme.textMuted, 22f, bold = true))

        p.onTimePercent?.let { pct ->
            val badgeText = context.getString(R.string.wrapped_exporter_on_time_badge, pct)
            val pTextP = makePaint(WrappedPosterLogic.contrastInkFor(theme.accentPrimary), 20f, bold = true).apply {
                textAlign = Paint.Align.CENTER
            }
            val bw = (pTextP.measureText(badgeText) + 32f).coerceAtLeast(130f)
            val br = RectF(rect.right - pad - bw, rect.top + 16f, rect.right - pad, rect.top + 54f)
            canvas.drawRoundRect(br, 19f, 19f, makePaint(theme.accentPrimary))
            canvas.drawText(badgeText, br.centerX(), rect.top + 42f, pTextP)
        }

        val recSuffix = if (p.maxSingleDelayMinutes > 0) {
            context.getString(R.string.wrapped_exporter_delay_record_suffix, p.maxSingleDelayMinutes)
        } else ""
        val line1 = context.getString(
            R.string.wrapped_exporter_arrival_delays,
            formatWrappedDuration(context, p.totalDelayMinutes)
        ) + recSuffix
        val line2Parts = buildList {
            add(context.getString(R.string.wrapped_poster_alarms_pill, p.arrivalAlarmsCount))
            add(context.getString(R.string.wrapped_poster_deps_pill, p.departureRemindersCount))
            if (p.missedConnectionAlertsCount > 0) {
                add(context.getString(R.string.wrapped_poster_risk_pill, p.missedConnectionAlertsCount))
            }
        }.joinToString(" • ")

        val rowP = makePaint(theme.textPrimary, 28f, bold = true)
        val subP = makePaint(theme.accentText, 24f, bold = true)
        val availW = rect.width() - pad * 2f
        canvas.drawText(ellipsizeText(line1, rowP, availW), rect.left + pad, rect.top + 106f, rowP)
        canvas.drawText(ellipsizeText(line2Parts, subP, availW), rect.left + pad, rect.top + 154f, subP)
    }

    private fun drawPosterMiniMap(
        context: Context,
        canvas: Canvas,
        rect: RectF,
        polylines: List<List<Pair<Double, Double>>>,
        theme: WrappedPosterTheme,
        mapFocusMode: MapFocusMode
    ) {
        val basemap = SlovakiaBasemap.loadBasemapForMode(context, mapFocusMode)
        val railGraph = runCatching {
            RailTrackNetwork.load(
                context = context,
                includeSlovakia = mapFocusMode.includeSlovakia,
                includeCzechia = mapFocusMode.includeCzechia
            )
        }.getOrNull()
        val routedLines = if (railGraph != null) {
            polylines.map { pts -> if (pts.size >= 2) railGraph.routeStopsFlattened(pts) else pts }
        } else {
            polylines
        }

        val baseBounds = mapFocusMode.overviewBounds()
        val validPts = routedLines.flatten().filter { it.first != 0.0 && it.second != 0.0 }
        val hasCrossBorder = validPts.any { mapFocusMode.isOutsideFocusArea(it.first, it.second) }

        val minLat: Double
        val maxLat: Double
        val minLon: Double
        val maxLon: Double
        if (hasCrossBorder && validPts.isNotEmpty()) {
            minLat = minOf(baseBounds.minLat, validPts.minOf { it.first } - 0.35).coerceAtLeast(45.8)
            maxLat = maxOf(baseBounds.maxLat, validPts.maxOf { it.first } + 0.35).coerceAtMost(53.8)
            minLon = minOf(baseBounds.minLon, validPts.minOf { it.second } - 0.45).coerceAtLeast(10.5)
            maxLon = maxOf(baseBounds.maxLon, validPts.maxOf { it.second } + 0.45).coerceAtMost(24.8)
        } else {
            minLat = baseBounds.minLat
            maxLat = baseBounds.maxLat
            minLon = baseBounds.minLon
            maxLon = baseBounds.maxLon
        }

        val cosLat = cos(Math.toRadians((minLat + maxLat) * 0.5))
        val geoW = (maxLon - minLon) * cosLat
        val geoH = maxLat - minLat
        val scale = min(rect.width() / geoW.toFloat(), rect.height() / geoH.toFloat())
        val mapW = geoW.toFloat() * scale
        val mapH = geoH.toFloat() * scale
        val offX = rect.left + (rect.width() - mapW) * 0.5f
        val offY = rect.top + (rect.height() - mapH) * 0.5f

        fun px(lon: Double): Float = offX + ((lon - minLon) * cosLat).toFloat() * scale
        fun py(lat: Double): Float = offY + (maxLat - lat).toFloat() * scale

        canvas.save()
        val clipPath = Path().apply { addRoundRect(rect, 20f, 20f, Path.Direction.CW) }
        canvas.clipPath(clipPath)

        val neighborFill = makePaint(withAlpha(theme.textPrimary, 16))
        val neighborStroke = makePaint(withAlpha(theme.textPrimary, 40)).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        for (country in basemap.neighborCountries) {
            for (ring in country.rings) {
                val p = Path()
                ring.forEachIndexed { idx, (lon, lat) ->
                    val x = px(lon)
                    val y = py(lat)
                    if (idx == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                canvas.drawPath(p, neighborFill)
                canvas.drawPath(p, neighborStroke)
            }
        }

        val skFill = makePaint(withAlpha(theme.textPrimary, 36))
        val skStroke = makePaint(withAlpha(theme.accentText, 115)).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        for (region in basemap.primaryRegions) {
            for (ring in region.rings) {
                val p = Path()
                ring.forEachIndexed { idx, (lon, lat) ->
                    val x = px(lon)
                    val y = py(lat)
                    if (idx == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                canvas.drawPath(p, skFill)
                canvas.drawPath(p, skStroke)
            }
        }

        val countryStroke = makePaint(withAlpha(theme.accentText, 145)).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
        }
        for (country in basemap.primaryCountryOutlines) {
            for (ring in country.rings) {
                val p = Path()
                ring.forEachIndexed { idx, (lon, lat) ->
                    val x = px(lon)
                    val y = py(lat)
                    if (idx == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                canvas.drawPath(p, countryStroke)
            }
        }

        val glowPaint = makePaint(withAlpha(theme.accentText, 78)).apply {
            style = Paint.Style.STROKE
            strokeWidth = 11f
            strokeCap = Paint.Cap.ROUND
        }
        val routePaint = makePaint(theme.accentText).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5.5f
            strokeCap = Paint.Cap.ROUND
        }
        val dotOuter = makePaint(theme.accentSecondary)
        val dotInner = makePaint(theme.textPrimary)

        for (line in routedLines) {
            if (line.size < 2) continue
            val p = Path()
            line.forEachIndexed { idx, (lat, lon) ->
                val x = px(lon)
                val y = py(lat)
                if (idx == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            canvas.drawPath(p, glowPaint)
            canvas.drawPath(p, routePaint)
            listOf(line.first(), line.last()).forEach { (lat, lon) ->
                val cx = px(lon)
                val cy = py(lat)
                canvas.drawCircle(cx, cy, 8f, dotOuter)
                canvas.drawCircle(cx, cy, 3.8f, dotInner)
            }
        }

        canvas.restore()
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(
            alpha.coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
    }
}

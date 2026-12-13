package sk.cmeliak.app.webview

import android.content.Context
import androidx.annotation.StringRes
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.SearchFilterOptions
import sk.cmeliak.app.gtfs.TrainCategory
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.security.SecurityValidators
import java.time.LocalDate

enum class ZsskAgeCategory(
    val id: String,
    @StringRes val labelRes: Int,
    val labelSk: String
) {
    CHILD_0_5("200", R.string.zssk_age_0_5, "Dieťa 0 – 5 r."),
    CHILD_6_14("201", R.string.zssk_age_6_14, "Dieťa 6 – 14 r."),
    CHILD_15("202", R.string.zssk_age_15, "Dieťa 15 r."),
    CHILD_16_17("203", R.string.zssk_age_16_17, "Dieťa 16 – 17 r."),
    YOUTH_18_25("204", R.string.zssk_age_18_25, "Mladý 18 – 25 r."),
    ADULT_26_61("205", R.string.zssk_age_26_61, "Dospelý 26 – 61 r."),
    ADULT_62("206", R.string.zssk_age_62, "Dospelý 62 r."),
    ADULT_63_64("207", R.string.zssk_age_63_64, "Dospelý 63 – 64 r."),
    ADULT_65_69("208", R.string.zssk_age_65_69, "Dospelý 65 – 69 r."),
    ADULT_70_PLUS("209", R.string.zssk_age_70_plus, "Dospelý 70+ r.");

    val isYouthOrChild: Boolean
        get() = id in YOUTH_OR_CHILD_IDS

    companion object {
        private val YOUTH_OR_CHILD_IDS = setOf("200", "201", "202", "203", "204")

        fun fromId(id: String?): ZsskAgeCategory =
            entries.firstOrNull { it.id == id } ?: ADULT_26_61
    }
}

enum class ZsskDiscountGroup(
    @StringRes val headerRes: Int?,
    val headerSk: String?
) {
    PRIMARY(null, null),
    STUDENT(R.string.zssk_disc_group_student, "Študenti, žiaci a ISIC"),
    PASSES(R.string.zssk_disc_group_passes, "Preukazy ZSSK a ostatné")
}

enum class ZsskDiscountPreference(
    val id: String,
    @StringRes val labelRes: Int,
    val labelSk: String,
    val preferredDiscountIds: List<String>,
    val matchKeywords: List<String>,
    val excludeKeywords: List<String> = emptyList(),
    val studentOnly: Boolean = false,
    @StringRes val noteRes: Int? = null,
    val requiresPhysicalNfcOrCardNote: String? = null
) {
    NONE(
        id = "none",
        labelRes = R.string.zssk_disc_none,
        labelSk = "Bez dodatočnej zľavy",
        preferredDiscountIds = listOf("1"),
        matchKeywords = listOf("bez dodatočnej", "bez dodatocnej")
    ),
    FREE_100(
        id = "free_100",
        labelRes = R.string.zssk_disc_free_100,
        labelSk = "Bezplatná preprava (100 % ZzC)",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("100%zzc", "100%", "100 %", "zzc", "bezplatn"),
        excludeKeywords = listOf("bez 100%"),
        noteRes = R.string.zssk_disc_free_100_note,
        requiresPhysicalNfcOrCardNote = "Pri študentskej zľave 100 % ZzC je vždy potrebná sprievodná kartička ZSSK; ak je zľava nahratá na čipe ISIC alebo BČK, maj pri sebe aj fyzický preukaz ISIC alebo BČK (POPka/Zebra číta NFC čip)."
    ),
    STUDENT_CARD(
        id = "student_card",
        labelRes = R.string.zssk_disc_student_card,
        labelSk = "Preukaz pre žiaka/študenta",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("preukaz pre ziaka/studenta"),
        excludeKeywords = listOf("obb", "bez 100%", "100%"),
        studentOnly = true
    ),
    STUDENT_CARD_NO_100(
        id = "student_no_100",
        labelRes = R.string.zssk_disc_student_no_100,
        labelSk = "Žiak/št. preukaz bez 100 % ZzC",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("preukaz bez 100%zzc", "bez 100%zzc"),
        studentOnly = true
    ),
    ISIC_BCK_SK(
        id = "isic_bck_sk",
        labelRes = R.string.zssk_disc_isic_bck_sk,
        labelSk = "ISIC/BČK aktivované školou SR",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("isic/bck aktivovane skolou sr", "aktivovane skolou"),
        studentOnly = true,
        noteRes = R.string.zssk_disc_isic_bck_sk_note,
        requiresPhysicalNfcOrCardNote = "Pri kontrole je potrebný fyzický preukaz ISIC alebo BČK na čítanie NFC čipu čítačkou POPka/Zebra a príslušná sprievodná kartička ZSSK."
    ),
    ISIC_NO_CHIP(
        id = "isic_no_chip",
        labelRes = R.string.zssk_disc_isic_no_chip,
        labelSk = "ISIC bez čipu (škola v SR a ČR)",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("isic bez cipu"),
        studentOnly = true,
        noteRes = R.string.zssk_disc_isic_physical_note,
        requiresPhysicalNfcOrCardNote = "Pri kontrole treba predložiť fyzický preukaz ISIC."
    ),
    ISIC_FOREIGN(
        id = "isic_foreign",
        labelRes = R.string.zssk_disc_isic_foreign,
        labelSk = "ISIC zahraničný",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("isic zahranicny"),
        excludeKeywords = listOf("100%"),
        studentOnly = true,
        noteRes = R.string.zssk_disc_isic_physical_note,
        requiresPhysicalNfcOrCardNote = "Pri kontrole treba predložiť fyzický preukaz ISIC."
    ),
    STUDENT_IDS_BCK(
        id = "student_ids_bck",
        labelRes = R.string.zssk_disc_student_ids_bck,
        labelSk = "Žiak/študent s BČK z IDS",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("bck z ids", "ziak/student s bck"),
        studentOnly = true,
        noteRes = R.string.zssk_disc_student_ids_bck_note,
        requiresPhysicalNfcOrCardNote = "Pri kontrole je povinná fyzická BČK karta z IDS na čítanie NFC čipu."
    ),
    TRACK_PASS_STUDENT(
        id = "track_pass_student",
        labelRes = R.string.zssk_disc_track_pass_student,
        labelSk = "Držiteľ trať. lístka (študent)",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("trat. listka - student", "tratoveho listka - student"),
        studentOnly = true
    ),
    STUDENT_OEBB(
        id = "student_oebb",
        labelRes = R.string.zssk_disc_student_oebb,
        labelSk = "Preukaz pre žiaka/študenta ÖBB",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("preukaz pre ziaka/studenta obb", "obb"),
        studentOnly = true
    ),
    JUNIOR(
        id = "junior",
        labelRes = R.string.zssk_disc_junior,
        labelSk = "JUNIOR (RAILPLUS)",
        preferredDiscountIds = emptyList(),
        matchKeywords = listOf("junior"),
        studentOnly = true
    ),
    KLASIK(
        id = "klasik",
        labelRes = R.string.zssk_disc_klasik,
        labelSk = "KLASIK",
        preferredDiscountIds = listOf("604"),
        matchKeywords = listOf("klasik"),
        excludeKeywords = listOf("maxi")
    ),
    MAXI_KLASIK(
        id = "maxi_klasik",
        labelRes = R.string.zssk_disc_maxi_klasik,
        labelSk = "MAXI KLASIK",
        preferredDiscountIds = listOf("606"),
        matchKeywords = listOf("maxi klasik"),
        excludeKeywords = listOf("1.tr", "miest. 0")
    ),
    TZP(
        id = "tzp",
        labelRes = R.string.zssk_disc_tzp,
        labelSk = "Preukaz ŤZP",
        preferredDiscountIds = listOf("607"),
        matchKeywords = listOf("preukaz ťzp", "preukaz tzp"),
        excludeKeywords = listOf("ťzp-s", "tzp-s", "sprievodca")
    ),
    TZP_S(
        id = "tzp_s",
        labelRes = R.string.zssk_disc_tzp_s,
        labelSk = "Preukaz ŤZP-S",
        preferredDiscountIds = listOf("608"),
        matchKeywords = listOf("ťzp-s", "tzp-s"),
        excludeKeywords = listOf("sprievodca")
    ),
    TRACK_PASS(
        id = "track_pass",
        labelRes = R.string.zssk_disc_track_pass,
        labelSk = "Držiteľ traťového lístka",
        preferredDiscountIds = listOf("612"),
        matchKeywords = listOf("traťového lístka", "tratoveho listka"),
        excludeKeywords = listOf("student", "1.tr")
    ),
    RAILWAY_PASS_SR(
        id = "rail_sr",
        labelRes = R.string.zssk_disc_rail_sr,
        labelSk = "Železničný preukaz SR",
        preferredDiscountIds = listOf("611"),
        matchKeywords = listOf("železničný preukaz sr", "zeleznicny preukaz sr")
    );

    val group: ZsskDiscountGroup
        get() = when {
            this == NONE || this == FREE_100 -> ZsskDiscountGroup.PRIMARY
            studentOnly -> ZsskDiscountGroup.STUDENT
            else -> ZsskDiscountGroup.PASSES
        }

    fun toTariffDiscountProfile(): sk.cmeliak.app.gtfs.ZsskDiscountProfile = when (this) {
        FREE_100 -> sk.cmeliak.app.gtfs.ZsskDiscountProfile.FREE
        STUDENT_CARD,
        STUDENT_CARD_NO_100,
        ISIC_BCK_SK,
        ISIC_NO_CHIP,
        ISIC_FOREIGN,
        STUDENT_IDS_BCK,
        TRACK_PASS_STUDENT,
        STUDENT_OEBB,
        JUNIOR,
        TZP,
        TZP_S -> sk.cmeliak.app.gtfs.ZsskDiscountProfile.STUDENT_HALF
        NONE,
        KLASIK,
        MAXI_KLASIK,
        TRACK_PASS,
        RAILWAY_PASS_SR -> sk.cmeliak.app.gtfs.ZsskDiscountProfile.STANDARD
    }

    companion object {
        fun fromId(id: String?): ZsskDiscountPreference = when (id) {
            "student_100", "student_100_isic_foreign", "pensioner_u62_100" -> FREE_100
            else -> entries.firstOrNull { it.id == id } ?: NONE
        }

        fun availableFor(age: ZsskAgeCategory): List<ZsskDiscountPreference> =
            if (age.isYouthOrChild) entries else entries.filterNot { it.studentOnly }

        fun cardSelectableDiscounts(): List<ZsskDiscountPreference> =
            entries.filter { it != NONE }

        fun grouped(
            options: List<ZsskDiscountPreference>
        ): List<Pair<ZsskDiscountGroup, List<ZsskDiscountPreference>>> {
            val byGroup = options.groupBy { it.group }
            return ZsskDiscountGroup.entries.mapNotNull { g ->
                byGroup[g]?.takeIf { it.isNotEmpty() }?.let { g to it }
            }
        }
    }
}

data class ResolvedDiscountMatchers(
    val preferredIds: List<String>,
    val matchKeywords: List<String>,
    val excludeKeywords: List<String>
)

enum class ZsskTravelClassPreference(
    val id: String,
    @StringRes val labelRes: Int,
    val labelSk: String
) {
    SECOND("second", R.string.zssk_class_second, "2. trieda"),
    FIRST("first", R.string.zssk_class_first, "1. trieda");

    companion object {
        fun fromId(id: String?): ZsskTravelClassPreference =
            entries.firstOrNull { it.id == id } ?: SECOND
    }
}

enum class ZsskSeatReservationPreference(
    val id: String,
    @StringRes val labelRes: Int,
    val labelSk: String
) {
    NONE("none", R.string.zssk_seat_none, "Bez miestenky"),
    WITH_SEAT("seat", R.string.zssk_seat_with, "S miestenkou (ak je dostupná)");

    companion object {
        fun fromId(id: String?): ZsskSeatReservationPreference =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}

data class ZsskTicketPreferences(
    val ageCategory: ZsskAgeCategory = ZsskAgeCategory.ADULT_26_61,
    val discountPreference: ZsskDiscountPreference = ZsskDiscountPreference.NONE,
    val travelClass: ZsskTravelClassPreference = ZsskTravelClassPreference.SECOND,
    val seatReservation: ZsskSeatReservationPreference = ZsskSeatReservationPreference.NONE,
    val autoPrefillPassengerAndOffer: Boolean = true
)

class ZsskTicketPreferencesStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ZsskTicketPreferences = ZsskTicketPreferences(
        ageCategory = ZsskAgeCategory.fromId(prefs.getString(KEY_AGE_ID, null)),
        discountPreference = ZsskDiscountPreference.fromId(prefs.getString(KEY_DISCOUNT_ID, null)),
        travelClass = ZsskTravelClassPreference.fromId(prefs.getString(KEY_CLASS_ID, null)),
        seatReservation = ZsskSeatReservationPreference.fromId(prefs.getString(KEY_SEAT_ID, null)),
        autoPrefillPassengerAndOffer = prefs.getBoolean(KEY_AUTO_PREFILL_TICKET, true)
    )

    fun save(value: ZsskTicketPreferences) {
        prefs.edit()
            .putString(KEY_AGE_ID, value.ageCategory.id)
            .putString(KEY_DISCOUNT_ID, value.discountPreference.id)
            .putString(KEY_CLASS_ID, value.travelClass.id)
            .putString(KEY_SEAT_ID, value.seatReservation.id)
            .putBoolean(KEY_AUTO_PREFILL_TICKET, value.autoPrefillPassengerAndOffer)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "cmeliak_zssk_ticket_prefs_v1"
        private const val KEY_AGE_ID = "age_category_id"
        private const val KEY_DISCOUNT_ID = "discount_pref_id"
        private const val KEY_CLASS_ID = "travel_class_id"
        private const val KEY_SEAT_ID = "seat_res_id"
        private const val KEY_AUTO_PREFILL_TICKET = "auto_prefill_passenger_offer"
    }
}

data class ZsskShopPrefillPayload(
    val journey: Journey,
    val viaStopName: String? = null,
    val searchByArrival: Boolean = false,
    val filters: SearchFilterOptions = SearchFilterOptions(),
    val returnTripEnabled: Boolean = false,
    val returnDate: LocalDate? = null,
    val returnDepartureSec: Int = 0,
    val ticketPrefs: ZsskTicketPreferences = ZsskTicketPreferences()
)

enum class ZsskShopPage {
    SEARCH,
    PASSENGER,
    OFFER,
    CHECKOUT,
    AUTH_LOGIN,
    OTHER_ZSSK,
    UNTRUSTED
}

sealed interface WebNavDecision {
    data object AllowInWebView : WebNavDecision
    data class UpgradeToHttps(val httpsUrl: String) : WebNavDecision
    data object Block : WebNavDecision
}

object ZsskShopPrefillEngine {

    private val ZSSK_MIN_CHANGE_OPTIONS = listOf(2, 5, 10, 15, 20, 25, 30, 35, 40)

    fun decideWebViewNavigation(url: String?, isForMainFrame: Boolean): WebNavDecision {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isBlank()) return WebNavDecision.Block
        if (trimmed.equals("about:blank", ignoreCase = true) || trimmed.startsWith("about:blank#", ignoreCase = true)) {
            return WebNavDecision.AllowInWebView
        }
        if (trimmed.startsWith("blob:", ignoreCase = true)) {
            val inner = trimmed.substring(5)
            return if (SecurityValidators.isTrustedZsskUrl(inner)) {
                WebNavDecision.AllowInWebView
            } else {
                WebNavDecision.Block
            }
        }
        if (trimmed.startsWith("data:", ignoreCase = true)) {
            val lower = trimmed.lowercase()
            val isBinaryDownload = lower.startsWith("data:application/pdf;") ||
                lower.startsWith("data:image/png;") ||
                lower.startsWith("data:image/jpeg;") ||
                lower.startsWith("data:application/zip;") ||
                lower.startsWith("data:application/octet-stream;")
            return if (isBinaryDownload) WebNavDecision.AllowInWebView else WebNavDecision.Block
        }
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return WebNavDecision.Block
        val scheme = uri.scheme?.lowercase().orEmpty()
        return when (scheme) {
            "https" -> WebNavDecision.AllowInWebView
            "http" -> {
                val host = uri.host?.lowercase()?.trimEnd('.').orEmpty()
                val isZsskHost = host == "zssk.sk" || host.endsWith(".zssk.sk")
                if (isForMainFrame && isZsskHost && trimmed.startsWith("http://", ignoreCase = true)) {
                    WebNavDecision.UpgradeToHttps("https://" + trimmed.substring(7))
                } else {
                    WebNavDecision.Block
                }
            }
            else -> WebNavDecision.Block
        }
    }

    fun normalizeDownloadUrl(url: String?): String? {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        if (SecurityValidators.isValidPublicHttpsUrl(trimmed)) return trimmed
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            val upgraded = "https://" + trimmed.substring(7)
            if (SecurityValidators.isTrustedZsskUrl(upgraded)) return upgraded
        }
        return null
    }

    fun isSilentLoginCallbackUrl(url: String?): Boolean {
        if (!SecurityValidators.isTrustedZsskShopUrl(url)) return false
        val uri = runCatching { java.net.URI(url!!.trim()) }.getOrNull() ?: return false
        val path = (uri.path ?: "/").lowercase()
        return path.contains("/views/login/rp") ||
            path.contains("/views/login/noprompt") ||
            path.contains("/views/login/invalidate")
    }

    fun isLoginTransitionUrl(url: String?): Boolean {
        return isSilentLoginCallbackUrl(url) || classifyZsskPage(url) == ZsskShopPage.AUTH_LOGIN
    }

    fun classifyZsskPage(url: String?): ZsskShopPage {
        if (!SecurityValidators.isTrustedZsskUrl(url)) return ZsskShopPage.UNTRUSTED
        val uri = runCatching { java.net.URI(url!!.trim()) }.getOrNull() ?: return ZsskShopPage.UNTRUSTED
        val host = uri.host?.lowercase().orEmpty().trimEnd('.')
        val path = (uri.path ?: "/").lowercase()

        if (isSilentLoginCallbackUrl(url)) {
            return ZsskShopPage.OTHER_ZSSK
        }

        val isAuthHost = host == "konto.zssk.sk" ||
            host == "zc.zssk.sk" ||
            host == "iam.zssk.sk" ||
            host.startsWith("konto.") ||
            host.startsWith("iam.") ||
            host.startsWith("login.") ||
            host.startsWith("auth.")
        val isAuthPath = path == "/aut" ||
            path.startsWith("/aut/") ||
            path.contains("/oauth") ||
            path.contains("/login") ||
            path.contains("/auth") ||
            path.contains("/openid") ||
            path.contains("/signin") ||
            path.contains("/realms/")
        if (isAuthHost || isAuthPath) return ZsskShopPage.AUTH_LOGIN

        if (!SecurityValidators.isTrustedZsskShopUrl(url)) {
            return ZsskShopPage.OTHER_ZSSK
        }
        return when {
            path.isBlank() || path == "/" || path.startsWith("/search") -> ZsskShopPage.SEARCH
            path.startsWith("/passenger") -> ZsskShopPage.PASSENGER
            path.startsWith("/offer") -> ZsskShopPage.OFFER
            path.startsWith("/personal") ||
                path.startsWith("/cart") ||
                path.startsWith("/order") ||
                path.startsWith("/payment") ||
                path.startsWith("/summary") ||
                path.startsWith("/checkout") ||
                path.startsWith("/confirmation") -> ZsskShopPage.CHECKOUT
            else -> ZsskShopPage.OTHER_ZSSK
        }
    }

    /**
     * Calm, strictly session-scoped auto-login gate:
     * - Never runs on passenger / offer / checkout forms (prevents interrupting ticket entry!).
     * - At most 1 check on landing search page per session and 1 fill/submit on auth login page per session.
     */
    fun shouldAttemptAutoLoginOnPage(
        page: ZsskShopPage,
        isConfigured: Boolean,
        autoLoginEnabled: Boolean,
        sessionLoginTriggered: Boolean,
        sessionCredentialsSubmitted: Boolean
    ): Boolean {
        if (!isConfigured || !autoLoginEnabled) return false
        return when (page) {
            ZsskShopPage.SEARCH -> !sessionLoginTriggered
            ZsskShopPage.AUTH_LOGIN -> !sessionCredentialsSubmitted
            else -> false
        }
    }

    fun formatZsskDate(date: LocalDate): String =
        "${date.dayOfMonth}. ${date.monthValue}. ${date.year}"

    fun formatZsskTime(sec: Int): String {
        val totalMin = ((sec / 60) % (24 * 60) + (24 * 60)) % (24 * 60)
        val h = totalMin / 60
        val m = totalMin % 60
        return "%d:%02d".format(h, m)
    }

    fun mapMinTransferMinutesToZsskOption(minMinutes: Int): Int {
        val clamped = minMinutes.coerceAtLeast(2)
        return ZSSK_MIN_CHANGE_OPTIONS.lastOrNull { it <= clamped } ?: 2
    }

    fun mapAllowedCategoriesToZsskDataCy(allowed: Set<TrainCategory>): List<String> {
        if (allowed.containsAll(TrainCategory.entries) || allowed.isEmpty()) {
            return emptyList()
        }
        val out = LinkedHashSet<String>()
        for (cat in allowed) {
            when (cat) {
                TrainCategory.OS -> out.add("train-type-Os")
                TrainCategory.REX -> out.add("train-type-REX")
                TrainCategory.RR -> out.add("train-type-RR")
                TrainCategory.R -> {
                    out.add("train-type-R")
                    out.add("train-type-Zr")
                }
                TrainCategory.EX -> out.add("train-type-Ex")
                TrainCategory.IC -> out.add("train-type-IC")
                TrainCategory.SC -> out.add("train-type-SC")
                TrainCategory.EC -> out.add("train-type-EC")
                TrainCategory.EN -> out.add("train-type-EN")
                TrainCategory.OTHER -> {
                    out.add("train-type-rjx")
                    out.add("train-type-rj")
                    out.add("train-type-CJX")
                    out.add("train-type-OTHER")
                }
            }
        }
        return out.toList()
    }

    fun buildSearchPrefillScript(payload: ZsskShopPrefillPayload, force: Boolean = false): String {
        val fromName = payload.journey.origin.name
        val toName = payload.journey.destination.name
        val dateStr = formatZsskDate(payload.journey.date)
        val timeStr = formatZsskTime(payload.journey.depSec)
        val viaStr = payload.viaStopName?.trim().orEmpty()
        val filters = payload.filters
        val directOnly = filters.effectiveDirectOnly
        val maxChanges = filters.effectiveMaxTransfers
        val minChangeTime = mapMinTransferMinutesToZsskOption(filters.minTransferMinutes)
        val allowedTrainDataCy = mapAllowedCategoriesToZsskDataCy(filters.allowedCategories)
        val needsMoreOptions = viaStr.isNotEmpty() ||
            directOnly ||
            maxChanges < 4 ||
            minChangeTime > 2 ||
            filters.wheelchairOnly ||
            allowedTrainDataCy.isNotEmpty()

        val returnDateStr = payload.returnDate?.let { formatZsskDate(it) }.orEmpty()
        val returnTimeStr = if (payload.returnTripEnabled && payload.returnDate != null) {
            formatZsskTime(payload.returnDepartureSec)
        } else ""

        val prefillKey = listOf(
            fromName, toName, dateStr, timeStr, payload.searchByArrival,
            viaStr, directOnly, maxChanges, minChangeTime, filters.wheelchairOnly,
            allowedTrainDataCy.joinToString(","), payload.returnTripEnabled, returnDateStr, returnTimeStr
        ).joinToString("|")

        val allowedJson = JSONArray(allowedTrainDataCy).toString()

        return """
            (function() {
                if (window.__cmeliakClickedLogin && !${if (force) "true" else "false"}) return;
                if (!document.getElementById('searchParamForm')) return;
                var key = ${JSONObject.quote(prefillKey)};
                if (!${if (force) "true" else "false"} && window.__cmeliakSearchKey === key) return;
                window.__cmeliakSearchKey = key;

                function jitter(base) { return base + Math.floor(Math.random() * 140); }
                function isBlocked() {
                    var b = document.querySelector('.blockUI');
                    return !!(b && b.offsetParent !== null);
                }
                function whenReady(fn, attempt) {
                    if ((attempt || 0) > 25) return;
                    if (document.readyState !== 'complete' || isBlocked()) {
                        setTimeout(function() { whenReady(fn, (attempt || 0) + 1); }, 250);
                        return;
                    }
                    fn();
                }
                function setNativeInput(el, val) {
                    if (!el) return false;
                    if ((el.value || '').trim() === val) return true;
                    el.focus();
                    var desc = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value');
                    if (desc && desc.set) desc.set.call(el, val); else el.value = val;
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                    el.blur();
                    return true;
                }
                function setDateVal(id, val) {
                    var el = document.getElementById(id);
                    if (!el || !val) return;
                    if ((el.value || '').trim() === val) return;
                    if (window.jQuery && jQuery.fn && typeof jQuery.fn.datepicker === 'function') {
                        try {
                            jQuery(el).datepicker('setDate', val);
                            jQuery(el).trigger('change');
                            return;
                        } catch (e) {}
                    }
                    el.removeAttribute('readonly');
                    setNativeInput(el, val);
                }
                function setTimeVal(id, val) {
                    var el = document.getElementById(id);
                    if (!el || !val) return;
                    if ((el.value || '').trim() === val) return;
                    if (window.jQuery && jQuery.fn && typeof jQuery.fn.timepicker === 'function') {
                        try {
                            jQuery(el).timepicker('setTime', val);
                            jQuery(el).trigger('change');
                            return;
                        } catch (e) {}
                    }
                    setNativeInput(el, val);
                }

                whenReady(function() {
                    setNativeInput(document.getElementById('fromInput'), ${JSONObject.quote(fromName)});
                    setTimeout(function() {
                        setNativeInput(document.getElementById('toInput'), ${JSONObject.quote(toName)});
                    }, jitter(240));
                    setTimeout(function() {
                        setDateVal('departDate', ${JSONObject.quote(dateStr)});
                        setTimeVal('departTime', ${JSONObject.quote(timeStr)});
                        var arrHidden = document.getElementById('departTimeIsArrival');
                        if (arrHidden) {
                            arrHidden.value = ${if (payload.searchByArrival) "'true'" else "'false'"};
                            var lbl = document.querySelector('label[for="departTime"]');
                            if (lbl) lbl.textContent = ${if (payload.searchByArrival) "'Príchod'" else "'Odchod'"};
                        }
                    }, jitter(520));

                    if (${if (payload.returnTripEnabled && returnDateStr.isNotBlank()) "true" else "false"}) {
                        setTimeout(function() {
                            var retCb = document.getElementById('returnTicket');
                            if (retCb && !retCb.checked) retCb.click();
                            setTimeout(function() {
                                setDateVal('returnDepartDate', ${JSONObject.quote(returnDateStr)});
                                setTimeVal('returnDepartTime', ${JSONObject.quote(returnTimeStr)});
                            }, jitter(220));
                        }, jitter(780));
                    }

                    if (${if (needsMoreOptions) "true" else "false"}) {
                        setTimeout(function() {
                            var panel = document.getElementById('moreOptions');
                            var toggle = document.getElementById('expandMoreOptions');
                            if (panel && !panel.classList.contains('in') && toggle) {
                                toggle.click();
                            }
                            setTimeout(function() {
                                var viaText = ${JSONObject.quote(viaStr)};
                                if (viaText) {
                                    var showVia = document.getElementById('showViaInput');
                                    if (showVia && !showVia.checked) showVia.click();
                                    whenReady(function() {
                                        setNativeInput(document.getElementById('viaInput'), viaText);
                                    }, 0);
                                }
                                var directCb = document.getElementById('TrainSearchFormDirect');
                                if (directCb && !!directCb.checked !== ${if (directOnly) "true" else "false"}) {
                                    directCb.click();
                                }
                                var wheelchairCb = document.getElementById('carriageType_disabled');
                                if (wheelchairCb && ${if (filters.wheelchairOnly) "true" else "false"} && !wheelchairCb.checked) {
                                    wheelchairCb.click();
                                }
                                if (${if (!directOnly && maxChanges in 1..4) "true" else "false"}) {
                                    var mcInput = document.getElementById('maxChanges');
                                    var mcBox = mcInput ? mcInput.closest('.btn-select') : null;
                                    if (mcBox) {
                                        var targetLi = Array.from(mcBox.querySelectorAll('ul li')).find(function(li) {
                                            return (li.textContent || '').trim() === '${maxChanges}';
                                        });
                                        if (targetLi && !targetLi.classList.contains('selected')) {
                                            mcBox.click();
                                            setTimeout(function() { targetLi.click(); }, 180);
                                        }
                                    }
                                }
                                if (${if (minChangeTime > 2) "true" else "false"}) {
                                    var mctInput = document.getElementById('minChangeTime');
                                    var mctBox = mctInput ? mctInput.closest('.btn-select') : null;
                                    if (mctBox) {
                                        var timeLi = mctBox.querySelector('ul li[data-time="${minChangeTime}"]');
                                        if (timeLi && !timeLi.classList.contains('selected')) {
                                            mctBox.click();
                                            setTimeout(function() { timeLi.click(); }, 180);
                                        }
                                    }
                                }
                                var trainCys = $allowedJson;
                                if (trainCys.length > 0) {
                                    var moreLink = document.querySelector('a[data-cy="more-train-types"]');
                                    var anyHidden = trainCys.some(function(dc) {
                                        var lbl = document.querySelector('label[data-cy="' + dc + '"]');
                                        var li = lbl ? lbl.closest('li') : null;
                                        return li && li.style.display === 'none';
                                    });
                                    if (anyHidden && moreLink) moreLink.click();
                                    setTimeout(function() {
                                        trainCys.forEach(function(dc) {
                                            var lbl = document.querySelector('label[data-cy="' + dc + '"]');
                                            if (!lbl) return;
                                            var fid = lbl.getAttribute('for');
                                            var cb = fid ? document.getElementById(fid) : null;
                                            if (cb && !cb.checked) cb.click();
                                        });
                                    }, 220);
                                }
                            }, jitter(260));
                        }, jitter(980));
                    }
                }, 0);
            })();
        """.trimIndent()
    }

    fun resolveDiscountMatchers(
        age: ZsskAgeCategory,
        disc: ZsskDiscountPreference
    ): ResolvedDiscountMatchers {
        if (disc == ZsskDiscountPreference.FREE_100) {
            return when {
                age.isYouthOrChild -> ResolvedDiscountMatchers(
                    preferredIds = emptyList(),
                    matchKeywords = listOf("ziak/student 100%zzc", "student 100%zzc", "ziak/stud.100%zzc"),
                    excludeKeywords = listOf("bez 100%", "isic zahr", "dochodca")
                )
                age == ZsskAgeCategory.ADULT_26_61 -> ResolvedDiscountMatchers(
                    preferredIds = listOf("602"),
                    matchKeywords = listOf("dochodca do 62 r. 100%zzc", "100%zzc"),
                    excludeKeywords = listOf("bez 100%", "ziak", "student")
                )
                else -> ResolvedDiscountMatchers(
                    preferredIds = emptyList(),
                    matchKeywords = listOf("100%zzc", "100%", "bezplatn"),
                    excludeKeywords = listOf("bez 100%", "ziak", "student")
                )
            }
        }
        return ResolvedDiscountMatchers(
            preferredIds = disc.preferredDiscountIds,
            matchKeywords = disc.matchKeywords,
            excludeKeywords = disc.excludeKeywords
        )
    }

    fun buildPassengerPrefillScript(prefs: ZsskTicketPreferences, force: Boolean = false): String {
        val ageId = prefs.ageCategory.id
        val discPref = prefs.discountPreference
        val resolved = resolveDiscountMatchers(prefs.ageCategory, discPref)
        val key = "${ageId}|${discPref.id}"
        val discIdsJson = JSONArray(resolved.preferredIds).toString()
        val keywordsNormJson = JSONArray(resolved.matchKeywords.map { normalizeSk(it) }).toString()
        val excludesNormJson = JSONArray(resolved.excludeKeywords.map { normalizeSk(it) }).toString()

        return """
            (function() {
                if (!document.querySelector('[data-cy="passenger"]')) return;
                if (!document.querySelector('[data-cy="ageCategory-0"]')) return;
                var key = ${JSONObject.quote(key)};
                if (!${if (force) "true" else "false"} && window.__cmeliakPassengerKey === key) return;
                window.__cmeliakPassengerKey = key;

                function isBlocked() {
                    var b = document.querySelector('.blockUI');
                    return !!(b && b.offsetParent !== null);
                }
                function normSk(s) {
                    return (s || '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/\s+/g, ' ').trim();
                }
                function whenFree(fn, attempt) {
                    if ((attempt || 0) > 22) return;
                    if (isBlocked()) {
                        setTimeout(function() { whenFree(fn, (attempt || 0) + 1); }, 260);
                        return;
                    }
                    fn();
                }
                function selectDiscountStep(attempt) {
                    if ((attempt || 0) > 18) return;
                    if (isBlocked()) {
                        setTimeout(function() { selectDiscountStep((attempt || 0) + 1); }, 260);
                        return;
                    }
                    var list = document.querySelector('ul[data-cy="discountTypeList-0"]');
                    var discBox = document.querySelector('[data-cy="discountType-0"]');
                    if (!list || !discBox) return;
                    var items = Array.from(list.querySelectorAll('li'));
                    var prefIds = $discIdsJson;
                    var keywords = $keywordsNormJson;
                    var excludes = $excludesNormJson;
                    var target = null;
                    for (var i = 0; i < prefIds.length && !target; i++) {
                        target = list.querySelector('li[data-discount-type-id="' + prefIds[i] + '"]');
                    }
                    if (!target && keywords.length > 0) {
                        for (var j = 0; j < keywords.length && !target; j++) {
                            var kw = keywords[j];
                            target = items.find(function(li) {
                                var t = normSk(li.textContent);
                                var ok = t.indexOf(kw) !== -1;
                                var bad = excludes.some(function(ex) { return t.indexOf(ex) !== -1; });
                                return ok && !bad;
                            });
                        }
                    }
                    if (!target) return;
                    var currentInput = document.getElementById('passengersList:0:discountTypeInput');
                    var targetId = target.getAttribute('data-discount-type-id');
                    if (currentInput && targetId && currentInput.value === targetId) return;
                    if (target.classList.contains('selected')) return;
                    discBox.click();
                    setTimeout(function() { target.click(); }, 220 + Math.floor(Math.random() * 110));
                }

                whenFree(function() {
                    var ageInput = document.getElementById('passengersList:0:ageCategoryInput');
                    var ageBox = document.querySelector('[data-cy="ageCategory-0"]');
                    var ageLi = document.querySelector('ul[data-cy="ageCategoryList-0"] li[data-age-category-id="${ageId}"]');
                    if (ageBox && ageLi && (!ageInput || ageInput.value !== '${ageId}')) {
                        ageBox.click();
                        setTimeout(function() {
                            ageLi.click();
                            setTimeout(function() { selectDiscountStep(0); }, 450);
                        }, 240 + Math.floor(Math.random() * 120));
                    } else {
                        selectDiscountStep(0);
                    }
                }, 0);
            })();
        """.trimIndent()
    }

    fun buildOfferPrefillScript(prefs: ZsskTicketPreferences, force: Boolean = false): String {
        if (!force &&
            prefs.travelClass == ZsskTravelClassPreference.SECOND &&
            prefs.seatReservation == ZsskSeatReservationPreference.NONE
        ) {
            return "(function(){})();"
        }
        val wantFirst = prefs.travelClass == ZsskTravelClassPreference.FIRST
        val wantSeat = prefs.seatReservation == ZsskSeatReservationPreference.WITH_SEAT
        val key = "${prefs.travelClass.id}|${prefs.seatReservation.id}"

        return """
            (function() {
                if (!document.querySelector('[data-cy="offer"]')) return;
                var key = ${JSONObject.quote(key)};
                if (!${if (force) "true" else "false"} && window.__cmeliakOfferKey === key) return;
                window.__cmeliakOfferKey = key;

                function isBlocked() {
                    var b = document.querySelector('.blockUI');
                    return !!(b && b.offsetParent !== null);
                }
                function scoreRadio(radio, labelText) {
                    var val = (radio.value || '').toUpperCase();
                    var dc = (radio.parentElement ? radio.parentElement.querySelector('label') : null);
                    var dcAttr = dc ? (dc.getAttribute('data-cy') || '').toUpperCase() : '';
                    var txt = (labelText || '').toLowerCase();
                    var isFirst = val.indexOf('FIRST') !== -1 || dcAttr.indexOf('FIRST') !== -1 || txt.indexOf('1. trieda') !== -1;
                    var isSecond = val.indexOf('SECOND') !== -1 || dcAttr.indexOf('SECOND') !== -1 || txt.indexOf('2. trieda') !== -1;
                    var isNoSeat = val.indexOf('NO_SEAT') !== -1 || dcAttr.indexOf('NO_SEAT') !== -1 || txt.indexOf('bez miesten') !== -1;
                    var isSeat = !isNoSeat && (val.indexOf('SEAT') !== -1 || val.indexOf('RESERV') !== -1 || txt.indexOf('miestenk') !== -1);

                    var wantFirst = ${if (wantFirst) "true" else "false"};
                    var wantSeat = ${if (wantSeat) "true" else "false"};
                    if (wantFirst && !isFirst) return -1;
                    if (!wantFirst && !isSecond) return -1;
                    var score = 10;
                    if (wantSeat && isSeat) score += 20;
                    if (!wantSeat && isNoSeat) score += 20;
                    if (wantSeat && isNoSeat) score += 1;
                    return score;
                }
                function processSegment(headers, idx) {
                    if (idx >= headers.length) return;
                    if (isBlocked()) {
                        setTimeout(function() { processSegment(headers, idx); }, 280);
                        return;
                    }
                    var hdr = headers[idx];
                    var panelHref = hdr.getAttribute('href') || '';
                    var panelEl = panelHref.indexOf('#') === 0 ? document.getElementById(panelHref.slice(1)) : null;
                    if (hdr.classList.contains('collapsed')) {
                        hdr.click();
                    }
                    var tries = 0;
                    (function waitOptions() {
                        tries++;
                        if (isBlocked() && tries < 18) {
                            setTimeout(waitOptions, 260);
                            return;
                        }
                        var scopeEl = panelEl || hdr.closest('.panel');
                        var radios = scopeEl ? Array.from(scopeEl.querySelectorAll('input[type="radio"]')) : [];
                        if (radios.length === 0 && tries < 12) {
                            setTimeout(waitOptions, 260);
                            return;
                        }
                        var best = null;
                        var bestScore = -1;
                        radios.forEach(function(r) {
                            var lbl = scopeEl.querySelector('label[for="' + r.id + '"]');
                            var s = scoreRadio(r, lbl ? lbl.textContent : '');
                            if (s > bestScore) {
                                bestScore = s;
                                best = { radio: r, label: lbl };
                            }
                        });
                        if (best && bestScore >= 10 && !best.radio.checked) {
                            if (best.label) best.label.click(); else best.radio.click();
                        }
                        setTimeout(function() { processSegment(headers, idx + 1); }, 420 + Math.floor(Math.random() * 180));
                    })();
                }

                var headers = Array.from(document.querySelectorAll('a[data-cy^="SEAT_MODULE-1-"]'));
                if (headers.length > 0) {
                    setTimeout(function() { processSegment(headers, 0); }, 250);
                }
            })();
        """.trimIndent()
    }

    fun buildCalmLoginScript(
        creds: ZsskCredentials,
        page: ZsskShopPage,
        isAutoAttempt: Boolean,
        submitForm: Boolean
    ): String {
        val emailJs = JSONObject.quote(creds.email)
        val passJs = JSONObject.quote(creds.password)
        val submitFlag = if (submitForm) "true" else "false"
        val autoFlag = if (isAutoAttempt) "true" else "false"

        if (page != ZsskShopPage.AUTH_LOGIN) {
            return """
                (function() {
                    if (${if (isAutoAttempt) "window.__cmeliakClickedLogin" else "false"}) return;
                    var userBox = document.querySelector('.user-details');
                    var userText = userBox ? (userBox.textContent || '').toLowerCase() : '';
                    if (userText.indexOf('odhlásiť') !== -1 || userText.indexOf('odhlasit') !== -1) return;
                    var loginLink = document.querySelector('.btn-user-login') ||
                        document.querySelector('#iam-form a.btn-primary:last-of-type') ||
                        Array.from(document.querySelectorAll('a, button')).find(function(el) {
                            var t = (el.textContent || '').trim().toLowerCase();
                            return t === 'prihlásiť sa' || t === 'prihlásiť';
                        });
                    if (!loginLink) return;
                    if (userText && userText.indexOf('neprihlásený') === -1 && userText.indexOf('neprihlaseny') === -1 &&
                        !loginLink.classList.contains('btn-user-login')) return;
                    window.__cmeliakClickedLogin = true;
                    loginLink.click();
                })();
            """.trimIndent()
        }

        return """
            (function() {
                if (!${if (creds.isConfigured) "true" else "false"}) return;
                if ($autoFlag && window.__cmeliakLoginSubmitted) return;

                function setNativeValue(el, val) {
                    if (!el) return;
                    el.focus();
                    var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                    setter.call(el, val);
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                    el.blur();
                }

                function tryFill(attempt) {
                    if ($autoFlag && window.__cmeliakLoginSubmitted) return;
                    var hasCaptcha = !!document.querySelector('iframe[src*="recaptcha"], iframe[src*="hcaptcha"], iframe[src*="turnstile"], .g-recaptcha, [data-sitekey]');
                    if (hasCaptcha && $autoFlag) return;
                    if ($autoFlag) {
                        var errEl = document.querySelector('.alert-danger, .error-message, .kc-feedback-text, .ui-messages-error, [role="alert"]');
                        if (errEl && (errEl.textContent || '').trim().length > 0 && errEl.offsetParent !== null) return;
                    }

                    var visiblePassInputs = Array.from(document.querySelectorAll('input[type="password"]')).filter(function(el) {
                        return el.offsetParent !== null;
                    });
                    // Guard against registration / password change forms with >1 password inputs
                    if (visiblePassInputs.length > 1) return;
                    if (visiblePassInputs.length === 0) {
                        if ((attempt || 0) < 8) {
                            setTimeout(function() { tryFill((attempt || 0) + 1); }, 500);
                        }
                        return;
                    }
                    var passInput = visiblePassInputs[0];

                    var form = passInput.closest('form') || document;
                    var userInput = form.querySelector('input[type="email"], input[name*="user" i], input[name*="email" i], input[name*="login" i], input[id*="user" i], input[id*="email" i], input[type="text"]');
                    if (userInput) setNativeValue(userInput, $emailJs);
                    setTimeout(function() {
                        setNativeValue(passInput, $passJs);
                        if ($submitFlag && (!$autoFlag || !window.__cmeliakLoginSubmitted)) {
                            var hasCaptchaNow = !!document.querySelector('iframe[src*="recaptcha"], iframe[src*="hcaptcha"], iframe[src*="turnstile"], .g-recaptcha, [data-sitekey]');
                            if (hasCaptchaNow && $autoFlag) return;
                            window.__cmeliakLoginSubmitted = true;
                            setTimeout(function() {
                                var submitBtn = form.querySelector('button[type="submit"], input[type="submit"]');
                                if (submitBtn) {
                                    submitBtn.click();
                                } else if (form.tagName === 'FORM') {
                                    form.submit();
                                }
                            }, 360);
                        }
                    }, 280);
                }

                tryFill(0);
            })();
        """.trimIndent()
    }

    /**
     * Captures JSF/Mojarra form-based and blob/data ticket downloads on predaj.zssk.sk without breaking
     * application/x-www-form-urlencoded ViewState parameters or format-selector card clicks.
     */
    fun buildTicketDownloadInterceptorScript(maxDownloadBytes: Int): String {
        return """
            (function() {
                if (window.__cmeliakDownloadHookedV2) return;
                window.__cmeliakDownloadHookedV2 = true;

                var MAX_BYTES = $maxDownloadBytes;
                var bridge = function() { return window.CmeliakDownloadBridge; };
                var lastClick = { el: null, label: '', inNav: false, at: 0 };

                function norm(s) {
                    var str = String(s || '').toLowerCase();
                    if (str.normalize) {
                        str = str.normalize('NFD').replace(/[\u0300-\u036f]/g, '');
                    }
                    return str.replace(/\s+/g, ' ').trim();
                }

                function isDownloadLabel(label) {
                    if (!label) return false;
                    return label.indexOf('ulozit listok') !== -1 ||
                        label.indexOf('ulozit doklad') !== -1 ||
                        label.indexOf('stiahnut') !== -1 ||
                        label.indexOf('download') !== -1 ||
                        label.indexOf('cestovny doklad') !== -1;
                }

                function isDocumentPage() {
                    var titleNorm = norm(document.title);
                    if (titleNorm.indexOf('dokument') !== -1 ||
                        titleNorm.indexOf('doklad') !== -1 ||
                        titleNorm.indexOf('potvrden') !== -1) {
                        return true;
                    }
                    var path = (window.location && window.location.pathname ? window.location.pathname : '').toLowerCase();
                    if (path.indexOf('/document') !== -1 ||
                        path.indexOf('/dokument') !== -1 ||
                        path.indexOf('/confirmation') !== -1 ||
                        path.indexOf('/summary') !== -1 ||
                        path.indexOf('/order') !== -1 ||
                        path.indexOf('/ticket') !== -1 ||
                        path.indexOf('/doklad') !== -1 ||
                        path.indexOf('/download') !== -1 ||
                        path.indexOf('/purchase') !== -1) {
                        return true;
                    }
                    var bodyText = document.body ? norm((document.body.innerText || '').slice(0, 4000)) : '';
                    return bodyText.indexOf('ulozit listok') !== -1 || bodyText.indexOf('vasa platba prebehla') !== -1;
                }

                function sendBlobToBridge(blob) {
                    if (!blob || blob.size < 16 || blob.size > MAX_BYTES) {
                        if (bridge() && bridge().onDownloadCancelled) bridge().onDownloadCancelled();
                        return;
                    }
                    var fr = new FileReader();
                    fr.onloadend = function() {
                        if (bridge() && bridge().onBase64Download && fr.result) {
                            bridge().onBase64Download(fr.result);
                        } else if (bridge() && bridge().onDownloadCancelled) {
                            bridge().onDownloadCancelled();
                        }
                    };
                    fr.onerror = function() {
                        if (bridge() && bridge().onDownloadError) bridge().onDownloadError('chyba čítania súboru');
                    };
                    fr.readAsDataURL(blob);
                }

                if (window.URL && typeof window.URL.createObjectURL === 'function' && !window.__cmeliakUrlHooked) {
                    window.__cmeliakUrlHooked = true;
                    window.__cmeliakBlobs = window.__cmeliakBlobs || {};
                    window.__cmeliakBlobOrder = window.__cmeliakBlobOrder || [];
                    var origCreateObjectURL = window.URL.createObjectURL.bind(window.URL);
                    window.URL.createObjectURL = function(obj) {
                        var url = origCreateObjectURL(obj);
                        try {
                            if (typeof Blob !== 'undefined' && obj instanceof Blob && obj.size > 0 && obj.size <= MAX_BYTES) {
                                window.__cmeliakBlobs[url] = obj;
                                window.__cmeliakBlobOrder.push(url);
                                while (window.__cmeliakBlobOrder.length > 5) {
                                    var oldest = window.__cmeliakBlobOrder.shift();
                                    delete window.__cmeliakBlobs[oldest];
                                }
                            }
                        } catch (e) {}
                        return url;
                    };
                }

                function shouldInterceptForm(form, submitter, extraParams) {
                    if (!form || form.__cmeliakBypassSubmit) return false;
                    if (form.closest && form.closest('nav, header, .sidebar, #sidebar')) return false;
                    var now = Date.now();
                    if (now - lastClick.at < 2500 && lastClick.inNav) return false;
                    var subLabel = submitter ? norm(submitter.textContent || submitter.value || '') : '';
                    var recentDl = (now - lastClick.at < 2500) && isDownloadLabel(lastClick.label);
                    var subDl = isDownloadLabel(subLabel);
                    var method = (form.getAttribute('method') || 'POST').toUpperCase();
                    return !!(recentDl || subDl || (isDocumentPage() && method === 'POST'));
                }

                function serializeFormPayload(form, extraParams, submitter) {
                    var fd = new FormData(form);
                    if (submitter && submitter.name && !fd.has(submitter.name)) {
                        fd.append(submitter.name, submitter.value || '');
                    }
                    if (extraParams) {
                        for (var k in extraParams) {
                            if (Object.prototype.hasOwnProperty.call(extraParams, k) && !fd.has(k)) {
                                fd.append(k, extraParams[k] == null ? '' : String(extraParams[k]));
                            }
                        }
                    }
                    var enctype = (form.getAttribute('enctype') || '').toLowerCase();
                    if (enctype.indexOf('multipart/form-data') !== -1) {
                        return { body: fd, headers: {} };
                    }
                    var params = new URLSearchParams();
                    fd.forEach(function(val, key) {
                        params.append(key, typeof val === 'string' ? val : (val && val.name ? val.name : ''));
                    });
                    return {
                        body: params.toString(),
                        headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' }
                    };
                }

                function hasBinaryMagic(buf) {
                    if (!buf || buf.byteLength < 4) return false;
                    var b = new Uint8Array(buf);
                    if (b[0] === 0x25 && b[1] === 0x50 && b[2] === 0x44 && b[3] === 0x46) return true;
                    if (b[0] === 0x89 && b[1] === 0x50 && b[2] === 0x4E && b[3] === 0x47) return true;
                    if (b[0] === 0xFF && b[1] === 0xD8 && b[2] === 0xFF) return true;
                    if (b[0] === 0x50 && b[1] === 0x4B) return true;
                    return false;
                }

                function interceptFormSubmit(form, extraParams, submitter, replayNative) {
                    var rawAction = form.getAttribute('action');
                    var actionUrl = (rawAction && rawAction.trim()) ? rawAction : window.location.href;
                    var method = (form.getAttribute('method') || 'POST').toUpperCase();
                    var payload = serializeFormPayload(form, extraParams, submitter);

                    if (bridge() && bridge().onDownloadStarted) bridge().onDownloadStarted();

                    fetch(actionUrl, {
                        method: method,
                        body: method === 'GET' ? undefined : payload.body,
                        headers: method === 'GET' ? undefined : payload.headers,
                        credentials: 'include',
                        redirect: 'follow'
                    }).then(function(resp) {
                        if (!resp || !resp.ok) {
                            return { kind: 'replay' };
                        }
                        var ct = (resp.headers.get('content-type') || '').toLowerCase();
                        var cd = (resp.headers.get('content-disposition') || '').toLowerCase();
                        var headerBinary = ct.indexOf('pdf') !== -1 ||
                            ct.indexOf('image/') !== -1 ||
                            ct.indexOf('zip') !== -1 ||
                            ct.indexOf('octet-stream') !== -1 ||
                            cd.indexOf('attachment') !== -1 ||
                            cd.indexOf('.pdf') !== -1 ||
                            cd.indexOf('.png') !== -1 ||
                            cd.indexOf('.jpg') !== -1 ||
                            cd.indexOf('.jpeg') !== -1 ||
                            cd.indexOf('.zip') !== -1;
                        return resp.blob().then(function(blob) {
                            if (headerBinary) {
                                return { kind: 'blob', blob: blob };
                            }
                            if (blob && blob.size >= 16 && blob.size <= MAX_BYTES && blob.slice) {
                                return blob.slice(0, 8).arrayBuffer().then(function(buf) {
                                    if (hasBinaryMagic(buf)) {
                                        return { kind: 'blob', blob: blob };
                                    }
                                    return { kind: 'replay' };
                                });
                            }
                            return { kind: 'replay' };
                        });
                    }).then(function(result) {
                        if (result && result.kind === 'blob') {
                            sendBlobToBridge(result.blob);
                        } else {
                            if (bridge() && bridge().onDownloadCancelled) bridge().onDownloadCancelled();
                            replayNative();
                        }
                    }).catch(function() {
                        if (bridge() && bridge().onDownloadCancelled) bridge().onDownloadCancelled();
                        replayNative();
                    });
                }

                var origFormSubmit = HTMLFormElement.prototype.submit;

                function hookMojarra() {
                    if (window.mojarra && typeof window.mojarra.jsfcljs === 'function' && !window.mojarra.__cmeliakHooked) {
                        var origJsfcljs = window.mojarra.jsfcljs;
                        window.mojarra.__cmeliakHooked = true;
                        window.mojarra.jsfcljs = function(form, params, target) {
                            if (shouldInterceptForm(form, null, params)) {
                                interceptFormSubmit(form, params, null, function() {
                                    form.__cmeliakBypassSubmit = true;
                                    try {
                                        origJsfcljs.call(window.mojarra, form, params, target);
                                    } finally {
                                        form.__cmeliakBypassSubmit = false;
                                    }
                                });
                                return;
                            }
                            return origJsfcljs.call(window.mojarra, form, params, target);
                        };
                    }
                }
                hookMojarra();

                document.addEventListener('click', function(ev) {
                    hookMojarra();
                    var el = ev.target && ev.target.closest ? ev.target.closest('button, a, input[type="submit"], input[type="button"]') : null;
                    if (!el) return;
                    lastClick = {
                        el: el,
                        label: norm(el.textContent || el.value || el.getAttribute('aria-label') || ''),
                        inNav: !!(el.closest && el.closest('nav, header, .sidebar, #sidebar')),
                        at: Date.now()
                    };
                    if (el.tagName === 'A') {
                        var href = el.getAttribute('href') || '';
                        var lowerHref = href.toLowerCase();
                        if (lowerHref.indexOf('blob:') === 0 || (lowerHref.indexOf('data:') === 0 && href.indexOf('base64,') !== -1)) {
                            ev.preventDefault();
                            ev.stopPropagation();
                            if (lowerHref.indexOf('data:') === 0) {
                                if (bridge() && bridge().onDownloadStarted) bridge().onDownloadStarted();
                                if (bridge() && bridge().onBase64Download) bridge().onBase64Download(href);
                            } else {
                                if (bridge() && bridge().onDownloadStarted) bridge().onDownloadStarted();
                                var cached = window.__cmeliakBlobs && window.__cmeliakBlobs[href];
                                if (cached) {
                                    sendBlobToBridge(cached);
                                } else {
                                    fetch(href).then(function(r) { return r.blob(); }).then(function(b) {
                                        sendBlobToBridge(b);
                                    }).catch(function() {
                                        if (bridge() && bridge().onDownloadError) bridge().onDownloadError('chyba blob odkazu');
                                    });
                                }
                            }
                        }
                    }
                }, true);

                document.addEventListener('submit', function(ev) {
                    var form = ev.target;
                    var now = Date.now();
                    var submitter = ev.submitter || ((now - lastClick.at < 2500) ? lastClick.el : null);
                    if (!shouldInterceptForm(form, submitter, null)) return;
                    ev.preventDefault();
                    ev.stopPropagation();
                    interceptFormSubmit(form, null, submitter, function() {
                        var tempInput = null;
                        if (submitter && submitter.name) {
                            tempInput = document.createElement('input');
                            tempInput.type = 'hidden';
                            tempInput.name = submitter.name;
                            tempInput.value = submitter.value || '';
                            form.appendChild(tempInput);
                        }
                        form.__cmeliakBypassSubmit = true;
                        try {
                            origFormSubmit.call(form);
                        } finally {
                            form.__cmeliakBypassSubmit = false;
                            if (tempInput && tempInput.parentNode) tempInput.parentNode.removeChild(tempInput);
                        }
                    });
                }, false);

                HTMLFormElement.prototype.submit = function() {
                    var form = this;
                    var now = Date.now();
                    var submitter = (now - lastClick.at < 2500) ? lastClick.el : null;
                    if (!shouldInterceptForm(form, submitter, null)) {
                        return origFormSubmit.call(form);
                    }
                    var adpSnap = [];
                    if (form.adp && form.adp.length) {
                        for (var i = 0; i < form.adp.length; i++) {
                            var inp = form.adp[i];
                            if (inp && inp.name) adpSnap.push({ name: inp.name, value: inp.value || '' });
                        }
                    }
                    var submitParams = {};
                    for (var j = 0; j < adpSnap.length; j++) {
                        submitParams[adpSnap[j].name] = adpSnap[j].value;
                    }
                    interceptFormSubmit(form, adpSnap.length ? submitParams : null, submitter, function() {
                        var tempInputs = [];
                        for (var k = 0; k < adpSnap.length; k++) {
                            var ti = document.createElement('input');
                            ti.type = 'hidden';
                            ti.name = adpSnap[k].name;
                            ti.value = adpSnap[k].value;
                            form.appendChild(ti);
                            tempInputs.push(ti);
                        }
                        if (!adpSnap.length && submitter && submitter.name) {
                            var si = document.createElement('input');
                            si.type = 'hidden';
                            si.name = submitter.name;
                            si.value = submitter.value || '';
                            form.appendChild(si);
                            tempInputs.push(si);
                        }
                        form.__cmeliakBypassSubmit = true;
                        try {
                            origFormSubmit.call(form);
                        } finally {
                            form.__cmeliakBypassSubmit = false;
                            for (var m = 0; m < tempInputs.length; m++) {
                                if (tempInputs[m].parentNode) tempInputs[m].parentNode.removeChild(tempInputs[m]);
                            }
                        }
                    });
                };
            })();
        """.trimIndent()
    }

    /**
     * Applies bottom padding above the One UI navigation bar without breaking ZSSK's mobile
     * #sidebar-wrapper / #page-content-wrapper layout when the hamburger menu is toggled.
     */
    fun buildBottomOverlayCssScript(bottomOverlayDp: Int): String {
        val totalPadPx = bottomOverlayDp + 16
        val css = buildString {
            append("#page-content-wrapper { padding-bottom: ${totalPadPx}px !important; } ")
            append("@media (max-width: 991px) { ")
            append("html.sidebar-toggled, html.sidebar-toggled body, html.sidebar-toggled .ui-page-active, #wrapper.toggled { ")
            append("min-height: 100vh !important; height: 100vh !important; padding-bottom: 0 !important; } ")
            append("#wrapper.toggled #sidebar-wrapper { ")
            append("height: 100vh !important; max-height: 100vh !important; min-height: 100vh !important; ")
            append("overflow-y: auto !important; -webkit-overflow-scrolling: touch; ")
            append("padding-bottom: ${totalPadPx}px !important; box-sizing: border-box !important; } ")
            append("#wrapper.toggled #page-content-wrapper { ")
            append("min-height: 100vh !important; height: 100vh !important; overflow: hidden !important; padding-bottom: 0 !important; } ")
            append("}")
        }
        val bodyFallbackCss = "body { padding-bottom: ${totalPadPx}px !important; }"
        return """
            (function(){
                var parent = document.head || document.documentElement;
                if (!parent) return;
                var st = document.getElementById('cmeliak-bottom-pad');
                if (!st) {
                    st = document.createElement('style');
                    st.id = 'cmeliak-bottom-pad';
                    parent.appendChild(st);
                }
                var css = ${JSONObject.quote(css)};
                if (!document.getElementById('page-content-wrapper')) {
                    css += ' ' + ${JSONObject.quote(bodyFallbackCss)};
                }
                st.textContent = css;
            })();
        """.trimIndent()
    }
}

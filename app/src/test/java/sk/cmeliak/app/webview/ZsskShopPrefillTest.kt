package sk.cmeliak.app.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.RouteInfo
import sk.cmeliak.app.gtfs.SearchFilterOptions
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.gtfs.TrainCategory
import sk.cmeliak.app.gtfs.TripInfo
import java.time.LocalDate

class ZsskShopPrefillTest {

    private fun sampleJourney(): Journey {
        val from = Stop(0, "5617915", "Žilina", "zilina", 49.227, 18.746)
        val to = Stop(1, "5619999", "Lučenec", "lucenec", 48.336, 19.667)
        val route = RouteInfo("r1", "0", "ZSSK", "R 931", "R", "", "E05A00", "FFFFFF")
        val trip = TripInfo(0, "t1", route, "S1", "Zvolen os.st.", "931")
        val leg = JourneyLeg.TrainLeg(
            trip = trip,
            fromStop = from,
            toStop = to,
            depSec = 5 * 3600 + 35 * 60,
            arrSec = 9 * 3600 + 44 * 60,
            intermediateStops = emptyList()
        )
        return Journey(LocalDate.of(2026, 12, 6), listOf(leg))
    }

    @Test
    fun classifiesZsskShopAuthCheckoutAndUntrustedUrls() {
        assertEquals(ZsskShopPage.SEARCH, ZsskShopPrefillEngine.classifyZsskPage("https://predaj.zssk.sk"))
        assertEquals(ZsskShopPage.SEARCH, ZsskShopPrefillEngine.classifyZsskPage("https://predaj.zssk.sk/search"))
        assertEquals(ZsskShopPage.PASSENGER, ZsskShopPrefillEngine.classifyZsskPage("https://predaj.zssk.sk/passenger"))
        assertEquals(ZsskShopPage.OFFER, ZsskShopPrefillEngine.classifyZsskPage("https://predaj.zssk.sk/offer"))
        assertEquals(ZsskShopPage.CHECKOUT, ZsskShopPrefillEngine.classifyZsskPage("https://predaj.zssk.sk/personal"))
        assertEquals(ZsskShopPage.CHECKOUT, ZsskShopPrefillEngine.classifyZsskPage("https://predaj.zssk.sk/cart"))
        assertEquals(
            ZsskShopPage.AUTH_LOGIN,
            ZsskShopPrefillEngine.classifyZsskPage("https://iam.zssk.sk/realms/zssk/protocol/openid-connect/auth")
        )
        assertEquals(
            ZsskShopPage.AUTH_LOGIN,
            ZsskShopPrefillEngine.classifyZsskPage("https://konto.zssk.sk/")
        )
        assertEquals(
            ZsskShopPage.AUTH_LOGIN,
            ZsskShopPrefillEngine.classifyZsskPage("https://konto.zssk.sk/aut/oauth2/authorize")
        )
        assertEquals(
            ZsskShopPage.AUTH_LOGIN,
            ZsskShopPrefillEngine.classifyZsskPage("https://konto.zssk.sk/aut/login")
        )
        assertEquals(
            ZsskShopPage.OTHER_ZSSK,
            ZsskShopPrefillEngine.classifyZsskPage("https://predaj.zssk.sk/pages/2_0/views/login/noprompt.xhtml")
        )
        assertEquals(
            ZsskShopPage.OTHER_ZSSK,
            ZsskShopPrefillEngine.classifyZsskPage("https://predaj.zssk.sk/pages/2_0/views/login/rp.xhtml")
        )
        assertEquals(
            ZsskShopPage.OTHER_ZSSK,
            ZsskShopPrefillEngine.classifyZsskPage("https://predaj.zssk.sk/pages/2_0/views/login/invalidate.xhtml")
        )
        assertEquals(ZsskShopPage.UNTRUSTED, ZsskShopPrefillEngine.classifyZsskPage("https://evil.example.com/search"))
        assertEquals(ZsskShopPage.UNTRUSTED, ZsskShopPrefillEngine.classifyZsskPage("http://predaj.zssk.sk/search"))
    }

    @Test
    fun webNavigationPolicyAllowsHttpsAndAboutBlankAndUpgradesZsskHttpOnMainFrame() {
        assertEquals(
            WebNavDecision.AllowInWebView,
            ZsskShopPrefillEngine.decideWebViewNavigation("https://konto.zssk.sk/aut/login", isForMainFrame = true)
        )
        assertEquals(
            WebNavDecision.AllowInWebView,
            ZsskShopPrefillEngine.decideWebViewNavigation("about:blank", isForMainFrame = true)
        )
        assertEquals(
            WebNavDecision.AllowInWebView,
            ZsskShopPrefillEngine.decideWebViewNavigation("about:blank", isForMainFrame = false)
        )
        assertEquals(
            WebNavDecision.UpgradeToHttps("https://konto.zssk.sk/aut/login"),
            ZsskShopPrefillEngine.decideWebViewNavigation("http://konto.zssk.sk/aut/login", isForMainFrame = true)
        )
        assertEquals(
            WebNavDecision.Block,
            ZsskShopPrefillEngine.decideWebViewNavigation("http://konto.zssk.sk/aut/op", isForMainFrame = false)
        )
        assertEquals(
            WebNavDecision.Block,
            ZsskShopPrefillEngine.decideWebViewNavigation("http://evil.example.com/", isForMainFrame = true)
        )
        assertEquals(
            WebNavDecision.Block,
            ZsskShopPrefillEngine.decideWebViewNavigation("file:///etc/passwd", isForMainFrame = true)
        )
        assertEquals(
            WebNavDecision.Block,
            ZsskShopPrefillEngine.decideWebViewNavigation("intent://scan/#Intent;end", isForMainFrame = true)
        )
    }

    @Test
    fun calmAutoLoginNeverTriggersOnPassengerOfferCheckoutOrRepeatAttempt() {
        assertTrue(
            ZsskShopPrefillEngine.shouldAttemptAutoLoginOnPage(
                page = ZsskShopPage.SEARCH,
                isConfigured = true,
                autoLoginEnabled = true,
                sessionLoginTriggered = false,
                sessionCredentialsSubmitted = false
            )
        )
        assertFalse(
            ZsskShopPrefillEngine.shouldAttemptAutoLoginOnPage(
                page = ZsskShopPage.SEARCH,
                isConfigured = true,
                autoLoginEnabled = true,
                sessionLoginTriggered = true,
                sessionCredentialsSubmitted = false
            )
        )
        assertTrue(
            ZsskShopPrefillEngine.shouldAttemptAutoLoginOnPage(
                page = ZsskShopPage.AUTH_LOGIN,
                isConfigured = true,
                autoLoginEnabled = true,
                sessionLoginTriggered = true,
                sessionCredentialsSubmitted = false
            )
        )
        assertFalse(
            ZsskShopPrefillEngine.shouldAttemptAutoLoginOnPage(
                page = ZsskShopPage.AUTH_LOGIN,
                isConfigured = true,
                autoLoginEnabled = true,
                sessionLoginTriggered = true,
                sessionCredentialsSubmitted = true
            )
        )

        listOf(
            ZsskShopPage.PASSENGER,
            ZsskShopPage.OFFER,
            ZsskShopPage.CHECKOUT,
            ZsskShopPage.OTHER_ZSSK,
            ZsskShopPage.UNTRUSTED
        ).forEach { forbiddenPage ->
            assertFalse(
                "Auto-login must stay disabled on $forbiddenPage",
                ZsskShopPrefillEngine.shouldAttemptAutoLoginOnPage(
                    page = forbiddenPage,
                    isConfigured = true,
                    autoLoginEnabled = true,
                    sessionLoginTriggered = false,
                    sessionCredentialsSubmitted = false
                )
            )
        }
    }

    @Test
    fun formatsZsskSearchDateTimeAndTransferMappingsCorrectly() {
        assertEquals("6. 12. 2026", ZsskShopPrefillEngine.formatZsskDate(LocalDate.of(2026, 12, 6)))
        assertEquals("5:35", ZsskShopPrefillEngine.formatZsskTime(5 * 3600 + 35 * 60))
        assertEquals("0:05", ZsskShopPrefillEngine.formatZsskTime(5 * 60))

        assertEquals(2, ZsskShopPrefillEngine.mapMinTransferMinutesToZsskOption(1))
        assertEquals(2, ZsskShopPrefillEngine.mapMinTransferMinutesToZsskOption(3))
        assertEquals(10, ZsskShopPrefillEngine.mapMinTransferMinutesToZsskOption(12))
        assertEquals(40, ZsskShopPrefillEngine.mapMinTransferMinutesToZsskOption(90))

        assertTrue(
            ZsskShopPrefillEngine.mapAllowedCategoriesToZsskDataCy(TrainCategory.entries.toSet()).isEmpty()
        )
        val subset = ZsskShopPrefillEngine.mapAllowedCategoriesToZsskDataCy(
            setOf(TrainCategory.OS, TrainCategory.R)
        )
        assertEquals(listOf("train-type-Os", "train-type-R", "train-type-Zr"), subset)
    }

    @Test
    fun generatedPrefillAndLoginScriptsIncludeSafetyGuardsAndAvoidAutoSubmitOnSearchPassengerOffer() {
        val payload = ZsskShopPrefillPayload(
            journey = sampleJourney(),
            viaStopName = "Zvolen os.st.",
            searchByArrival = true,
            filters = SearchFilterOptions(
                directOnly = false,
                maxTransfers = 2,
                minTransferMinutes = 10,
                wheelchairOnly = true,
                allowedCategories = setOf(TrainCategory.R, TrainCategory.OS)
            ),
            returnTripEnabled = true,
            returnDate = LocalDate.of(2026, 12, 7),
            returnDepartureSec = 14 * 3600 + 15 * 60
        )

        val searchJs = ZsskShopPrefillEngine.buildSearchPrefillScript(payload)
        assertTrue(searchJs.contains("\"6. 12. 2026\""))
        assertTrue(searchJs.contains("\"5:35\""))
        assertTrue(searchJs.contains("expandMoreOptions"))
        assertTrue(searchJs.contains("showViaInput"))
        assertTrue(searchJs.contains("carriageType_disabled"))
        assertTrue(searchJs.contains("returnTicket"))
        assertFalse("Search prefill must never auto-submit search", searchJs.contains("actionSearchConnectionButton"))

        val passengerPrefs = ZsskTicketPreferences(
            ageCategory = ZsskAgeCategory.YOUTH_18_25,
            discountPreference = ZsskDiscountPreference.FREE_100,
            travelClass = ZsskTravelClassPreference.FIRST,
            seatReservation = ZsskSeatReservationPreference.WITH_SEAT
        )
        val passengerJs = ZsskShopPrefillEngine.buildPassengerPrefillScript(passengerPrefs)
        assertTrue(passengerJs.contains("data-age-category-id=\"204\""))
        assertTrue(passengerJs.contains("discountTypeList-0"))
        assertFalse("Passenger prefill must never click continue", passengerJs.contains("actionIndividualContinue"))

        val defaultOfferJs = ZsskShopPrefillEngine.buildOfferPrefillScript(ZsskTicketPreferences())
        assertEquals("(function(){})();", defaultOfferJs)

        val customOfferJs = ZsskShopPrefillEngine.buildOfferPrefillScript(passengerPrefs)
        assertTrue(customOfferJs.contains("SEAT_MODULE-1-"))
        assertFalse("Offer prefill must never click continue", customOfferJs.contains("btn-add-to-cart"))

        val authLoginJs = ZsskShopPrefillEngine.buildCalmLoginScript(
            creds = ZsskCredentials("user@example.com", "secret", autoLogin = true),
            page = ZsskShopPage.AUTH_LOGIN,
            isAutoAttempt = true,
            submitForm = true
        )
        assertTrue(authLoginJs.contains("tryFill(0)"))
        assertTrue(authLoginJs.contains("visiblePassInputs.length > 1"))
        assertTrue(authLoginJs.contains("recaptcha"))
        assertTrue(authLoginJs.contains("kc-feedback-text"))
    }

    @Test
    fun downloadNavigationAndUrlNormalizationAllowTrustedBlobsBinaryDataAndHttpsOnly() {
        assertEquals(
            WebNavDecision.AllowInWebView,
            ZsskShopPrefillEngine.decideWebViewNavigation(
                "blob:https://predaj.zssk.sk/550e8400-e29b-41d4-a716-446655440000",
                isForMainFrame = true
            )
        )
        assertEquals(
            WebNavDecision.Block,
            ZsskShopPrefillEngine.decideWebViewNavigation(
                "blob:https://evil.example.com/550e8400-e29b-41d4-a716-446655440000",
                isForMainFrame = true
            )
        )
        assertEquals(
            WebNavDecision.AllowInWebView,
            ZsskShopPrefillEngine.decideWebViewNavigation(
                "data:application/pdf;base64,JVBERi0=",
                isForMainFrame = true
            )
        )
        assertEquals(
            WebNavDecision.AllowInWebView,
            ZsskShopPrefillEngine.decideWebViewNavigation(
                "data:image/png;base64,iVBORw0=",
                isForMainFrame = false
            )
        )
        assertEquals(
            WebNavDecision.Block,
            ZsskShopPrefillEngine.decideWebViewNavigation(
                "data:text/html,<script>alert(1)</script>",
                isForMainFrame = true
            )
        )

        assertEquals(
            "https://predaj.zssk.sk/download",
            ZsskShopPrefillEngine.normalizeDownloadUrl("http://predaj.zssk.sk/download")
        )
        assertEquals(
            "https://predaj.zssk.sk/ticket.pdf",
            ZsskShopPrefillEngine.normalizeDownloadUrl("https://predaj.zssk.sk/ticket.pdf")
        )
        assertEquals(null, ZsskShopPrefillEngine.normalizeDownloadUrl("http://evil.example.com/ticket.pdf"))
        assertEquals(null, ZsskShopPrefillEngine.normalizeDownloadUrl("https://192.168.1.1/ticket.pdf"))
        assertEquals(null, ZsskShopPrefillEngine.normalizeDownloadUrl("https://127.0.0.1/ticket.pdf"))
    }

    @Test
    fun ticketDownloadInterceptorScriptUsesUrlEncodedJsfSubmissionAndSafeHooks() {
        val script = ZsskShopPrefillEngine.buildTicketDownloadInterceptorScript(15 * 1024 * 1024)
        assertTrue(script.contains("application/x-www-form-urlencoded; charset=UTF-8"))
        assertTrue(script.contains("mojarra.jsfcljs"))
        assertTrue(script.contains("HTMLFormElement.prototype.submit"))
        assertTrue(script.contains("addEventListener('submit'"))
        assertTrue(script.contains("URL.createObjectURL"))
        assertTrue(script.contains("0x25"))
        assertTrue(script.contains("0x50"))
        assertTrue(script.contains("0x44"))
        assertTrue(script.contains("0x46"))
        assertTrue(script.contains("ulozit listok"))
        assertFalse(script.contains("vytlacit"))
    }

    @Test
    fun discountMatchersAndAgeFilteringDistinguishYouthFree100FromPensionerAndExposeIsicOptions() {
        val youthFree = ZsskShopPrefillEngine.resolveDiscountMatchers(
            ZsskAgeCategory.YOUTH_18_25,
            ZsskDiscountPreference.FREE_100
        )
        assertFalse("Youth 100% must never target pensioner ID 602", "602" in youthFree.preferredIds)
        assertTrue("ziak/student 100%zzc" in youthFree.matchKeywords)
        assertTrue("dochodca" in youthFree.excludeKeywords)
        assertTrue("bez 100%" in youthFree.excludeKeywords)

        val youthJs = ZsskShopPrefillEngine.buildPassengerPrefillScript(
            ZsskTicketPreferences(
                ageCategory = ZsskAgeCategory.YOUTH_18_25,
                discountPreference = ZsskDiscountPreference.FREE_100
            )
        )
        assertTrue(youthJs.contains("ziak/student 100%zzc"))
        assertFalse("Youth JS must not prefer discount ID 602", youthJs.contains("[\"602\"]"))

        val adultFree = ZsskShopPrefillEngine.resolveDiscountMatchers(
            ZsskAgeCategory.ADULT_26_61,
            ZsskDiscountPreference.FREE_100
        )
        assertEquals(listOf("602"), adultFree.preferredIds)
        assertTrue("ziak" in adultFree.excludeKeywords)
        assertTrue("student" in adultFree.excludeKeywords)

        val youthOptions = ZsskDiscountPreference.availableFor(ZsskAgeCategory.YOUTH_18_25)
        assertTrue(ZsskDiscountPreference.FREE_100 in youthOptions)
        assertTrue(ZsskDiscountPreference.ISIC_BCK_SK in youthOptions)
        assertTrue(ZsskDiscountPreference.ISIC_NO_CHIP in youthOptions)
        assertTrue(ZsskDiscountPreference.ISIC_FOREIGN in youthOptions)
        assertTrue(ZsskDiscountPreference.JUNIOR in youthOptions)
        assertEquals(1, youthOptions.count { "100 %" in it.labelSk && "bez 100" !in it.labelSk.lowercase() })

        val adultOptions = ZsskDiscountPreference.availableFor(ZsskAgeCategory.ADULT_26_61)
        assertTrue(ZsskDiscountPreference.FREE_100 in adultOptions)
        assertFalse(ZsskDiscountPreference.ISIC_BCK_SK in adultOptions)
        assertTrue(ZsskDiscountPreference.KLASIK in adultOptions)
        assertEquals(1, adultOptions.count { "100 %" in it.labelSk && "bez 100" !in it.labelSk.lowercase() })

        assertEquals(ZsskDiscountPreference.FREE_100, ZsskDiscountPreference.fromId("student_100"))
        assertEquals(ZsskDiscountPreference.FREE_100, ZsskDiscountPreference.fromId("student_100_isic_foreign"))
        assertEquals(ZsskDiscountPreference.FREE_100, ZsskDiscountPreference.fromId("pensioner_u62_100"))
        assertFalse(ZsskDiscountPreference.NONE in ZsskDiscountPreference.cardSelectableDiscounts())

        assertEquals(
            sk.cmeliak.app.gtfs.ZsskDiscountProfile.FREE,
            ZsskDiscountPreference.FREE_100.toTariffDiscountProfile()
        )
        assertEquals(
            sk.cmeliak.app.gtfs.ZsskDiscountProfile.STUDENT_HALF,
            ZsskDiscountPreference.ISIC_BCK_SK.toTariffDiscountProfile()
        )
        assertEquals(
            sk.cmeliak.app.gtfs.ZsskDiscountProfile.STUDENT_HALF,
            ZsskDiscountPreference.JUNIOR.toTariffDiscountProfile()
        )
        assertEquals(
            sk.cmeliak.app.gtfs.ZsskDiscountProfile.STUDENT_HALF,
            ZsskDiscountPreference.TZP.toTariffDiscountProfile()
        )
        assertEquals(
            sk.cmeliak.app.gtfs.ZsskDiscountProfile.STANDARD,
            ZsskDiscountPreference.KLASIK.toTariffDiscountProfile()
        )
        assertEquals(
            sk.cmeliak.app.gtfs.ZsskDiscountProfile.STANDARD,
            ZsskDiscountPreference.NONE.toTariffDiscountProfile()
        )

        val allGrouped = ZsskDiscountPreference.grouped(ZsskDiscountPreference.entries)
        assertEquals(listOf(ZsskDiscountGroup.PRIMARY, ZsskDiscountGroup.STUDENT, ZsskDiscountGroup.PASSES), allGrouped.map { it.first })
        val flattened = allGrouped.flatMap { it.second }
        assertEquals(ZsskDiscountPreference.entries.size, flattened.size)
        assertEquals(ZsskDiscountPreference.entries.toSet(), flattened.toSet())

        val adultGrouped = ZsskDiscountPreference.grouped(ZsskDiscountPreference.availableFor(ZsskAgeCategory.ADULT_26_61))
        assertEquals(listOf(ZsskDiscountGroup.PRIMARY, ZsskDiscountGroup.PASSES), adultGrouped.map { it.first })

        val cardGrouped = ZsskDiscountPreference.grouped(ZsskDiscountPreference.cardSelectableDiscounts())
        assertEquals(listOf(ZsskDiscountGroup.PRIMARY, ZsskDiscountGroup.STUDENT, ZsskDiscountGroup.PASSES), cardGrouped.map { it.first })
        assertEquals(listOf(ZsskDiscountPreference.FREE_100), cardGrouped.first { it.first == ZsskDiscountGroup.PRIMARY }.second)
    }

    @Test
    fun bottomOverlayCssScriptPreservesMobileSidebarDrawerViewportAndScroll() {
        val js = ZsskShopPrefillEngine.buildBottomOverlayCssScript(bottomOverlayDp = 80)
        assertTrue(js.contains("html.sidebar-toggled"))
        assertTrue(js.contains("#wrapper.toggled #sidebar-wrapper"))
        assertTrue(js.contains("height: 100vh !important"))
        assertTrue(js.contains("overflow-y: auto !important"))
        assertTrue(js.contains("#page-content-wrapper { padding-bottom: 96px !important; }"))
        assertTrue(js.contains("if (!document.getElementById('page-content-wrapper'))"))
    }

    @Test
    fun loginTransitionUrlHelpersDetectSilentCallbacksAndAuthPagesOnly() {
        assertTrue(ZsskShopPrefillEngine.isSilentLoginCallbackUrl("https://predaj.zssk.sk/views/login/rp?code=abc"))
        assertTrue(ZsskShopPrefillEngine.isSilentLoginCallbackUrl("https://predaj.zssk.sk/views/login/noprompt"))
        assertTrue(ZsskShopPrefillEngine.isSilentLoginCallbackUrl("https://predaj.zssk.sk/views/login/invalidate"))
        assertFalse(ZsskShopPrefillEngine.isSilentLoginCallbackUrl("https://konto.zssk.sk/views/login/rp"))
        assertFalse(ZsskShopPrefillEngine.isSilentLoginCallbackUrl("https://predaj.zssk.sk/search"))
        assertFalse(ZsskShopPrefillEngine.isSilentLoginCallbackUrl("https://evil.example.com/views/login/rp"))

        assertTrue(ZsskShopPrefillEngine.isLoginTransitionUrl("https://predaj.zssk.sk/views/login/rp?code=abc"))
        assertTrue(ZsskShopPrefillEngine.isLoginTransitionUrl("https://predaj.zssk.sk/views/login/noprompt"))
        assertTrue(ZsskShopPrefillEngine.isLoginTransitionUrl("https://konto.zssk.sk/auth/realms/zssk"))
        assertFalse(ZsskShopPrefillEngine.isLoginTransitionUrl("https://predaj.zssk.sk/search"))
        assertFalse(ZsskShopPrefillEngine.isLoginTransitionUrl("https://evil.example.com/auth/login"))
        assertFalse(ZsskShopPrefillEngine.isLoginTransitionUrl(null))
    }
}

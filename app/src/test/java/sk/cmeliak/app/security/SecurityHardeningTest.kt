package sk.cmeliak.app.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.cmeliak.app.tickets.ZsskTicketParser
import sk.cmeliak.app.trip.DisruptionSourceConfig
import sk.cmeliak.app.trip.DisruptionSourceSlot
import sk.cmeliak.app.webview.ZsskCredentials
import java.io.ByteArrayInputStream
import java.io.IOException

class SecurityHardeningTest {

    @Test
    fun trustedZsskUrlAcceptsOfficialDomainsAndRejectsLookalikes() {
        assertTrue(SecurityValidators.isTrustedZsskUrl("https://predaj.zssk.sk/search"))
        assertTrue(SecurityValidators.isTrustedZsskUrl("https://www.zssk.sk/login"))
        assertTrue(SecurityValidators.isTrustedZsskUrl("https://zssk.sk"))

        assertFalse(SecurityValidators.isTrustedZsskUrl("http://predaj.zssk.sk"))
        assertFalse(SecurityValidators.isTrustedZsskUrl("https://evil.example/?next=zssk.sk"))
        assertFalse(SecurityValidators.isTrustedZsskUrl("https://zssk.sk.evil.example/login"))
        assertFalse(SecurityValidators.isTrustedZsskUrl("https://user@predaj.zssk.sk/"))
        assertFalse(SecurityValidators.isTrustedZsskUrl("javascript:alert(1)"))

        assertTrue(SecurityValidators.isTrustedZsskShopUrl("https://predaj.zssk.sk/"))
        assertFalse(SecurityValidators.isTrustedZsskShopUrl("https://www.zssk.sk/"))
    }

    @Test
    fun trustedGtfsUrlOnlyAllowsOfficialSlovakPortals() {
        assertTrue(
            SecurityValidators.isTrustedGtfsDownloadUrl(
                "https://data.slovensko.sk/download?id=556da5af-9e8a-4674-95f8-d0005299fe90"
            )
        )
        assertTrue(SecurityValidators.isTrustedGtfsDownloadUrl("https://www.zsr.sk/files/gtfs.zip"))

        assertFalse(SecurityValidators.isTrustedGtfsDownloadUrl("https://evil.example/gtfs.zip"))
        assertFalse(SecurityValidators.isTrustedGtfsDownloadUrl("http://data.slovensko.sk/gtfs.zip"))
    }

    @Test
    fun publicHttpsUrlRejectsCleartextPrivateIpsAndNonWebSchemes() {
        assertTrue(SecurityValidators.isValidPublicHttpsUrl("https://mastodon.social/@zssk_mimoriadne.rss"))
        assertTrue(SecurityValidators.isValidPublicHttpsUrl("https://www.cd.cz/rss/omezeni.rss"))

        assertFalse(SecurityValidators.isValidPublicHttpsUrl("http://www.cd.cz/rss/omezeni.rss"))
        assertFalse(SecurityValidators.isValidPublicHttpsUrl("https://localhost/feed.xml"))
        assertFalse(SecurityValidators.isValidPublicHttpsUrl("https://127.0.0.1/feed.xml"))
        assertFalse(SecurityValidators.isValidPublicHttpsUrl("https://10.0.0.5/hook"))
        assertFalse(SecurityValidators.isValidPublicHttpsUrl("https://172.16.12.1/hook"))
        assertFalse(SecurityValidators.isValidPublicHttpsUrl("https://192.168.1.1/hook"))
        assertFalse(SecurityValidators.isValidPublicHttpsUrl("https://169.254.169.254/latest"))
        assertFalse(SecurityValidators.isValidPublicHttpsUrl("https://[::1]/hook"))
        assertFalse(SecurityValidators.isValidPublicHttpsUrl("file:///etc/passwd"))
        assertFalse(SecurityValidators.isValidPublicHttpsUrl("intent://scan/#Intent;end"))
    }

    @Test
    fun externalImportUriAllowsExternalContentAndBlocksPrivateFiles() {
        val pkg = "sk.cmeliak.app"
        assertTrue(SecurityValidators.isSafeExternalImportUri("content", "com.android.providers.downloads.documents", pkg))
        assertTrue(SecurityValidators.isSafeExternalImportUri("content", "com.google.android.apps.docs.storage", pkg))

        assertFalse(SecurityValidators.isSafeExternalImportUri("file", "", pkg))
        assertFalse(SecurityValidators.isSafeExternalImportUri("file", null, pkg))
        assertFalse(SecurityValidators.isSafeExternalImportUri("content", "$pkg.fileprovider", pkg))
        assertFalse(SecurityValidators.isSafeExternalImportUri("content", pkg, pkg))
        assertFalse(SecurityValidators.isSafeExternalImportUri("content", null, pkg))
    }

    @Test
    fun aztecMatrixSizeBoundsPreventOversizedAllocation() {
        assertTrue(SecurityValidators.isValidAztecMatrixSize(15))
        assertTrue(SecurityValidators.isValidAztecMatrixSize(87))
        assertTrue(SecurityValidators.isValidAztecMatrixSize(151))

        assertFalse(SecurityValidators.isValidAztecMatrixSize(0))
        assertFalse(SecurityValidators.isValidAztecMatrixSize(14))
        assertFalse(SecurityValidators.isValidAztecMatrixSize(152))
        assertFalse(SecurityValidators.isValidAztecMatrixSize(100_000))

        val oversized = ZsskTicketParser.unpackBitMatrix(50_000, ByteArray(16))
        assertEquals(0, oversized.size)
    }

    @Test
    fun boundedIoEnforcesLimitsAndAllowsExactCapacity() {
        val payload = ByteArray(1024) { (it and 0xFF).toByte() }
        val exact = BoundedIo.readBytesLimited(ByteArrayInputStream(payload), 1024)
        assertArrayEquals(payload, exact)

        val text = BoundedIo.readTextLimited(ByteArrayInputStream("Ahoj".toByteArray()), 16)
        assertEquals("Ahoj", text)

        var threwOnBytes = false
        try {
            BoundedIo.readBytesLimited(ByteArrayInputStream(payload), 1023)
        } catch (_: IOException) {
            threwOnBytes = true
        }
        assertTrue(threwOnBytes)

        val bounded = BoundedInputStream(ByteArrayInputStream(payload), maxTotalBytes = 512L, closeDelegate = false)
        var threwOnStream = false
        try {
            val buf = ByteArray(1024)
            while (bounded.read(buf) != -1) {
                // read until bound exceeded
            }
        } catch (_: IOException) {
            threwOnStream = true
        }
        assertTrue(threwOnStream)
    }

    @Test
    fun zsskCredentialsToStringRedactsEmailAndPassword() {
        val creds = ZsskCredentials(
            email = "passenger@example.sk",
            password = "SuperSecretPassword123",
            autoLogin = true
        )
        val rendered = creds.toString()
        assertFalse(rendered.contains("passenger@example.sk"))
        assertFalse(rendered.contains("SuperSecretPassword123"))
        assertTrue(rendered.contains("redacted"))
    }

    @Test
    fun disruptionSourceConfigRejectsCleartextAndPrivateIps() {
        val valid = DisruptionSourceConfig(
            slot = DisruptionSourceSlot.CUSTOM,
            enabled = true,
            url = "https://mastodon.social/@zssk_mimoriadne.rss"
        )
        assertNotNull(valid.validUrlOrNull())

        val cleartext = DisruptionSourceConfig(
            slot = DisruptionSourceSlot.CUSTOM,
            enabled = true,
            url = "http://www.cd.cz/rss/omezeni.rss"
        )
        assertNull(cleartext.validUrlOrNull())

        val privateIp = DisruptionSourceConfig(
            slot = DisruptionSourceSlot.CUSTOM,
            enabled = true,
            url = "https://192.168.1.50/rss.xml"
        )
        assertNull(privateIp.validUrlOrNull())
    }
}

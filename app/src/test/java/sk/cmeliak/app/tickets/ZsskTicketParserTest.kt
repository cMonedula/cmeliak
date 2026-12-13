package sk.cmeliak.app.tickets

import org.junit.Assert.assertEquals
import org.junit.Test

class ZsskTicketParserTest {

    @Test
    fun parsesZsskDomesticTwoLegPayload() {
        val sample = """
            P
            1000000000000001
            10000001
            0.00
            0.00
            0.00
            Lučenec
            Zvolen mesto
            916[2.tr.],7320[2.tr.]
            65411347
            65420400
            TEST CESTUJUCI
            0




            3
            0
            65420400
            1000001
            1234567
            N
            text
            CESTOVNÝ LÍSTOK     100 % ZĽAVA Z CESTOV.
            ŽIAK/ŠTUDENT: 1
            JEDNOSMERNÁ CESTA

            Z: Lučenec
            Do: Zvolen
            Km: 54 NO-R-2.tr.
            Vlak: 916

            Z: Zvolen
            Do: Zvolen mesto
            Km: 1-Os-2.tr.
            Vlak: 7320
        """.trimIndent()

        val parsed = ZsskTicketParser.parseZsskDecompressedText(sample)
        assertEquals("Lučenec → Zvolen mesto", parsed.displayTitle)
        assertEquals("29. 11. 2026 13:47", parsed.validFromDisplay)
        assertEquals("30. 11. 2026 04:00", parsed.validToDisplay)
        assertEquals("R 916, Os 7320", parsed.trainsSummary)
        assertEquals("2.tr.", parsed.travelClass)
        assertEquals("Bezplatne (0,00 €)", parsed.priceDisplay)
        assertEquals("1000000000000001", parsed.documentNumber)
        assertEquals("1234567", parsed.customerCardId)
        assertEquals(2, parsed.legs.size)
    }

    @Test
    fun packsAndUnpacksBitMatrixLosslessly() {
        val m = com.google.zxing.common.BitMatrix(15, 15)
        m.set(0, 0)
        m.set(7, 7)
        m.set(14, 14)
        m.set(3, 11)
        val packed = ZsskTicketParser.packBitMatrix(m)
        val unpacked = ZsskTicketParser.unpackBitMatrix(15, packed)
        assertEquals(true, unpacked[0])
        assertEquals(true, unpacked[7 * 15 + 7])
        assertEquals(true, unpacked[14 * 15 + 14])
        assertEquals(true, unpacked[11 * 15 + 3])
        assertEquals(false, unpacked[1])
    }

    @Test
    fun parsesZsskDomesticSingleLegPayload() {
        val sample = """
            P
            1000000000000002
            10000001
            0.00
            0.00
            0.00
            Zvolen mesto
            Žilina
            942[2.tr.]
            65411609
            65421200
            TEST CESTUJUCI
            0




            3
            0
            65421200
            1000001
            1234567
            N
            text
            CESTOVNÝ LÍSTOK     100 % ZĽAVA Z CESTOV.
            ŽIAK/ŠTUDENT: 1
            JEDNOSMERNÁ CESTA

            Z: Zvolen mesto
            Do: Žilina
            Km: 116 NO-R-2.tr.
            Vlak: 942
        """.trimIndent()

        val parsed = ZsskTicketParser.parseZsskDecompressedText(sample)
        assertEquals("Zvolen mesto → Žilina", parsed.displayTitle)
        assertEquals("29. 11. 2026 16:09", parsed.validFromDisplay)
        assertEquals("30. 11. 2026 12:00", parsed.validToDisplay)
        assertEquals("R 942", parsed.trainsSummary)
        assertEquals(1, parsed.legs.size)
    }
}

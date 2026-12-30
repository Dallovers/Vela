package com.dallovers.phoneagent.ui.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeMatrixTest {
    @Test
    fun formatAndVersionBchMatchIsoStandard() {
        // ISO/IEC 18004 Annex C: EC Level L (01), Mask 0 (000) -> 111011111000100 (0x77C4)
        assertEquals(0x77C4, QrCodeMatrix.computeFormatBits(ecBits = 0b01, maskPattern = 0))
        // ISO/IEC 18004 Annex D: Version 7 -> 0x07C94, Version 10 -> 0x0A4D3
        assertEquals(0x07C94, QrCodeMatrix.computeVersionBits(7))
        assertEquals(0x0A4D3, QrCodeMatrix.computeVersionBits(10))
    }

    @Test
    fun encodesWeChatBindUrlWithValidFinderPatterns() {
        val url = "https://liteapp.weixin.qq.com/q/7GiQu1?qrcode=demo_token_1234567890abcdef"
        val matrix = QrCodeMatrix.encode(url)
        assertNotNull(matrix)
        val m = matrix!!
        val size = m.size
        assertTrue(size >= 29)
        // Top-left finder outer border and center 3x3
        assertTrue(m[0][0])
        assertTrue(m[0][6])
        assertTrue(m[6][0])
        assertTrue(m[3][3])
        assertFalse(m[1][1])
        // Separator around top-left finder
        assertFalse(m[7][0])
        assertFalse(m[0][7])
        // Top-right and bottom-left finder centers
        assertTrue(m[3][size - 4])
        assertTrue(m[size - 4][3])
    }

    @Test
    fun rejectsEmptyOrOversizedPayloadGracefully() {
        assertNull(QrCodeMatrix.encode(""))
        assertNull(QrCodeMatrix.encode("x".repeat(400)))
    }
}

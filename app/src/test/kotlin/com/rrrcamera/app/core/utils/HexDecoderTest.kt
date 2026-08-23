package com.rrrcamera.app.core.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class HexDecoderTest {

    @Test
    fun `decodes a known double-precision default from the tuning XML`() {
        // lib_contrast_2_key_front = 000000000000E03F in the XML == 0.5
        val decoded = HexDecoder.decodeHexToDouble("000000000000E03F")
        assertEquals(0.5, decoded, 0.0)
    }

    @Test
    fun `decodes a known float-precision value`() {
        // 3F000000 (big-endian) == 0.5f -> little-endian XML form is 0000003F
        val decoded = HexDecoder.decodeHexToFloat("0000003F")
        assertEquals(0.5f, decoded, 0.0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects a hex string of the wrong length for double`() {
        HexDecoder.decodeHexToDouble("00")
    }
}

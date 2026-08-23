package com.rrrcamera.app.core.utils

/**
 * The tuning XML stores some float/double preferences as little-endian
 * IEEE-754 byte hex strings (e.g. "000000000000E03F" == 0.5). Reversing the
 * byte pairs gives the big-endian hex word that Double/Float.fromBits expects.
 */
object HexDecoder {

    fun decodeHexToDouble(hex: String): Double {
        require(hex.length == 16) { "Expected a 16-char (8-byte) hex string, got '$hex'" }
        val bits = reverseByteOrder(hex).toULong(radix = 16)
        return Double.fromBits(bits.toLong())
    }

    fun decodeHexToFloat(hex: String): Float {
        require(hex.length == 8) { "Expected an 8-char (4-byte) hex string, got '$hex'" }
        val bits = reverseByteOrder(hex).toUInt(radix = 16)
        return Float.fromBits(bits.toInt())
    }

    private fun reverseByteOrder(hex: String): String =
        hex.chunked(2).reversed().joinToString(separator = "")
}

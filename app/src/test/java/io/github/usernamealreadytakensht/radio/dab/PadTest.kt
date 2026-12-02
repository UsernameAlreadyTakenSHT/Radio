package io.github.usernamealreadytakensht.radio.dab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PadTest {
    /** A dynamic label data group: prefix, characters, CRC. */
    private fun segment(b0: Int, b1: Int, chars: ByteArray): ByteArray {
        val body = byteArrayOf(b0.toByte(), b1.toByte()) + chars
        val crc = crc16Ccitt(body, 0, body.size)
        return body + byteArrayOf((crc shr 8).toByte(), crc.toByte())
    }

    /**
     * An access unit starting with a data stream element whose PAD has a variable-size X-PAD:
     * [indicators] (already closed by the end marker, or empty for a continuation) then [data].
     */
    private fun au(indicators: ByteArray, data: ByteArray): ByteArray {
        val xpad = indicators + data
        val pad = xpad.reversedArray() + byteArrayOf(0x20, if (indicators.isEmpty()) 0x00 else 0x02)
        return byteArrayOf((4 shl 5).toByte(), pad.size.toByte()) + pad + ByteArray(20) { 0x55 }
    }

    private fun ci(lengthIndex: Int, type: Int) = ((lengthIndex shl 5) or type).toByte()

    @Test
    fun dynamicLabelOverSeveralAccessUnits() {
        val text = "Now playing: Été – Daft Punk".toByteArray(Charsets.UTF_8)
        val pad = PadDecoder()
        fun push(bytes: ByteArray) = pad.pushAu(bytes, 0, bytes.size)

        // First segment: 16 bytes, UTF-8, in a 24-byte sub-field.
        val s0 = segment(0x40 or 15, 15 shl 4, text.copyOfRange(0, 16))
        push(au(byteArrayOf(ci(5, 2), 0), s0 + ByteArray(24 - s0.size)))
        assertNull(pad.text)

        // Second and last segment, cut over two access units: the second has no indicators.
        val rest = text.copyOfRange(16, text.size)
        val s1 = segment(0x20 or (rest.size - 1), 1 shl 4, rest)
        push(au(byteArrayOf(ci(3, 2), 0), s1.copyOfRange(0, 12)))
        assertNull(pad.text)
        push(au(ByteArray(0), s1.copyOfRange(12, s1.size) + ByteArray(12 - (s1.size - 12))))
        assertEquals("Now playing: Été – Daft Punk", pad.text)

        // A damaged segment changes nothing; the clear command empties the display.
        val bad = segment(0x80 or 0x40 or 0x20 or 3, 0, "oops".toByteArray())
        bad[3] = 'x'.code.toByte()
        push(au(byteArrayOf(ci(2, 2), 0), bad))
        assertEquals("Now playing: Été – Daft Punk", pad.text)
        push(au(byteArrayOf(ci(0, 2), 0), segment(0x10 or 1, 0, ByteArray(0))))
        assertNull(pad.text)
    }

    @Test
    fun accessUnitWithoutPadIsIgnored() {
        val pad = PadDecoder()
        val bytes = ByteArray(40) { 0x21 }
        pad.pushAu(bytes, 0, bytes.size)
        assertNull(pad.text)
    }
}

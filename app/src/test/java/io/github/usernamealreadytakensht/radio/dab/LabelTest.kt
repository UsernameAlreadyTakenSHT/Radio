package io.github.usernamealreadytakensht.radio.dab

import org.junit.Assert.assertEquals
import org.junit.Test

class LabelTest {
    private fun label(vararg codes: Int): String {
        val raw = ByteArray(16) { if (it < codes.size) codes[it].toByte() else 0x20 }
        return FicDecoder.decodeLabel(raw, 0, 0)
    }

    @Test
    fun ebuLatinAccents() {
        // "Chérie", lower-case accents of rows 8 and 9.
        assertEquals("Chérie", label(0x43, 0x68, 0x82, 0x72, 0x69, 0x65))
        // Capitals and ligatures of rows C to F used to come out as spaces.
        assertEquals("ÉTÉ Œ ç", label(0xC2, 0x54, 0xC2, 0x20, 0xE3, 0x20, 0x9B))
    }
}

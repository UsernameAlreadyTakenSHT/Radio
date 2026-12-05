package io.github.usernamealreadytakensht.radio.dab

import io.github.usernamealreadytakensht.radio.ebuLatinChar

/**
 * Fast Information Channel: in transmission mode I, three OFDM symbols per frame carry 4 blocks
 * of 2304 coded bits, each decoding to 3 FIBs of 32 bytes (30 bytes of FIGs and a CRC).
 * Builds the ensemble description from FIG 0/1 (sub-channels), 0/2 (services), 1/0 and 1/1
 * (labels).
 */
class FicDecoder {
    private var ensembleId: Int? = null
    private var ensembleLabel: String? = null
    private val subchannels = HashMap<Int, Subchannel>()
    private val serviceComponents = HashMap<Int, Pair<Int, Boolean>>()
    private val serviceLabels = HashMap<Int, String>()

    var goodFibs = 0
        private set
    var totalFibs = 0
        private set

    /** Decodes one frame's FIC: [FIC_SOFT_BITS] soft bits at [from]. */
    @Synchronized
    fun processFrame(soft: ByteArray, from: Int) {
        for (block in 0 until 4) {
            val mother = Puncturing.FIC.depuncture(soft, from + block * 2304)
            val bits = ConvCode.decode(mother, 768)
            val bytes = descrambleToBytes(bits, 768)
            for (f in 0 until 3) {
                totalFibs++
                if (crcOk(bytes, f * 32, 30)) {
                    goodFibs++
                    parseFib(bytes, f * 32)
                }
            }
        }
    }

    @Synchronized
    fun clear() {
        ensembleId = null
        ensembleLabel = null
        subchannels.clear()
        serviceComponents.clear()
        serviceLabels.clear()
        resetStats()
    }

    /** The sub-channel carrying service [sid], once FIG 0/1 and 0/2 have both been seen. */
    @Synchronized
    fun subchannelOf(sid: Int): Subchannel? = serviceComponents[sid]?.let { subchannels[it.first] }

    /** True for DAB+ (AAC), false for classic DAB (MPEG Layer II), null while unknown. */
    @Synchronized
    fun isDabPlus(sid: Int): Boolean? = serviceComponents[sid]?.second

    @Synchronized
    /**
     * Whether a sub-channel of [size] capacity units from [start] lies inside the 864 of a
     * frame. One that does not comes from noise that passed the check of its block, and
     * reading it would run past the frame.
     */
    private fun fits(start: Int, size: Int) = size > 0 && start + size <= 864

    fun resetStats() {
        goodFibs = 0
        totalFibs = 0
    }

    @Synchronized
    fun snapshot(): Ensemble = Ensemble(
        id = ensembleId,
        label = ensembleLabel,
        services = serviceComponents.map { (sid, comp) ->
            DabService(sid, serviceLabels[sid] ?: "%04X".format(sid), comp.first, comp.second)
        }.sortedBy { it.label.lowercase() },
        subchannels = HashMap(subchannels),
    )

    private fun parseFib(b: ByteArray, at: Int) {
        var p = at
        val end = at + 30
        while (p < end) {
            val header = b[p].toInt() and 0xFF
            if (header == 0xFF) break
            val type = header shr 5
            val length = header and 31
            if (length == 0 || p + 1 + length > end) break
            when (type) {
                0 -> parseFig0(b, p + 1, length)
                1 -> parseFig1(b, p + 1, length)
            }
            p += 1 + length
        }
    }

    private fun parseFig0(b: ByteArray, at: Int, length: Int) {
        val h = b[at].toInt() and 0xFF
        val otherEnsemble = h and 0x40 != 0
        val pd = h and 0x20 != 0
        val ext = h and 0x1F
        if (otherEnsemble) return
        val end = at + length
        var p = at + 1
        when (ext) {
            1 -> while (p + 3 <= end) {
                val id = (b[p].toInt() and 0xFF) shr 2
                val start = ((b[p].toInt() and 3) shl 8) or (b[p + 1].toInt() and 0xFF)
                val form = b[p + 2].toInt() and 0xFF
                if (form and 0x80 == 0) {
                    // Short form: UEP, table index in the low 6 bits.
                    val index = form and 0x3F
                    val (size, rate) = UEP.getOrElse(index) { 0 to 0 }
                    if (fits(start, size)) {
                        subchannels[id] = Subchannel(id, start, size, Puncturing.uep(index), rate, "UEP ${Puncturing.uepLevel(index)}")
                    }
                    p += 3
                } else {
                    if (p + 4 > end) break
                    val optionB = (form shr 4) and 7 == 1
                    val level = ((form shr 2) and 3) + 1
                    val size = ((form and 3) shl 8) or (b[p + 3].toInt() and 0xFF)
                    val punct = Puncturing.eep(optionB, level, size)
                    val rate = punct?.let { it.infoBits / 24 } ?: 0
                    if (fits(start, size)) {
                        subchannels[id] = Subchannel(id, start, size, punct, rate, "EEP $level-${if (optionB) 'B' else 'A'}")
                    }
                    p += 4
                }
            }
            2 -> while (p < end) {
                val sidBytes = if (pd) 4 else 2
                if (p + sidBytes + 1 > end) break
                var sid = 0
                for (k in 0 until sidBytes) sid = (sid shl 8) or (b[p + k].toInt() and 0xFF)
                p += sidBytes
                val count = b[p].toInt() and 0x0F
                p++
                for (c in 0 until count) {
                    if (p + 2 > end) return
                    val c0 = b[p].toInt() and 0xFF
                    val c1 = b[p + 1].toInt() and 0xFF
                    val tmid = c0 shr 6
                    val primary = c1 and 0x02 != 0
                    val ascty = c0 and 0x3F
                    // Audio streams only: type 0 is classic DAB (MPEG Layer II), 63 is DAB+.
                    if (tmid == 0 && (ascty == 0 || ascty == 63) && (primary || !serviceComponents.containsKey(sid))) {
                        val subch = c1 shr 2
                        serviceComponents[sid] = subch to (ascty == 63)
                    }
                    p += 2
                }
            }
        }
    }

    private fun parseFig1(b: ByteArray, at: Int, length: Int) {
        val h = b[at].toInt() and 0xFF
        val charset = h shr 4
        val otherEnsemble = h and 0x08 != 0
        val ext = h and 7
        if (otherEnsemble || length < 1 + 2 + 16) return
        val id = ((b[at + 1].toInt() and 0xFF) shl 8) or (b[at + 2].toInt() and 0xFF)
        val label = decodeLabel(b, at + 3, charset)
        when (ext) {
            0 -> {
                ensembleId = id
                ensembleLabel = label
            }
            1 -> serviceLabels[id] = label
        }
    }

    companion object {
        const val FIC_SOFT_BITS = 3 * 3072

        /** Sub-channel size (CU) and bit rate (kbit/s) of the 64 UEP table entries (table 8). */
        internal val UEP: List<Pair<Int, Int>> = listOf(
            16 to 32, 21 to 32, 24 to 32, 29 to 32, 35 to 32, 24 to 48, 29 to 48, 35 to 48,
            42 to 48, 52 to 48, 29 to 56, 35 to 56, 42 to 56, 52 to 56, 32 to 64, 42 to 64,
            48 to 64, 58 to 64, 70 to 64, 40 to 80, 52 to 80, 58 to 80, 70 to 80, 84 to 80,
            48 to 96, 58 to 96, 70 to 96, 84 to 96, 104 to 96, 58 to 112, 70 to 112, 84 to 112,
            104 to 112, 64 to 128, 84 to 128, 96 to 128, 116 to 128, 140 to 128, 80 to 160, 104 to 160,
            116 to 160, 140 to 160, 168 to 160, 96 to 192, 116 to 192, 140 to 192, 168 to 192, 208 to 192,
            116 to 224, 140 to 224, 168 to 224, 208 to 224, 232 to 224, 128 to 256, 168 to 256, 192 to 256,
            232 to 256, 280 to 256, 160 to 320, 208 to 320, 280 to 320, 192 to 384, 280 to 384, 416 to 384,
        )

        fun decodeLabel(b: ByteArray, at: Int, charset: Int): String {
            val raw = b.copyOfRange(at, at + 16)
            val text = when (charset) {
                15 -> String(raw, Charsets.UTF_8)
                4 -> String(raw, Charsets.ISO_8859_1)
                else -> buildString {
                    for (x in raw) {
                        val c = x.toInt() and 0xFF
                        append(ebuLatinChar(c))
                    }
                }
            }
            return text.trim()
        }
    }
}

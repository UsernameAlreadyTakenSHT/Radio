package io.github.usernamealreadytakensht.radio.dab

/** Reed-Solomon RS(120, 110), shortened from RS(255, 245) over GF(2^8), ETSI TS 102 563 §6. */
object ReedSolomon {
    private const val N = 120
    private const val PARITY = 10
    private val exp = IntArray(512)
    private val log = IntArray(256)
    private val generator: IntArray

    init {
        var x = 1
        for (i in 0 until 255) {
            exp[i] = x
            log[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) exp[i] = exp[i - 255]
        // g(x) = (x + α^0)(x + α^1)…(x + α^9), highest degree first.
        var g = intArrayOf(1)
        for (j in 0 until PARITY) {
            val next = IntArray(g.size + 1)
            for (k in g.indices) {
                next[k] = next[k] xor g[k]
                next[k + 1] = next[k + 1] xor mul(g[k], exp[j])
            }
            g = next
        }
        generator = g
    }

    private fun mul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]
    private fun div(a: Int, b: Int) = if (a == 0) 0 else exp[(log[a] - log[b] + 255) % 255]
    private fun pow(e: Int) = exp[((e % 255) + 255) % 255]

    /** The 10 parity bytes of 110 data bytes. */
    fun parity(data: IntArray): IntArray {
        val rem = IntArray(PARITY)
        for (d in data) {
            val f = d xor rem[0]
            for (k in 0 until PARITY - 1) rem[k] = rem[k + 1] xor mul(f, generator[k + 1])
            rem[PARITY - 1] = mul(f, generator[PARITY])
        }
        return rem
    }

    /** Corrects up to 5 bad bytes of [cw] (120 bytes) in place; false if it cannot. */
    fun correct(cw: IntArray): Boolean {
        val s = IntArray(PARITY)
        var clean = true
        for (j in 0 until PARITY) {
            var acc = 0
            val a = exp[j]
            for (c in cw) acc = mul(acc, a) xor c
            s[j] = acc
            if (acc != 0) clean = false
        }
        if (clean) return true

        // Berlekamp-Massey.
        var lambda = IntArray(PARITY + 1).also { it[0] = 1 }
        var b = IntArray(PARITY + 1).also { it[0] = 1 }
        var l = 0
        var m = 1
        var bScale = 1
        for (n in 0 until PARITY) {
            var d = s[n]
            for (i in 1..l) d = d xor mul(lambda[i], s[n - i])
            if (d == 0) {
                m++
                continue
            }
            val coef = div(d, bScale)
            val t = lambda.copyOf()
            for (i in 0..PARITY - m) lambda[i + m] = lambda[i + m] xor mul(coef, b[i])
            if (2 * l <= n) {
                l = n + 1 - l
                b = t
                bScale = d
                m = 1
            } else {
                m++
            }
        }
        if (l > PARITY / 2) return false

        // Ω(x) = S(x)Λ(x) mod x^10.
        val omega = IntArray(PARITY)
        for (i in 0 until PARITY) for (j in 0..minOf(i, PARITY)) omega[i] = omega[i] xor mul(lambda[j], s[i - j])

        var found = 0
        for (pos in 0 until N) {
            val power = N - 1 - pos
            val xInv = pow(-power)
            var v = 0
            for (i in PARITY downTo 0) v = mul(v, xInv) xor lambda[i]
            if (v != 0) continue
            var om = 0
            for (i in PARITY - 1 downTo 0) om = mul(om, xInv) xor omega[i]
            var deriv = 0
            var i = 1
            while (i <= PARITY) {
                deriv = deriv xor mul(lambda[i], pow(-power * (i - 1)))
                i += 2
            }
            if (deriv == 0) return false
            cw[pos] = cw[pos] xor mul(pow(power), div(om, deriv))
            found++
        }
        return found == l
    }
}

/** Firecode of a DAB+ superframe: CRC x^16+x^14+x^13+x^12+x^11+x^5+x^3+x^2+x+1 over bytes 2–10. */
fun firecodeOk(sf: ByteArray): Boolean {
    var crc = 0
    for (p in 2 until 11) {
        crc = crc xor ((sf[p].toInt() and 0xFF) shl 8)
        repeat(8) { crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x782F) and 0xFFFF else (crc shl 1) and 0xFFFF }
    }
    if (crc == 0 && sf.copyOfRange(0, 11).all { it.toInt() == 0 }) return false
    return crc == (((sf[0].toInt() and 0xFF) shl 8) or (sf[1].toInt() and 0xFF))
}

/** Audio parameters from a superframe header. */
data class AacConfig(val dac48: Boolean, val sbr: Boolean, val stereo: Boolean, val ps: Boolean) {
    val coreRate = if (dac48) (if (sbr) 24000 else 48000) else (if (sbr) 16000 else 32000)
    val outputRate = if (sbr) coreRate * 2 else coreRate
    val outputChannels = if (stereo || ps) 2 else 1
    val accessUnits = when {
        !dac48 && sbr -> 2
        dac48 && sbr -> 3
        !dac48 -> 4
        else -> 6
    }

    /** AU duration: 960 core samples. */
    val auMicros = 960L * 1_000_000 / coreRate

    val description: String
        get() = (if (ps) "HE-AAC v2" else if (sbr) "HE-AAC" else "AAC-LC") +
            " · ${outputRate / 1000} kHz · ${if (outputChannels == 2) "stéréo" else "mono"}"

    /** AudioSpecificConfig, explicit SBR/PS signalling, 960-sample frames (GASpecificConfig). */
    fun audioSpecificConfig(): ByteArray {
        val w = BitWriter()
        val channelConfig = if (stereo) 2 else 1
        if (sbr) {
            w.put(if (ps) 29 else 5, 5)
            w.put(rateIndex(coreRate), 4)
            w.put(channelConfig, 4)
            w.put(rateIndex(outputRate), 4)
            w.put(2, 5)
        } else {
            w.put(2, 5)
            w.put(rateIndex(coreRate), 4)
            w.put(channelConfig, 4)
        }
        w.put(1, 1) // frameLengthFlag: 960
        w.put(0, 1) // dependsOnCoreCoder
        w.put(0, 1) // extensionFlag
        return w.bytes()
    }

    companion object {
        fun fromHeader(b: Int) = AacConfig(
            dac48 = b and 0x40 != 0,
            sbr = b and 0x20 != 0,
            stereo = b and 0x10 != 0,
            ps = b and 0x08 != 0,
        )

        private fun rateIndex(rate: Int) = when (rate) {
            48000 -> 3
            32000 -> 5
            24000 -> 6
            16000 -> 8
            else -> error("rate $rate")
        }
    }
}

class BitWriter {
    private val out = ArrayList<Byte>()
    private var acc = 0
    private var n = 0

    fun put(value: Int, bits: Int) {
        for (k in bits - 1 downTo 0) {
            acc = (acc shl 1) or ((value shr k) and 1)
            if (++n == 8) {
                out += acc.toByte()
                acc = 0
                n = 0
            }
        }
    }

    fun bytes(): ByteArray {
        if (n > 0) put(0, 8 - n)
        return out.toByteArray()
    }
}

/**
 * Collects logical frames into 120 ms superframes (5 frames), finds their start with the
 * firecode, corrects them with Reed-Solomon and hands out the AAC access units whose CRC holds.
 */
class SuperframeDecoder(bitrateKbps: Int, private val onAu: (AacConfig, ByteArray, Int, Int) -> Unit) {
    private val s = bitrateKbps / 8
    private val frames = ArrayDeque<ByteArray>()

    /** Logical frames since the last good superframe. */
    var framesWithoutSync = 0
        private set
    var goodAus = 0
        private set
    var badAus = 0
        private set
    var config: AacConfig? = null
        private set

    fun resetSync() {
        frames.clear()
        framesWithoutSync = 0
    }

    fun push(frame: ByteArray) {
        frames.addLast(frame)
        if (frames.size < 5) return
        val sf = ByteArray(frames.sumOf { it.size })
        var p = 0
        for (f in frames) {
            System.arraycopy(f, 0, sf, p, f.size)
            p += f.size
        }
        val aligned = firecodeOk(sf)
        correct(sf)
        if (aligned || firecodeOk(sf)) {
            frames.clear()
            framesWithoutSync = 0
            parse(sf)
        } else {
            frames.removeFirst()
            framesWithoutSync++
        }
    }

    private fun correct(sf: ByteArray) {
        val cw = IntArray(120)
        for (j in 0 until s) {
            for (k in 0 until 120) cw[k] = sf[j + k * s].toInt() and 0xFF
            if (ReedSolomon.correct(cw)) for (k in 0 until 120) sf[j + k * s] = cw[k].toByte()
        }
    }

    private fun parse(sf: ByteArray) {
        val cfg = AacConfig.fromHeader(sf[2].toInt() and 0xFF)
        config = cfg
        val n = cfg.accessUnits
        val starts = IntArray(n + 1)
        starts[0] = 3 + ((n - 1) * 12 + 7) / 8
        var bitPos = 24
        for (k in 1 until n) {
            var v = 0
            repeat(12) {
                v = (v shl 1) or ((sf[bitPos shr 3].toInt() shr (7 - (bitPos and 7))) and 1)
                bitPos++
            }
            starts[k] = v
        }
        starts[n] = 110 * s
        for (k in 0 until n) {
            val len = starts[k + 1] - starts[k]
            if (len < 3 || starts[k + 1] > 110 * s) {
                badAus++
                continue
            }
            if (crcOk(sf, starts[k], len - 2)) {
                goodAus++
                onAu(cfg, sf, starts[k], len - 2)
            } else {
                badAus++
            }
        }
    }
}

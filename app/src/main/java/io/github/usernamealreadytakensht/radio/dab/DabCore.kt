package io.github.usernamealreadytakensht.radio.dab

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** In-place radix-2 complex FFT. */
class Fft(private val n: Int) {
    private val bits = Integer.numberOfTrailingZeros(n)
    private val rev = IntArray(n) { Integer.reverse(it) ushr (32 - bits) }
    private val cosT = FloatArray(n / 2) { cos(-2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(-2 * PI * it / n).toFloat() }

    init {
        require(n == 1 shl bits)
    }

    fun forward(re: FloatArray, im: FloatArray) = transform(re, im, 1f)

    /** Unscaled inverse. */
    fun inverse(re: FloatArray, im: FloatArray) = transform(re, im, -1f)

    private fun transform(re: FloatArray, im: FloatArray, sign: Float) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var start = 0
            while (start < n) {
                var t = 0
                for (k in start until start + half) {
                    val wr = cosT[t]
                    val wi = sign * sinT[t]
                    val l = k + half
                    val xr = re[l] * wr - im[l] * wi
                    val xi = re[l] * wi + im[l] * wr
                    re[l] = re[k] - xr
                    im[l] = im[k] - xi
                    re[k] += xr
                    im[k] += xi
                    t += step
                }
                start += size
            }
            size *= 2
        }
    }
}

/** CRC-16-CCITT (x^16 + x^12 + x^5 + 1), preset to ones and inverted: FIBs and DAB+ access units. */
fun crc16Ccitt(data: ByteArray, from: Int, length: Int): Int {
    var crc = 0xFFFF
    for (p in from until from + length) {
        crc = crc xor ((data[p].toInt() and 0xFF) shl 8)
        repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1 }
    }
    return crc.inv() and 0xFFFF
}

/** True when the 2 bytes after the [length] bytes at [from] hold their CRC. */
fun crcOk(data: ByteArray, from: Int, length: Int): Boolean {
    val stored = ((data[from + length].toInt() and 0xFF) shl 8) or (data[from + length + 1].toInt() and 0xFF)
    return crc16Ccitt(data, from, length) == stored
}

/** Energy dispersal sequence: PRBS x^9 + x^5 + 1, all ones at the start of each block. */
object Prbs {
    private val cache = HashMap<Int, BooleanArray>()

    @Synchronized
    fun of(length: Int): BooleanArray = cache.getOrPut(length) {
        val reg = BooleanArray(9) { true }
        BooleanArray(length) {
            val bit = reg[8] xor reg[4]
            for (j in 8 downTo 1) reg[j] = reg[j - 1]
            reg[0] = bit
            bit
        }
    }
}

/** Packs the first [count] bits (MSB first), XORed with the energy dispersal sequence. */
fun descrambleToBytes(bits: BooleanArray, count: Int): ByteArray {
    val prbs = Prbs.of(count)
    val out = ByteArray(count / 8)
    for (i in 0 until count) {
        if (bits[i] xor prbs[i]) out[i shr 3] = (out[i shr 3].toInt() or (0x80 ushr (i and 7))).toByte()
    }
    return out
}

/**
 * The DAB mother code: rate 1/4, constraint length 7, polynomials 133, 171, 145, 133 (octal),
 * ETSI EN 300 401 §11.1. The state holds the last 6 input bits, the newest in bit 5.
 */
object ConvCode {
    /** Four output bits for (state, input), x0 in bit 3. */
    private val output = IntArray(128)

    init {
        for (s in 0 until 64) for (b in 0..1) {
            val a = IntArray(7)
            a[0] = b
            for (d in 1..6) a[d] = (s shr (6 - d)) and 1
            val x0 = a[0] xor a[2] xor a[3] xor a[5] xor a[6]
            val x1 = a[0] xor a[1] xor a[2] xor a[3] xor a[6]
            val x2 = a[0] xor a[1] xor a[4] xor a[6]
            output[s * 2 + b] = (x0 shl 3) or (x1 shl 2) or (x2 shl 1) or x0
        }
    }

    private fun next(s: Int, b: Int) = (b shl 5) or (s shr 1)

    /** Encodes [bits] plus 6 zero tail bits: 4 × (n + 6) output bits. */
    fun encode(bits: BooleanArray): BooleanArray {
        val out = BooleanArray(4 * (bits.size + 6))
        var s = 0
        for (i in 0 until bits.size + 6) {
            val b = if (i < bits.size && bits[i]) 1 else 0
            val o = output[s * 2 + b]
            for (j in 0..3) out[4 * i + j] = (o shr (3 - j)) and 1 == 1
            s = next(s, b)
        }
        return out
    }

    /**
     * Soft-decision Viterbi. [soft] holds 4 × (n + 6) values, positive for a 0 bit, 0 where
     * punctured. Returns the n information bits.
     */
    fun decode(soft: IntArray, n: Int): BooleanArray {
        val steps = n + 6
        var metric = IntArray(64) { if (it == 0) 0 else -1_000_000 }
        var nextMetric = IntArray(64)
        val decisions = ByteArray(steps * 64)
        for (i in 0 until steps) {
            val s0 = soft[4 * i]
            val s1 = soft[4 * i + 1]
            val s2 = soft[4 * i + 2]
            val s3 = soft[4 * i + 3]
            for (ns in 0 until 64) {
                val b = ns shr 5
                val p0 = (ns shl 1) and 63
                val p1 = p0 or 1
                val m0 = metric[p0] + branch(output[p0 * 2 + b], s0, s1, s2, s3)
                val m1 = metric[p1] + branch(output[p1 * 2 + b], s0, s1, s2, s3)
                if (m1 > m0) {
                    nextMetric[ns] = m1
                    decisions[i * 64 + ns] = 1
                } else {
                    nextMetric[ns] = m0
                    decisions[i * 64 + ns] = 0
                }
            }
            val t = metric; metric = nextMetric; nextMetric = t
            if (i and 255 == 255) {
                var best = Int.MIN_VALUE
                for (k in 0 until 64) if (metric[k] > best) best = metric[k]
                for (k in 0 until 64) metric[k] -= best
            }
        }
        val bits = BooleanArray(n)
        var s = 0
        for (i in steps - 1 downTo 0) {
            if (i < n) bits[i] = (s shr 5) == 1
            s = ((s shl 1) and 63) or decisions[i * 64 + s].toInt()
        }
        return bits
    }

    private fun branch(o: Int, s0: Int, s1: Int, s2: Int, s3: Int): Int =
        (if (o and 8 == 0) s0 else -s0) + (if (o and 4 == 0) s1 else -s1) +
            (if (o and 2 == 0) s2 else -s2) + (if (o and 1 == 0) s3 else -s3)
}

/**
 * A puncturing profile: [parts] of (number of 128-bit blocks, puncturing index PI), then the
 * 24 tail bits with PI_X. ETSI EN 300 401 §11.1.2, §11.2, §11.3.
 */
class Puncturing(val parts: List<Pair<Int, Int>>) {
    val infoBits = parts.sumOf { it.first } * 32
    /** Without the 0 to 8 padding bits that close a UEP sub-channel. */
    val codedBits = parts.sumOf { (l, pi) -> l * 4 * (8 + pi) } + 12

    /** Spreads [codedBits] soft values over the mother code positions, zeros where punctured. */
    fun depuncture(soft: ByteArray, from: Int): IntArray {
        val out = IntArray(4 * (infoBits + 6))
        var o = 0
        var p = from
        for ((blocks, pi) in parts) {
            val v = vector(pi)
            repeat(blocks * 4) {
                for (j in 0 until 32) {
                    if (v[j]) out[o] = soft[p++].toInt()
                    o++
                }
            }
        }
        for (j in 0 until 24) {
            if (TAIL[j]) out[o] = soft[p++].toInt()
            o++
        }
        return out
    }

    /** The inverse, for test signals. */
    fun puncture(coded: BooleanArray): BooleanArray {
        val out = BooleanArray(codedBits)
        var o = 0
        var p = 0
        for ((blocks, pi) in parts) {
            val v = vector(pi)
            repeat(blocks * 4) {
                for (j in 0 until 32) {
                    if (v[j]) out[o++] = coded[p]
                    p++
                }
            }
        }
        for (j in 0 until 24) {
            if (TAIL[j]) out[o++] = coded[p]
            p++
        }
        return out
    }

    companion object {
        private val ORDER = intArrayOf(0, 4, 2, 6, 1, 5, 3, 7)
        private val TAIL = BooleanArray(24) { it % 4 < 2 }
        private val vectors = Array(25) { pi ->
            BooleanArray(32).also { v ->
                for (g in 0 until 8) v[4 * g] = true
                for (j in 0 until pi) v[4 * ORDER[j % 8] + 1 + j / 8] = true
            }
        }

        fun vector(pi: Int) = vectors[pi]

        val FIC = Puncturing(listOf(21 to 16, 3 to 15))

        /**
         * Unequal error protection, for classic DAB audio: by table index, the protection level
         * (1 strongest), four lengths in 128-bit blocks and their puncturing indexes
         * (EN 300 401 table 7). The header of the audio frame is better protected than its end.
         */
        private val UEP = arrayOf(
            intArrayOf(5, 3, 4, 17, 0, 5, 3, 2, 0),
            intArrayOf(4, 3, 3, 18, 0, 11, 6, 5, 0),
            intArrayOf(3, 3, 4, 14, 3, 15, 9, 6, 8),
            intArrayOf(2, 3, 4, 14, 3, 22, 13, 8, 13),
            intArrayOf(1, 3, 5, 13, 3, 24, 17, 12, 17),
            intArrayOf(5, 4, 3, 26, 3, 5, 4, 2, 3),
            intArrayOf(4, 3, 4, 26, 3, 9, 6, 4, 6),
            intArrayOf(3, 3, 4, 26, 3, 15, 10, 6, 9),
            intArrayOf(2, 3, 4, 26, 3, 24, 14, 8, 15),
            intArrayOf(1, 3, 5, 25, 3, 24, 18, 13, 18),
            intArrayOf(5, 6, 10, 23, 3, 5, 4, 2, 3),
            intArrayOf(4, 6, 10, 23, 3, 9, 6, 4, 5),
            intArrayOf(3, 6, 12, 21, 3, 16, 7, 6, 9),
            intArrayOf(2, 6, 10, 23, 3, 23, 13, 8, 13),
            intArrayOf(5, 6, 9, 31, 2, 5, 3, 2, 3),
            intArrayOf(4, 6, 9, 33, 0, 11, 6, 5, 0),
            intArrayOf(3, 6, 12, 27, 3, 16, 8, 6, 9),
            intArrayOf(2, 6, 10, 29, 3, 23, 13, 8, 13),
            intArrayOf(1, 6, 11, 28, 3, 24, 18, 12, 18),
            intArrayOf(5, 6, 10, 41, 3, 6, 3, 2, 3),
            intArrayOf(4, 6, 10, 41, 3, 11, 6, 5, 6),
            intArrayOf(3, 6, 11, 40, 3, 16, 8, 6, 7),
            intArrayOf(2, 6, 10, 41, 3, 23, 13, 8, 13),
            intArrayOf(1, 6, 10, 41, 3, 24, 17, 12, 18),
            intArrayOf(5, 7, 9, 53, 3, 5, 4, 2, 4),
            intArrayOf(4, 7, 10, 52, 3, 9, 6, 4, 6),
            intArrayOf(3, 6, 12, 51, 3, 16, 9, 6, 10),
            intArrayOf(2, 6, 10, 53, 3, 22, 12, 9, 12),
            intArrayOf(1, 6, 13, 50, 3, 24, 18, 13, 19),
            intArrayOf(5, 14, 17, 50, 3, 5, 4, 2, 5),
            intArrayOf(4, 11, 21, 49, 3, 9, 6, 4, 8),
            intArrayOf(3, 11, 23, 47, 3, 16, 8, 6, 9),
            intArrayOf(2, 11, 21, 49, 3, 23, 12, 9, 14),
            intArrayOf(5, 12, 19, 62, 3, 5, 3, 2, 4),
            intArrayOf(4, 11, 21, 61, 3, 11, 6, 5, 7),
            intArrayOf(3, 11, 22, 60, 3, 16, 9, 6, 10),
            intArrayOf(2, 11, 21, 61, 3, 22, 12, 9, 14),
            intArrayOf(1, 11, 20, 62, 3, 24, 17, 13, 19),
            intArrayOf(5, 11, 19, 87, 3, 5, 4, 2, 4),
            intArrayOf(4, 11, 23, 83, 3, 11, 6, 5, 9),
            intArrayOf(3, 11, 24, 82, 3, 16, 8, 6, 11),
            intArrayOf(2, 11, 21, 85, 3, 22, 11, 9, 13),
            intArrayOf(1, 11, 22, 84, 3, 24, 18, 12, 19),
            intArrayOf(5, 11, 20, 110, 3, 6, 4, 2, 5),
            intArrayOf(4, 11, 22, 108, 3, 10, 6, 4, 9),
            intArrayOf(3, 11, 24, 106, 3, 16, 10, 6, 11),
            intArrayOf(2, 11, 20, 110, 3, 22, 13, 9, 13),
            intArrayOf(1, 11, 21, 109, 3, 24, 20, 13, 24),
            intArrayOf(5, 12, 22, 131, 3, 8, 6, 2, 6),
            intArrayOf(4, 12, 26, 127, 3, 12, 8, 4, 11),
            intArrayOf(3, 11, 20, 134, 3, 16, 10, 7, 9),
            intArrayOf(2, 11, 22, 132, 3, 24, 16, 10, 15),
            intArrayOf(1, 11, 24, 130, 3, 24, 20, 12, 20),
            intArrayOf(5, 11, 24, 154, 3, 6, 5, 2, 5),
            intArrayOf(4, 11, 24, 154, 3, 12, 9, 5, 10),
            intArrayOf(3, 11, 27, 151, 3, 16, 10, 7, 10),
            intArrayOf(2, 11, 22, 156, 3, 24, 14, 10, 13),
            intArrayOf(1, 11, 26, 152, 3, 24, 19, 14, 18),
            intArrayOf(5, 11, 26, 200, 3, 8, 5, 2, 6),
            intArrayOf(4, 11, 25, 201, 3, 13, 9, 5, 10),
            intArrayOf(2, 11, 26, 200, 3, 24, 17, 9, 17),
            intArrayOf(5, 11, 27, 247, 3, 8, 6, 2, 7),
            intArrayOf(3, 11, 24, 250, 3, 16, 9, 7, 10),
            intArrayOf(1, 12, 28, 245, 3, 24, 20, 14, 23),
        )

        /** Protection level, 1 to 5, of UEP table [index]. */
        fun uepLevel(index: Int): Int? = UEP.getOrNull(index)?.get(0)

        fun uep(index: Int): Puncturing? = UEP.getOrNull(index)?.let { p ->
            Puncturing((1..4).filter { p[it] > 0 }.map { p[it] to p[it + 4] })
        }

        /** Equal error protection, profiles 1-A to 4-A ([optionB] false) or 1-B to 4-B. */
        fun eep(optionB: Boolean, level: Int, sizeCu: Int): Puncturing? = if (!optionB) {
            when (level) {
                1 -> (sizeCu / 12).let { n -> Puncturing(listOf(6 * n - 3 to 24, 3 to 23)) }
                2 -> (sizeCu / 8).let { n ->
                    if (n == 1) Puncturing(listOf(5 to 13, 1 to 12)) else Puncturing(listOf(2 * n - 3 to 14, 4 * n + 3 to 13))
                }
                3 -> (sizeCu / 6).let { n -> Puncturing(listOf(6 * n - 3 to 8, 3 to 7)) }
                4 -> (sizeCu / 4).let { n -> Puncturing(listOf(4 * n - 3 to 3, 2 * n + 3 to 2)) }
                else -> null
            }
        } else if (level in 1..4) {
            val n = sizeCu / intArrayOf(27, 21, 18, 15)[level - 1]
            val (p1, p2) = when (level) {
                1 -> 10 to 9
                2 -> 6 to 5
                3 -> 4 to 3
                else -> 2 to 1
            }
            Puncturing(listOf(24 * n - 3 to p1, 3 to p2))
        } else {
            null
        }
    }
}

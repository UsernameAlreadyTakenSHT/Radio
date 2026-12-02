package io.github.usernamealreadytakensht.radio.dsp

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class RdsTest {
    private fun block(data: Int, offset: Int): Int {
        val shifted = data shl 10
        return shifted or (RdsDecoder.remainder(shifted) xor offset)
    }

    /** One pass over the station name (groups 0A) and the text (groups 2A), as bits. */
    private fun bits(pi: Int, name: String, text: String, flag: Int = 0, pty: Int = 0): List<Boolean> {
        val groups = ArrayList<IntArray>()
        val ps = name.padEnd(8)
        for (at in 0 until 4) {
            groups += intArrayOf(pi, (pty shl 5) or at, 0xE0CD, (ps[2 * at].code shl 8) or ps[2 * at + 1].code)
        }
        val rt = (text + "\r").let { it.padEnd((it.length + 3) / 4 * 4) }
        for (at in 0 until rt.length / 4) {
            groups += intArrayOf(
                pi, (2 shl 12) or (pty shl 5) or (flag shl 4) or at,
                (rt[4 * at].code shl 8) or rt[4 * at + 1].code,
                (rt[4 * at + 2].code shl 8) or rt[4 * at + 3].code,
            )
        }
        val out = ArrayList<Boolean>()
        for (g in groups) {
            for ((k, data) in g.withIndex()) {
                val b = block(data, RdsDecoder.OFFSETS[if (k == 3) 4 else k])
                for (bit in 25 downTo 0) out += (b shr bit) and 1 == 1
            }
        }
        return out
    }

    @Test
    fun groupsGiveNameAndText() {
        val decoder = RdsDecoder()
        val random = Random(3)
        repeat(57) { decoder.pushBit(random.nextBoolean()) }
        val pass = bits(0xF212, "INTER", "Le 7/9 - Hello", pty = 1)
        repeat(3) { pass.forEach(decoder::pushBit) }
        assertEquals(0xF212, decoder.info.pi)
        assertEquals("INTER", decoder.info.name)
        assertEquals("Le 7/9 - Hello", decoder.info.text)
        assertEquals(1, decoder.info.pty)
        assertEquals("News", decoder.info.category(americas = false))

        // Another station: nothing of the first one is left once its PI has come twice.
        repeat(3) { bits(0xF201, "CULTURE", "Les matins").forEach(decoder::pushBit) }
        assertEquals("CULTURE", decoder.info.name)
        assertEquals("Les matins", decoder.info.text)
        // It gives no programme type: the first station's is gone.
        assertEquals(null, decoder.info.pty)
        assertEquals(null, decoder.info.category(americas = false))

        // The same code reads differently in North America; unassigned codes read as nothing.
        assertEquals("Pop music", RdsInfo(pty = 10).category(americas = false))
        assertEquals("Country", RdsInfo(pty = 10).category(americas = true))
        assertEquals(null, RdsInfo(pty = 30).category(americas = false))
    }

    /** Impulse response of the RDS shaping filter H(f) = cos(πfT/4), |f| ≤ 2/T; [t] in bit periods. */
    private fun shape(t: Double): Double {
        val a = PI / 4
        val b = 2 * PI * t
        fun term(x: Double) = if (abs(x) < 1e-9) 2.0 else sin(2 * x) / x
        return term(a - b) + term(a + b)
    }

    @Test
    fun fmChainReadsRds() {
        // A transmitter whose clock is 40 ppm off ours.
        val fs = IQ_RATE * (1 + 40e-6)
        val pass = bits(0xF212, "TEST FM", "Hello from the test bench")
        val seconds = 4.0
        val perBit = fs / 1187.5
        val data = ArrayList<Boolean>()
        while (data.size < seconds * 1187.5 + 8) data += pass
        val n = (IQ_RATE * seconds).toInt()

        // Differential coding, then a biphase symbol per bit: a pulse and its opposite half a bit later.
        val rds = FloatArray(n)
        var level = false
        for ((k, bit) in data.withIndex()) {
            level = level != bit
            val sign = if (level) 1f else -1f
            val centre = k * perBit
            val from = (centre - 2 * perBit).toInt().coerceAtLeast(0)
            val to = (centre + 2.5 * perBit).toInt().coerceAtMost(n - 1)
            for (s in from..to) {
                val t = (s - centre) / perBit
                rds[s] += sign * (shape(t) - shape(t - 0.5)).toFloat()
            }
        }
        val peak = rds.maxOf { abs(it) }

        val chain = FmChain()
        val random = Random(1)
        val block = 16_384
        val i = FloatArray(block)
        val q = FloatArray(block)
        val out = FloatArray(block)
        var phase = 0.0
        var at = 0
        while (at < n) {
            val count = minOf(block, n - at)
            for (k in 0 until count) {
                val t = (at + k) / fs
                val wp = 2 * PI * 19_000 * t
                val audio = 0.8 * sin(2 * PI * 1000 * t)
                val mpx = 0.9 * (audio / 2 + audio / 2 * sin(2 * wp)) + 0.09 * sin(wp) +
                    0.04 * rds[at + k] / peak * cos(3 * wp + 0.7)
                phase += 2 * PI * 75e3 * mpx / fs
                i[k] = (0.5 * cos(phase) + 0.01 * random.nextDouble(-1.0, 1.0)).toFloat()
                q[k] = (0.5 * sin(phase) + 0.01 * random.nextDouble(-1.0, 1.0)).toFloat()
            }
            chain.process(i, q, count, out)
            at += count
        }
        assertEquals("TEST FM", chain.rds?.name)
        assertEquals("Hello from the test bench", chain.rds?.text)
    }
}

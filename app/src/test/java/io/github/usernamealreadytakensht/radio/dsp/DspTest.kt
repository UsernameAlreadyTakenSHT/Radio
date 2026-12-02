package io.github.usernamealreadytakensht.radio.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class DspTest {

    /** Runs [chain] over [i]/[q] in uneven blocks, as the network delivers them. */
    private fun run(chain: DemodChain, i: FloatArray, q: FloatArray): FloatArray {
        val out = ArrayList<Float>()
        val buf = FloatArray(i.size)
        var pos = 0
        var block = 10_000
        while (pos < i.size) {
            val n = minOf(block, i.size - pos)
            val n2 = chain.process(i.copyOfRange(pos, pos + n), q.copyOfRange(pos, pos + n), n, buf)
            for (k in 0 until n2) out += buf[k]
            pos += n
            block = if (block == 10_000) 16_384 else 10_000
        }
        return out.toFloatArray()
    }

    private fun assertNear(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("expected $expected ± $tolerance, got $actual", kotlin.math.abs(expected - actual) <= tolerance)

    private fun rms(x: FloatArray, from: Int) =
        sqrt((from until x.size).sumOf { x[it].toDouble() * x[it] } / (x.size - from))

    private fun zeroCrossings(x: FloatArray, from: Int) =
        (from + 1 until x.size).count { (x[it - 1] < 0) != (x[it] < 0) }

    @Test
    fun fmRecoversTone() {
        val fs = IQ_RATE.toDouble()
        val n = (fs * 0.5).toInt()
        val i = FloatArray(n)
        val q = FloatArray(n)
        var phase = 0.0
        for (k in 0 until n) {
            phase += 2 * PI * 37.5e3 * sin(2 * PI * 1000 * k / fs) / fs
            i[k] = (0.5 * cos(phase)).toFloat()
            q[k] = (0.5 * sin(phase)).toFloat()
        }
        val audio = run(FmChain(), i, q)
        assertNear(n / 24, audio.size, 2)
        val skip = AUDIO_RATE / 10
        // Half the 75 kHz deviation, minus the de-emphasis at 1 kHz (-0.4 dB): rms ≈ 0.337.
        val level = rms(audio, skip)
        assertTrue("rms $level", level in 0.30..0.37)
        // 1 kHz over 0.4 s: 800 crossings.
        assertNear(800, zeroCrossings(audio, skip), 10)
    }

    @Test
    fun amRecoversTone() {
        val fs = IQ_RATE.toDouble()
        val n = (fs * 0.6).toInt()
        val i = FloatArray(n) { (0.3 * (1 + 0.5 * sin(2 * PI * 1000 * it / fs))).toFloat() }
        val q = FloatArray(n)
        val audio = run(AmChain(), i, q)
        val skip = AUDIO_RATE / 5
        // 50 % modulation × 0.8 scale = 0.4 peak, rms ≈ 0.283.
        val level = rms(audio, skip)
        assertTrue("rms $level", level in 0.25..0.31)
        assertNear(800, zeroCrossings(audio, skip), 10)
    }

    @Test
    fun quarterShiftBringsMinusQuarterRateToDc() {
        val n = 1000
        val raw = ByteArray(2 * n)
        for (k in 0 until n) {
            // e^(−jπk/2): a tone at −fs/4.
            raw[2 * k] = (127.5 + 100 * cos(-PI * k / 2)).roundToInt().toByte()
            raw[2 * k + 1] = (127.5 + 100 * sin(-PI * k / 2)).roundToInt().toByte()
        }
        val i = FloatArray(n)
        val q = FloatArray(n)
        // Two halves, to check that the phase carries over.
        val p = convertShiftQuarter(raw, 500, i, q, 0)
        val i2 = FloatArray(500)
        val q2 = FloatArray(500)
        convertShiftQuarter(raw.copyOfRange(1000, 2000), 500, i2, q2, p)
        for (k in 0 until 500) {
            assertEquals(100 / 127.5f, i[k], 0.02f)
            assertEquals(0f, q[k], 0.02f)
            assertEquals(100 / 127.5f, i2[k], 0.02f)
            assertEquals(0f, q2[k], 0.02f)
        }
    }
}

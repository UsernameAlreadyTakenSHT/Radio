package io.github.usernamealreadytakensht.radio.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class BandsTest {
    private val fs = IQ_RATE.toDouble()

    /** Runs [chain] in uneven blocks, as the network delivers them; the left channel. */
    private fun run(chain: DemodChain, i: FloatArray, q: FloatArray): FloatArray {
        val out = ArrayList<Float>()
        var pos = 0
        var block = 10_000
        while (pos < i.size) {
            val n = minOf(block, i.size - pos)
            val buf = FloatArray(n / 12 + 16)
            val frames = chain.process(i.copyOfRange(pos, pos + n), q.copyOfRange(pos, pos + n), n, buf)
            for (k in 0 until frames) out += buf[2 * k]
            pos += n
            block = if (block == 10_000) 16_384 else 10_000
        }
        return out.toFloatArray()
    }

    private fun rms(x: FloatArray, from: Int): Double = sqrt(x.drop(from).sumOf { it.toDouble() * it } / (x.size - from))

    /** The pitch of a clean tone, from its zero crossings. */
    private fun pitch(x: FloatArray, from: Int): Double {
        var crossings = 0
        for (n in from + 1 until x.size) if (x[n - 1] < 0 && x[n] >= 0) crossings++
        return crossings * AUDIO_RATE.toDouble() / (x.size - from)
    }

    /** A carrier frequency-modulated by a tone, as a walkie-talkie sends it. */
    private fun narrowFm(seconds: Double, toneHz: Double, deviationHz: Double, offsetHz: Double = 0.0): Pair<FloatArray, FloatArray> {
        val n = (fs * seconds).toInt()
        val i = FloatArray(n)
        val q = FloatArray(n)
        var phase = 0.0
        for (k in 0 until n) {
            phase += 2 * PI * (offsetHz + deviationHz * sin(2 * PI * toneHz * k / fs)) / fs
            i[k] = (0.3 * cos(phase)).toFloat()
            q[k] = (0.3 * sin(phase)).toFloat()
        }
        return i to q
    }

    /** A single frequency [hz] away from where the receiver is tuned: one tone of a sideband. */
    private fun tone(seconds: Double, hz: Double, level: Double = 0.1): Pair<FloatArray, FloatArray> {
        val n = (fs * seconds).toInt()
        return FloatArray(n) { (level * cos(2 * PI * hz * it / fs)).toFloat() } to
            FloatArray(n) { (level * sin(2 * PI * hz * it / fs)).toFloat() }
    }

    @Test
    fun narrowFmGivesTheToneBack() {
        val (i, q) = narrowFm(1.0, 1_000.0, 2_500.0)
        val chain = NfmChain()
        val audio = run(chain, i, q)
        val skip = AUDIO_RATE / 4
        assertEquals(AUDIO_RATE.toDouble(), audio.size.toDouble(), 50.0)
        assertTrue("level ${rms(audio, skip)}", rms(audio, skip) in 0.2..0.75)
        assertEquals(1_000.0, pitch(audio, skip), 10.0)
        assertTrue("signal ${chain.signalDb}", chain.signalDb > -15f)
    }

    @Test
    fun narrowFmIsSilentOnACarrierAndForgivesAFrequencyALittleOff() {
        val (i, q) = narrowFm(1.0, 1_000.0, 0.0, offsetHz = 1_200.0)
        val quiet = run(NfmChain(), i, q)
        assertTrue("carrier ${rms(quiet, AUDIO_RATE / 2)}", rms(quiet, AUDIO_RATE / 2) < 0.02)

        val (oi, oq) = narrowFm(1.0, 1_000.0, 2_500.0, offsetHz = 1_200.0)
        val audio = run(NfmChain(), oi, oq)
        assertEquals(1_000.0, pitch(audio, AUDIO_RATE / 2), 10.0)
    }

    @Test
    fun upperSidebandPlaysWhatIsAboveTheCarrier() {
        val (i, q) = tone(1.0, 1_000.0)
        val usb = SsbChain(upper = true)
        val audio = run(usb, i, q)
        val skip = AUDIO_RATE / 2
        assertEquals(AUDIO_RATE.toDouble(), audio.size.toDouble(), 50.0)
        assertEquals(1_000.0, pitch(audio, skip), 5.0)
        // Levelled: a weak station as loud as a strong one.
        assertEquals(0.35, rms(audio, skip), 0.08)
        val (wi, wq) = tone(1.0, 1_000.0, level = 0.01)
        assertEquals(0.35, rms(run(SsbChain(upper = true), wi, wq), skip), 0.08)

        // The same signal is nothing to the lower sideband: 40 dB down at least.
        val lsb = SsbChain(upper = false)
        run(lsb, i, q)
        assertTrue("usb ${usb.signalDb} lsb ${lsb.signalDb}", lsb.signalDb < usb.signalDb - 40f)
    }

    @Test
    fun lowerSidebandPlaysWhatIsBelowTheCarrier() {
        val (i, q) = tone(1.0, -700.0)
        val lsb = SsbChain(upper = false)
        val audio = run(lsb, i, q)
        assertEquals(700.0, pitch(audio, AUDIO_RATE / 2), 5.0)
        val usb = SsbChain(upper = true)
        run(usb, i, q)
        assertTrue("lsb ${lsb.signalDb} usb ${usb.signalDb}", usb.signalDb < lsb.signalDb - 40f)
    }

    @Test
    fun aSidebandKeepsSpeechAndDropsTheRest() {
        // 300 Hz to 2.7 kHz pass; a neighbour 4 kHz up does not.
        val levels = listOf(300.0, 1_500.0, 2_700.0, 4_000.0).map { hz ->
            val (i, q) = tone(0.6, hz)
            SsbChain(upper = true).also { run(it, i, q) }.signalDb
        }
        assertTrue("$levels", levels[0] > levels[1] - 3f && levels[2] > levels[1] - 3f)
        assertTrue("$levels", levels[3] < levels[1] - 50f)
    }

    @Test
    fun anEmptyFrequencyIsNotBroughtToFullVolume() {
        // As a key gives it: 8-bit samples, with a noise of two steps.
        val n = (fs * 0.5).toInt()
        val r = java.util.Random(1)
        fun sample() = (Math.round(127.5 + 2 * r.nextGaussian()).coerceIn(0, 255) - 127.5f) / 127.5f
        val i = FloatArray(n) { sample() }
        val q = FloatArray(n) { sample() }
        val level = rms(run(SsbChain(upper = true), i, q), AUDIO_RATE / 4)
        assertTrue("noise at $level", level < 0.15)
    }
}

package io.github.usernamealreadytakensht.radio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Rate of the I/Q stream asked from the dongle, and of the audio played. */
const val IQ_RATE = 1_152_000
const val AUDIO_RATE = 48_000

/** Complex baseband (station at 0 Hz, [IQ_RATE]) in, stereo audio ([AUDIO_RATE]) out. */
interface DemodChain {
    /**
     * Writes interleaved left/right frames to [out], which must hold count / 12 + 4 floats.
     * Returns the number of frames.
     */
    fun process(i: FloatArray, q: FloatArray, count: Int, out: FloatArray): Int

    /** Power in the channel during the last block, dBFS. */
    val signalDb: Float

    /** True while a stereo pilot is received (FM). */
    val stereo: Boolean get() = false

    /** Station name and text (FM with RDS on), null otherwise. */
    val rds: RdsInfo? get() = null
}

private class ComplexDecimator(taps: FloatArray, factor: Int) {
    private val di = FirDecimator(taps, factor)
    private val dq = FirDecimator(taps, factor)
    var i = FloatArray(0); private set
    var q = FloatArray(0); private set

    fun process(inI: FloatArray, inQ: FloatArray, count: Int): Int {
        val size = di.maxOutput(count)
        if (i.size < size) { i = FloatArray(size); q = FloatArray(size) }
        dq.process(inQ, count, q)
        return di.process(inI, count, i)
    }
}

/**
 * Locks on the 19 kHz stereo pilot of an FM multiplex sampled at [sampleRate] and gives the
 * phase of the 38 kHz subcarrier. Second-order loop, about 20 Hz wide.
 */
class PilotPll(private val sampleRate: Double) {
    private val w0 = 2 * PI * 19_000 / sampleRate
    private val maxDrift = 2 * PI * 50 / sampleRate
    private var phase = 0.0
    private var drift = 0.0
    private var level = 0.0

    /** Pilot amplitude estimate; about 0.1 for a standard 9–10 % pilot. */
    val pilotLevel get() = 2 * level

    /** Advances one sample of [mpx]; returns sin of twice the pilot phase. */
    fun step(mpx: Float): Double {
        val c = cos(phase)
        val s = sin(phase)
        val err = mpx * c
        level += 0.0003 * (mpx * s - level)
        drift = (drift + 4e-6 * err).coerceIn(-maxDrift, maxDrift)
        phase += w0 + drift + 0.0125 * err
        if (phase > 2 * PI) phase -= 2 * PI
        return 2 * s * c
    }
}

/**
 * Wideband FM: 1152 kHz → channel filter → 288 kHz → discriminator → multiplex. Mono (L+R) and,
 * when the pilot is there, the 38 kHz L−R subcarrier are filtered to 15 kHz, brought to 48 kHz
 * and de-emphasized. RDS is decoded from the same multiplex, around 57 kHz.
 */
class FmChain(allowStereo: Boolean = true, deEmphasis: Double = 50e-6) : DemodChain {
    /** False keeps the sound mono whatever the station sends: less hiss on a weak one. */
    @Volatile var allowStereo = allowStereo

    private val channel = ComplexDecimator(lowpassTaps(72, 140e3, IQ_RATE.toDouble()), 4)
    private val demod = FmDemodulator(288e3, 75e3)
    private val audioTaps = lowpassTaps(301, 16e3, 288e3)
    private val mono = FirDecimator(audioTaps, 6)
    private val diff = FirDecimator(audioTaps, 6)
    private val pll = PilotPll(288e3)
    private val deemphL = DeEmphasis(AUDIO_RATE.toDouble(), deEmphasis)
    private val deemphR = DeEmphasis(AUDIO_RATE.toDouble(), deEmphasis)
    private var mpx = FloatArray(0)
    private var sub = FloatArray(0)
    private var m = FloatArray(0)
    private var d = FloatArray(0)
    private var blend = 0f
    private val rdsDecoder = RdsDecoder()
    private val rdsDemodulator = RdsDemodulator(288e3, rdsDecoder::pushBit)

    /** Off: the 57 kHz subcarrier is left alone, which saves some processing. */
    @Volatile var rdsEnabled = true

    override val rds get() = if (rdsEnabled) rdsDecoder.info else null

    /** After retuning: forget the station. */
    fun resetRds() {
        rdsDemodulator.reset()
        rdsDecoder.reset()
    }

    override var signalDb = -100f
        private set

    override val stereo get() = blend > 0.5f

    override fun process(i: FloatArray, q: FloatArray, count: Int, out: FloatArray): Int {
        val n1 = channel.process(i, q, count)
        signalDb = powerDb(channel.i, channel.q, n1)
        if (mpx.size < n1) {
            mpx = FloatArray(n1)
            sub = FloatArray(n1)
            m = FloatArray(n1)
            d = FloatArray(n1)
        }
        demod.process(channel.i, channel.q, n1, mpx)
        if (rdsEnabled) rdsDemodulator.process(mpx, n1)
        for (n in 0 until n1) sub[n] = (mpx[n] * 2 * pll.step(mpx[n])).toFloat()
        val n2 = mono.process(mpx, n1, m)
        diff.process(sub, n1, d)
        // Fade to stereo once the pilot is steady, back to mono when it goes.
        val target = if (allowStereo && pll.pilotLevel > 0.04) 1f else 0f
        blend += (target - blend) * 0.2f
        for (n in 0 until n2) {
            val dd = d[n] * blend
            out[2 * n] = m[n] + dd
            out[2 * n + 1] = m[n] - dd
        }
        deemphasis(out, n2)
        return n2
    }

    private fun deemphasis(out: FloatArray, frames: Int) {
        for (n in 0 until frames) {
            tmpL[0] = out[2 * n]
            tmpR[0] = out[2 * n + 1]
            deemphL.process(tmpL, 1)
            deemphR.process(tmpR, 1)
            out[2 * n] = tmpL[0]
            out[2 * n + 1] = tmpR[0]
        }
    }

    private val tmpL = FloatArray(1)
    private val tmpR = FloatArray(1)
}

/**
 * AM: 1152 kHz → 144 kHz → 48 kHz → ±[bandwidthHz] channel filter → envelope detector.
 * 3 kHz rejects neighbours at night, 5 kHz is the usual, 8 kHz for a strong local station.
 */
class AmChain(bandwidthHz: Double = 5_000.0) : DemodChain {
    private val stage1 = ComplexDecimator(lowpassTaps(48, 60e3, IQ_RATE.toDouble()), 8)
    private val stage2 = ComplexDecimator(lowpassTaps(32, 20e3, 144e3), 3)
    private val channel = ComplexDecimator(lowpassTaps(96, bandwidthHz, AUDIO_RATE.toDouble()), 1)
    private val demod = AmDemodulator(AUDIO_RATE.toDouble())
    private var mono = FloatArray(0)

    override var signalDb = -100f
        private set

    override fun process(i: FloatArray, q: FloatArray, count: Int, out: FloatArray): Int {
        val n1 = stage1.process(i, q, count)
        val n2 = stage2.process(stage1.i, stage1.q, n1)
        val n3 = channel.process(stage2.i, stage2.q, n2)
        signalDb = powerDb(channel.i, channel.q, n3)
        if (mono.size < n3) mono = FloatArray(n3)
        demod.process(channel.i, channel.q, n3, mono)
        for (n in 0 until n3) {
            out[2 * n] = mono[n]
            out[2 * n + 1] = mono[n]
        }
        return n3
    }
}

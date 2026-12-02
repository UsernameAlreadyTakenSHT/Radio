package io.github.usernamealreadytakensht.radio.dsp

/** Rate of the I/Q stream asked from the dongle, and of the audio played. */
const val IQ_RATE = 1_152_000
const val AUDIO_RATE = 48_000

/** Complex baseband (station at 0 Hz, [IQ_RATE]) in, mono audio ([AUDIO_RATE]) out. */
interface DemodChain {
    /** [out] must hold at least count / 24 + 2 samples. Returns the number of audio samples. */
    fun process(i: FloatArray, q: FloatArray, count: Int, out: FloatArray): Int

    /** Power in the channel during the last block, dBFS. */
    val signalDb: Float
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
 * Wideband FM, mono: 1152 kHz → channel filter → 288 kHz → discriminator → 15 kHz audio filter
 * → 48 kHz → de-emphasis. The audio filter also removes the 19 kHz pilot and the stereo
 * subcarrier. Stereo and RDS would be decoded from the 288 kHz discriminator output.
 */
class FmChain : DemodChain {
    private val channel = ComplexDecimator(lowpassTaps(72, 140e3, IQ_RATE.toDouble()), 4)
    private val demod = FmDemodulator(288e3, 75e3)
    private val audio = FirDecimator(lowpassTaps(301, 16e3, 288e3), 6)
    private val deemphasis = DeEmphasis(AUDIO_RATE.toDouble())
    private var mpx = FloatArray(0)

    override var signalDb = -100f
        private set

    override fun process(i: FloatArray, q: FloatArray, count: Int, out: FloatArray): Int {
        val n1 = channel.process(i, q, count)
        signalDb = powerDb(channel.i, channel.q, n1)
        if (mpx.size < n1) mpx = FloatArray(n1)
        demod.process(channel.i, channel.q, n1, mpx)
        val n2 = audio.process(mpx, n1, out)
        deemphasis.process(out, n2)
        return n2
    }
}

/**
 * AM: 1152 kHz → 144 kHz → 48 kHz → ±5.5 kHz channel filter (9 kHz channel spacing in Europe)
 * → envelope detector.
 */
class AmChain : DemodChain {
    private val stage1 = ComplexDecimator(lowpassTaps(48, 60e3, IQ_RATE.toDouble()), 8)
    private val stage2 = ComplexDecimator(lowpassTaps(32, 20e3, 144e3), 3)
    private val channel = ComplexDecimator(lowpassTaps(80, 5.5e3, AUDIO_RATE.toDouble()), 1)
    private val demod = AmDemodulator(AUDIO_RATE.toDouble())

    override var signalDb = -100f
        private set

    override fun process(i: FloatArray, q: FloatArray, count: Int, out: FloatArray): Int {
        val n1 = stage1.process(i, q, count)
        val n2 = stage2.process(stage1.i, stage1.q, n1)
        val n3 = channel.process(stage2.i, stage2.q, n2)
        signalDb = powerDb(channel.i, channel.q, n3)
        demod.process(channel.i, channel.q, n3, out)
        return n3
    }
}

package io.github.usernamealreadytakensht.radio.dsp

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Windowed-sinc low-pass FIR (Blackman window), unity gain at 0 Hz. */
fun lowpassTaps(numTaps: Int, cutoffHz: Double, sampleRate: Double): FloatArray {
    val fc = cutoffHz / sampleRate
    val m = numTaps - 1
    val taps = DoubleArray(numTaps) { n ->
        val x = n - m / 2.0
        val sinc = if (x == 0.0) 2 * fc else sin(2 * PI * fc * x) / (PI * x)
        val window = 0.42 - 0.5 * cos(2 * PI * n / m) + 0.08 * cos(4 * PI * n / m)
        sinc * window
    }
    val sum = taps.sum()
    return FloatArray(numTaps) { (taps[it] / sum).toFloat() }
}

/**
 * FIR filter followed by decimation, streaming: the filter state carries over between blocks, so
 * a signal cut into blocks of any size gives the same output as in one piece.
 * The taps must be symmetric (as [lowpassTaps] makes them).
 */
class FirDecimator(private val taps: FloatArray, private val factor: Int) {
    private val history = taps.size - 1
    private var buf = FloatArray(history)
    private var phase = 0

    /** Largest output [process] can produce for [count] input samples. */
    fun maxOutput(count: Int) = count / factor + 1

    fun process(input: FloatArray, count: Int, out: FloatArray): Int {
        if (buf.size < history + count) buf = buf.copyOf(history + count)
        System.arraycopy(input, 0, buf, history, count)
        var o = 0
        var k = phase
        while (k < count) {
            var acc = 0f
            for (t in 0..history) acc += taps[t] * buf[k + t]
            out[o++] = acc
            k += factor
        }
        phase = k - count
        System.arraycopy(buf, count, buf, 0, history)
        return o
    }
}

/**
 * Converts rtl_tcp samples (unsigned 8-bit I/Q pairs) to floats and multiplies them by
 * e^(+jπn/2), which moves a signal sitting at −fs/4 to 0 Hz. The dongle is tuned fs/4 above the
 * wanted station so that its DC spike stays out of the channel.
 * Returns the phase to pass with the next block.
 */
fun convertShiftQuarter(raw: ByteArray, count: Int, i: FloatArray, q: FloatArray, phase: Int): Int {
    var p = phase
    for (n in 0 until count) {
        val ii = ((raw[2 * n].toInt() and 0xFF) - 127.5f) / 127.5f
        val qq = ((raw[2 * n + 1].toInt() and 0xFF) - 127.5f) / 127.5f
        when (p) {
            0 -> { i[n] = ii; q[n] = qq }
            1 -> { i[n] = -qq; q[n] = ii }
            2 -> { i[n] = -ii; q[n] = -qq }
            else -> { i[n] = qq; q[n] = -ii }
        }
        p = (p + 1) and 3
    }
    return p
}

/** Mean power of a complex block, in dB relative to full scale. */
fun powerDb(i: FloatArray, q: FloatArray, count: Int): Float {
    if (count == 0) return -100f
    var acc = 0.0
    for (n in 0 until count) acc += i[n] * i[n] + q[n] * q[n]
    return (10 * log10(acc / count + 1e-12)).toFloat()
}

/**
 * Indices of the stations in a sweep of a band, one level in dB per channel: local maxima at
 * least [marginDb] above the quiet quarter of the band, the stronger one winning when two are
 * neighbours (a station spills onto the channels next to it).
 */
fun bandPeaks(levels: FloatArray, marginDb: Float): List<Int> {
    if (levels.size < 3) return emptyList()
    val floor = levels.sorted()[levels.size / 4]
    val candidates = levels.indices.filter { k ->
        levels[k] > floor + marginDb &&
            (k == 0 || levels[k] >= levels[k - 1]) && (k == levels.lastIndex || levels[k] > levels[k + 1])
    }
    val kept = ArrayList<Int>()
    for (k in candidates.sortedByDescending { levels[it] }) {
        if (kept.none { kotlin.math.abs(it - k) <= 1 }) kept += k
    }
    return kept.sorted()
}

/** Polar discriminator: output 1.0 at the given deviation. */
class FmDemodulator(sampleRate: Double, deviationHz: Double) {
    private val gain = (sampleRate / (2 * PI * deviationHz)).toFloat()
    private var prevI = 0f
    private var prevQ = 0f

    fun process(i: FloatArray, q: FloatArray, count: Int, out: FloatArray) {
        for (n in 0 until count) {
            val re = i[n] * prevI + q[n] * prevQ
            val im = q[n] * prevI - i[n] * prevQ
            out[n] = atan2(im, re) * gain
            prevI = i[n]
            prevQ = q[n]
        }
    }
}

/** FM de-emphasis, 50 µs in Europe (75 µs in the Americas). */
class DeEmphasis(sampleRate: Double, tauSeconds: Double = 50e-6) {
    private val alpha = (1 - exp(-1 / (sampleRate * tauSeconds))).toFloat()
    private var y = 0f

    fun process(buf: FloatArray, count: Int) {
        for (n in 0 until count) {
            y += alpha * (buf[n] - y)
            buf[n] = y
        }
    }
}

/**
 * Envelope detector. Dividing by the tracked carrier level acts as an AGC: a 100 % modulated
 * station gives ±0.8 whatever its strength.
 */
class AmDemodulator(sampleRate: Double) {
    private val alpha = (1 - exp(-1 / (sampleRate * 0.1))).toFloat()
    private var carrier = 0f

    fun process(i: FloatArray, q: FloatArray, count: Int, out: FloatArray) {
        for (n in 0 until count) {
            val m = sqrt(i[n] * i[n] + q[n] * q[n])
            carrier = if (carrier == 0f) m else carrier + alpha * (m - carrier)
            out[n] = if (carrier > 1e-6f) ((m - carrier) / carrier * 0.8f).coerceIn(-1f, 1f) else 0f
        }
    }
}

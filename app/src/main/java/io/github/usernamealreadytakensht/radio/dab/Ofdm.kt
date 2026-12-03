package io.github.usernamealreadytakensht.radio.dab

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** DAB transmission mode I at 2.048 MS/s. */
object ModeI {
    const val SAMPLE_RATE = 2_048_000
    const val T_U = 2048
    const val T_G = 504
    const val T_S = T_U + T_G
    const val T_NULL = 2656
    const val SYMBOLS = 76
    const val T_F = T_NULL + SYMBOLS * T_S
    const val CARRIERS = 1536
    const val BITS_PER_SYMBOL = 2 * CARRIERS

    /** Soft bits per frame: symbols 1 to 75 (symbol 0 is the phase reference). */
    const val FRAME_BITS = (SYMBOLS - 1) * BITS_PER_SYMBOL
    const val CIF_BITS = 55_296

    /** Carrier index k (−768…768, 0 excluded) of the n-th QPSK symbol: frequency interleaving, §14.6. */
    val carrierOf: IntArray = run {
        val out = IntArray(CARRIERS)
        var count = 0
        var p = 0
        for (i in 0 until T_U) {
            if (i > 0) p = (13 * p + 511) % T_U
            if (p in 256..1792 && p != 1024) out[count++] = p - 1024
        }
        out
    }

    fun bin(k: Int) = (k + T_U) % T_U
}

/**
 * Finds DAB frames in a 2.048 MS/s complex stream and turns each into [ModeI.FRAME_BITS] soft
 * bits (positive for 0), passed to [onFrame]: the FIC first, then the 4 CIFs.
 *
 * Time: the null symbol gives the frame start, refined by the cyclic prefix correlation.
 * Frequency: the cyclic prefix phase gives the offset within ±500 Hz; the position of the 1536
 * occupied carriers in the spectrum gives whole kHz.
 */
class OfdmDemodulator(private val onFrame: (ByteArray) -> Unit) {
    private val cap = 2 * ModeI.T_F + 65_536
    private val re = FloatArray(cap)
    private val im = FloatArray(cap)
    private var len = 0
    private var frameStart = -1

    private val fft = Fft(ModeI.T_U)
    private val prevRe = FloatArray(ModeI.T_U)
    private val prevIm = FloatArray(ModeI.T_U)
    private val curRe = FloatArray(ModeI.T_U)
    private val curIm = FloatArray(ModeI.T_U)
    private val soft = ByteArray(ModeI.FRAME_BITS)
    private val bins = IntArray(ModeI.CARRIERS) { ModeI.bin(ModeI.carrierOf[it]) }

    /** Frequency correction applied to incoming samples. */
    var frequencyOffsetHz = 0.0
        private set
    private var ncoRe = 1.0
    private var ncoIm = 0.0
    private var coarseLocked = false
    private var lostFrames = 0

    @Volatile var synced = false
        private set
    @Volatile var snrDb = 0f
        private set

    fun reset() {
        len = 0
        frameStart = -1
        frequencyOffsetHz = 0.0
        coarseLocked = false
        synced = false
        lostFrames = 0
    }

    fun push(i: FloatArray, q: FloatArray, count: Int) {
        if (len + count > cap) drop(len + count - cap)
        val step = -2 * PI * frequencyOffsetHz / ModeI.SAMPLE_RATE
        val cr = cos(step)
        val ci = sin(step)
        var nr = ncoRe
        var ni = ncoIm
        for (n in 0 until count) {
            re[len] = (i[n] * nr - q[n] * ni).toFloat()
            im[len] = (i[n] * ni + q[n] * nr).toFloat()
            len++
            val t = nr * cr - ni * ci
            ni = nr * ci + ni * cr
            nr = t
        }
        val mag = sqrt(nr * nr + ni * ni)
        ncoRe = nr / mag
        ncoIm = ni / mag
        process()
    }

    private fun drop(n: Int) {
        val k = n.coerceAtMost(len)
        System.arraycopy(re, k, re, 0, len - k)
        System.arraycopy(im, k, im, 0, len - k)
        len -= k
        if (frameStart >= 0) {
            frameStart -= k
            if (frameStart < 0) loseSync()
        }
    }

    private fun loseSync() {
        frameStart = -1
        synced = false
        // The next frame found starts with a clean record.
        lostFrames = 0
    }

    private fun process() {
        while (true) {
            if (frameStart < 0) {
                if (len < ModeI.T_F + ModeI.T_NULL + 4 * ModeI.T_S) return
                frameStart = findFrame()
                if (frameStart < 0) {
                    drop(len - ModeI.T_NULL)
                    return
                }
            }
            if (frameStart + ModeI.T_F + 64 > len) return
            val start = frameStart
            demodulateFrame()
            if (frameStart < 0) {
                // Sync lost on this frame: move past its null symbol. Left in the buffer, the
                // same frame would be found and refused again, without end.
                drop(start + ModeI.T_NULL)
                continue
            }
            val consumed = (frameStart - 256).coerceAtLeast(0)
            drop(consumed)
        }
    }

    private fun power(from: Int, count: Int): Double {
        var acc = 0.0
        for (n in from until from + count) acc += re[n] * re[n] + im[n] * im[n]
        return acc / count
    }

    /** Null symbol search over one frame of buffer; returns the frame start or −1. */
    private fun findFrame(): Int {
        val block = 64
        val blocks = len / block
        val p = DoubleArray(blocks) { power(it * block, block) }
        val w = ModeI.T_NULL / block
        val searchEnd = minOf(blocks - w, (ModeI.T_F + ModeI.T_NULL) / block)
        if (searchEnd <= 0) return -1
        var sum = 0.0
        for (b in 0 until w) sum += p[b]
        var best = sum
        var bestAt = 0
        for (b in 1 until searchEnd) {
            sum += p[b + w - 1] - p[b - 1]
            if (sum < best) {
                best = sum
                bestAt = b
            }
        }
        val mean = p.average()
        if (best / w > 0.4 * mean) return -1
        val guess = bestAt * block
        // Refine on the cyclic prefixes of the first symbols.
        var bestT = -1
        var bestC = -1.0
        for (d in -160..160 step 2) {
            val t = guess + d
            if (t < 0 || t + ModeI.T_NULL + 12 * ModeI.T_S > len) continue
            val c = prefixCorrelation(t, 0, 10, true)
            if (c > bestC) {
                bestC = c
                bestT = t
            }
        }
        return bestT
    }

    private var corrRe = 0.0
    private var corrIm = 0.0

    /**
     * Sum over symbols [first] until [last] (exclusive) of the cyclic prefix correlation, the
     * frame starting at [start]. Returns its magnitude; [corrRe]/[corrIm] keep the sum.
     */
    private fun prefixCorrelation(start: Int, first: Int, last: Int, stride: Boolean): Double {
        var sr = 0.0
        var si = 0.0
        val step = if (stride) 2 else 1
        for (l in first until last) {
            val g = start + ModeI.T_NULL + l * ModeI.T_S
            var n = 0
            while (n < ModeI.T_G) {
                val a = g + n
                val b = a + ModeI.T_U
                sr += re[a] * re[b] + im[a] * im[b]
                si += im[a] * re[b] - re[a] * im[b]
                n += step
            }
        }
        corrRe = sr
        corrIm = si
        return sqrt(sr * sr + si * si)
    }

    private fun demodulateFrame() {
        // Fine timing: the best cyclic prefix match within ±12 samples.
        var bestD = 0
        var bestC = -1.0
        for (d in -12..12) {
            val t = frameStart + d
            if (t < 0 || t + ModeI.T_F > len) continue
            val c = prefixCorrelation(t, 0, ModeI.SYMBOLS, true)
            if (c > bestC) {
                bestC = c
                bestD = d
            }
        }
        frameStart += bestD
        val f = frameStart

        // Fine frequency from the prefix phase (one carrier spacing = 1 kHz).
        prefixCorrelation(f, 0, ModeI.SYMBOLS, false)
        val residualHz = -atan2(corrIm, corrRe) / (2 * PI) * 1000.0

        // Quality: null symbol against the rest.
        val noise = power(f + 200, ModeI.T_NULL - 400)
        val signal = power(f + ModeI.T_NULL, 20 * ModeI.T_S)
        snrDb = (10 * log10(((signal - noise) / (noise + 1e-12)).coerceAtLeast(1e-3))).toFloat()
        if (signal < 2.5 * noise) {
            if (++lostFrames >= 3) {
                loseSync()
                return
            }
        } else {
            lostFrames = 0
        }

        symbolSpectrum(f, 0, residualHz, prevRe, prevIm)
        if (!coarseLocked) {
            val shift = carrierShift()
            if (shift != 0) {
                frequencyOffsetHz += shift * 1000.0
                loseSync()
                // The buffered samples carry the old correction: start over on new ones.
                len = 0
                return
            }
            coarseLocked = true
        }

        for (l in 1 until ModeI.SYMBOLS) {
            symbolSpectrum(f, l, residualHz, curRe, curIm)
            var sum = 0.0
            for (n in 0 until ModeI.CARRIERS) {
                val k = bins[n]
                val dr = curRe[k] * prevRe[k] + curIm[k] * prevIm[k]
                val di = curIm[k] * prevRe[k] - curRe[k] * prevIm[k]
                sum += abs(dr) + abs(di)
                tmpRe[n] = dr.toDouble()
                tmpIm[n] = di.toDouble()
            }
            val scale = if (sum > 0) 60.0 * 2 * ModeI.CARRIERS / sum else 0.0
            val base = (l - 1) * ModeI.BITS_PER_SYMBOL
            for (n in 0 until ModeI.CARRIERS) {
                soft[base + n] = clamp(tmpRe[n] * scale)
                soft[base + ModeI.CARRIERS + n] = clamp(tmpIm[n] * scale)
            }
            System.arraycopy(curRe, 0, prevRe, 0, ModeI.T_U)
            System.arraycopy(curIm, 0, prevIm, 0, ModeI.T_U)
        }
        retune(f + ModeI.T_F, residualHz)
        synced = true
        frameStart = f + ModeI.T_F
        onFrame(soft)
    }

    /**
     * Adds [deltaHz] to the correction, also for the samples already buffered from [from] on
     * (the next frame), so that it is not demodulated with two different corrections.
     */
    private fun retune(from: Int, deltaHz: Double) {
        frequencyOffsetHz += deltaHz
        val w = -2 * PI * deltaHz / ModeI.SAMPLE_RATE
        var ph = 0.0
        for (n in from.coerceAtLeast(0) until len) {
            val c = cos(ph).toFloat()
            val s = sin(ph).toFloat()
            val r = re[n]
            re[n] = r * c - im[n] * s
            im[n] = r * s + im[n] * c
            ph += w
        }
        // New samples continue from the phase reached.
        val c = cos(ph)
        val s = sin(ph)
        val nr = ncoRe * c - ncoIm * s
        ncoIm = ncoRe * s + ncoIm * c
        ncoRe = nr
    }

    private val tmpRe = DoubleArray(ModeI.CARRIERS)
    private val tmpIm = DoubleArray(ModeI.CARRIERS)

    private fun clamp(v: Double): Byte = v.roundToInt().coerceIn(-127, 127).toByte()

    /** FFT of symbol [l], its window starting 16 samples into the prefix, frequency corrected. */
    private fun symbolSpectrum(frame: Int, l: Int, residualHz: Double, outRe: FloatArray, outIm: FloatArray) {
        val offset = ModeI.T_NULL + l * ModeI.T_S + ModeI.T_G - 16
        val start = frame + offset
        val w = -2 * PI * residualHz / ModeI.SAMPLE_RATE
        var ph = w * offset
        for (n in 0 until ModeI.T_U) {
            val c = cos(ph).toFloat()
            val s = sin(ph).toFloat()
            val r = re[start + n]
            val i = im[start + n]
            outRe[n] = r * c - i * s
            outIm[n] = r * s + i * c
            ph += w
        }
        fft.forward(outRe, outIm)
    }

    /** Whole-carrier frequency error: where the occupied carriers sit, ±50 kHz. */
    private fun carrierShift(): Int {
        val mag = FloatArray(ModeI.T_U) { prevRe[it] * prevRe[it] + prevIm[it] * prevIm[it] }
        var best = 0
        var bestE = -1.0
        for (s in -50..50) {
            var e = 0.0
            for (n in 0 until ModeI.CARRIERS) e += mag[(bins[n] + s + ModeI.T_U) % ModeI.T_U]
            if (e > bestE) {
                bestE = e
                best = s
            }
        }
        return best
    }
}

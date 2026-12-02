package io.github.usernamealreadytakensht.radio.dab

import java.io.OutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A service of the test ensemble: DAB+ protected with EEP, or, with [uepIndex] and [rawFrame],
 * classic DAB protected with UEP, whose logical frames are given as they are.
 */
class TxService(
    val sid: Int,
    val label: String,
    val subchannelId: Int,
    val startCu: Int,
    val sizeCu: Int,
    val optionB: Boolean,
    val level: Int,
    val config: AacConfig,
    /** Content of access unit [au] of superframe [superframe], [length] bytes. */
    val payload: (superframe: Int, au: Int, length: Int) -> ByteArray,
    val uepIndex: Int? = null,
    val rawFrame: ((Int) -> ByteArray)? = null,
) {
    val puncturing = if (uepIndex != null) Puncturing.uep(uepIndex)!! else Puncturing.eep(optionB, level, sizeCu)!!
    val bitrate = puncturing.infoBits / 24
    val sent = ArrayList<ByteArray>()

    init {
        check(sizeCu * 64 - puncturing.codedBits in 0..8)
    }
}

/**
 * Generates a mode I DAB+ ensemble, the reverse of the receive chain. [rxVariant] is the
 * time-interleaving variant the receiver must find (see [SubchannelDecoder.DELAYS]).
 */
class DabTransmitter(
    private val ensembleId: Int,
    private val ensembleLabel: String,
    private val services: List<TxService>,
    private val rxVariant: Int,
    seed: Int = 1,
) {
    private val random = Random(seed)
    private val fft = Fft(ModeI.T_U)
    /** Phase reference symbol: a multiple of π/2 per carrier, in eighths of a turn. */
    private val prsPhase = IntArray(ModeI.CARRIERS) { 2 * random.nextInt(4) }
    private val figs = buildFigs()
    private var figPos = 0
    private var cifCount = 0

    private val maxDelay = SubchannelDecoder.DELAYS[rxVariant].max()
    private val history = services.associate { it.sid to ArrayDeque<BooleanArray>() }
    private val pendingFrames = services.associate { it.sid to ArrayDeque<ByteArray>() }
    private val superframeCount = services.associate { it.sid to IntArray(1) }

    // ---- FIC ----

    private fun ebu(label: String): ByteArray = ByteArray(16) { k ->
        val c = label.getOrElse(k) { ' ' }
        val e = "áàéèíìóòúùÑÇŞßĳ¡âäêëîïôöûüñçşğıĳ".indexOf(c)
        (if (e >= 0) 0x80 + e else c.code).toByte()
    }

    private fun buildFigs(): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        val fig01 = ArrayList<Byte>().apply { add(0x01) }
        for (s in services) {
            fig01 += ((s.subchannelId shl 2) or (s.startCu shr 8)).toByte()
            fig01 += (s.startCu and 0xFF).toByte()
            if (s.uepIndex != null) {
                fig01 += s.uepIndex.toByte()
                continue
            }
            fig01 += (0x80 or ((if (s.optionB) 1 else 0) shl 4) or ((s.level - 1) shl 2) or (s.sizeCu shr 8)).toByte()
            fig01 += (s.sizeCu and 0xFF).toByte()
        }
        out += byteArrayOf(fig01.size.toByte()) + fig01.toByteArray()
        val fig02 = ArrayList<Byte>().apply { add(0x02) }
        for (s in services) {
            fig02 += (s.sid shr 8).toByte()
            fig02 += s.sid.toByte()
            fig02 += 0x01
            fig02 += (if (s.uepIndex != null) 0 else 63).toByte()
            fig02 += ((s.subchannelId shl 2) or 0x02).toByte()
        }
        out += byteArrayOf(fig02.size.toByte()) + fig02.toByteArray()
        fun fig1(ext: Int, id: Int, label: String) =
            byteArrayOf(((1 shl 5) or 21).toByte(), ext.toByte(), (id shr 8).toByte(), id.toByte()) +
                ebu(label) + byteArrayOf(0xFF.toByte(), 0)
        out += fig1(0, ensembleId, ensembleLabel)
        for (s in services) out += fig1(1, s.sid, s.label)
        return out
    }

    private fun nextFib(): ByteArray {
        val fib = ByteArray(32)
        var p = 0
        while (true) {
            val fig = figs[figPos]
            if (p + fig.size > 30) break
            System.arraycopy(fig, 0, fib, p, fig.size)
            p += fig.size
            figPos = (figPos + 1) % figs.size
        }
        if (p < 30) fib[p] = 0xFF.toByte()
        val crc = crc16Ccitt(fib, 0, 30)
        fib[30] = (crc shr 8).toByte()
        fib[31] = crc.toByte()
        return fib
    }

    private fun bitsOf(bytes: ByteArray): BooleanArray =
        BooleanArray(bytes.size * 8) { (bytes[it shr 3].toInt() shr (7 - (it and 7))) and 1 == 1 }

    private fun scrambled(bytes: ByteArray): BooleanArray {
        val bits = bitsOf(bytes)
        val prbs = Prbs.of(bits.size)
        return BooleanArray(bits.size) { bits[it] xor prbs[it] }
    }

    private fun ficBits(): BooleanArray {
        val out = BooleanArray(FicDecoder.FIC_SOFT_BITS)
        for (block in 0 until 4) {
            val bytes = nextFib() + nextFib() + nextFib()
            val coded = Puncturing.FIC.puncture(ConvCode.encode(scrambled(bytes)))
            System.arraycopy(coded, 0, out, block * 2304, 2304)
        }
        return out
    }

    // ---- MSC ----

    private fun superframe(s: TxService): ByteArray {
        val n = superframeCount[s.sid]!![0]++
        val sBytes = s.bitrate / 8
        val sf = ByteArray(120 * sBytes)
        val cfg = s.config
        sf[2] = ((if (cfg.dac48) 0x40 else 0) or (if (cfg.sbr) 0x20 else 0) or
            (if (cfg.stereo) 0x10 else 0) or (if (cfg.ps) 0x08 else 0)).toByte()
        val aus = cfg.accessUnits
        val first = 3 + ((aus - 1) * 12 + 7) / 8
        val each = (110 * sBytes - first) / aus
        val starts = IntArray(aus + 1) { first + it * each }
        starts[aus] = 110 * sBytes
        val w = BitWriter()
        for (k in 1 until aus) w.put(starts[k], 12)
        val table = w.bytes()
        System.arraycopy(table, 0, sf, 3, table.size)
        for (k in 0 until aus) {
            val len = starts[k + 1] - starts[k] - 2
            val data = s.payload(n, k, len)
            check(data.size == len)
            s.sent += data
            System.arraycopy(data, 0, sf, starts[k], len)
            val crc = crc16Ccitt(sf, starts[k], len)
            sf[starts[k] + len] = (crc shr 8).toByte()
            sf[starts[k] + len + 1] = crc.toByte()
        }
        var fc = 0
        for (p in 2 until 11) {
            fc = fc xor ((sf[p].toInt() and 0xFF) shl 8)
            repeat(8) { fc = if (fc and 0x8000 != 0) ((fc shl 1) xor 0x782F) and 0xFFFF else (fc shl 1) and 0xFFFF }
        }
        sf[0] = (fc shr 8).toByte()
        sf[1] = fc.toByte()
        for (j in 0 until sBytes) {
            val parity = ReedSolomon.parity(IntArray(110) { sf[j + it * sBytes].toInt() and 0xFF })
            for (k in 0 until 10) sf[j + (110 + k) * sBytes] = parity[k].toByte()
        }
        return sf
    }

    private fun logicalFrame(s: TxService): ByteArray {
        s.rawFrame?.let { return it(superframeCount[s.sid]!![0]++) }
        val queue = pendingFrames[s.sid]!!
        if (queue.isEmpty()) {
            val sf = superframe(s)
            val size = sf.size / 5
            for (f in 0 until 5) queue.addLast(sf.copyOfRange(f * size, (f + 1) * size))
        }
        return queue.removeFirst()
    }

    private fun cif(): BooleanArray {
        val bits = BooleanArray(ModeI.CIF_BITS) { random.nextBoolean() }
        val delays = SubchannelDecoder.DELAYS[rxVariant]
        for (s in services) {
            val coded = s.puncturing.puncture(ConvCode.encode(scrambled(logicalFrame(s))))
            val h = history[s.sid]!!
            h.addFirst(coded)
            if (h.size > maxDelay + 1) h.removeLast()
            val base = s.startCu * 64
            for (i in coded.indices) {
                val age = maxDelay - delays[i and 15]
                bits[base + i] = if (age < h.size) h[age][i] else random.nextBoolean()
            }
        }
        cifCount++
        return bits
    }

    // ---- OFDM ----

    /** One frame of complex baseband, unit RMS. */
    fun frame(): Pair<FloatArray, FloatArray> {
        val bits = BooleanArray(ModeI.FRAME_BITS)
        System.arraycopy(ficBits(), 0, bits, 0, FicDecoder.FIC_SOFT_BITS)
        for (c in 0 until 4) System.arraycopy(cif(), 0, bits, FicDecoder.FIC_SOFT_BITS + c * ModeI.CIF_BITS, ModeI.CIF_BITS)

        val outRe = FloatArray(ModeI.T_F)
        val outIm = FloatArray(ModeI.T_F)
        val phase = prsPhase.copyOf()
        val scale = (1 / sqrt(ModeI.CARRIERS.toDouble())).toFloat()
        val re = FloatArray(ModeI.T_U)
        val im = FloatArray(ModeI.T_U)
        for (l in 0 until ModeI.SYMBOLS) {
            if (l > 0) {
                val base = (l - 1) * ModeI.BITS_PER_SYMBOL
                for (n in 0 until ModeI.CARRIERS) {
                    val b0 = bits[base + n]
                    val b1 = bits[base + ModeI.CARRIERS + n]
                    // (1 − 2·b0) + j(1 − 2·b1): +π/4, +3π/4, −3π/4, −π/4, in eighths of a turn.
                    val eighths = when {
                        !b0 && !b1 -> 1
                        b0 && !b1 -> 3
                        b0 && b1 -> 5
                        else -> 7
                    }
                    phase[n] = (phase[n] + eighths) and 7
                }
            }
            re.fill(0f)
            im.fill(0f)
            for (n in 0 until ModeI.CARRIERS) {
                val a = phase[n] * PI / 4
                val k = ModeI.bin(ModeI.carrierOf[n])
                re[k] = cos(a).toFloat()
                im[k] = sin(a).toFloat()
            }
            fft.inverse(re, im)
            val start = ModeI.T_NULL + l * ModeI.T_S
            for (t in 0 until ModeI.T_S) {
                val src = (t - ModeI.T_G + ModeI.T_U) % ModeI.T_U
                outRe[start + t] = re[src] * scale
                outIm[start + t] = im[src] * scale
            }
        }
        return outRe to outIm
    }

    /**
     * Writes [frames] frames as rtl_tcp bytes (unsigned 8-bit I/Q), after [leadSamples] of
     * noise, with a frequency error and white noise at [snrDb].
     */
    fun writeU8(out: OutputStream, frames: Int, offsetHz: Double, snrDb: Double, leadSamples: Int = 70_000) {
        val noise = sqrt(0.5 * Math.pow(10.0, -snrDb / 10))
        val gauss = java.util.Random(7)
        var t = 0L
        val buf = ByteArray(2 * 4096)
        var fill = 0
        fun emit(r: Float, i: Float) {
            val ph = 2 * PI * offsetHz * t++ / ModeI.SAMPLE_RATE
            val c = cos(ph)
            val s = sin(ph)
            val yr = (r * c - i * s) + noise * gauss.nextGaussian()
            val yi = (r * s + i * c) + noise * gauss.nextGaussian()
            buf[fill++] = (127.5 + 40 * yr).roundToInt().coerceIn(0, 255).toByte()
            buf[fill++] = (127.5 + 40 * yi).roundToInt().coerceIn(0, 255).toByte()
            if (fill == buf.size) {
                out.write(buf)
                fill = 0
            }
        }
        repeat(leadSamples) { emit(0f, 0f) }
        repeat(frames) {
            val (r, i) = frame()
            for (n in r.indices) emit(r[n], i[n])
        }
        out.write(buf, 0, fill)
    }
}

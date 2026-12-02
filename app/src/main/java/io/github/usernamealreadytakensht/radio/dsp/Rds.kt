package io.github.usernamealreadytakensht.radio.dsp

import io.github.usernamealreadytakensht.radio.ebuLatinChar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** What RDS says about the station: its PI code, its name (PS) and its text (RadioText). */
data class RdsInfo(
    val pi: Int? = null,
    val name: String? = null,
    val text: String? = null,
    /** Programme type code, 1–31; null when the station gives none. */
    val pty: Int? = null,
) {
    /** The kind of programme ("News", "Pop music"), in the words of North America or of the rest of the world. */
    fun category(americas: Boolean): String? = pty?.let { (if (americas) RBDS_TYPES else RDS_TYPES).getOrNull(it) }

    private companion object {
        /** Programme types of RDS (IEC 62106), as used outside North America. */
        val RDS_TYPES = listOf(
            null, "News", "Current affairs", "Information", "Sport", "Education", "Drama", "Culture", "Science", "Varied",
            "Pop music", "Rock music", "Easy listening", "Light classical", "Classical", "Other music", "Weather", "Finance",
            "Children", "Social affairs", "Religion", "Phone-in", "Travel", "Leisure", "Jazz", "Country", "National music",
            "Oldies", "Folk", "Documentary", null, null,
        )

        /** Programme types of RBDS, the North American variant. */
        val RBDS_TYPES = listOf(
            null, "News", "Information", "Sports", "Talk", "Rock", "Classic rock", "Adult hits", "Soft rock", "Top 40",
            "Country", "Oldies", "Soft", "Nostalgia", "Jazz", "Classical", "Rhythm and blues", "Soft rhythm and blues",
            "Foreign language", "Religious music", "Religious talk", "Personality", "Public", "College", "Spanish talk",
            "Spanish music", "Hip hop", null, null, "Weather", null, null,
        )
    }
}

/**
 * RDS physical layer: the 57 kHz subcarrier of an FM multiplex, biphase symbols at 1187.5 bit/s
 * (IEC 62106). The multiplex is mixed down to 0 Hz and brought to 1/18 of its rate, a Costas
 * loop removes what is left of the carrier, a correlator matched to the biphase symbol and an
 * early-late loop find the bits, which leave differentially decoded through [onBit].
 */
class RdsDemodulator(sampleRate: Double, private val onBit: (Boolean) -> Unit) {
    private val stepRe = cos(2 * PI * CARRIER / sampleRate)
    private val stepIm = -sin(2 * PI * CARRIER / sampleRate)
    private var ncoRe = 1.0
    private var ncoIm = 0.0

    // To 1/6 of the rate: what must go is the audio, 48 kHz away once decimated. Then to 1/18,
    // sharply: the stereo difference signal ends 4 kHz from the subcarrier.
    private val taps1 = lowpassTaps(64, 8e3, sampleRate)
    private val taps2 = lowpassTaps(161, 3.2e3, sampleRate / 6)
    private val first = arrayOf(FirDecimator(taps1, 6), FirDecimator(taps1, 6))
    private val second = arrayOf(FirDecimator(taps2, 3), FirDecimator(taps2, 3))
    private var mixRe = FloatArray(0)
    private var mixIm = FloatArray(0)
    private var midRe = FloatArray(0)
    private var midIm = FloatArray(0)
    private var outRe = FloatArray(0)
    private var outIm = FloatArray(0)

    /** Samples per bit after decimation. */
    private val bitPeriod = sampleRate / 18 / BIT_RATE
    private val half = (bitPeriod / 2).toInt() + 1

    private var level = 0.0
    private var phase = 0.0
    private var frequency = 0.0
    private val recent = FloatArray(2 * half)
    private var recentAt = 0
    private val matched = FloatArray(8)
    private var matchedAt = 0
    private var clock = 0.0
    private var halfSeen = false
    private var onBeat = 0.0
    private var offBeat = 0.0
    private var previous = false

    fun reset() {
        level = 0.0
        frequency = 0.0
        recent.fill(0f)
        matched.fill(0f)
        onBeat = 0.0
        offBeat = 0.0
    }

    fun process(mpx: FloatArray, count: Int) {
        if (mixRe.size < count) {
            mixRe = FloatArray(count)
            mixIm = FloatArray(count)
            midRe = FloatArray(first[0].maxOutput(count))
            midIm = FloatArray(midRe.size)
            outRe = FloatArray(second[0].maxOutput(midRe.size))
            outIm = FloatArray(outRe.size)
        }
        var nr = ncoRe
        var ni = ncoIm
        for (n in 0 until count) {
            mixRe[n] = (mpx[n] * nr).toFloat()
            mixIm[n] = (mpx[n] * ni).toFloat()
            val t = nr * stepRe - ni * stepIm
            ni = nr * stepIm + ni * stepRe
            nr = t
        }
        val mag = sqrt(nr * nr + ni * ni)
        ncoRe = nr / mag
        ncoIm = ni / mag

        val n1 = first[0].process(mixRe, count, midRe)
        first[1].process(mixIm, count, midIm)
        val n2 = second[0].process(midRe, n1, outRe)
        second[1].process(midIm, n1, outIm)
        for (n in 0 until n2) sample(outRe[n].toDouble(), outIm[n].toDouble())
    }

    private fun sample(re: Double, im: Double) {
        level += 0.001 * (sqrt(re * re + im * im) - level)
        if (level < 1e-9) return

        // Costas loop for a two-phase signal: the quadrature part is the phase error.
        val c = cos(phase)
        val s = sin(phase)
        val yr = (re * c + im * s) / level
        val yi = (im * c - re * s) / level
        val error = (if (yr >= 0) yi else -yi).coerceIn(-1.0, 1.0)
        frequency = (frequency + LOOP_BETA * error).coerceIn(-LOOP_MAX, LOOP_MAX)
        phase += frequency + LOOP_ALPHA * error
        if (phase > PI) phase -= 2 * PI else if (phase < -PI) phase += 2 * PI

        // Biphase symbol: one half-bit against the half-bit before it.
        recent[recentAt] = yr.toFloat()
        recentAt = (recentAt + 1) % recent.size
        var m = 0f
        for (k in 0 until half) m += recent[(recentAt - 1 - k + 2 * recent.size) % recent.size]
        for (k in half until 2 * half) m -= recent[(recentAt - 1 - k + 2 * recent.size) % recent.size]
        matched[matchedAt] = m
        matchedAt = (matchedAt + 1) and 7

        clock += 1 / bitPeriod
        if (!halfSeen && clock >= 0.5) {
            halfSeen = true
            offBeat += 0.02 * (abs(matchedBack(2)) - offBeat)
        }
        if (clock < 1) return
        clock -= 1
        halfSeen = false

        // Early-late gate around the sample taken two steps back.
        val centre = matchedBack(2)
        val early = abs(matchedBack(4))
        val late = abs(matchedBack(0))
        clock -= 0.03 * (late - early) / (late + early + 1e-9)
        onBeat += 0.02 * (abs(centre) - onBeat)

        val bit = centre > 0
        onBit(bit != previous)
        previous = bit

        // Half a bit away the correlator straddles two bits: it peaks only when they are
        // equal, half of the time. If that side is the stronger one, the clock is on it.
        if (offBeat > 1.25 * onBeat) {
            clock += 0.5
            val t = onBeat
            onBeat = offBeat
            offBeat = t
        }
    }

    private fun matchedBack(steps: Int) = matched[(matchedAt - 1 - steps + 16) and 7]

    private companion object {
        const val CARRIER = 57_000.0
        const val BIT_RATE = 1187.5

        // About 25 Hz wide at 16 kHz: the subcarrier only drifts with the sampling clock.
        const val LOOP_ALPHA = 0.02
        const val LOOP_BETA = 1e-4
        const val LOOP_MAX = 0.016
    }
}

/**
 * RDS data link and the two groups everyone wants: 26-bit blocks (16 data bits and a 10-bit
 * check word carrying an offset A, B, C/C' or D), four blocks to a group; groups 0A/0B spell
 * the 8-character station name, 2A/2B the text; every group carries the programme type.
 * Blocks are checked, not corrected.
 */
class RdsDecoder {
    private var window = 0
    private var bits = 0L
    private var synced = false
    private var lastValidAt = -1L
    private var lastValidBlock = 0
    private var blockIndex = 0
    private var bitsInBlock = 0
    private var badBlocks = 0
    private val group = IntArray(4)
    private val good = BooleanArray(4)

    private var pi: Int? = null
    private var candidatePi = -1
    private val name = IntArray(8) { 0x20 }
    private var nameSegments = 0
    private val text = IntArray(64) { 0x20 }
    private var textSegments = 0
    private var textFlag = -1
    private var textVersionB = false
    private var message: String? = null
    private var pty = 0
    private var candidatePty = -1

    @Volatile var info = RdsInfo()
        private set

    fun reset() {
        synced = false
        lastValidAt = -1
        bits = 0
        pi = null
        candidatePi = -1
        clearStation()
        info = RdsInfo()
    }

    private fun clearStation() {
        name.fill(0x20)
        nameSegments = 0
        text.fill(0x20)
        textSegments = 0
        textFlag = -1
        message = null
        pty = 0
        candidatePty = -1
    }

    fun pushBit(bit: Boolean) {
        window = ((window shl 1) or (if (bit) 1 else 0)) and 0x3FFFFFF
        bits++
        if (!synced) {
            if (bits < 26) return
            val block = blockOf(remainder(window))
            if (block < 0) return
            // Two valid blocks a whole number of blocks apart, in the right order: in step.
            val distance = bits - lastValidAt
            if (lastValidAt >= 0 && distance % 26 == 0L && distance <= 26 * 8 &&
                (lastValidBlock + (distance / 26).toInt()) % 4 == block
            ) {
                synced = true
                badBlocks = 0
                good.fill(false)
                take(block)
                blockIndex = (block + 1) % 4
                bitsInBlock = 0
            }
            lastValidAt = bits
            lastValidBlock = block
            return
        }
        if (++bitsInBlock < 26) return
        bitsInBlock = 0
        if (blockOf(remainder(window)) == blockIndex) {
            badBlocks = 0
            take(blockIndex)
        } else {
            good[blockIndex] = false
            if (++badBlocks >= 12) {
                synced = false
                lastValidAt = -1
            }
        }
        if (blockIndex == 3) {
            decodeGroup()
            good.fill(false)
        }
        blockIndex = (blockIndex + 1) % 4
    }

    private fun take(block: Int) {
        group[block] = (window shr 10) and 0xFFFF
        good[block] = true
    }

    private fun decodeGroup() {
        if (good[0]) {
            val code = group[0]
            // A new PI is believed the second time it comes: another station was tuned.
            if (code != pi && code == candidatePi) {
                pi = code
                clearStation()
                publish()
            }
            candidatePi = code
        }
        if (!good[1] || (good[0] && group[0] != pi)) return
        val b = group[1]
        val versionB = b and 0x800 != 0
        // The programme type is in every group; believed the second time in a row.
        val type = (b shr 5) and 0x1F
        if (type != pty && type == candidatePty) {
            pty = type
            publish()
        }
        candidatePty = type
        when (b shr 12) {
            0 -> if (good[3]) {
                val at = b and 3
                name[2 * at] = group[3] shr 8
                name[2 * at + 1] = group[3] and 0xFF
                nameSegments = nameSegments or (1 shl at)
                publish()
            }
            2 -> {
                val flag = (b shr 4) and 1
                if (flag != textFlag) {
                    textFlag = flag
                    text.fill(0x20)
                    textSegments = 0
                }
                val at = b and 15
                if (versionB) {
                    if (good[3]) {
                        text[2 * at] = group[3] shr 8
                        text[2 * at + 1] = group[3] and 0xFF
                        textSegments = textSegments or (1 shl at)
                    }
                } else if (good[2] && good[3]) {
                    text[4 * at] = group[2] shr 8
                    text[4 * at + 1] = group[2] and 0xFF
                    text[4 * at + 2] = group[3] shr 8
                    text[4 * at + 3] = group[3] and 0xFF
                    textSegments = textSegments or (1 shl at)
                }
                textVersionB = versionB
                publish()
            }
        }
    }

    private fun publish() {
        val station = if (nameSegments == 15) decode(name, 8) else null
        // The text ends at a carriage return, or fills every segment. The last whole text
        // stays up while the next one comes in.
        val perSegment = if (textVersionB) 2 else 4
        val end = text.indexOf(0x0D).let { if (it < 0 || it > 16 * perSegment) 16 * perSegment else it }
        val needed = (end + perSegment - 1) / perSegment
        if (needed > 0 && (0 until needed).all { textSegments and (1 shl it) != 0 }) message = decode(text, end)
        val next = RdsInfo(pi, station?.ifEmpty { null }, message?.ifEmpty { null }, pty.takeIf { it != 0 })
        if (next != info) info = next
    }

    private fun decode(codes: IntArray, count: Int) =
        buildString { for (k in 0 until count) append(ebuLatinChar(codes[k])) }.trim()

    companion object {
        /** Offset words A, B, C, C' and D. */
        val OFFSETS = intArrayOf(0x0FC, 0x198, 0x168, 0x350, 0x1B4)

        /** Remainder of a 26-bit block by g(x) = x^10 + x^8 + x^7 + x^5 + x^4 + x^3 + 1. */
        fun remainder(block: Int): Int {
            var r = 0
            for (k in 25 downTo 0) {
                r = (r shl 1) or ((block shr k) and 1)
                if (r and 0x400 != 0) r = r xor 0x5B9
            }
            return r
        }

        /** Position in the group (0–3) of a block with this remainder, or −1. */
        private fun blockOf(remainder: Int) = when (remainder) {
            0x0FC -> 0
            0x198 -> 1
            0x168, 0x350 -> 2
            0x1B4 -> 3
            else -> -1
        }
    }
}

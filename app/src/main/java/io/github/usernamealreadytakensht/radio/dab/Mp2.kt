/*
 * The decoder in this file is a Kotlin port, altered, of kjmp2 1.1, a minimal MPEG-1/2 Audio
 * Layer II decoder library. It is not the original software. Changes: floating point with the
 * standard's exact requantization, intensity stereo with each channel's scale factors, bit
 * reader with bounds, header CRC check, mono decoded once. The original notice follows.
 *
 * Copyright (C) 2006-2013 Martin J. Fiedler <martin.fiedler@gmx.net>
 *
 * This software is provided 'as-is', without any express or implied warranty. In no event will
 * the authors be held liable for any damages arising from the use of this software.
 *
 * Permission is granted to anyone to use this software for any purpose, including commercial
 * applications, and to alter it and redistribute it freely, subject to the following
 * restrictions:
 *   1. The origin of this software must not be misrepresented; you must not claim that you
 *      wrote the original software. If you use this software in a product, an acknowledgment
 *      in the product documentation would be appreciated but is not required.
 *   2. Altered source versions must be plainly marked as such, and must not be misrepresented
 *      as being the original software.
 *   3. This notice may not be removed or altered from any source distribution.
 */
package io.github.usernamealreadytakensht.radio.dab

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt

/** The header of an MPEG audio Layer II frame, as DAB sends them: 48 kHz, or 24 kHz (MPEG-2 LSF). */
class Mp2Header(val lsf: Boolean, val bitrateKbps: Int, val sampleRate: Int, val mode: Int, val hasCrc: Boolean) {
    val stereo get() = mode != MONO

    /** Without padding: there is none at 48 and 24 kHz. */
    val frameBytes get() = 144_000 * bitrateKbps / sampleRate

    companion object {
        const val JOINT_STEREO = 1
        const val MONO = 3

        private val SAMPLE_RATES = intArrayOf(44100, 48000, 32000, 0, 22050, 24000, 16000, 0)
        private val BITRATES = intArrayOf(
            32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384,
            8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160,
        )

        /** Null unless the 4 bytes at [at] start a Layer II frame. */
        fun parse(b: ByteArray, at: Int = 0): Mp2Header? {
            if (b.size < at + 4) return null
            val b1 = b[at + 1].toInt() and 0xFF
            val b2 = b[at + 2].toInt() and 0xFF
            if (b[at].toInt() and 0xFF != 0xFF || b1 and 0xF6 != 0xF4) return null
            val rateIndex = (b2 shr 4) - 1
            val sampling = (b2 shr 2) and 3
            if (rateIndex !in 0..13 || sampling == 3) return null
            val lsf = b1 and 0x08 == 0
            return Mp2Header(
                lsf = lsf,
                bitrateKbps = BITRATES[rateIndex + if (lsf) 14 else 0],
                sampleRate = SAMPLE_RATES[sampling + if (lsf) 4 else 0],
                mode = (b[at + 3].toInt() and 0xFF) shr 6,
                hasCrc = b1 and 1 == 0,
            )
        }
    }
}

/**
 * CRC of MPEG audio (x^16 + x^15 + x^2 + 1) over the bits [from, to) of [data], continuing
 * from [crc]. A Layer II frame protects the second half of its header, then its bit
 * allocation and scale factor selection, starting from 0xFFFF.
 */
fun mp2Crc(data: ByteArray, from: Int, to: Int, crc: Int): Int {
    var c = crc
    for (p in from until to) {
        val bit = (data[p shr 3].toInt() shr (7 - (p and 7))) and 1
        val top = (c shr 15) and 1
        c = (c shl 1) and 0xFFFF
        if (top xor bit == 1) c = c xor 0x8005
    }
    return c
}

/** MPEG-1 and MPEG-2 LSF Audio Layer II decoder: one frame in, 1152 stereo samples out. */
class Mp2Decoder {
    enum class Result { OK, BAD_HEADER, BAD_CRC }

    /** Of the last frame decoded. */
    var header: Mp2Header? = null
        private set

    /** Number of sub-bands in use in the last frame. */
    var sblimit = 0
        private set

    private val v = Array(2) { FloatArray(1024) }
    private var vOffs = 0
    private val u = FloatArray(512)

    /** Quantizer of each sub-band, 1-based; 0 when the sub-band is empty. */
    private val allocation = Array(2) { IntArray(32) }
    private val scfsi = Array(2) { IntArray(32) }
    private val scalefactor = Array(2) { Array(32) { IntArray(3) } }
    private val sample = Array(2) { Array(32) { FloatArray(3) } }
    private val fraction = FloatArray(3)

    private var data = ByteArray(0)
    private var end = 0
    private var pos = 0

    private fun bits(count: Int): Int {
        var r = 0
        repeat(count) {
            val byte = pos shr 3
            val bit = if (byte < end) (data[byte].toInt() shr (7 - (pos and 7))) and 1 else 0
            r = (r shl 1) or bit
            pos++
        }
        return r
    }

    private fun readAllocation(sb: Int, table: Int): Int {
        val t = STEP3[table][sb]
        return STEP4[t and 15][bits(t shr 4)]
    }

    /** Three samples of a sub-band with quantizer [q], as fractions in [-1, 1], sign inverted. */
    private fun readSamples(q: Int, out: FloatArray) {
        if (q == 0) {
            out[0] = 0f; out[1] = 0f; out[2] = 0f
            return
        }
        val levels = LEVELS[q - 1]
        val c0: Int
        val c1: Int
        val c2: Int
        if (GROUPED[q - 1]) {
            val value = bits(CW_BITS[q - 1])
            c0 = value % levels
            c1 = value / levels % levels
            c2 = value / (levels * levels)
        } else {
            c0 = bits(CW_BITS[q - 1])
            c1 = bits(CW_BITS[q - 1])
            c2 = bits(CW_BITS[q - 1])
        }
        // The standard's C × (s + D), which comes to (2 × code − (levels − 1)) / levels; the
        // sign is turned here and back in the synthesis, as in the original.
        val step = 1f / levels
        out[0] = (levels - 1 - 2 * c0) * step
        out[1] = (levels - 1 - 2 * c1) * step
        out[2] = (levels - 1 - 2 * c2) * step
    }

    /**
     * Decodes the frame of [length] bytes at the start of [frame] into [pcm]: 1152 samples,
     * left and right interleaved (twice the same for mono). With [checkCrc], a frame whose
     * CRC does not match is refused.
     */
    fun decode(frame: ByteArray, length: Int, pcm: ShortArray, checkCrc: Boolean = true): Result {
        val h = Mp2Header.parse(frame) ?: return Result.BAD_HEADER
        data = frame
        end = length
        // The sync word, version, layer and protection bit, bit rate and sampling: all in [h].
        pos = 22
        bits(2) // padding, private
        val mode = bits(2)
        var bound = if (mode == Mp2Header.JOINT_STEREO) (bits(2) + 1) shl 2 else { bits(2); if (mode == Mp2Header.MONO) 0 else 32 }
        bits(4) // copyright, original, emphasis
        val stored = if (h.hasCrc) bits(16) else 0
        val crcFrom = pos

        val table: Int
        val limit: Int
        if (h.lsf) {
            table = 2
            limit = 30
        } else {
            val rateIndex = MPEG1_BITRATES.indexOf(h.bitrateKbps)
            val sampling = MPEG1_RATES.indexOf(h.sampleRate)
            val t = STEP2[STEP1[if (mode == Mp2Header.MONO) 0 else 1][rateIndex]][sampling]
            limit = t and 63
            table = t shr 6
        }
        if (bound > limit) bound = limit

        for (sb in 0 until bound) for (ch in 0..1) allocation[ch][sb] = readAllocation(sb, table)
        for (sb in bound until limit) {
            val a = readAllocation(sb, table)
            allocation[0][sb] = a
            allocation[1][sb] = a
        }
        val channels = if (mode == Mp2Header.MONO) 1 else 2
        for (sb in 0 until limit) for (ch in 0 until channels) if (allocation[ch][sb] != 0) scfsi[ch][sb] = bits(2)

        if (h.hasCrc && checkCrc) {
            if (pos > length * 8) return Result.BAD_CRC
            if (mp2Crc(frame, crcFrom, pos, mp2Crc(frame, 16, 32, 0xFFFF)) != stored) return Result.BAD_CRC
        }

        for (sb in 0 until limit) for (ch in 0 until channels) if (allocation[ch][sb] != 0) {
            val s = scalefactor[ch][sb]
            when (scfsi[ch][sb]) {
                0 -> { s[0] = bits(6); s[1] = bits(6); s[2] = bits(6) }
                1 -> { s[0] = bits(6); s[1] = s[0]; s[2] = bits(6) }
                2 -> { s[0] = bits(6); s[1] = s[0]; s[2] = s[0] }
                else -> { s[0] = bits(6); s[1] = bits(6); s[2] = s[1] }
            }
        }

        var out = 0
        for (part in 0..2) for (granule in 0..3) {
            for (sb in 0 until bound) for (ch in 0 until channels) {
                readSamples(allocation[ch][sb], fraction)
                val f = SCALE[scalefactor[ch][sb][part]]
                for (k in 0..2) sample[ch][sb][k] = fraction[k] * f
            }
            // Above the bound (joint stereo, or everything in mono) the samples are sent once,
            // and each channel applies its own scale factor.
            for (sb in bound until limit) {
                readSamples(allocation[0][sb], fraction)
                for (ch in 0 until channels) {
                    val f = SCALE[scalefactor[ch][sb][part]]
                    for (k in 0..2) sample[ch][sb][k] = fraction[k] * f
                }
            }
            for (ch in 0 until channels) for (sb in limit until 32) {
                sample[ch][sb][0] = 0f; sample[ch][sb][1] = 0f; sample[ch][sb][2] = 0f
            }

            for (k in 0..2) {
                vOffs = (vOffs - 64) and 1023
                val base = vOffs
                for (ch in 0 until channels) {
                    val vc = v[ch]
                    val sc = sample[ch]
                    // Matrixing.
                    for (i in 0 until 64) {
                        var sum = 0f
                        val row = i * 32
                        for (j in 0 until 32) sum += N[row + j] * sc[j][k]
                        vc[base + i] = sum
                    }
                    // Windowing.
                    for (i in 0 until 8) for (j in 0 until 32) {
                        val a = (i shl 6) + j
                        u[a] = vc[(base + (i shl 7) + j) and 1023] * D[a]
                        u[a + 32] = vc[(base + (i shl 7) + j + 96) and 1023] * D[a + 32]
                    }
                    for (j in 0 until 32) {
                        var sum = 0f
                        for (i in 0 until 16) sum -= u[(i shl 5) + j]
                        // The window is scaled by 65536, the output by 32768.
                        val value = (sum * 0.5f).roundToInt().coerceIn(-32768, 32767).toShort()
                        val at = out + (k shl 6) + (j shl 1)
                        pcm[at + ch] = value
                        if (channels == 1) pcm[at + 1] = value
                    }
                }
            }
            out += 192
        }
        header = h
        sblimit = limit
        return Result.OK
    }

    private companion object {
        val MPEG1_BITRATES = intArrayOf(32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
        val MPEG1_RATES = intArrayOf(44100, 48000, 32000)

        /** Scale factors: 2, then the cube root of 2 less at each index; 63 is not used. */
        val SCALE = FloatArray(64) { if (it == 63) 0f else 2.0.pow(1 - it / 3.0).toFloat() }

        /** Matrixing coefficients. */
        val N = FloatArray(64 * 32) { cos((16 + it / 32) * (2 * (it % 32) + 1) * PI / 64).toFloat() }

        // Which quantizers a sub-band may use (ISO 11172-3 table B.2, ISO 13818-3 table B.1).
        /** Step 1: bit rate class, mono then stereo. */
        val STEP1 = arrayOf(
            intArrayOf(0, 0, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2),
            intArrayOf(0, 0, 0, 0, 0, 0, 1, 1, 1, 2, 2, 2, 2, 2),
        )

        /** Step 2: class and sampling (44.1, 48, 32 kHz) to table (bit 6) and sub-band limit. */
        val STEP2 = arrayOf(
            intArrayOf(8, 8, 12),
            intArrayOf(27 or 64, 27 or 64, 27 or 64),
            intArrayOf(30 or 64, 27 or 64, 30 or 64),
        )

        /** Step 3: table and sub-band to bits of allocation (high nibble) and row of step 4. */
        val STEP3 = arrayOf(
            intArrayOf(0x44, 0x44, 0x34, 0x34, 0x34, 0x34, 0x34, 0x34, 0x34, 0x34, 0x34, 0x34),
            intArrayOf(
                0x43, 0x43, 0x43, 0x42, 0x42, 0x42, 0x42, 0x42, 0x42, 0x42, 0x42,
                0x31, 0x31, 0x31, 0x31, 0x31, 0x31, 0x31, 0x31, 0x31, 0x31, 0x31, 0x31,
                0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20,
            ),
            intArrayOf(
                0x45, 0x45, 0x45, 0x45, 0x34, 0x34, 0x34, 0x34, 0x34, 0x34, 0x34,
                0x24, 0x24, 0x24, 0x24, 0x24, 0x24, 0x24, 0x24, 0x24, 0x24,
                0x24, 0x24, 0x24, 0x24, 0x24, 0x24, 0x24, 0x24, 0x24,
            ),
        )

        /** Step 4: row and allocation value to quantizer, 1-based. */
        val STEP4 = arrayOf(
            intArrayOf(0, 1, 2, 17),
            intArrayOf(0, 1, 2, 3, 4, 5, 6, 17),
            intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 17),
            intArrayOf(0, 1, 3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17),
            intArrayOf(0, 1, 2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 17),
            intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15),
        )

        // The 17 quantizers: levels, three samples in one code word, bits of a code word.
        val LEVELS = intArrayOf(3, 5, 7, 9, 15, 31, 63, 127, 255, 511, 1023, 2047, 4095, 8191, 16383, 32767, 65535)
        val GROUPED = booleanArrayOf(true, true, false, true) + BooleanArray(13)
        val CW_BITS = intArrayOf(5, 7, 3, 10, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)

        /** Synthesis window, scaled by 65536. */
        val D = intArrayOf(
            0x00000, 0x00000, 0x00000, 0x00000, 0x00000, 0x00000, 0x00000, -0x00001,
            -0x00001, -0x00001, -0x00001, -0x00002, -0x00002, -0x00003, -0x00003, -0x00004,
            -0x00004, -0x00005, -0x00006, -0x00006, -0x00007, -0x00008, -0x00009, -0x0000A,
            -0x0000C, -0x0000D, -0x0000F, -0x00010, -0x00012, -0x00014, -0x00017, -0x00019,
            -0x0001C, -0x0001E, -0x00022, -0x00025, -0x00028, -0x0002C, -0x00030, -0x00034,
            -0x00039, -0x0003E, -0x00043, -0x00048, -0x0004E, -0x00054, -0x0005A, -0x00060,
            -0x00067, -0x0006E, -0x00074, -0x0007C, -0x00083, -0x0008A, -0x00092, -0x00099,
            -0x000A0, -0x000A8, -0x000AF, -0x000B6, -0x000BD, -0x000C3, -0x000C9, -0x000CF,
            0x000D5, 0x000DA, 0x000DE, 0x000E1, 0x000E3, 0x000E4, 0x000E4, 0x000E3,
            0x000E0, 0x000DD, 0x000D7, 0x000D0, 0x000C8, 0x000BD, 0x000B1, 0x000A3,
            0x00092, 0x0007F, 0x0006A, 0x00053, 0x00039, 0x0001D, -0x00001, -0x00023,
            -0x00047, -0x0006E, -0x00098, -0x000C4, -0x000F3, -0x00125, -0x0015A, -0x00190,
            -0x001CA, -0x00206, -0x00244, -0x00284, -0x002C6, -0x0030A, -0x0034F, -0x00396,
            -0x003DE, -0x00427, -0x00470, -0x004B9, -0x00502, -0x0054B, -0x00593, -0x005D9,
            -0x0061E, -0x00661, -0x006A1, -0x006DE, -0x00718, -0x0074D, -0x0077E, -0x007A9,
            -0x007D0, -0x007EF, -0x00808, -0x0081A, -0x00824, -0x00826, -0x0081F, -0x0080E,
            0x007F5, 0x007D0, 0x007A0, 0x00765, 0x0071E, 0x006CB, 0x0066C, 0x005FF,
            0x00586, 0x00500, 0x0046B, 0x003CA, 0x0031A, 0x0025D, 0x00192, 0x000B9,
            -0x0002C, -0x0011F, -0x00220, -0x0032D, -0x00446, -0x0056B, -0x0069B, -0x007D5,
            -0x00919, -0x00A66, -0x00BBB, -0x00D16, -0x00E78, -0x00FDE, -0x01148, -0x012B3,
            -0x01420, -0x0158C, -0x016F6, -0x0185C, -0x019BC, -0x01B16, -0x01C66, -0x01DAC,
            -0x01EE5, -0x02010, -0x0212A, -0x02232, -0x02325, -0x02402, -0x024C7, -0x02570,
            -0x025FE, -0x0266D, -0x026BB, -0x026E6, -0x026ED, -0x026CE, -0x02686, -0x02615,
            -0x02577, -0x024AC, -0x023B2, -0x02287, -0x0212B, -0x01F9B, -0x01DD7, -0x01BDD,
            0x019AE, 0x01747, 0x014A8, 0x011D1, 0x00EC0, 0x00B77, 0x007F5, 0x0043A,
            0x00046, -0x003E5, -0x00849, -0x00CE3, -0x011B4, -0x016B9, -0x01BF1, -0x0215B,
            -0x026F6, -0x02CBE, -0x032B3, -0x038D3, -0x03F1A, -0x04586, -0x04C15, -0x052C4,
            -0x05990, -0x06075, -0x06771, -0x06E80, -0x0759F, -0x07CCA, -0x083FE, -0x08B37,
            -0x09270, -0x099A7, -0x0A0D7, -0x0A7FD, -0x0AF14, -0x0B618, -0x0BD05, -0x0C3D8,
            -0x0CA8C, -0x0D11D, -0x0D789, -0x0DDC9, -0x0E3DC, -0x0E9BD, -0x0EF68, -0x0F4DB,
            -0x0FA12, -0x0FF09, -0x103BD, -0x1082C, -0x10C53, -0x1102E, -0x113BD, -0x116FB,
            -0x119E8, -0x11C82, -0x11EC6, -0x120B3, -0x12248, -0x12385, -0x12467, -0x124EF,
            0x1251E, 0x124F0, 0x12468, 0x12386, 0x12249, 0x120B4, 0x11EC7, 0x11C83,
            0x119E9, 0x116FC, 0x113BE, 0x1102F, 0x10C54, 0x1082D, 0x103BE, 0x0FF0A,
            0x0FA13, 0x0F4DC, 0x0EF69, 0x0E9BE, 0x0E3DD, 0x0DDCA, 0x0D78A, 0x0D11E,
            0x0CA8D, 0x0C3D9, 0x0BD06, 0x0B619, 0x0AF15, 0x0A7FE, 0x0A0D8, 0x099A8,
            0x09271, 0x08B38, 0x083FF, 0x07CCB, 0x075A0, 0x06E81, 0x06772, 0x06076,
            0x05991, 0x052C5, 0x04C16, 0x04587, 0x03F1B, 0x038D4, 0x032B4, 0x02CBF,
            0x026F7, 0x0215C, 0x01BF2, 0x016BA, 0x011B5, 0x00CE4, 0x0084A, 0x003E6,
            -0x00045, -0x00439, -0x007F4, -0x00B76, -0x00EBF, -0x011D0, -0x014A7, -0x01746,
            0x019AE, 0x01BDE, 0x01DD8, 0x01F9C, 0x0212C, 0x02288, 0x023B3, 0x024AD,
            0x02578, 0x02616, 0x02687, 0x026CF, 0x026EE, 0x026E7, 0x026BC, 0x0266E,
            0x025FF, 0x02571, 0x024C8, 0x02403, 0x02326, 0x02233, 0x0212B, 0x02011,
            0x01EE6, 0x01DAD, 0x01C67, 0x01B17, 0x019BD, 0x0185D, 0x016F7, 0x0158D,
            0x01421, 0x012B4, 0x01149, 0x00FDF, 0x00E79, 0x00D17, 0x00BBC, 0x00A67,
            0x0091A, 0x007D6, 0x0069C, 0x0056C, 0x00447, 0x0032E, 0x00221, 0x00120,
            0x0002D, -0x000B8, -0x00191, -0x0025C, -0x00319, -0x003C9, -0x0046A, -0x004FF,
            -0x00585, -0x005FE, -0x0066B, -0x006CA, -0x0071D, -0x00764, -0x0079F, -0x007CF,
            0x007F5, 0x0080F, 0x00820, 0x00827, 0x00825, 0x0081B, 0x00809, 0x007F0,
            0x007D1, 0x007AA, 0x0077F, 0x0074E, 0x00719, 0x006DF, 0x006A2, 0x00662,
            0x0061F, 0x005DA, 0x00594, 0x0054C, 0x00503, 0x004BA, 0x00471, 0x00428,
            0x003DF, 0x00397, 0x00350, 0x0030B, 0x002C7, 0x00285, 0x00245, 0x00207,
            0x001CB, 0x00191, 0x0015B, 0x00126, 0x000F4, 0x000C5, 0x00099, 0x0006F,
            0x00048, 0x00024, 0x00002, -0x0001C, -0x00038, -0x00052, -0x00069, -0x0007E,
            -0x00091, -0x000A2, -0x000B0, -0x000BC, -0x000C7, -0x000CF, -0x000D6, -0x000DC,
            -0x000DF, -0x000E2, -0x000E3, -0x000E3, -0x000E2, -0x000E0, -0x000DD, -0x000D9,
            0x000D5, 0x000D0, 0x000CA, 0x000C4, 0x000BE, 0x000B7, 0x000B0, 0x000A9,
            0x000A1, 0x0009A, 0x00093, 0x0008B, 0x00084, 0x0007D, 0x00075, 0x0006F,
            0x00068, 0x00061, 0x0005B, 0x00055, 0x0004F, 0x00049, 0x00044, 0x0003F,
            0x0003A, 0x00035, 0x00031, 0x0002D, 0x00029, 0x00026, 0x00023, 0x0001F,
            0x0001D, 0x0001A, 0x00018, 0x00015, 0x00013, 0x00011, 0x00010, 0x0000E,
            0x0000D, 0x0000B, 0x0000A, 0x00009, 0x00008, 0x00007, 0x00007, 0x00006,
            0x00005, 0x00005, 0x00004, 0x00004, 0x00003, 0x00003, 0x00002, 0x00002,
            0x00002, 0x00002, 0x00001, 0x00001, 0x00001, 0x00001, 0x00001, 0x00001,
        ).let { table -> FloatArray(512) { table[it].toFloat() } }
    }
}

/**
 * The audio of a classic DAB service: MPEG Layer II frames cut out of the sub-channel's logical
 * frames, decoded to PCM for [onPcm] (samples, count, sample rate; always stereo). At 48 kHz
 * a logical frame (24 ms) is one audio frame; at 24 kHz an audio frame takes two.
 */
class Mp2Stream(
    private val bitrateKbps: Int,
    private val pad: PadDecoder,
    private val onPcm: (ShortArray, Int, Int) -> Unit,
) {
    private val decoder = Mp2Decoder()
    private val pcm = ShortArray(2 * SAMPLES)
    private val frame = ByteArray(bitrateKbps * 6)
    private var half = false

    /** A CRC has matched: this is how the stream protects its frames. */
    private var crcSeen = false
    private var crcFailures = 0

    var goodFrames = 0
        private set
    var badFrames = 0
        private set

    /** Logical frames since the last good audio frame. */
    var framesWithoutSync = 0
        private set

    var description: String? = null
        private set

    fun resetSync() {
        framesWithoutSync = 0
        half = false
    }

    /** Takes one logical frame of the sub-channel: bit rate × 3 bytes. */
    fun push(logical: ByteArray) {
        val n = bitrateKbps * 3
        if (logical.size < n) return
        if (half) {
            half = false
            System.arraycopy(logical, 0, frame, n, n)
            decode(2 * n)
            return
        }
        val h = Mp2Header.parse(logical)
        if (h == null || h.bitrateKbps != bitrateKbps || (h.sampleRate != 48000 && h.sampleRate != 24000)) {
            badFrames++
            framesWithoutSync++
            return
        }
        System.arraycopy(logical, 0, frame, 0, n)
        if (h.lsf) half = true else decode(n)
    }

    private fun decode(length: Int) {
        // A stream none of whose CRCs ever matches is taken without them rather than muted.
        val result = decoder.decode(frame, length, pcm, checkCrc = crcSeen || crcFailures < CRC_PATIENCE)
        if (result != Mp2Decoder.Result.OK) {
            if (result == Mp2Decoder.Result.BAD_CRC) crcFailures++
            badFrames++
            framesWithoutSync++
            return
        }
        val h = decoder.header!!
        if (h.hasCrc && crcFailures < CRC_PATIENCE) crcSeen = true
        goodFrames++
        framesWithoutSync = 0
        description = "MP2 · ${h.sampleRate / 1000} kHz · ${if (h.stereo) "stereo" else "mono"}"
        // The frame ends with the X-PAD, the scale factor CRCs (4 with 27 sub-bands or more, else 2)
        // and the two F-PAD bytes.
        pad.pushFrame(frame, length, if (decoder.sblimit >= 27) 4 else 2)
        onPcm(pcm, 2 * SAMPLES, h.sampleRate)
    }

    private companion object {
        const val SAMPLES = 1152
        const val CRC_PATIENCE = 100
    }
}

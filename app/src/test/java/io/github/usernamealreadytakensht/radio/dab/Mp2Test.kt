package io.github.usernamealreadytakensht.radio.dab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * The files in resources/mp2 were made with ffmpeg: a few tones encoded by libtwolame with
 * error protection (the CRC that DAB requires), and the PCM that ffmpeg's own decoder gives.
 */
class Mp2Test {
    private fun resource(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/mp2/$name")) { name }.use { it.readBytes() }

    private fun frames(name: String): List<ByteArray> {
        val bytes = resource("$name.mp2")
        val size = Mp2Header.parse(bytes)!!.frameBytes
        return (0 until bytes.size / size).map { bytes.copyOfRange(it * size, (it + 1) * size) }
    }

    private fun shorts(bytes: ByteArray) = ShortArray(bytes.size / 2) {
        ((bytes[2 * it].toInt() and 0xFF) or (bytes[2 * it + 1].toInt() shl 8)).toShort()
    }

    /**
     * Largest difference between [ours] and [reference], at the frame offset where they agree
     * best. The first frame is left out: a decoder that did not see the frame before starts
     * with an empty synthesis filter.
     */
    private fun difference(ours: ShortArray, reference: ShortArray, frame: Int): Int {
        var best = Int.MAX_VALUE
        for (shift in 0..2) {
            val n = minOf(ours.size - shift * frame, reference.size)
            if (n < 4 * frame) continue
            var worst = 0
            for (k in frame until n) worst = maxOf(worst, abs(ours[shift * frame + k] - reference[k]))
            best = minOf(best, worst)
        }
        return best
    }

    private fun decodeFile(name: String, mono: Boolean): Pair<ShortArray, Mp2Decoder> {
        val decoder = Mp2Decoder()
        val pcm = ShortArray(2304)
        val out = ArrayList<Short>()
        for (f in frames(name)) {
            assertEquals(Mp2Decoder.Result.OK, decoder.decode(f, f.size, pcm))
            for (k in 0 until 2304 step if (mono) 2 else 1) out += pcm[k]
            if (mono) for (k in 0 until 1152) assertEquals(pcm[2 * k], pcm[2 * k + 1])
        }
        return out.toShortArray() to decoder
    }

    @Test
    fun decodesLikeTheReferenceDecoder() {
        // Sample for sample, but for the rounding.
        for ((name, mono) in listOf("stereo48" to false, "joint48" to false, "low48" to false, "mono24" to true)) {
            val (ours, decoder) = decodeFile(name, mono)
            val reference = shorts(resource("$name.pcm"))
            val d = difference(ours, reference, if (mono) 1152 else 2304)
            assertTrue("$name differs by $d", d <= 2)
            assertTrue(decoder.header!!.hasCrc)
        }
    }

    @Test
    fun headers() {
        val stereo = Mp2Header.parse(frames("stereo48")[0])!!
        assertEquals(listOf(false, 192, 48000, true), listOf(stereo.lsf, stereo.bitrateKbps, stereo.sampleRate, stereo.stereo))
        val mono = Mp2Header.parse(frames("mono24")[0])!!
        assertEquals(listOf(true, 64, 24000, false, 384), listOf(mono.lsf, mono.bitrateKbps, mono.sampleRate, mono.stereo, mono.frameBytes))
        assertNull(Mp2Header.parse(ByteArray(8)))
    }

    @Test
    fun damagedFrameIsRefused() {
        val decoder = Mp2Decoder()
        val pcm = ShortArray(2304)
        val frame = frames("stereo48")[3]
        // Byte 6 is in the bit allocation, which the CRC covers.
        frame[6] = (frame[6].toInt() xor 0x10).toByte()
        assertEquals(Mp2Decoder.Result.BAD_CRC, decoder.decode(frame, frame.size, pcm))
        assertEquals(Mp2Decoder.Result.OK, decoder.decode(frame, frame.size, pcm, checkCrc = false))
        frame[0] = 0
        assertEquals(Mp2Decoder.Result.BAD_HEADER, decoder.decode(frame, frame.size, pcm))
    }

    @Test
    fun uepProfilesFillTheirSubchannel() {
        for ((index, entry) in FicDecoder.UEP.withIndex()) {
            val (size, rate) = entry
            val p = Puncturing.uep(index)!!
            assertEquals("UEP $index", rate * 24, p.infoBits)
            // The standard closes the sub-channel with 0, 4 or 8 padding bits.
            assertTrue("UEP $index: ${p.codedBits} bits in $size CU", size * 64 - p.codedBits in setOf(0, 4, 8))
            assertTrue(Puncturing.uepLevel(index)!! in 1..5)
        }
        assertNull(Puncturing.uep(64))
    }

    @Test
    fun streamAt48kHz() {
        var samples = 0
        var rate = 0
        val stream = Mp2Stream(192, PadDecoder()) { _, count, r -> samples += count; rate = r }
        stream.push(ByteArray(576) { 0x55 })
        assertEquals(1, stream.framesWithoutSync)
        val all = frames("stereo48")
        for (f in all) stream.push(f)
        assertEquals(all.size, stream.goodFrames)
        assertEquals(1, stream.badFrames)
        assertEquals(0, stream.framesWithoutSync)
        assertEquals(all.size * 2304, samples)
        assertEquals(48000, rate)
        assertEquals("MP2 · 48 kHz · stereo", stream.description)
    }

    @Test
    fun streamAt24kHzFindsTheFramesInHalves() {
        val out = ByteArrayOutputStream()
        val stream = Mp2Stream(64, PadDecoder()) { pcm, count, rate ->
            assertEquals(24000, rate)
            for (k in 0 until count step 2) {
                out.write(pcm[k].toInt() and 0xFF)
                out.write(pcm[k].toInt() shr 8)
            }
        }
        val all = frames("mono24")
        // Starting in the middle of a frame.
        stream.push(all[0].copyOfRange(192, 384))
        for (f in all.drop(1)) {
            stream.push(f.copyOfRange(0, 192))
            stream.push(f.copyOfRange(192, 384))
        }
        assertEquals(all.size - 1, stream.goodFrames)
        assertEquals("MP2 · 24 kHz · mono", stream.description)
        // The same audio as the file, one frame late.
        val reference = shorts(resource("mono24.pcm"))
        assertTrue(difference(reference, shorts(out.toByteArray()), 1152) <= 2)
    }

    @Test
    fun dynamicLabelAtTheEndOfTheFrame() {
        val text = "On air: Jazz".toByteArray(Charsets.UTF_8)
        val body = byteArrayOf((0x40 or 0x20 or (text.size - 1)).toByte(), (15 shl 4).toByte()) + text
        val crc = crc16Ccitt(body, 0, body.size)
        val group = body + byteArrayOf((crc shr 8).toByte(), crc.toByte())
        // Variable-size X-PAD: one 16-byte sub-field of type 2 (start of a label), end marker.
        val xpad = byteArrayOf(((4 shl 5) or 2).toByte(), 0) + group
        check(group.size == 16)

        val pad = PadDecoder()
        val stream = Mp2Stream(192, pad) { _, _, _ -> }
        val frame = frames("stereo48")[2]
        // From the end: F-PAD (2 bytes), 4 scale factor CRCs at this bit rate, X-PAD backwards.
        val tail = xpad.reversedArray() + ByteArray(4) + byteArrayOf(0x20, 0x02)
        System.arraycopy(tail, 0, frame, frame.size - tail.size, tail.size)
        stream.push(frame)
        assertEquals(1, stream.goodFrames)
        assertEquals("On air: Jazz", pad.text)
        assertNotNull(stream.description)
    }
}

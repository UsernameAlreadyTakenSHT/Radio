package io.github.usernamealreadytakensht.radio.dab

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class MotTest {
    /** Something that starts like a PNG file. */
    private fun picture(size: Int, seed: Int = 1): ByteArray =
        byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + Random(seed).nextBytes(size - 4)

    @Test
    fun slideFromDataGroupsInAnyOrder() {
        val image = picture(3000)
        val groups = SlideTx.dataGroups(0x1234, image, 700)
        assertEquals(1 + 5, groups.size)
        val slides = ArrayList<Slide>()
        val mot = MotDecoder { slides += it }

        // First round: the body before the header, one segment damaged.
        val damaged = groups[3].copyOf().also { it[20] = (it[20] + 1).toByte() }
        for (g in listOf(groups[5], groups[2], damaged, groups[1], groups[4])) mot.pushDataGroup(g, g.size)
        assertTrue(slides.isEmpty())
        mot.pushDataGroup(groups[0], groups[0].size)
        assertTrue(slides.isEmpty())
        // Second round: the missing segment arrives; the rest is repetition.
        for (g in groups) mot.pushDataGroup(g, g.size)
        for (g in groups) mot.pushDataGroup(g, g.size)
        assertEquals(1, slides.size)
        assertArrayEquals(image, slides[0].bytes)

        // The next slide, under another identifier, as a JPEG.
        val next = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + Random(2).nextBytes(1500)
        for (g in SlideTx.dataGroups(0x1235, next, 1024, subType = 1)) mot.pushDataGroup(g, g.size)
        assertEquals(2, slides.size)
        assertArrayEquals(next, slides[1].bytes)
    }

    @Test
    fun whatIsNotAPictureIsIgnored() {
        val slides = ArrayList<Slide>()
        val mot = MotDecoder { slides += it }
        // Not an image by its content type, then an image that is neither JPEG nor PNG.
        val text = picture(500)
        val groups = listOf(SlideTx.dataGroup(3, 7, 0, true, 0, SlideTx.header(text.size, 0, contentType = 1))) +
            SlideTx.dataGroups(7, text, 200).drop(1)
        for (g in groups) mot.pushDataGroup(g, g.size)
        val odd = Random(3).nextBytes(500).also { it[0] = 0 }
        for (g in SlideTx.dataGroups(8, odd, 200)) mot.pushDataGroup(g, g.size)
        // A body shorter than the header says.
        val short = picture(600)
        val cut = listOf(SlideTx.dataGroup(3, 9, 0, true, 0, SlideTx.header(900, 3))) + SlideTx.dataGroups(9, short, 200).drop(1)
        for (g in cut) mot.pushDataGroup(g, g.size)
        // Truncated groups do not crash.
        for (n in 0 until 12) mot.pushDataGroup(ByteArray(n), n)
        assertTrue(slides.isEmpty())
    }

    @Test
    fun slideThroughTheXPad() {
        val image = picture(2500, seed = 4)
        val pad = PadDecoder()
        fun push(p: ByteArray) {
            val au = SlideTx.dse(p) + ByteArray(30) { 0x55 }
            pad.pushAu(au, 0, au.size)
        }
        val groups = SlideTx.dataGroups(0x0042, image, 512)
        for ((k, g) in groups.withIndex()) {
            // 24-byte sub-fields, some continuations without contents indicators.
            for (p in SlideTx.pads(g, 5, bare = k % 2 == 0)) push(p)
            assertEquals(k == groups.size - 1, pad.slide != null)
        }
        assertArrayEquals(image, pad.slide!!.bytes)
        assertNull(pad.text)

        // A group whose length was not announced is skipped; the picture stays.
        val other = SlideTx.dataGroups(0x0043, picture(900, seed = 5), 512)
        for (g in other) for (p in SlideTx.pads(g, 5).drop(1)) push(p)
        assertArrayEquals(image, pad.slide!!.bytes)

        // Turned off: the picture goes and the next ones are not gathered.
        pad.slideshow = false
        assertNull(pad.slide)
        for (g in other) for (p in SlideTx.pads(g, 7)) push(p)
        assertNull(pad.slide)
        // Turned on again: the same picture, which the station repeats, comes back.
        pad.slideshow = true
        for (g in groups) for (p in SlideTx.pads(g, 7)) push(p)
        assertArrayEquals(image, pad.slide!!.bytes)
        for (g in other) for (p in SlideTx.pads(g, 7)) push(p)
        assertEquals(900, pad.slide!!.bytes.size)
    }

    @Test
    fun slideshowOfADabPlusService() {
        val image = picture(1800, seed = 6)
        // The dynamic label goes out between the pieces of the picture.
        val label = SlideTx.labelPads("Now: Été indien – Joe Dassin")
        val pads = ArrayList<ByteArray>()
        for ((k, p) in SlideTx.dataGroups(0x0100, image, 600).flatMap { SlideTx.pads(it, 7) }.withIndex()) {
            if (k % 4 == 2) pads += label[(k / 4) % label.size]
            pads += p
        }
        val service = TxService(
            sid = 0xF301, label = "Images", subchannelId = 0, startCu = 0, sizeCu = 54,
            optionB = false, level = 3, config = AacConfig(dac48 = true, sbr = false, stereo = false, ps = false),
            payload = { sf, au, len ->
                val start = SlideTx.dse(pads[(sf * 6 + au) % pads.size])
                start + Random(sf * 16 + au).nextBytes(len - start.size)
            },
        )
        val out = ByteArrayOutputStream()
        DabTransmitter(0xF00F, "Ensemble Démo", listOf(service), rxVariant = 0).writeU8(out, frames = 40, offsetHz = 900.0, snrDb = 14.0)

        DabPipeline.preferredVariant = 0
        DabPipeline.variantKnown = false
        val pipeline = DabPipeline { _, _, _, _ -> }
        pipeline.selectedSid = 0xF301
        val signal = out.toByteArray()
        val pairs = 32_768
        val i = FloatArray(pairs)
        val q = FloatArray(pairs)
        var p = 0
        while (p + 2 * pairs <= signal.size) {
            for (n in 0 until pairs) {
                i[n] = ((signal[p + 2 * n].toInt() and 0xFF) - 127.5f) / 127.5f
                q[n] = ((signal[p + 2 * n + 1].toInt() and 0xFF) - 127.5f) / 127.5f
            }
            pipeline.push(i, q, pairs)
            p += 2 * pairs
        }
        assertTrue("AUs ${pipeline.goodAus}", pipeline.goodAus >= 100)
        assertNotNull("no slide after ${pipeline.goodAus} access units", pipeline.slide)
        assertArrayEquals(image, pipeline.slide!!.bytes)
        assertEquals("Now: Été indien – Joe Dassin", pipeline.text)
    }
}

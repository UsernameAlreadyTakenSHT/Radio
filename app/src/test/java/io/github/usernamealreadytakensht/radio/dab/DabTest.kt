package io.github.usernamealreadytakensht.radio.dab

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class DabTest {

    @Test
    fun reedSolomonCorrectsFiveBytes() {
        val r = Random(3)
        repeat(50) {
            val data = IntArray(110) { r.nextInt(256) }
            val cw = data + ReedSolomon.parity(data)
            val clean = cw.copyOf()
            assertTrue(ReedSolomon.correct(cw.copyOf()))
            val errors = r.nextInt(1, 6)
            val positions = (0 until 120).shuffled(r).take(errors)
            for (p in positions) cw[p] = cw[p] xor r.nextInt(1, 256)
            assertTrue(ReedSolomon.correct(cw))
            assertArrayEquals(clean, cw)
        }
    }

    @Test
    fun reedSolomonRefusesTooManyErrors() {
        val r = Random(4)
        var refused = 0
        repeat(50) {
            val data = IntArray(110) { r.nextInt(256) }
            val cw = data + ReedSolomon.parity(data)
            for (p in (0 until 120).shuffled(r).take(8)) cw[p] = cw[p] xor r.nextInt(1, 256)
            if (!ReedSolomon.correct(cw)) refused++
        }
        assertTrue("refused $refused", refused > 40)
    }

    @Test
    fun eepProfilesFillTheirSubchannel() {
        for (n in 1..12) {
            for ((level, unit) in listOf(1 to 12, 2 to 8, 3 to 6, 4 to 4)) {
                val p = Puncturing.eep(false, level, unit * n)!!
                assertEquals("${level}-A n=$n", unit * n * 64, p.codedBits)
                assertEquals(8 * n * 24, p.infoBits)
            }
            for ((level, unit) in listOf(1 to 27, 2 to 21, 3 to 18, 4 to 15)) {
                val p = Puncturing.eep(true, level, unit * n)!!
                assertEquals("${level}-B n=$n", unit * n * 64, p.codedBits)
                assertEquals(32 * n * 24, p.infoBits)
            }
        }
        assertEquals(2304, Puncturing.FIC.codedBits)
        assertEquals(768, Puncturing.FIC.infoBits)
    }

    @Test
    fun viterbiCorrectsNoise() {
        val r = Random(5)
        val bits = BooleanArray(768) { r.nextBoolean() }
        val coded = Puncturing.FIC.puncture(ConvCode.encode(bits))
        val soft = ByteArray(coded.size) {
            val v = (if (coded[it]) -40 else 40) + (r.nextDouble() - 0.5) * 120
            v.toInt().coerceIn(-127, 127).toByte()
        }
        val decoded = ConvCode.decode(Puncturing.FIC.depuncture(soft, 0), 768)
        assertArrayEquals(bits, decoded)
    }

    @Test
    fun frequencyInterleavingIsAPermutation() {
        val ks = ModeI.carrierOf.toSet()
        assertEquals(ModeI.CARRIERS, ks.size)
        assertTrue(ks.all { it in -768..768 && it != 0 })
    }

    @Test
    fun audioSpecificConfig() {
        // AAC-LC 48 kHz mono, 960 samples: 00010 0011 0001 1 0 0 → 0x11 0x8C.
        assertArrayEquals(byteArrayOf(0x11, 0x8C.toByte()), AacConfig(dac48 = true, sbr = false, stereo = false, ps = false).audioSpecificConfig())
        assertEquals(4, AacConfig(dac48 = true, sbr = true, stereo = false, ps = true).audioSpecificConfig().size)
    }

    private fun services(): List<TxService> = listOf(
        TxService(
            sid = 0xF201, label = "Fréquence Test", subchannelId = 0, startCu = 0, sizeCu = 54,
            optionB = false, level = 3, config = AacConfig(dac48 = true, sbr = false, stereo = false, ps = false),
            payload = { sf, au, len -> Random(sf * 16 + au).nextBytes(len) },
        ),
        TxService(
            sid = 0xF202, label = "Radio Deux", subchannelId = 1, startCu = 54, sizeCu = 64,
            optionB = false, level = 2, config = AacConfig(dac48 = true, sbr = true, stereo = false, ps = true),
            payload = { sf, au, len -> Random(1000 + sf * 16 + au).nextBytes(len) },
        ),
    )

    private fun receive(signal: ByteArray, pipeline: DabPipeline) {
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
    }

    @Test
    fun decodesClassicDabService() {
        val bytes = requireNotNull(javaClass.getResourceAsStream("/mp2/stereo48.mp2")).use { it.readBytes() }
        val frames = (0 until bytes.size / 576).map { bytes.copyOfRange(it * 576, (it + 1) * 576) }
        // 192 kbit/s, UEP level 3: table index 45, 140 capacity units, announced in short form.
        val classic = TxService(
            sid = 0xF203, label = "Classic", subchannelId = 2, startCu = 118, sizeCu = 140,
            optionB = false, level = 3, config = AacConfig(dac48 = true, sbr = false, stereo = true, ps = false),
            payload = { _, _, len -> ByteArray(len) },
            uepIndex = 45, rawFrame = { frames[it % frames.size] },
        )
        val transmitter = DabTransmitter(0xF00F, "Ensemble Démo", services() + classic, rxVariant = 0)
        val out = ByteArrayOutputStream()
        transmitter.writeU8(out, frames = 40, offsetHz = -1700.0, snrDb = 12.0)

        var samples = 0
        var rate = 0
        var peak = 0
        DabPipeline.preferredVariant = 0
        DabPipeline.variantKnown = false
        val pipeline = DabPipeline(onPcm = { pcm, count, r ->
            samples += count
            rate = r
            for (k in 0 until count) peak = maxOf(peak, kotlin.math.abs(pcm[k].toInt()))
        }) { _, _, _, _ -> error("not a DAB+ service") }
        pipeline.selectedSid = 0xF203
        receive(out.toByteArray(), pipeline)

        val e = pipeline.fic.snapshot()
        val service = e.services.first { it.sid == 0xF203 }
        assertEquals("Classic", service.label)
        assertFalse(service.dabPlus)
        assertTrue(e.services.filter { it.sid != 0xF203 }.all { it.dabPlus })
        val sub = e.subchannels[2]!!
        assertEquals(listOf(118, 140, 192, "UEP 3"), listOf(sub.startCu, sub.sizeCu, sub.bitrateKbps, sub.protection))

        assertTrue("frames ${pipeline.goodAus}, bad ${pipeline.badAus}", pipeline.goodAus >= 100)
        assertFalse(pipeline.badAus > pipeline.goodAus / 10)
        assertEquals(pipeline.goodAus * 2304, samples)
        assertEquals(48000, rate)
        // The tones of the file come out at their level, about 0.65 of full scale.
        assertTrue("peak $peak", peak in 15_000..26_000)
        assertEquals("MP2 · 48 kHz · stereo", pipeline.audioDescription)
    }

    /**
     * At the edge of what can be synchronised on, a frame is found by its null symbol and
     * then refused for its level: the demodulator must move on, not look at it for ever.
     */
    @Test(timeout = 240_000)
    fun aSignalAtTheEdgeOfSyncDoesNotHangTheReceiver() {
        var snr = -1.0
        while (snr <= 5.0) {
            val out = ByteArrayOutputStream()
            DabTransmitter(0xF00F, "Ensemble Démo", services(), rxVariant = 0).writeU8(out, frames = 8, offsetHz = 800.0, snrDb = snr)
            receive(out.toByteArray(), DabPipeline { _, _, _, _ -> })
            snr += 0.25
        }
    }

    /**
     * A real key adds a constant to its samples: a spike in the middle of the spectrum, where
     * the ensemble has its one unused carrier. It must not be taken for a carrier, which
     * would put the receiver one carrier (1 kHz) beside the ensemble: synchronised, and deaf.
     */
    @Test
    fun theConstantAKeyAddsDoesNotPullTheFrequencyOff() {
        for (offsetHz in listOf(0.0, 300.0, -400.0, 2300.0)) {
            val out = ByteArrayOutputStream()
            DabTransmitter(0xF00F, "Ensemble Démo", services(), rxVariant = 0).writeU8(out, frames = 24, offsetHz = offsetHz, snrDb = 10.0)
            val signal = out.toByteArray()
            for (n in signal.indices) signal[n] = ((signal[n].toInt() and 0xFF) + (if (n % 2 == 0) 14 else -9)).coerceIn(0, 255).toByte()
            val pipeline = DabPipeline { _, _, _, _ -> }
            receive(signal, pipeline)
            val fic = pipeline.fic
            assertTrue("offset $offsetHz: FIB ${fic.goodFibs}/${fic.totalFibs}", fic.totalFibs > 0 && fic.goodFibs * 10 > fic.totalFibs * 9)
            assertEquals("Ensemble Démo", fic.snapshot().label)
        }
    }

    @Test
    fun decodesSyntheticEnsemble() {
        for (variant in SubchannelDecoder.DELAYS.indices) {
            val tx = services()
            val transmitter = DabTransmitter(0xF00F, "Ensemble Démo", tx, rxVariant = variant)
            val out = ByteArrayOutputStream()
            transmitter.writeU8(out, frames = 40, offsetHz = 2300.0, snrDb = 12.0)

            val received = ArrayList<ByteArray>()
            DabPipeline.preferredVariant = 0
            DabPipeline.variantKnown = false
            val pipeline = DabPipeline { _, buf, off, len -> received += buf.copyOfRange(off, off + len) }
            pipeline.selectedSid = 0xF201
            receive(out.toByteArray(), pipeline)

            assertTrue("frames ${pipeline.frames}", pipeline.frames >= 35)
            val e = pipeline.fic.snapshot()
            assertEquals("Ensemble Démo", e.label)
            assertEquals(listOf("Fréquence Test", "Radio Deux"), e.services.map { it.label })
            assertTrue(e.services.all { it.dabPlus })
            val sub = e.subchannels[1]
            assertNotNull(sub)
            assertEquals(64, sub!!.bitrateKbps)
            assertTrue("FIB ${pipeline.fic.goodFibs}/${pipeline.fic.totalFibs}", pipeline.fic.goodFibs * 10 > pipeline.fic.totalFibs * 9)

            // Variants 0 and 2 differ on 1 bit in 16: either decodes the other's signal.
            if (variant == 1) assertEquals("variant", 1, DabPipeline.preferredVariant)
            assertTrue("AUs ${received.size}, bad ${pipeline.badAus}", received.size >= 30)
            val sent = tx[0].sent.map { it.toList() }.toSet()
            assertTrue(received.all { it.toList() in sent })
            assertFalse(pipeline.badAus > received.size / 10)
            assertEquals(AacConfig(dac48 = true, sbr = false, stereo = false, ps = false), pipeline.audioConfig)
        }
    }
}

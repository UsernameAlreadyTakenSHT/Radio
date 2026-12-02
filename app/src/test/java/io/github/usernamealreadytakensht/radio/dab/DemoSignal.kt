package io.github.usernamealreadytakensht.radio.dab

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

/**
 * Writes a demo ensemble as rtl_tcp bytes, for tools/fake_rtl_tcp.py:
 *   DAB_DEMO_IQ=dab-demo.iq gradlew testDebugUnitTest --tests "*DemoSignal*"
 * Three DAB+ stations, whose audio is valid AAC-LC silence so that the platform decoder accepts
 * it, and one classic DAB station playing the tones of the MPEG Layer II test file. The first
 * station sends a slideshow picture and a dynamic label.
 */
class DemoSignal {

    /** An AAC-LC raw_data_block of [length] bytes: a silent mono channel, then fill. */
    private fun silentAu(length: Int): ByteArray {
        val w = BitWriter()
        w.put(0, 3) // ID_SCE
        w.put(0, 4) // element_instance_tag
        w.put(100, 8) // global_gain
        w.put(0, 1) // ics_reserved_bit
        w.put(0, 2) // ONLY_LONG_SEQUENCE
        w.put(0, 1) // window_shape
        w.put(0, 6) // max_sfb: no bands, all silent
        w.put(0, 1) // predictor_data_present
        w.put(0, 1) // pulse_data_present
        w.put(0, 1) // tns_data_present
        w.put(0, 1) // gain_control_data_present
        val fill = length - 6
        w.put(6, 3) // ID_FIL
        w.put(15, 4) // count 15: the byte count is 14 + esc_count
        w.put(fill - 14, 8)
        w.put(0, 4) // EXT_FILL
        w.put(0, 4)
        repeat(fill - 1) { w.put(0xA5, 8) }
        w.put(7, 3) // ID_END
        val bytes = w.bytes()
        check(bytes.size == length) { "${bytes.size} != $length" }
        return bytes
    }

    /** A 320×240 slide of flat shapes, which PNG keeps small: a sun over hills, with level bars. */
    private fun slide(): ByteArray {
        val image = BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = Color(0xFF, 0xB3, 0x00)
        g.fillRect(0, 0, 320, 240)
        g.color = Color(0xFF, 0xE0, 0x82)
        g.fillOval(190, 30, 90, 90)
        g.color = Color(0x26, 0x32, 0x38)
        g.fillOval(-80, 150, 300, 200)
        g.fillOval(140, 180, 260, 160)
        g.color = Color(0x37, 0x47, 0x4F)
        for ((k, h) in intArrayOf(40, 70, 55, 95, 60, 30).withIndex()) g.fillRect(30 + k * 22, 140 - h, 14, h)
        g.dispose()
        val out = ByteArrayOutputStream()
        ImageIO.write(image, "png", out)
        return out.toByteArray()
    }

    @Test
    fun write() {
        val path = System.getenv("DAB_DEMO_IQ")
        assumeTrue(path != null)
        val lc = AacConfig(dac48 = true, sbr = false, stereo = false, ps = false)
        val mp2 = requireNotNull(javaClass.getResourceAsStream("/mp2/stereo48.mp2")).use { it.readBytes() }
        val frames = (0 until mp2.size / 576).map { mp2.copyOfRange(it * 576, (it + 1) * 576) }
        // The picture goes out in 48-byte X-PAD fields, one per access unit, and must fit in
        // the 294 whole access units of the file, which the fake server plays in a loop.
        // The label slips in between, a segment every tenth access unit.
        val picture = SlideTx.dataGroups(0x0001, slide(), 1000).flatMap { SlideTx.pads(it, 7) }
        val label = SlideTx.labelPads("Sunrise – The Demo Orchestra")
        val pads = ArrayList<ByteArray>()
        for ((k, p) in picture.withIndex()) {
            if (k % 10 == 5) pads += label[(k / 10) % label.size]
            pads += p
        }
        check(pads.size <= 294) { "slide too large: ${pads.size} access units" }
        val services = listOf(
            TxService(0xF101, "Démo Musique", 0, 0, 54, false, 3, lc, { sf, au, len ->
                val start = SlideTx.dse(pads[(sf * 6 + au) % pads.size])
                start + silentAu(len - start.size)
            }),
            TxService(0xF102, "Démo Info", 1, 54, 48, false, 3, lc, { _, _, len -> silentAu(len) }),
            TxService(0xF103, "Radio Française", 2, 102, 72, false, 3, lc, { _, _, len -> silentAu(len) }),
            // 192 kbit/s, UEP level 3 (table index 45, 140 capacity units).
            TxService(0xF104, "Démo Classique", 3, 174, 140, false, 3, lc, { _, _, len -> ByteArray(len) }, 45, { frames[it % frames.size] }),
        )
        val tx = DabTransmitter(0xF00D, "Ensemble Démo", services, rxVariant = 0)
        BufferedOutputStream(File(path!!).outputStream(), 1 shl 20).use {
            tx.writeU8(it, frames = 62, offsetHz = 800.0, snrDb = 20.0, leadSamples = 0)
        }
    }
}

package io.github.usernamealreadytakensht.radio.dab

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedOutputStream
import java.io.File

/**
 * Writes a demo ensemble as rtl_tcp bytes, for tools/fake_rtl_tcp.py:
 *   DAB_DEMO_IQ=dab-demo.iq gradlew testDebugUnitTest --tests "*DemoSignal*"
 * Three DAB+ stations, whose audio is valid AAC-LC silence so that the platform decoder accepts
 * it, and one classic DAB station playing the tones of the MPEG Layer II test file.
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

    @Test
    fun write() {
        val path = System.getenv("DAB_DEMO_IQ")
        assumeTrue(path != null)
        val lc = AacConfig(dac48 = true, sbr = false, stereo = false, ps = false)
        val mp2 = requireNotNull(javaClass.getResourceAsStream("/mp2/stereo48.mp2")).use { it.readBytes() }
        val frames = (0 until mp2.size / 576).map { mp2.copyOfRange(it * 576, (it + 1) * 576) }
        val services = listOf(
            TxService(0xF101, "Démo Musique", 0, 0, 54, false, 3, lc, { _, _, len -> silentAu(len) }),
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

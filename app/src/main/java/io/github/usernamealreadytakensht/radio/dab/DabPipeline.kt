package io.github.usernamealreadytakensht.radio.dab

/**
 * The whole DAB+ receive chain on a 2.048 MS/s stream: OFDM → FIC (ensemble description) and,
 * for the [selectedSid] service, MSC sub-channel → superframes → AAC access units, handed to
 * [onAu]. Not thread-safe: one thread pushes samples; [selectedSid] may change from any thread.
 */
class DabPipeline(private val onAu: (AacConfig, ByteArray, Int, Int) -> Unit) {
    val fic = FicDecoder()
    private val demod = OfdmDemodulator(::onFrame)

    @Volatile var selectedSid: Int? = null

    private var decoder: SubchannelDecoder? = null
    private var superframes: SuperframeDecoder? = null
    private var pad: PadDecoder? = null
    private var decoderSid: Int? = null

    var frames = 0
        private set

    val synced get() = demod.synced
    val snrDb get() = demod.snrDb
    val subchannel get() = decoder?.subchannel
    val audioConfig get() = superframes?.config

    /** The service's dynamic label: title, artist, programme. */
    val text get() = pad?.text
    val goodAus get() = superframes?.goodAus ?: 0
    val badAus get() = superframes?.badAus ?: 0

    fun push(i: FloatArray, q: FloatArray, count: Int) = demod.push(i, q, count)

    /** After retuning: forget the signal and the ensemble. */
    fun reset() {
        demod.reset()
        fic.clear()
        decoder = null
        superframes = null
        pad = null
        decoderSid = null
    }

    private fun onFrame(soft: ByteArray) {
        frames++
        fic.processFrame(soft, 0)
        val sid = selectedSid
        if (sid != decoderSid) {
            decoder = null
            superframes = null
            pad = null
            decoderSid = null
        }
        if (sid == null) return
        if (decoder == null) {
            val sub = fic.subchannelOf(sid) ?: return
            if (sub.puncturing == null) return
            decoder = SubchannelDecoder(sub, preferredVariant)
            val label = PadDecoder().also { pad = it }
            superframes = SuperframeDecoder(sub.bitrateKbps) { cfg, buf, off, len ->
                label.pushAu(buf, off, len)
                onAu(cfg, buf, off, len)
            }
            decoderSid = sid
        }
        val dec = decoder!!
        val sf = superframes!!
        for (cif in 0 until 4) {
            val frame = dec.process(soft, FicDecoder.FIC_SOFT_BITS + cif * ModeI.CIF_BITS) ?: continue
            sf.push(frame)
            if (sf.framesWithoutSync == 0 && sf.goodAus > 0) {
                preferredVariant = dec.variant
                variantKnown = true
            } else if (!variantKnown && sf.framesWithoutSync > 24) {
                dec.switchVariant((dec.variant + 1) % SubchannelDecoder.DELAYS.size)
                sf.resetSync()
            }
        }
    }

    companion object {
        /** The time-interleaving variant that last gave good superframes. */
        @Volatile var preferredVariant = 0

        /**
         * Set once a variant has given audio. The variant belongs to the standard, not to a
         * station: from then on a dropout is only a dropout, and trying the others again
         * would add a couple of seconds of silence to it.
         */
        @Volatile var variantKnown = false
    }
}

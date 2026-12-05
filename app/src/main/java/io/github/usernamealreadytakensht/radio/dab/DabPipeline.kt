package io.github.usernamealreadytakensht.radio.dab

/**
 * The whole DAB receive chain on a 2.048 MS/s stream: OFDM → FIC (ensemble description) and,
 * for the [selectedSid] service, its MSC sub-channel, then either of two kinds of audio.
 * DAB+: superframes → AAC access units, handed to [onAu]. Classic DAB: MPEG Layer II frames,
 * decoded here and handed to [onPcm] (samples, count, sample rate; stereo).
 * Not thread-safe: one thread pushes samples; [selectedSid] may change from any thread.
 */
class DabPipeline(
    private val onPcm: (ShortArray, Int, Int) -> Unit = { _, _, _ -> },
    private val onAu: (AacConfig, ByteArray, Int, Int) -> Unit,
) {
    val fic = FicDecoder()
    private val demod = OfdmDemodulator(::onFrame)

    @Volatile var selectedSid: Int? = null

    private var decoder: SubchannelDecoder? = null
    private var superframes: SuperframeDecoder? = null
    private var mp2: Mp2Stream? = null
    private var pad: PadDecoder? = null
    private var decoderSid: Int? = null

    var frames = 0
        private set

    /** Frames in a row of which no block of the ensemble's description was read. */
    private var deafFrames = 0

    val synced get() = demod.synced
    val snrDb get() = demod.snrDb
    val subchannel get() = decoder?.subchannel
    val audioConfig get() = superframes?.config

    /** Codec, sample rate and channels of the audio being decoded. */
    val audioDescription get() = superframes?.config?.description ?: mp2?.description

    /** The service's dynamic label: title, artist, programme. */
    val text get() = pad?.text

    /** The last picture of the service's slideshow. */
    val slide get() = pad?.slide

    /** Whether slideshow pictures are gathered; may change from any thread. */
    @Volatile var slideshow = true
        set(value) {
            field = value
            pad?.slideshow = value
        }

    /** Audio frames (AAC access units or MPEG frames) with a good and with a bad check. */
    val goodAus get() = superframes?.goodAus ?: mp2?.goodFrames ?: 0
    val badAus get() = superframes?.badAus ?: mp2?.badFrames ?: 0

    fun push(i: FloatArray, q: FloatArray, count: Int) = demod.push(i, q, count)

    /** After retuning: forget the signal and the ensemble. */
    fun reset() {
        deafFrames = 0
        demod.reset()
        fic.clear()
        decoder = null
        superframes = null
        mp2 = null
        pad = null
        decoderSid = null
    }

    private fun onFrame(soft: ByteArray) {
        frames++
        val read = fic.goodFibs
        fic.processFrame(soft, 0)
        // Synchronised and deaf for a second: the frequency may be a carrier off.
        if (fic.goodFibs != read) {
            deafFrames = 0
        } else if (++deafFrames >= DEAF_FRAMES) {
            deafFrames = 0
            demod.recheckFrequency()
        }
        val sid = selectedSid
        if (sid != decoderSid) {
            decoder = null
            superframes = null
            mp2 = null
            pad = null
            decoderSid = null
        }
        if (sid == null) return
        if (decoder == null) {
            val sub = fic.subchannelOf(sid) ?: return
            if (sub.puncturing == null) return
            val plus = fic.isDabPlus(sid) ?: return
            decoder = SubchannelDecoder(sub, preferredVariant)
            val label = PadDecoder().also {
                it.slideshow = slideshow
                pad = it
            }
            if (plus) {
                superframes = SuperframeDecoder(sub.bitrateKbps) { cfg, buf, off, len ->
                    label.pushAu(buf, off, len)
                    onAu(cfg, buf, off, len)
                }
            } else {
                mp2 = Mp2Stream(sub.bitrateKbps, label, onPcm)
            }
            decoderSid = sid
        }
        val dec = decoder!!
        val sf = superframes
        val layer2 = mp2
        for (cif in 0 until 4) {
            val frame = dec.process(soft, FicDecoder.FIC_SOFT_BITS + cif * ModeI.CIF_BITS) ?: continue
            val locked: Boolean
            val lost: Boolean
            if (sf != null) {
                sf.push(frame)
                locked = sf.framesWithoutSync == 0 && sf.goodAus > 0
                lost = sf.framesWithoutSync > 24
            } else if (layer2 != null) {
                layer2.push(frame)
                locked = layer2.framesWithoutSync == 0 && layer2.goodFrames > 0
                lost = layer2.framesWithoutSync > 24
            } else {
                return
            }
            if (locked) {
                preferredVariant = dec.variant
                variantKnown = true
            } else if (!variantKnown && lost) {
                dec.switchVariant((dec.variant + 1) % SubchannelDecoder.DELAYS.size)
                sf?.resetSync()
                layer2?.resetSync()
            }
        }
    }

    companion object {
        /** About a second of frames. */
        private const val DEAF_FRAMES = 10

        /** The time-interleaving variant that last gave good audio. */
        @Volatile var preferredVariant = 0

        /**
         * Set once a variant has given audio. The variant belongs to the standard, not to a
         * station: from then on a dropout is only a dropout, and trying the others again
         * would add a couple of seconds of silence to it.
         */
        @Volatile var variantKnown = false
    }
}

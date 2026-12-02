package io.github.usernamealreadytakensht.radio.dab

/**
 * One sub-channel of the Main Service Channel: cuts its capacity units out of each CIF, undoes
 * the time interleaving over 16 CIFs, the puncturing, the convolutional code and the energy
 * dispersal. Each CIF then gives one logical frame of bitrate × 3 bytes.
 *
 * The receivers we know of disagree on the direction of the interleaving delays, so the
 * decoder can try several [variant]s; the DAB+ layer, whose firecode only matches when the
 * bits are in the right place, picks the one that works (see [DabPipeline]).
 */
class SubchannelDecoder(val subchannel: Subchannel, variant: Int) {
    private val bits = subchannel.sizeCu * 64
    private val puncturing = requireNotNull(subchannel.puncturing)
    private val ring = Array(RING) { ByteArray(bits) }
    private var newest = 0
    private var filled = 0
    private val frame = ByteArray(bits)

    var variant = variant
        private set

    fun switchVariant(v: Int) {
        variant = v
        filled = 0
    }

    /** Takes the CIF at [from] in [soft]; returns a logical frame once 16 CIFs are buffered. */
    fun process(soft: ByteArray, from: Int): ByteArray? {
        newest = (newest + 1) % RING
        System.arraycopy(soft, from + subchannel.startCu * 64, ring[newest], 0, bits)
        if (filled < RING) {
            filled++
            return null
        }
        val delays = DELAYS[variant]
        for (i in 0 until bits) frame[i] = ring[(newest - delays[i and 15] + RING) % RING][i]
        val info = ConvCode.decode(puncturing.depuncture(frame, 0), puncturing.infoBits)
        return descrambleToBytes(info, puncturing.infoBits)
    }

    companion object {
        private const val RING = 17
        val MAP = intArrayOf(0, 8, 4, 12, 2, 10, 6, 14, 1, 9, 5, 13, 3, 11, 7, 15)

        /**
         * Receive delay, in CIFs, of bit i of a logical frame, by i mod 16. The first is what
         * dab-cmdline does; the third differs from it on 1 bit in 16 only, which the
         * convolutional code mostly absorbs, at the cost of margin.
         */
        val DELAYS = arrayOf(
            IntArray(16) { if (MAP[it] == 0) 16 else MAP[it] },
            IntArray(16) { 15 - MAP[it] },
            IntArray(16) { MAP[it] },
        )
    }
}

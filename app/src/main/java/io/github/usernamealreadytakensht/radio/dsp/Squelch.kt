package io.github.usernamealreadytakensht.radio.dsp

/**
 * Mutes the sound while the signal is under [thresholdDb]: no hiss between two stations.
 * It opens at once when the level reaches the threshold, and closes only after the level
 * stayed [hysteresisDb] under it for [holdBlocks] blocks, so that a fading station is not
 * chopped. The sound fades over one block either way, without a click.
 */
class Squelch(private val holdBlocks: Int = 10, private val hysteresisDb: Float = 3f) {
    /** Null: no squelch, the sound always passes. */
    @Volatile var thresholdDb: Float? = null

    var open = true
        private set
    private var below = 0
    private var gain = 1f

    /** Applies the gate to [frames] stereo frames of [out], given the level of this block. */
    fun apply(levelDb: Float, out: FloatArray, frames: Int) {
        val t = thresholdDb
        when {
            t == null || levelDb >= t -> {
                open = true
                below = 0
            }
            levelDb < t - hysteresisDb -> if (++below >= holdBlocks) open = false
        }
        val target = if (open) 1f else 0f
        if (gain == target) {
            if (target == 0f) out.fill(0f, 0, 2 * frames)
            return
        }
        if (frames > 0) {
            val step = (target - gain) / frames
            for (k in 0 until frames) {
                val g = gain + step * (k + 1)
                out[2 * k] *= g
                out[2 * k + 1] *= g
            }
        }
        gain = target
    }
}

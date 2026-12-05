package io.github.usernamealreadytakensht.radio.dab

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/** A 16-bit media track for DAB audio, started. */
fun newDabTrack(rate: Int, channels: Int): AudioTrack {
    val mask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
    val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
    return AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(mask)
                .build(),
        )
        // About half a second: DAB delivers audio in bursts of 96 or 120 ms.
        .setBufferSizeInBytes(maxOf(min * 4, rate * channels))
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()
        .also { it.play() }
}

/**
 * The key's clock and the phone's are not the same one: when the phone plays a little
 * faster than the key delivers, the sound waiting in [track] melts away over an hour or so,
 * and from then on every hiccup is heard. Each time the track has run dry, [restore] puts a
 * moment of silence in before the sound, which gives that margin back.
 */
class AudioMargin(private val track: AudioTrack, float: Boolean = false) {
    private var seen = track.underrunCount
    private val frames = track.sampleRate * MARGIN_MS / 1000 * track.channelCount
    private val floats = if (float) FloatArray(frames) else null
    private val shorts = if (float) null else ShortArray(frames)

    /** To call before writing sound. */
    fun restore() {
        val now = track.underrunCount
        if (now == seen) return
        seen = now
        if (floats != null) {
            track.write(floats, 0, floats.size, AudioTrack.WRITE_BLOCKING)
        } else if (shorts != null) {
            track.write(shorts, 0, shorts.size)
        }
    }

    private companion object {
        const val MARGIN_MS = 120
    }
}

/** Plays the stereo PCM of a classic DAB (MP2) service. */
class PcmPlayer(val rate: Int) {
    private val track = newDabTrack(rate, 2)
    private val margin = AudioMargin(track)

    fun write(samples: ShortArray, count: Int) {
        margin.restore()
        track.write(samples, 0, count)
    }

    fun release() {
        track.run {
            pause()
            flush()
            release()
        }
    }
}

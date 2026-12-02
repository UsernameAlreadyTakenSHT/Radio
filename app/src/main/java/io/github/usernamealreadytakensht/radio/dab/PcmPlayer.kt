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

/** Plays the stereo PCM of a classic DAB (MP2) service. */
class PcmPlayer(val rate: Int) {
    private val track = newDabTrack(rate, 2)

    fun write(samples: ShortArray, count: Int) {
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

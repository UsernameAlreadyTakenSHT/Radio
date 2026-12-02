package io.github.usernamealreadytakensht.radio.dab

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer

/** Decodes DAB+ access units with the platform AAC decoder and plays them. */
class AacPlayer(val config: AacConfig) {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val info = MediaCodec.BufferInfo()
    private var track: AudioTrack? = null
    private var pts = 0L

    /** The decoder gave up: it stays unusable, the receiver replaces this player. */
    var failed = false
        private set

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, config.outputRate, config.outputChannels)
        format.setByteBuffer("csd-0", ByteBuffer.wrap(config.audioSpecificConfig()))
        format.setInteger(MediaFormat.KEY_IS_ADTS, 0)
        codec.configure(format, null, null, 0)
        codec.start()
    }

    fun decode(data: ByteArray, from: Int, length: Int) {
        try {
            val index = codec.dequeueInputBuffer(50_000)
            if (index >= 0) {
                val buf = codec.getInputBuffer(index)!!
                buf.clear()
                buf.put(data, from, length)
                codec.queueInputBuffer(index, 0, length, pts, 0)
                pts += config.auMicros
            }
            drain()
        } catch (e: IllegalStateException) {
            failed = true
        }
    }

    private fun drain() {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            when {
                index >= 0 -> {
                    val out = codec.getOutputBuffer(index)
                    if (out != null && info.size > 0) {
                        val t = track ?: newTrack(codec.outputFormat).also { track = it }
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        t.write(out, info.size, AudioTrack.WRITE_BLOCKING)
                    }
                    codec.releaseOutputBuffer(index, false)
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track?.release()
                    track = newTrack(codec.outputFormat)
                }
                else -> return
            }
        }
    }

    private fun newTrack(format: MediaFormat): AudioTrack {
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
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
            // About half a second: DAB+ delivers audio in 120 ms bursts.
            .setBufferSizeInBytes(maxOf(min * 4, rate * channels))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also { it.play() }
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release()
        track?.run {
            pause()
            flush()
            release()
        }
        track = null
    }
}

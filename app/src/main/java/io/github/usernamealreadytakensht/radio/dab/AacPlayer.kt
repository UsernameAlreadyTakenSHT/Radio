package io.github.usernamealreadytakensht.radio.dab

import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer

/**
 * Decodes DAB+ access units with the platform AAC decoder and plays them. With [drc], the
 * decoder evens out loud and quiet passages as the station's data asks, which is Android's
 * usual way; without, the sound keeps its full dynamic range.
 */
class AacPlayer(val config: AacConfig, val drc: Boolean = true) {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val info = MediaCodec.BufferInfo()
    private var track: AudioTrack? = null
    private var margin: AudioMargin? = null
    private var pts = 0L

    /** The decoder gave up: it stays unusable, the receiver replaces this player. */
    var failed = false
        private set

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, config.outputRate, config.outputChannels)
        format.setByteBuffer("csd-0", ByteBuffer.wrap(config.audioSpecificConfig()))
        format.setInteger(MediaFormat.KEY_IS_ADTS, 0)
        if (!drc) {
            format.setInteger(MediaFormat.KEY_AAC_DRC_ATTENUATION_FACTOR, 0)
            format.setInteger(MediaFormat.KEY_AAC_DRC_BOOST_FACTOR, 0)
            format.setInteger(MediaFormat.KEY_AAC_DRC_HEAVY_COMPRESSION, 0)
        }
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
                        margin?.restore()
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
        return newDabTrack(rate, channels).also { margin = AudioMargin(it) }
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

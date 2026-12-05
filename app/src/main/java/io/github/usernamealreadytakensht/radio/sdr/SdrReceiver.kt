package io.github.usernamealreadytakensht.radio.sdr

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import io.github.usernamealreadytakensht.radio.DIRECT_SAMPLING_UNDER_HZ
import io.github.usernamealreadytakensht.radio.Demod
import io.github.usernamealreadytakensht.radio.Region
import io.github.usernamealreadytakensht.radio.dab.AudioMargin
import io.github.usernamealreadytakensht.radio.dsp.AUDIO_RATE
import io.github.usernamealreadytakensht.radio.dsp.AmChain
import io.github.usernamealreadytakensht.radio.dsp.FmChain
import io.github.usernamealreadytakensht.radio.dsp.IQ_RATE
import io.github.usernamealreadytakensht.radio.dsp.NfmChain
import io.github.usernamealreadytakensht.radio.dsp.RdsInfo
import io.github.usernamealreadytakensht.radio.dsp.Squelch
import io.github.usernamealreadytakensht.radio.dsp.SsbChain
import io.github.usernamealreadytakensht.radio.dsp.convertShiftQuarter
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** The two tabs fed by this receiver: FM broadcast, and AM, which "More bands" widens. */
enum class SdrMode { FM, AM }

/** Gain in tenths of dB; null lets the tuner choose. */
data class Gain(val tenthsDb: Int?)

/**
 * Reads I/Q from an rtl_tcp server on its own thread, demodulates and plays the audio.
 * Frequency and gain changes are queued and applied by that thread, between two blocks.
 */
class SdrReceiver(private val listener: Listener) {
    interface Listener {
        fun onConnected(tuner: String)
        /** [frequencyHz]: the station the level was measured on. */
        fun onSignal(db: Float, stereo: Boolean, rds: RdsInfo?, frequencyHz: Long)
        fun onStopped(error: String?)
    }

    private class Session(
        val host: String,
        val port: Int,
        val mode: SdrMode,
        val directSampling: Boolean,
        val amBandwidthHz: Double,
        val biasTee: Boolean,
        @Volatile var rds: Boolean,
        frequencyHz: Long,
        gain: Gain,
        ppm: Int,
        @Volatile var mono: Boolean,
        @Volatile var squelchDb: Float?,
        val demod: Demod,
    ) {
        @Volatile var active = true
        @Volatile var muted = false
        @Volatile var client: RtlTcpClient? = null
        val pendingFrequency = AtomicLong(frequencyHz)
        val pendingGain = AtomicReference<Gain?>(gain)
        val pendingBiasTee = AtomicReference<Boolean?>(null)

        /** Always sent once: an rtl_tcp server keeps the correction of its previous client. */
        val pendingPpm = AtomicReference<Int?>(ppm)
    }

    @Volatile private var session: Session? = null

    val running get() = session != null

    fun start(
        host: String,
        port: Int,
        mode: SdrMode,
        frequencyHz: Long,
        gain: Gain,
        directSampling: Boolean,
        amBandwidthHz: Double,
        biasTee: Boolean,
        rds: Boolean,
        ppm: Int,
        mono: Boolean = false,
        squelchDb: Float? = null,
        demod: Demod = Demod.AM,
    ) = synchronized(lock) {
        stop()
        val s = Session(host, port, mode, directSampling, amBandwidthHz, biasTee, rds, frequencyHz, gain, ppm, mono, squelchDb, demod)
        session = s
        Thread({ run(s) }, "sdr-$mode").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
        Unit
    }

    fun tune(frequencyHz: Long) {
        session?.pendingFrequency?.set(frequencyHz)
    }

    fun setGain(gain: Gain) {
        session?.pendingGain?.set(gain)
    }

    /** Silence while a scan hops through the band. */
    fun setMuted(muted: Boolean) {
        session?.muted = muted
    }

    /** Turns the reading of the station name and text on or off (FM). */
    fun setRds(on: Boolean) {
        session?.rds = on
    }

    /** Level in dBFS under which the sound is muted; null for no squelch. */
    fun setSquelch(db: Float?) {
        session?.squelchDb = db
    }

    /** Keeps FM mono, stereo station or not. */
    fun setMono(on: Boolean) {
        session?.mono = on
    }

    /** Correction of the key's crystal, in parts per million. */
    fun setPpm(ppm: Int) {
        session?.pendingPpm?.set(ppm)
    }

    fun setBiasTee(on: Boolean) {
        session?.pendingBiasTee?.set(on)
    }

    fun stop(): Unit = synchronized(lock) {
        val s = session ?: return
        session = null
        s.active = false
        // Unblocks the read; done off the main thread, where Android forbids network calls.
        s.client?.let { c -> Thread { runCatching { c.close() } }.start() }
    }

    /**
     * Start, stop and what a session reports are one at a time: a session ending on an error
     * while another starts would otherwise take the new one for itself and declare it
     * stopped, leaving it playing with nothing to stop it.
     */
    private val lock = Any()

    private inline fun notify(s: Session, block: () -> Unit) = synchronized(lock) {
        if (session === s) block()
    }

    private fun run(s: Session) {
        var error: String? = null
        var track: AudioTrack? = null
        try {
            RtlTcpClient(s.host, s.port).use { c ->
                s.client = c
                c.connect()
                c.setSampleRate(IQ_RATE)
                c.setBiasTee(s.biasTee)
                notify(s) { listener.onConnected(c.tunerName) }

                val audio = newAudioTrack().also { track = it; it.play() }
                val margin = AudioMargin(audio, float = true)
                val fm = if (s.mode == SdrMode.FM) FmChain(deEmphasis = Region.fmDeEmphasis) else null
                val chain = fm ?: when (s.demod) {
                    Demod.AM -> AmChain(s.amBandwidthHz)
                    Demod.NFM -> NfmChain()
                    Demod.USB -> SsbChain(upper = true)
                    Demod.LSB -> SsbChain(upper = false)
                }
                val raw = ByteArray(BLOCK * 2)
                val i = FloatArray(BLOCK)
                val q = FloatArray(BLOCK)
                val out = FloatArray(BLOCK)
                val squelch = Squelch()
                var phase = 0
                var lastReport = 0L
                var tuned = 0L
                var direct: Boolean? = null
                var underLimit: Boolean? = null
                var gain: Gain? = null
                while (s.active) {
                    val f = s.pendingFrequency.getAndSet(-1)
                    // Tuned fs/4 above the station, see convertShiftQuarter.
                    if (f > 0) {
                        // Direct sampling only where the tuner does not reach: "More bands"
                        // goes from long wave to UHF without reconnecting.
                        val wanted = s.mode == SdrMode.AM && s.directSampling && f < DIRECT_SAMPLING_UNDER_HZ
                        // RTL-SDR Blog's driver also switches by itself across that limit.
                        val under = f + IQ_RATE / 4 < DIRECT_SAMPLING_UNDER_HZ
                        val switched = wanted != direct || under != underLimit
                        if (wanted != direct) {
                            c.setDirectSampling(if (wanted) 2 else 0)
                            direct = wanted
                        }
                        underLimit = under
                        c.setFrequency(f + IQ_RATE / 4)
                        if (switched) {
                            // Leaving direct sampling sets the tuner up afresh: its filter is
                            // back to wide and its gain to automatic, whatever was asked before.
                            c.setSampleRate(IQ_RATE)
                            gain?.let { s.pendingGain.compareAndSet(null, it) }
                        }
                        // What waits in the buffers is the old frequency: the level shown and
                        // the seek would lag behind.
                        c.discardBuffered(0)
                        fm?.resetRds()
                        tuned = f
                        // The first level on the new frequency is reported 150 ms from now,
                        // once the tuner has settled: seek and scan wait for it.
                        lastReport = SystemClock.elapsedRealtime() - REPORT_MS + 150
                    }
                    fm?.rdsEnabled = s.rds
                    fm?.allowStereo = !s.mono
                    s.pendingGain.getAndSet(null)?.let { g ->
                        c.setManualGain(g.tenthsDb != null)
                        g.tenthsDb?.let(c::setGain)
                        gain = g
                    }
                    s.pendingBiasTee.getAndSet(null)?.let(c::setBiasTee)
                    s.pendingPpm.getAndSet(null)?.let(c::setFrequencyCorrection)

                    c.readFully(raw)
                    phase = convertShiftQuarter(raw, BLOCK, i, q, phase)
                    val n = chain.process(i, q, BLOCK, out)
                    squelch.thresholdDb = s.squelchDb
                    squelch.apply(chain.signalDb, out, n)
                    if (s.muted) out.fill(0f, 0, 2 * n)
                    margin.restore()
                    audio.write(out, 0, 2 * n, AudioTrack.WRITE_BLOCKING)

                    val now = SystemClock.elapsedRealtime()
                    if (now - lastReport >= REPORT_MS) {
                        lastReport = now
                        notify(s) { listener.onSignal(chain.signalDb, chain.stereo, chain.rds, tuned) }
                    }
                }
            }
        } catch (e: Exception) {
            if (s.active) error = describeReceiverError(e)
        } finally {
            s.client = null
            track?.run {
                pause()
                flush()
                release()
            }
            notify(s) {
                session = null
                listener.onStopped(error)
            }
        }
    }

    private fun newAudioTrack(): AudioTrack {
        val min = AudioTrack.getMinBufferSize(AUDIO_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(AUDIO_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            // About 250 ms: absorbs network jitter.
            .setBufferSizeInBytes(maxOf(min * 4, AUDIO_RATE * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private companion object {
        /** I/Q pairs per block: about 28 ms. */
        const val BLOCK = 32_768

        /** Interval between two signal reports. */
        const val REPORT_MS = 300L
    }
}

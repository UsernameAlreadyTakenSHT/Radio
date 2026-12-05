package io.github.usernamealreadytakensht.radio.dab

import android.os.SystemClock
import io.github.usernamealreadytakensht.radio.sdr.Gain
import io.github.usernamealreadytakensht.radio.sdr.RtlTcpClient
import io.github.usernamealreadytakensht.radio.sdr.describeReceiverError
import java.util.concurrent.atomic.AtomicReference

/** What the DAB receiver hears, reported a few times per second. */
data class DabStatus(
    val channel: String,
    val synced: Boolean = false,
    val snrDb: Float = 0f,
    /** Share of FIBs with a good CRC, 0–100. */
    val ficQuality: Int = 0,
    val audio: String? = null,
    /** Share of audio frames with a good CRC, 0–100; null before the first one. */
    val audioQuality: Int? = null,
    /** The station's dynamic label: what is on air. */
    val text: String? = null,
    /** The station's last slideshow picture. */
    val slide: Slide? = null,
    val ensemble: Ensemble? = null,
) {
    /** "DAB" once the audio is known to be the classic kind, "DAB+" otherwise. */
    val standard get() = if (audio?.startsWith("MP2") == true) "DAB" else "DAB+"
}

/**
 * Runs [DabPipeline] on an rtl_tcp stream, on its own thread, and plays the selected service.
 * Channel and service changes are queued and applied between two reads.
 */
class DabReceiver(private val listener: Listener) {
    interface Listener {
        fun onStatus(status: DabStatus)
        fun onStopped(error: String?)
    }

    private data class Target(val channel: DabChannel, val sid: Int?)

    private class Session(
        val host: String, val port: Int, target: Target, gain: Gain, val biasTee: Boolean, ppm: Int, slideshow: Boolean,
        @Volatile var drc: Boolean,
    ) {
        @Volatile var active = true
        @Volatile var client: RtlTcpClient? = null
        val pendingTarget = AtomicReference<Target?>(target)
        val pendingGain = AtomicReference<Gain?>(gain)
        val pendingBiasTee = AtomicReference<Boolean?>(null)

        /** Always sent once: an rtl_tcp server keeps the correction of its previous client. */
        val pendingPpm = AtomicReference<Int?>(ppm)
        val pendingSlideshow = AtomicReference<Boolean?>(slideshow)
    }

    @Volatile private var session: Session? = null

    val running get() = session != null

    fun start(host: String, port: Int, channel: DabChannel, sid: Int?, gain: Gain, biasTee: Boolean, ppm: Int, slideshow: Boolean, drc: Boolean = true) = synchronized(lock) {
        stop()
        val s = Session(host, port, Target(channel, sid), gain, biasTee, ppm, slideshow, drc)
        session = s
        Thread({ run(s) }, "dab").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
        Unit
    }

    /** Retunes (or only changes service when [channel] is the current one). */
    fun select(channel: DabChannel, sid: Int?) {
        session?.pendingTarget?.set(Target(channel, sid))
    }

    fun setGain(gain: Gain) {
        session?.pendingGain?.set(gain)
    }

    /** Correction of the key's crystal, in parts per million. */
    fun setPpm(ppm: Int) {
        session?.pendingPpm?.set(ppm)
    }

    /** Whether DAB+ audio is evened out as the station asks; takes effect at once. */
    fun setDrc(on: Boolean) {
        session?.drc = on
    }

    /** Whether the stations' pictures are received. */
    fun setSlideshow(on: Boolean) {
        session?.pendingSlideshow?.set(on)
    }

    fun setBiasTee(on: Boolean) {
        session?.pendingBiasTee?.set(on)
    }

    fun stop(): Unit = synchronized(lock) {
        val s = session ?: return
        session = null
        s.active = false
        s.client?.let { c -> Thread { runCatching { c.close() } }.start() }
    }

    /** Start, stop and what a session reports are one at a time, as in SdrReceiver. */
    private val lock = Any()

    private inline fun notify(s: Session, block: () -> Unit) = synchronized(lock) {
        if (session === s) block()
    }

    private fun run(s: Session) {
        var error: String? = null
        var player: AacPlayer? = null
        var pcm: PcmPlayer? = null
        try {
            RtlTcpClient(s.host, s.port).use { c ->
                s.client = c
                c.connect()
                // In this order: turning direct sampling off sets the tuner up afresh, and
                // the sample rate is what chooses its filter.
                c.setDirectSampling(0)
                c.setSampleRate(ModeI.SAMPLE_RATE)
                c.setBiasTee(s.biasTee)

                var playerStarted = 0L
                val pipeline = DabPipeline(onPcm = { samples, count, rate ->
                    // Classic DAB: decoded already, 48 or 24 kHz.
                    val p = pcm?.takeIf { it.rate == rate } ?: run {
                        pcm?.release()
                        PcmPlayer(rate).also { pcm = it }
                    }
                    p.write(samples, count)
                }) { cfg, buf, off, len ->
                    val now = SystemClock.elapsedRealtime()
                    // Another station, or the dynamic range option changed: another decoder.
                    var p = player?.takeIf { it.config == cfg && it.drc == s.drc }
                    // A decoder that failed is replaced, once a second at most.
                    if (p != null && p.failed) {
                        if (now - playerStarted < 1000) return@DabPipeline
                        p = null
                    }
                    if (p == null) {
                        player?.release()
                        player = null
                        playerStarted = now
                        p = AacPlayer(cfg, s.drc).also { player = it }
                    }
                    p.decode(buf, off, len)
                }
                var channel: DabChannel? = null
                val raw = ByteArray(BLOCK * 2)
                val i = FloatArray(BLOCK)
                val q = FloatArray(BLOCK)
                val lut = FloatArray(256) { (it - 127.5f) / 127.5f }
                var lastReport = 0L
                var lastFibs = 0
                var lastGood = 0
                var lastAus = 0
                var lastBad = 0
                while (s.active) {
                    s.pendingTarget.getAndSet(null)?.let { t ->
                        if (t.channel != channel) {
                            channel = t.channel
                            c.setFrequency(t.channel.frequencyKhz * 1000L)
                            // Otherwise the previous channel's ensemble, still in the buffers,
                            // would be decoded under the new channel's name.
                            c.discardBuffered(RETUNE_DISCARD)
                            pipeline.reset()
                            lastFibs = 0; lastGood = 0; lastAus = 0; lastBad = 0
                        }
                        if (pipeline.selectedSid != t.sid) {
                            player?.release()
                            player = null
                            pcm?.release()
                            pcm = null
                            lastAus = 0; lastBad = 0
                        }
                        pipeline.selectedSid = t.sid
                    }
                    s.pendingGain.getAndSet(null)?.let { g ->
                        c.setManualGain(g.tenthsDb != null)
                        g.tenthsDb?.let(c::setGain)
                    }
                    s.pendingBiasTee.getAndSet(null)?.let(c::setBiasTee)
                    s.pendingPpm.getAndSet(null)?.let(c::setFrequencyCorrection)
                    s.pendingSlideshow.getAndSet(null)?.let { pipeline.slideshow = it }

                    c.readFully(raw)
                    for (n in 0 until BLOCK) {
                        i[n] = lut[raw[2 * n].toInt() and 0xFF]
                        q[n] = lut[raw[2 * n + 1].toInt() and 0xFF]
                    }
                    pipeline.push(i, q, BLOCK)

                    val now = SystemClock.elapsedRealtime()
                    if (now - lastReport >= 500) {
                        lastReport = now
                        val fibs = pipeline.fic.totalFibs - lastFibs
                        val good = pipeline.fic.goodFibs - lastGood
                        lastFibs = pipeline.fic.totalFibs
                        lastGood = pipeline.fic.goodFibs
                        val aus = pipeline.goodAus - lastAus
                        val bad = pipeline.badAus - lastBad
                        lastAus = pipeline.goodAus
                        lastBad = pipeline.badAus
                        val status = DabStatus(
                            channel = channel?.name ?: "",
                            synced = pipeline.synced,
                            snrDb = pipeline.snrDb,
                            ficQuality = if (fibs > 0) 100 * good / fibs else 0,
                            audio = pipeline.audioDescription?.let { description ->
                                listOfNotNull(description, pipeline.subchannel?.let { "${it.bitrateKbps} kb/s" })
                                    .joinToString(" · ")
                            },
                            audioQuality = if (aus + bad > 0) 100 * aus / (aus + bad) else null,
                            text = pipeline.text,
                            slide = pipeline.slide,
                            ensemble = pipeline.fic.snapshot(),
                        )
                        notify(s) { listener.onStatus(status) }
                    }
                }
            }
        } catch (e: Exception) {
            if (s.active) error = describeReceiverError(e)
        } finally {
            s.client = null
            player?.release()
            pcm?.release()
            notify(s) {
                session = null
                listener.onStopped(error)
            }
        }
    }

    private companion object {
        /** About 16 ms of I/Q. */
        const val BLOCK = 32_768

        /** Bytes dropped after a retune: 150 ms, for what is in flight and the tuner settling. */
        const val RETUNE_DISCARD = ModeI.SAMPLE_RATE * 2 * 150 / 1000
    }
}

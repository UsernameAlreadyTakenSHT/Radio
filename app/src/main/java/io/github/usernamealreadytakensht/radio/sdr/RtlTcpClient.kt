package io.github.usernamealreadytakensht.radio.sdr

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer

/**
 * Client for the rtl_tcp protocol, served by rtl_tcp on a PC or by the Android "RTL-SDR driver"
 * app. On connection the server sends 12 bytes ("RTL0", tuner type, gain count, big-endian),
 * then an endless stream of unsigned 8-bit I/Q pairs. Commands are 5 bytes: a code and a
 * big-endian 32-bit parameter.
 */
class RtlTcpClient(private val host: String, private val port: Int) : Closeable {
    private val socket = Socket()
    private lateinit var input: DataInputStream
    private lateinit var output: OutputStream

    var tunerType = 0
        private set

    val tunerName: String
        get() = when (tunerType) {
            1 -> "E4000"
            2 -> "FC0012"
            3 -> "FC0013"
            4 -> "FC2580"
            5 -> "R820T"
            6 -> "R828D"
            else -> "tuner $tunerType"
        }

    fun connect(timeoutMs: Int = 4000) {
        socket.receiveBufferSize = 1 shl 20
        socket.connect(InetSocketAddress(host, port), timeoutMs)
        socket.tcpNoDelay = true
        socket.soTimeout = 5000
        input = DataInputStream(BufferedInputStream(socket.getInputStream(), 1 shl 16))
        output = socket.getOutputStream()
        val header = ByteArray(12)
        input.readFully(header)
        if (String(header, 0, 4, Charsets.US_ASCII) != "RTL0") throw IOException("Ce serveur ne parle pas rtl_tcp")
        tunerType = ByteBuffer.wrap(header, 4, 4).int
    }

    fun readFully(buf: ByteArray) = input.readFully(buf)

    private fun command(code: Int, param: Int) {
        val bytes = ByteBuffer.allocate(5).put(code.toByte()).putInt(param).array()
        synchronized(this) {
            output.write(bytes)
            output.flush()
        }
    }

    fun setFrequency(hz: Long) = command(0x01, hz.toInt())
    fun setSampleRate(sps: Int) = command(0x02, sps)

    /** false: the tuner sets its gain itself. */
    fun setManualGain(manual: Boolean) = command(0x03, if (manual) 1 else 0)
    fun setGain(tenthsDb: Int) = command(0x04, tenthsDb)
    fun setFrequencyCorrection(ppm: Int) = command(0x05, ppm)

    /** 0: off, 1: I branch, 2: Q branch (HF on an RTL-SDR Blog V3). */
    fun setDirectSampling(mode: Int) = command(0x09, mode)
    fun setBiasTee(on: Boolean) = command(0x0e, if (on) 1 else 0)

    override fun close() = socket.close()
}

package io.github.usernamealreadytakensht.radio.sdr

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer

/** A failure already worded for the user. */
class RtlTcpException(message: String) : IOException(message)

/** What to show when a receiver stops on [e]: the rtl_tcp failures in plain words. */
fun describeReceiverError(e: Exception): String = when (e) {
    is RtlTcpException -> e.message!!
    is EOFException -> "The key stopped sending: unplugged, or its rtl_tcp server closed the connection"
    is SocketTimeoutException -> "No data from the key for 5 s"
    is SocketException -> "Lost the connection to rtl_tcp"
    else -> e.message ?: e.javaClass.simpleName
}

/**
 * Client for the rtl_tcp protocol, served by rtl_tcp on a PC, by the app's own driver of the
 * key ([UsbKey]) or by the Android "RTL-SDR driver" app. On connection the server sends 12 bytes ("RTL0", tuner type, gain count, big-endian),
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
        try {
            socket.connect(InetSocketAddress(host, port), timeoutMs)
        } catch (e: IOException) {
            throw RtlTcpException(connectFailure(e, timeoutMs))
        }
        socket.tcpNoDelay = true
        socket.soTimeout = 5000
        input = DataInputStream(BufferedInputStream(socket.getInputStream(), 1 shl 16))
        output = socket.getOutputStream()
        // The key served inside the app only answers who shows its secret.
        if (local) UsbKey.token(port)?.let {
            output.write(it)
            output.flush()
        }
        val header = ByteArray(12)
        input.readFully(header)
        if (String(header, 0, 4, Charsets.US_ASCII) != "RTL0") throw RtlTcpException("$host:$port does not speak rtl_tcp")
        tunerType = ByteBuffer.wrap(header, 4, 4).int
    }

    /** The key on this phone is served on the loopback address; a PC is anything else. */
    private val local get() = host == "127.0.0.1" || host == "localhost"

    private fun connectFailure(e: IOException, timeoutMs: Int): String {
        val where = "$host:$port"
        val hint = when {
            local && port == RtlSdrDriver.PORT -> "start the \"RTL-SDR driver\" app with the key plugged in"
            local -> "unplug the key and plug it in again"
            else -> "check the address, and that rtl_tcp runs on that machine"
        }
        return when (e) {
            is SocketTimeoutException -> "No answer from $where in ${timeoutMs / 1000} s: $hint"
            is ConnectException -> "$where refused the connection: $hint"
            is UnknownHostException -> "Unknown address: $host"
            is NoRouteToHostException -> "$host cannot be reached from this network"
            else -> "Could not connect to $where: $hint"
        }
    }

    fun readFully(buf: ByteArray) = input.readFully(buf)

    /**
     * Throws away what has been received but not read yet, then [extra] more bytes. After a
     * retune these samples still come from the old frequency. An even count, so that I and Q
     * stay paired.
     */
    fun discardBuffered(extra: Int) {
        var skipped = 0
        var waiting = input.available()
        while (waiting > 0) {
            skipped += input.skipBytes(waiting)
            waiting = input.available()
        }
        var left = extra + (skipped + extra) % 2
        val scratch = ByteArray(16_384)
        while (left > 0) {
            val n = minOf(left, scratch.size)
            input.readFully(scratch, 0, n)
            left -= n
        }
    }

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

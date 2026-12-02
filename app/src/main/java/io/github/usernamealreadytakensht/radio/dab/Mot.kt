package io.github.usernamealreadytakensht.radio.dab

/** A picture sent by a station (slideshow): the JPEG or PNG file as it was broadcast. */
class Slide(val bytes: ByteArray)

/**
 * Multimedia Object Transfer (ETSI EN 301 234), reduced to what the slideshow needs
 * (TS 101 499): one object at a time, sent in header mode.
 *
 * An object travels as MSC data groups (EN 300 401 §5.3.3): type 3 carries its header, type 4
 * the segments of its body, all under one transport identifier. Each data group has a 2-byte
 * header, a session header (segment number with a "last" flag, then the user access field with
 * the transport identifier) and ends with a CRC. Its data field starts with a segmentation
 * header: repetition count (3 bits) and segment size (13 bits).
 *
 * The 7-byte header core gives the body size (28 bits), the header size (13 bits), the content
 * type (6 bits; 2 is an image) and its subtype (9 bits). Stations repeat everything, so a
 * missed segment is filled at the next round.
 */
class MotDecoder(private val onSlide: (Slide) -> Unit) {
    /** The segments of a header or of a body, gathered in any order. */
    private class Assembly(private val maxBytes: Int) {
        var transportId = -1
            private set
        private val segments = HashMap<Int, ByteArray>()
        private var lastSegment = -1
        private var bytes = 0

        fun reset() {
            transportId = -1
            segments.clear()
            lastSegment = -1
            bytes = 0
        }

        fun add(id: Int, number: Int, last: Boolean, b: ByteArray, from: Int, size: Int) {
            if (id != transportId) {
                reset()
                transportId = id
            }
            if (number !in segments) {
                // Larger than any slide: not for us, and not worth the memory.
                if (bytes + size > maxBytes) return reset()
                segments[number] = b.copyOfRange(from, from + size)
                bytes += size
            }
            if (last) lastSegment = number
        }

        val complete get() = lastSegment >= 0 && (0..lastSegment).all { it in segments }

        fun join(): ByteArray {
            val out = ByteArray(bytes)
            var p = 0
            for (k in 0..lastSegment) {
                val s = segments[k] ?: continue
                // Segments beyond the last one, left by a damaged round, are dropped.
                if (p + s.size > out.size) break
                System.arraycopy(s, 0, out, p, s.size)
                p += s.size
            }
            return if (p == out.size) out else out.copyOf(p)
        }
    }

    private val header = Assembly(MAX_HEADER)
    private val body = Assembly(MAX_BODY)

    /** Transport identifier of the object already handed over: repetitions bring nothing new. */
    private var delivered = -1

    fun reset() {
        header.reset()
        body.reset()
        delivered = -1
    }

    /** One MSC data group of [length] bytes, CRC included. */
    fun pushDataGroup(b: ByteArray, length: Int) {
        if (length < 9) return
        val b0 = b[0].toInt() and 0xFF
        val extension = b0 and 0x80 != 0
        val hasCrc = b0 and 0x40 != 0
        val segmented = b0 and 0x20 != 0
        val userAccess = b0 and 0x10 != 0
        val type = b0 and 0x0F
        if (type != TYPE_HEADER && type != TYPE_BODY) return
        // Without a check a wrong byte would end up in the picture; the X-PAD always has one.
        if (!hasCrc || !segmented || !userAccess || !crcOk(b, 0, length - 2)) return
        val end = length - 2
        var p = if (extension) 4 else 2
        if (p + 3 > end) return

        val last = b[p].toInt() and 0x80 != 0
        val number = ((b[p].toInt() and 0x7F) shl 8) or (b[p + 1].toInt() and 0xFF)
        p += 2
        val access = b[p].toInt() and 0xFF
        val addressLength = access and 0x0F
        p++
        if (access and 0x10 == 0 || addressLength < 2 || p + addressLength > end) return
        val id = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
        p += addressLength

        if (p + 2 > end) return
        val size = ((b[p].toInt() and 0x1F) shl 8) or (b[p + 1].toInt() and 0xFF)
        p += 2
        if (size == 0 || p + size > end) return

        (if (type == TYPE_HEADER) header else body).add(id, number, last, b, p, size)
        deliver()
    }

    private fun deliver() {
        val id = body.transportId
        if (id < 0 || id == delivered || header.transportId != id || !header.complete || !body.complete) return
        val h = header.join()
        if (h.size < 7) return
        fun u(k: Int) = h[k].toInt() and 0xFF
        val bodySize = (u(0) shl 20) or (u(1) shl 12) or (u(2) shl 4) or (u(3) shr 4)
        val contentType = (u(5) shr 1) and 0x3F
        val image = body.join()
        delivered = id
        if (contentType != CONTENT_IMAGE || image.size != bodySize || !isPicture(image)) return
        onSlide(Slide(image))
    }

    /** JPEG or PNG, by their first bytes: the two formats of the slideshow. */
    private fun isPicture(b: ByteArray): Boolean {
        if (b.size < 8) return false
        val jpeg = (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xFF) == 0xD8
        val png = (b[0].toInt() and 0xFF) == 0x89 && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()
        return jpeg || png
    }

    private companion object {
        const val TYPE_HEADER = 3
        const val TYPE_BODY = 4
        const val CONTENT_IMAGE = 2
        const val MAX_HEADER = 4096

        /** The slideshow allows 50 kB a slide; some stations send more. */
        const val MAX_BODY = 400_000
    }
}

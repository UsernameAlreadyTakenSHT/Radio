package io.github.usernamealreadytakensht.radio.dab

/** The sending side of the slideshow, for the tests and the demo signal: the reverse of [MotDecoder] and [PadDecoder]. */
object SlideTx {
    private val LENGTHS = intArrayOf(4, 6, 8, 12, 16, 24, 32, 48)

    private fun withCrc(body: ByteArray): ByteArray {
        val crc = crc16Ccitt(body, 0, body.size)
        return body + byteArrayOf((crc shr 8).toByte(), crc.toByte())
    }

    /** An MSC data group of [type] (3 header, 4 body) carrying segment [segment] of object [id]. */
    fun dataGroup(type: Int, id: Int, segment: Int, last: Boolean, continuity: Int, data: ByteArray): ByteArray = withCrc(
        byteArrayOf(
            // CRC, segment and user access flags.
            (0x70 or type).toByte(), ((continuity and 15) shl 4).toByte(),
            ((if (last) 0x80 else 0) or (segment shr 8)).toByte(), segment.toByte(),
            // Transport identifier present, 2 bytes of address.
            0x12, (id shr 8).toByte(), id.toByte(),
            // Segmentation header: repetition count 0, segment size.
            (data.size shr 8).toByte(), data.size.toByte(),
        ) + data,
    )

    /** Header core for an image of [bodySize] bytes, followed by a TriggerTime "now" parameter. */
    fun header(bodySize: Int, subType: Int, contentType: Int = 2): ByteArray {
        val size = 7 + 5
        return byteArrayOf(
            (bodySize shr 20).toByte(), (bodySize shr 12).toByte(), (bodySize shr 4).toByte(),
            (((bodySize and 0x0F) shl 4) or ((size shr 9) and 0x0F)).toByte(),
            (size shr 1).toByte(),
            (((size and 1) shl 7) or (contentType shl 1) or (subType shr 8)).toByte(),
            subType.toByte(),
            // Parameter 5 with a 4-byte value.
            ((2 shl 6) or 5).toByte(), 0, 0, 0, 0,
        )
    }

    /** The data groups of one slide: its header, then its body in segments of [segmentSize]. */
    fun dataGroups(id: Int, image: ByteArray, segmentSize: Int, subType: Int = 3): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        out += dataGroup(3, id, 0, true, 0, header(image.size, subType))
        val count = (image.size + segmentSize - 1) / segmentSize
        for (k in 0 until count) {
            val part = image.copyOfRange(k * segmentSize, minOf(image.size, (k + 1) * segmentSize))
            out += dataGroup(4, id, k, k == count - 1, k, part)
        }
        return out
    }

    private fun pad(indicators: ByteArray, data: ByteArray): ByteArray =
        (indicators + data).reversedArray() + byteArrayOf(0x20, if (indicators.isEmpty()) 0x00 else 0x02)

    private fun ci(lengthIndex: Int, type: Int) = ((lengthIndex shl 5) or type).toByte()

    /**
     * The PAD (X-PAD in reverse order, then F-PAD) of the audio frames that carry [group], in
     * sub-fields of the size of [lengthIndex]: the first one announces the length. With [bare],
     * every other continuation comes without contents indicators.
     */
    fun pads(group: ByteArray, lengthIndex: Int, bare: Boolean = false): List<ByteArray> {
        val size = LENGTHS[lengthIndex]
        val out = ArrayList<ByteArray>()
        val indicator = withCrc(byteArrayOf((group.size shr 8).toByte(), group.size.toByte()))
        var p = 0
        while (p < group.size) {
            val part = group.copyOfRange(p, minOf(group.size, p + size)).copyOf(size)
            out += when {
                p == 0 -> pad(byteArrayOf(ci(0, 1), ci(lengthIndex, 12), 0), indicator + part)
                bare && out.size % 2 == 0 -> pad(ByteArray(0), part)
                else -> pad(byteArrayOf(ci(lengthIndex, 13), 0), part)
            }
            p += size
        }
        return out
    }

    /**
     * The PAD of the audio frames that carry [text] as a dynamic label: one frame per segment
     * of 16 bytes, in UTF-8.
     */
    fun labelPads(text: String): List<ByteArray> {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val count = (bytes.size + 15) / 16
        return (0 until count).map { k ->
            val part = bytes.copyOfRange(k * 16, minOf(bytes.size, (k + 1) * 16))
            val b0 = (if (k == 0) 0x40 else 0) or (if (k == count - 1) 0x20 else 0) or (part.size - 1)
            val b1 = (if (k == 0) 15 else k) shl 4
            val segment = withCrc(byteArrayOf(b0.toByte(), b1.toByte()) + part)
            pad(byteArrayOf(ci(5, 2), 0), segment.copyOf(24))
        }
    }

    /** The data stream element that carries [pad] at the start of an AAC access unit. */
    fun dse(pad: ByteArray): ByteArray {
        check(pad.size < 255)
        return byteArrayOf((4 shl 5).toByte(), pad.size.toByte()) + pad
    }
}

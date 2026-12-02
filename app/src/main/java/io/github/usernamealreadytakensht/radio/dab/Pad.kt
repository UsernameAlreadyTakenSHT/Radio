package io.github.usernamealreadytakensht.radio.dab

import io.github.usernamealreadytakensht.radio.ebuLatinChar

/**
 * Programme Associated Data of a service: the dynamic label, a line of text (title, artist,
 * programme) sent along with the audio, and the slideshow, pictures sent the same way.
 *
 * A classic DAB audio frame ends with the X-PAD, the scale factor CRCs and the two F-PAD bytes.
 * Each AAC access unit may start with a data stream element holding the PAD (ETSI TS 102 563
 * §5.4.3): the X-PAD bytes in reverse order, then the two F-PAD bytes. The X-PAD is cut into
 * sub-fields announced by contents indicators (EN 300 401 §7.4); application types 2 and 3 are
 * the start and the continuation of a dynamic label data group, itself a segment of up to
 * 16 characters with a 2-byte prefix and a CRC (§7.4.5.2).
 *
 * Types 12 and 13 are the start and the continuation of an MSC data group of the slideshow,
 * see [MotDecoder]. Such a group is far longer than a sub-field and says nothing of its own
 * length: a data group length indicator (type 1: 14 bits and a CRC) announces it beforehand.
 */
class PadDecoder {
    /** The current label, null before the first one or after a "clear" command. */
    @Volatile var text: String? = null
        private set

    /** The last picture received whole, null before the first one. */
    @Volatile var slide: Slide? = null
        private set

    /** Off: pictures are not gathered, and the one shown is dropped. */
    @Volatile var slideshow = true
        set(value) {
            field = value
            if (!value) {
                slide = null
                motCollecting = false
                // Turned on again, the picture the station keeps repeating must come back.
                mot.reset()
            }
        }

    private val mot = MotDecoder { slide = it }

    private val indicator = ByteArray(4)
    private var indicatorFill = 0

    /** Length announced for the next slideshow data group, 0 when none is. */
    private var announcedLength = 0

    private val motGroup = ByteArray(MAX_DATA_GROUP)
    private var motLength = 0
    private var motFill = 0
    private var motCollecting = false

    /** Application type and length to assume for an X-PAD without contents indicators. */
    private var lastType = -1
    private var lastLength = 0

    private val group = ByteArray(32)
    private var groupLength = 0
    private var collecting = false

    private val label = ByteArray(8 * 16)
    private var labelLength = 0
    private var charset = 0
    private var toggle = -1
    private var expectedSegment = -1

    private val xpad = ByteArray(256)
    private val types = IntArray(4)
    private val lengths = IntArray(4)

    /** Looks for PAD at the start of the access unit of [length] bytes at [from]. */
    fun pushAu(au: ByteArray, from: Int, length: Int) {
        // id_syn_ele 4: data stream element; then its byte count, extended when 255.
        if (length < 4 || (au[from].toInt() and 0xFF) shr 5 != 4) return
        var count = au[from + 1].toInt() and 0xFF
        var start = from + 2
        if (count == 255) {
            count += au[from + 2].toInt() and 0xFF
            start++
        }
        if (count < 2 || start + count > from + length) return
        pushPad(au, start + count - 3, count - 2, start + count - 2)
    }

    /**
     * Takes the PAD at the end of the MPEG Layer II frame of [length] bytes in [frame], which
     * has [scfCrcBytes] bytes of scale factor CRC between the X-PAD and the F-PAD.
     */
    fun pushFrame(frame: ByteArray, length: Int, scfCrcBytes: Int) {
        val last = length - 3 - scfCrcBytes
        if (last >= 0) pushPad(frame, last, last + 1, length - 2)
    }

    /**
     * The X-PAD, read backwards from [last] over at most [room] bytes, and the two F-PAD bytes
     * at [fpad].
     */
    private fun pushPad(b: ByteArray, last: Int, room: Int, fpad: Int) {
        val f0 = b[fpad].toInt() and 0xFF
        val f1 = b[fpad + 1].toInt() and 0xFF
        if (f0 shr 6 != 0) return
        val indicator = (f0 shr 4) and 3
        val hasContents = f1 and 0x02 != 0
        val available = minOf(room, xpad.size)
        for (k in 0 until available) xpad[k] = b[last - k]

        var n = 0
        var at = 0
        when (indicator) {
            // Short X-PAD: 4 bytes, the first a contents indicator when there is one.
            1 -> {
                if (available < 4) return
                if (hasContents) {
                    types[0] = xpad[0].toInt() and 0x1F
                    lengths[0] = 3
                    at = 1
                } else {
                    if (lastType < 0) return
                    types[0] = lastType
                    lengths[0] = 4
                }
                n = 1
            }
            // Variable size: up to four indicators, closed by application type 0.
            2 -> if (hasContents) {
                while (n < 4 && at < available) {
                    val c = xpad[at++].toInt() and 0xFF
                    val type = c and 0x1F
                    if (type == 0) break
                    if (type == 31) at++
                    types[n] = type
                    lengths[n] = LENGTHS[c shr 5]
                    n++
                }
            } else {
                if (lastType < 0) return
                types[0] = lastType
                lengths[0] = minOf(lastLength, available)
                n = 1
            }
            else -> return
        }
        var total = at
        for (k in 0 until n) total += lengths[k]
        if (n == 0 || total > available) return

        for (k in 0 until n) {
            subfield(types[k], at, lengths[k], hasContents)
            at += lengths[k]
        }
        // What follows without indicators continues the last sub-field.
        lastType = when (types[n - 1]) {
            2 -> 3
            12 -> 13
            else -> types[n - 1]
        }
        lastLength = lengths[n - 1]
    }

    /** [announced]: by a contents indicator, not assumed as the continuation of the last one. */
    private fun subfield(type: Int, at: Int, length: Int, announced: Boolean) {
        when (type) {
            1 -> return lengthIndicator(at, length, announced)
            12, 13 -> return slideshowField(type == 12, at, length)
            2 -> {
                groupLength = 0
                collecting = true
            }
            3 -> if (!collecting) return
            else -> return
        }
        val n = minOf(length, group.size - groupLength)
        System.arraycopy(xpad, at, group, groupLength, n)
        groupLength += n

        if (groupLength < 2) return
        val b0 = group[0].toInt() and 0xFF
        val size = if (b0 and 0x10 != 0) 4 else 2 + (b0 and 0x0F) + 1 + 2
        if (groupLength < size) return
        collecting = false
        if (crcOk(group, 0, size - 2)) segment(size - 2)
    }

    /** The data group length indicator: 2 reserved bits, 14 bits of length, a CRC. */
    private fun lengthIndicator(at: Int, length: Int, start: Boolean) {
        if (start) indicatorFill = 0
        if (indicatorFill >= indicator.size) return
        val n = minOf(length, indicator.size - indicatorFill)
        System.arraycopy(xpad, at, indicator, indicatorFill, n)
        indicatorFill += n
        if (indicatorFill < indicator.size) return
        announcedLength = if (crcOk(indicator, 0, 2)) {
            ((indicator[0].toInt() and 0x3F) shl 8) or (indicator[1].toInt() and 0xFF)
        } else {
            0
        }
    }

    private fun slideshowField(start: Boolean, at: Int, length: Int) {
        if (!slideshow) return
        if (start) {
            // A group whose length was not announced, or announced wrongly, cannot be delimited.
            motLength = announcedLength
            announcedLength = 0
            motFill = 0
            motCollecting = motLength in 1..motGroup.size
        }
        if (!motCollecting) return
        val n = minOf(length, motLength - motFill)
        System.arraycopy(xpad, at, motGroup, motFill, n)
        motFill += n
        if (motFill == motLength) {
            motCollecting = false
            mot.pushDataGroup(motGroup, motLength)
        }
    }

    /** One checked data group: a command, or a segment of the label. */
    private fun segment(length: Int) {
        val b0 = group[0].toInt() and 0xFF
        val b1 = group[1].toInt() and 0xFF
        if (b0 and 0x10 != 0) {
            // Command 1: clear the display.
            if (b0 and 0x0F == 1) {
                text = null
                expectedSegment = -1
            }
            return
        }
        val first = b0 and 0x40 != 0
        val last = b0 and 0x20 != 0
        val number = if (first) 0 else (b1 shr 4) and 7
        if (first) {
            charset = b1 shr 4
            toggle = b0 shr 7
            labelLength = 0
        } else if (number != expectedSegment || b0 shr 7 != toggle) {
            expectedSegment = -1
            return
        }
        val n = minOf(length - 2, label.size - labelLength)
        System.arraycopy(group, 2, label, labelLength, n)
        labelLength += n
        expectedSegment = number + 1
        if (last) {
            text = decode().trim().ifEmpty { null }
            expectedSegment = -1
        }
    }

    private fun decode(): String = when (charset) {
        15 -> String(label, 0, labelLength, Charsets.UTF_8)
        6 -> String(label, 0, labelLength, Charsets.UTF_16BE)
        4 -> String(label, 0, labelLength, Charsets.ISO_8859_1)
        else -> buildString { for (k in 0 until labelLength) append(ebuLatinChar(label[k].toInt() and 0xFF)) }
    }

    private companion object {
        /** Sub-field lengths of the variable-size X-PAD, by the 3-bit length index. */
        val LENGTHS = intArrayOf(4, 6, 8, 12, 16, 24, 32, 48)

        /** What a 14-bit length indicator can announce. */
        const val MAX_DATA_GROUP = 1 shl 14
    }
}

package io.github.usernamealreadytakensht.radio

import java.util.Locale

/** How the sound is carried, on the "More bands" tab. */
enum class Demod(val label: String) {
    AM("AM"),

    /** Narrow FM: walkie-talkies, repeaters, marine VHF. */
    NFM("NFM"),

    /** Single sideband, upper and lower: radio amateurs, utility stations. */
    USB("USB"),
    LSB("LSB");

    val sideband get() = this == USB || this == LSB
}

/** What "More bands" tunes over: what an RTL-SDR Blog V3 or V4 key can receive. */
const val BANDS_MIN_HZ = 150_000L
const val BANDS_MAX_HZ = 1_700_000_000L

/** Under this a key without a converter (V3) samples the antenna directly. */
const val DIRECT_SAMPLING_UNDER_HZ = 24_000_000L

/** The civil aviation band, navigation beacons included: AM, unlike the rest of VHF. */
private val AIR_BAND = 108_000_000L..137_000_000L

/** The bands of "More bands"; together they cover [BANDS_MIN_HZ] to [BANDS_MAX_HZ] without a gap. */
enum class Band(val label: String) {
    LW("LW"), MW("MW"), SW("SW"), VHF("VHF"), UHF("UHF");

    val minHz: Long
        get() = when (this) {
            LW -> BANDS_MIN_HZ
            MW -> Region.mwMin
            SW -> Region.mwMax + 1
            VHF -> 30_000_000
            UHF -> 300_000_000
        }

    val maxHz: Long
        get() = when (this) {
            LW -> Region.mwMin - 1
            MW -> Region.mwMax
            SW -> 29_999_999
            VHF -> 299_999_999
            UHF -> BANDS_MAX_HZ
        }

    /** Where the band opens the first time. */
    val startHz: Long
        get() = when (this) {
            LW -> 162_000
            MW -> if (Region.americas) 1_010_000 else 1_008_000
            SW -> 6_000_000
            VHF -> 145_500_000
            UHF -> 446_006_250
        }

    /** Lowest and highest broadcast channel and their spacing, for the bands small enough for a dial. */
    val dial: Triple<Long, Long, Long>?
        get() = when (this) {
            LW -> Triple(153_000, 279_000, 9_000)
            MW -> Triple(Region.mwMin, Region.mwMax, Region.mwStep)
            else -> null
        }

    companion object {
        fun of(hz: Long): Band = entries.firstOrNull { hz <= it.maxHz } ?: UHF
    }
}

/** The mode stations use around [hz]. */
fun defaultDemod(hz: Long): Demod = if (hz < 30_000_000 || hz in AIR_BAND) Demod.AM else Demod.NFM

/** The spacing of stations around [hz]; single sideband is tuned by ear, in small steps. */
fun defaultStep(hz: Long, demod: Demod): Long = when {
    demod.sideband -> 100
    hz in AIR_BAND -> 25_000
    else -> when (Band.of(hz)) {
        Band.LW -> 9_000
        Band.MW -> Region.mwStep
        Band.SW -> 5_000
        Band.VHF, Band.UHF -> 12_500
    }
}

/** The steps offered around [hz]. */
fun stepChoices(hz: Long): List<Long> =
    if (hz < 30_000_000) listOf(10L, 100L, 1_000L, defaultStep(hz, Demod.AM)) else listOf(100L, 1_000L, 12_500L, 25_000L)

fun formatStep(hz: Long): String = when {
    hz < 1_000 -> "$hz Hz"
    hz % 1_000 == 0L -> "${hz / 1_000} kHz"
    else -> String.format(Locale.US, "%.1f kHz", hz / 1e3)
}

/**
 * A frequency of "More bands" or of AM: kHz under 2 MHz, MHz above, with the decimals the
 * frequency needs (446.00625 MHz) and at least three in MHz.
 */
fun formatHz(hz: Long): String =
    if (hz < 2_000_000) {
        trimZeros(String.format(Locale.US, "%.2f", hz / 1e3), 0) + " kHz"
    } else {
        trimZeros(String.format(Locale.US, "%.5f", hz / 1e6), 3) + " MHz"
    }

/** Drops the zeros at the end of a decimal number, keeping at least [keep] decimals. */
private fun trimZeros(number: String, keep: Int): String {
    val dot = number.indexOf('.')
    var end = number.length
    while (end > dot + 1 + keep && number[end - 1] == '0') end--
    if (end == dot + 1) end = dot
    return number.substring(0, end)
}

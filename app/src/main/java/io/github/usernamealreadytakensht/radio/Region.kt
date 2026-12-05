package io.github.usernamealreadytakensht.radio

import io.github.usernamealreadytakensht.radio.sdr.SdrMode
import java.util.Locale

/** The FM broadcast band, stepped by 100 kHz. */
const val FM_MIN_HZ = 87_500_000L
const val FM_MAX_HZ = 108_000_000L
const val FM_STEP_HZ = 100_000L

/** AM outside the medium-wave band: shortwave stations sit on a 5 kHz grid. */
const val SW_MIN_HZ = 500_000L
const val SW_MAX_HZ = 30_000_000L
const val SW_STEP_HZ = 5_000L

/** Lowest and highest frequency and step of the broadcast band of [mode]: what the dial covers. */
fun dialBand(mode: SdrMode): Triple<Long, Long, Long> =
    if (mode == SdrMode.FM) Triple(FM_MIN_HZ, FM_MAX_HZ, FM_STEP_HZ) else Triple(Region.mwMin, Region.mwMax, Region.mwStep)

/** The same for stepping and seeking from [hz]: on shortwave they stay on shortwave. */
fun tuningBand(mode: SdrMode, hz: Long): Triple<Long, Long, Long> {
    val dial = dialBand(mode)
    return if (mode == SdrMode.AM && hz !in dial.first..dial.second) Triple(SW_MIN_HZ, SW_MAX_HZ, SW_STEP_HZ) else dial
}

/** How [Region] is chosen: from the phone's country, or by hand in the settings. */
enum class RegionChoice(val label: String) { AUTO("Auto"), EUROPE("Europe"), AMERICAS("Americas") }

/**
 * Broadcast conventions that differ between parts of the world, taken from the phone's country
 * unless [choice] says otherwise:
 * the Americas (ITU region 2) space medium-wave stations by 10 kHz and use a 75 µs FM
 * de-emphasis; the rest of the world uses 9 kHz and, South Korea apart, 50 µs.
 */
object Region {
    private val AMERICAS = setOf(
        "US", "CA", "MX", "GT", "BZ", "SV", "HN", "NI", "CR", "PA", "CU", "DO", "HT", "JM", "PR", "BS", "BB", "TT",
        "CO", "VE", "EC", "PE", "BO", "CL", "AR", "UY", "PY", "BR", "GY", "SR",
    )

    private val country get() = Locale.getDefault().country.uppercase(Locale.ROOT)

    @Volatile var choice = RegionChoice.AUTO

    val americas
        get() = when (choice) {
            RegionChoice.AUTO -> country in AMERICAS
            RegionChoice.AMERICAS -> true
            RegionChoice.EUROPE -> false
        }

    val mwMin: Long get() = if (americas) 530_000 else 531_000
    val mwMax: Long get() = if (americas) 1_700_000 else 1_602_000
    val mwStep: Long get() = if (americas) 10_000 else 9_000

    /** The medium-wave channel nearest to [hz]. */
    fun snapToMw(hz: Long): Long = (mwMin + Math.round((hz - mwMin).toDouble() / mwStep) * mwStep).coerceIn(mwMin, mwMax)

    /** Time constant of the FM de-emphasis, in seconds. */
    val fmDeEmphasis: Double get() = if (americas || (choice == RegionChoice.AUTO && country == "KR")) 75e-6 else 50e-6
}

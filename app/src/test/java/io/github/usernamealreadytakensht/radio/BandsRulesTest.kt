package io.github.usernamealreadytakensht.radio

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class BandsRulesTest {
    @Before
    fun europe() {
        Region.choice = RegionChoice.EUROPE
    }

    @After
    fun auto() {
        Region.choice = RegionChoice.AUTO
    }

    @Test
    fun theBandsCoverEverythingWithoutAGap() {
        assertEquals(BANDS_MIN_HZ, Band.entries.first().minHz)
        assertEquals(BANDS_MAX_HZ, Band.entries.last().maxHz)
        Band.entries.zipWithNext { a, b -> assertEquals("${a.label} to ${b.label}", a.maxHz + 1, b.minHz) }
        for (b in Band.entries) {
            assertEquals(b, Band.of(b.minHz))
            assertEquals(b, Band.of(b.maxHz))
            assertEquals(b, Band.of(b.startHz))
        }
    }

    @Test
    fun eachPartOfTheSpectrumOpensInItsUsualMode() {
        assertEquals(Demod.AM, defaultDemod(162_000))
        assertEquals(Demod.AM, defaultDemod(6_000_000))
        // Aviation is AM in the middle of VHF.
        assertEquals(Demod.AM, defaultDemod(121_500_000))
        assertEquals(Demod.NFM, defaultDemod(145_500_000))
        assertEquals(Demod.NFM, defaultDemod(446_006_250))

        assertEquals(9_000L, defaultStep(1_008_000, Demod.AM))
        assertEquals(5_000L, defaultStep(6_000_000, Demod.AM))
        assertEquals(25_000L, defaultStep(121_500_000, Demod.AM))
        assertEquals(12_500L, defaultStep(446_006_250, Demod.NFM))
        assertEquals(100L, defaultStep(7_100_000, Demod.LSB))
        Region.choice = RegionChoice.AMERICAS
        assertEquals(10_000L, defaultStep(1_010_000, Demod.AM))
    }

    @Test
    fun aMediumWaveFrequencyGoesToTheNearestChannelOfTheRegion() {
        assertEquals(1_008_000L, Region.snapToMw(1_008_000))
        assertEquals(1_008_000L, Region.snapToMw(1_010_000))
        assertEquals(531_000L, Region.snapToMw(100_000))
        assertEquals(1_602_000L, Region.snapToMw(1_700_000))
        Region.choice = RegionChoice.AMERICAS
        assertEquals(1_010_000L, Region.snapToMw(1_008_000))
        assertEquals(1_700_000L, Region.snapToMw(1_699_000))
    }

    @Test
    fun aFrequencyIsWrittenWithTheDecimalsItNeeds() {
        assertEquals("162 kHz", formatHz(162_000))
        assertEquals("1008 kHz", formatHz(1_008_000))
        assertEquals("1008.5 kHz", formatHz(1_008_500))
        assertEquals("6.000 MHz", formatHz(6_000_000))
        assertEquals("7.1001 MHz", formatHz(7_100_100))
        assertEquals("145.500 MHz", formatHz(145_500_000))
        assertEquals("446.00625 MHz", formatHz(446_006_250))
        assertEquals("12.5 kHz", formatStep(12_500))
        assertEquals("100 Hz", formatStep(100))
        assertEquals("9 kHz", formatStep(9_000))
    }
}

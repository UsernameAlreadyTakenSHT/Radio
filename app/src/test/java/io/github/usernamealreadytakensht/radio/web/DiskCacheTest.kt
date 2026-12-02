package io.github.usernamealreadytakensht.radio.web

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DiskCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private var time = 1_700_000_000_000L
    private fun cache(max: Long = 10_000) = DiskCache(File(folder.root, "c"), max) { time }

    @Test
    fun readsBackWhatWasWritten() {
        val c = cache()
        assertNull(c.read("https://example.org/a.png"))
        c.write("https://example.org/a.png", byteArrayOf(1, 2, 3))
        c.write("https://example.org/b.png?x=1&y=é", byteArrayOf(4))
        assertArrayEquals(byteArrayOf(1, 2, 3), c.read("https://example.org/a.png"))
        assertArrayEquals(byteArrayOf(4), c.read("https://example.org/b.png?x=1&y=é"))
        c.write("https://example.org/a.png", byteArrayOf(9))
        assertArrayEquals(byteArrayOf(9), c.read("https://example.org/a.png"))
        assertEquals(2L, c.size())
        // Another instance on the same directory, as after a restart.
        assertArrayEquals(byteArrayOf(9), cache().read("https://example.org/a.png"))
    }

    @Test
    fun oldEntriesAreNotRead() {
        val c = cache()
        c.write("k", byteArrayOf(1))
        time += 5_000
        assertNotNull(c.read("k", maxAgeMs = 10_000))
        time += 6_000
        assertNull(c.read("k", maxAgeMs = 10_000))
        // Still there for who accepts any age (the directory being unreachable).
        assertNotNull(c.read("k"))
    }

    @Test
    fun theOldestGoWhenFull() {
        val c = cache(max = 250)
        for (k in 0 until 4) {
            c.write("k$k", ByteArray(100))
            time += 10_000
        }
        assertNull(c.read("k0"))
        assertNull(c.read("k1"))
        assertNotNull(c.read("k2"))
        assertNotNull(c.read("k3"))
        assertEquals(200L, c.size())
    }

    @Test
    fun clearEmptiesIt() {
        val c = cache()
        c.write("k", ByteArray(10))
        c.clear()
        assertNull(c.read("k"))
        assertEquals(0L, c.size())
    }
}

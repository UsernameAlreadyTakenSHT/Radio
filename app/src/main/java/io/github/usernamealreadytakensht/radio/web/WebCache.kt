package io.github.usernamealreadytakensht.radio.web

import java.io.File
import java.security.MessageDigest

/**
 * Small files kept in [dir] under the hash of their key. When the whole passes [maxBytes] the
 * oldest go first. Every failure (full disk, directory wiped by the system) reads as "not there".
 */
class DiskCache(
    private val dir: File,
    private val maxBytes: Long,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private fun file(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return File(dir, hash.take(20).joinToString("") { "%02x".format(it) })
    }

    /** What was written under [key], unless it is older than [maxAgeMs]. */
    fun read(key: String, maxAgeMs: Long = Long.MAX_VALUE): ByteArray? = runCatching {
        val f = file(key)
        if (!f.isFile || now() - f.lastModified() > maxAgeMs) null else f.readBytes()
    }.getOrNull()

    @Synchronized
    fun write(key: String, bytes: ByteArray) {
        runCatching {
            dir.mkdirs()
            val f = file(key)
            // Written aside, then moved: a reader never sees half a file.
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeBytes(bytes)
            f.delete()
            if (!tmp.renameTo(f)) tmp.delete()
            f.setLastModified(now())
            trim()
        }
    }

    private fun trim() {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            total -= f.length()
            f.delete()
        }
    }

    fun size(): Long = dir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

    @Synchronized
    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }
}

/**
 * What the webradio keeps on the device to start faster and ask the network less: the station
 * logos and the answers of the station directory. It lives in the app's cache directory, which
 * the system may empty when storage runs low.
 */
object WebCache {
    const val LOGO_AGE_MS = 30L * 24 * 3600 * 1000
    /** For the lists of countries and languages, which hardly change. */
    const val LIST_AGE_MS = 7L * 24 * 3600 * 1000

    @Volatile var logos: DiskCache? = null
        private set
    @Volatile var directory: DiskCache? = null
        private set

    @Synchronized
    fun init(cacheDir: File) {
        if (logos != null) return
        logos = DiskCache(File(cacheDir, "logos"), 20L * 1024 * 1024)
        directory = DiskCache(File(cacheDir, "directory"), 3L * 1024 * 1024)
    }

    fun size(): Long = (logos?.size() ?: 0) + (directory?.size() ?: 0)

    fun clear() {
        logos?.clear()
        directory?.clear()
    }
}

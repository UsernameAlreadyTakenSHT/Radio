package io.github.usernamealreadytakensht.radio.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections

/**
 * Station logos: the image each station gives the directory, fetched from the station's own
 * site, scaled down and kept in memory. Small on purpose, without an image library: four
 * downloads at a time, 400 kB at most each, and an address that failed is not tried again.
 */
object Logos {
    private const val MAX_BYTES = 400_000
    private const val SIZE_PX = 96

    private val cache = LruCache<String, ImageBitmap>(300)
    private val failed = Collections.synchronizedSet(HashSet<String>())
    private val gate = Semaphore(4)

    fun cached(url: String): ImageBitmap? = cache.get(url)

    suspend fun load(url: String): ImageBitmap? {
        cache.get(url)?.let { return it }
        if (url in failed) return null
        val image = gate.withPermit { withContext(Dispatchers.IO) { runCatching { fetch(url) }.getOrNull() } }
        if (image != null) cache.put(url, image) else failed += url
        return image
    }

    private fun fetch(url: String): ImageBitmap? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        conn.setRequestProperty("User-Agent", "Radio")
        try {
            if (conn.responseCode != 200) return null
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) return null
                }
                out.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE_PX) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        } finally {
            conn.disconnect()
        }
    }
}

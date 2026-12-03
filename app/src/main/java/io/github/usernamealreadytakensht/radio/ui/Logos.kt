package io.github.usernamealreadytakensht.radio.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.usernamealreadytakensht.radio.web.WebCache
import io.github.usernamealreadytakensht.radio.web.WebProxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.util.Collections

/**
 * Station logos: the image each station gives the directory, fetched from the station's own
 * site, scaled down, kept in memory and, for a month, on the device ([WebCache]). Small on
 * purpose, without an image library: four downloads at a time, 400 kB at most each, and an
 * address that failed is not tried again before the next launch.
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
        val image = gate.withPermit {
            withContext(Dispatchers.IO) { saved(url) ?: runCatching { fetch(url) }.getOrNull()?.also { save(url, it) } }
        }?.asImageBitmap()
        if (image != null) cache.put(url, image) else failed += url
        return image
    }

    /**
     * The logo as a plain bitmap, for the playback notification: from the device or the
     * station's site, through the proxies like everything else. Blocks; null without a logo.
     */
    fun bitmap(url: String): Bitmap? {
        if (url in failed) return null
        return saved(url) ?: runCatching { fetch(url) }.getOrNull()?.also { save(url, it) }
    }

    /** Forgets the logos held in memory, when the cache is cleared. */
    fun forget() {
        cache.evictAll()
        failed.clear()
    }

    private fun saved(url: String): Bitmap? =
        WebCache.logos?.read(url, WebCache.LOGO_AGE_MS)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    /** The scaled-down image, a few kilobytes, not what the site sent. */
    private fun save(url: String, image: Bitmap) {
        val out = ByteArrayOutputStream()
        if (image.compress(Bitmap.CompressFormat.PNG, 100, out)) WebCache.logos?.write(url, out.toByteArray())
    }

    private fun fetch(url: String): Bitmap? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val request = try {
            Request.Builder().url(url).header("User-Agent", "Radio").build()
        } catch (_: IllegalArgumentException) {
            return null
        }
        WebProxy.client().newCall(request).execute().use { response ->
            if (response.code != 200) return null
            val bytes = (response.body ?: return null).byteStream().use { input ->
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
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }
}

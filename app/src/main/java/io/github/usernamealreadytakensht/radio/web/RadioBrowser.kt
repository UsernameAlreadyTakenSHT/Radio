package io.github.usernamealreadytakensht.radio.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder

data class Station(
    val uuid: String,
    val name: String,
    val url: String,
    val favicon: String?,
    val tags: String,
    val codec: String,
    val bitrate: Int,
) {
    val details: String
        get() = listOfNotNull(
            tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(", ").ifEmpty { null },
            listOfNotNull(codec.ifEmpty { null }, bitrate.takeIf { it > 0 }?.let { "$it kb/s" }).joinToString(" ").ifEmpty { null },
        ).joinToString(" · ")
}

/** Free, community-run station directory: https://www.radio-browser.info */
object RadioBrowser {
    /** Used when the list of servers cannot be looked up. */
    private val KNOWN = listOf("de1.api.radio-browser.info")

    /** Servers to try in turn, the one that answered last first. */
    @Volatile private var servers: List<String>? = null

    /** The project publishes its servers as the addresses of all.api.radio-browser.info. */
    private fun lookUpServers(): List<String> {
        val listed = runCatching {
            InetAddress.getAllByName("all.api.radio-browser.info")
                .map { it.canonicalHostName }
                .filter { it.endsWith(".api.radio-browser.info") }
        }.getOrDefault(emptyList())
        return (listed.shuffled() + KNOWN).distinct()
    }

    /** The directory's most used tags that name a genre, as it spells them. */
    val GENRES = listOf(
        "pop", "rock", "news", "talk", "jazz", "classical", "electronic", "dance", "hip hop", "oldies",
        "80s", "90s", "metal", "country", "reggae", "latin", "folk", "soul", "blues", "chillout", "sports",
    )

    /** Most listened stations first; [tag] is a genre such as "jazz". */
    suspend fun search(name: String, countryCode: String?, tag: String? = null): List<Station> = withContext(Dispatchers.IO) {
        val params = buildString {
            append("hidebroken=true&order=clickcount&reverse=true&limit=100")
            if (name.isNotBlank()) append("&name=").append(URLEncoder.encode(name.trim(), "UTF-8"))
            if (countryCode != null) append("&countrycode=").append(countryCode)
            if (tag != null) append("&tag=").append(URLEncoder.encode(tag, "UTF-8"))
        }
        val list = servers ?: lookUpServers()
        var failure: Exception? = null
        for (server in list) {
            try {
                val stations = fetch("https://$server/json/stations/search?$params")
                servers = listOf(server) + (list - server)
                return@withContext stations
            } catch (e: IOException) {
                failure = e
            } catch (e: org.json.JSONException) {
                failure = e
            }
        }
        throw failure ?: IOException("no server")
    }

    private fun fetch(url: String): List<Station> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "Radio/0.1.0")
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return parse(JSONArray(conn.inputStream.bufferedReader().use { it.readText() }))
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(array: JSONArray): List<Station> = (0 until array.length()).mapNotNull { k ->
        val o = array.getJSONObject(k)
        val url = o.optString("url_resolved").ifEmpty { o.optString("url") }
        if (url.isEmpty()) return@mapNotNull null
        Station(
            uuid = o.optString("stationuuid"),
            name = o.optString("name").trim(),
            url = url,
            favicon = o.optString("favicon").ifEmpty { null },
            tags = o.optString("tags"),
            codec = o.optString("codec"),
            bitrate = o.optInt("bitrate"),
        )
    }.distinctBy { it.uuid }
}

package io.github.usernamealreadytakensht.radio.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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

/** How the directory sorts what it returns. */
enum class StationOrder(val label: String, val param: String, val reverse: Boolean) {
    POPULAR("Most listened", "clickcount", true),
    VOTES("Best rated", "votes", true),
    TRENDING("Trending", "clicktrend", true),
    BITRATE("Highest quality", "bitrate", true),
    NAME("Name", "name", false),
}

/** What narrows a search, besides the name: null or 0 where a filter is off. */
data class StationFilters(
    val countryCode: String? = null,
    /** A genre such as "jazz". */
    val tag: String? = null,
    val language: String? = null,
    /** In kbit/s. */
    val minBitrate: Int = 0,
    val order: StationOrder = StationOrder.POPULAR,
)

/** A country of the directory, by its ISO 3166 code, and its number of stations. */
data class Country(val code: String, val stations: Int)

/** Free, community-run station directory: https://www.radio-browser.info */
object RadioBrowser {
    /** Used when the list of servers cannot be looked up. */
    private val KNOWN = listOf("de1.api.radio-browser.info")

    /** Servers to try in turn, the one that answered last first. */
    @Volatile private var servers: List<String>? = null

    /** The project publishes its servers as the addresses of all.api.radio-browser.info. */
    private fun lookUpServers(): List<String> {
        // The lookup is a DNS query, which would not go through a proxy.
        if (WebProxy.active) return KNOWN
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

    /**
     * The first hundred stations that match [name] and [filters], in the order they ask for.
     * The answer is kept, see [savedSearch].
     */
    suspend fun search(name: String, filters: StationFilters): List<Station> = withContext(Dispatchers.IO) {
        val path = searchPath(name, filters)
        val stations = parse(request(path))
        WebCache.directory?.write(path, encode(stations).toByteArray())
        stations
    }

    /** What the same search answered last time, however old: to show at once, or without network. */
    suspend fun savedSearch(name: String, filters: StationFilters): List<Station>? = withContext(Dispatchers.IO) {
        WebCache.directory?.read(searchPath(name, filters))?.let { runCatching { parse(JSONArray(String(it))) }.getOrNull() }
    }

    private fun searchPath(name: String, filters: StationFilters): String {
        val params = buildString {
            append("hidebroken=true&limit=100&order=").append(filters.order.param).append("&reverse=").append(filters.order.reverse)
            if (name.isNotBlank()) append("&name=").append(URLEncoder.encode(name.trim(), "UTF-8"))
            if (filters.countryCode != null) append("&countrycode=").append(filters.countryCode)
            if (filters.tag != null) append("&tag=").append(URLEncoder.encode(filters.tag, "UTF-8"))
            if (filters.language != null) append("&language=").append(URLEncoder.encode(filters.language, "UTF-8"))
            if (filters.minBitrate > 0) append("&bitrateMin=").append(filters.minBitrate)
        }
        return "stations/search?$params"
    }

    /** Only what [parse] reads, a quarter of what the directory sends. */
    private fun encode(stations: List<Station>): String {
        val array = JSONArray()
        for (s in stations) {
            array.put(
                JSONObject().put("stationuuid", s.uuid).put("name", s.name).put("url", s.url).put("favicon", s.favicon ?: "")
                    .put("tags", s.tags).put("codec", s.codec).put("bitrate", s.bitrate),
            )
        }
        return array.toString()
    }

    /** A list that hardly changes: asked once a week, and the old answer serves when the directory is down. */
    private fun list(path: String): JSONArray {
        val cache = WebCache.directory
        cache?.read(path, WebCache.LIST_AGE_MS)?.let { fresh -> runCatching { return JSONArray(String(fresh)) } }
        return try {
            request(path).also { cache?.write(path, it.toString().toByteArray()) }
        } catch (e: Exception) {
            cache?.read(path)?.let { old -> runCatching { JSONArray(String(old)) }.getOrNull() } ?: throw e
        }
    }

    /** The countries that have stations, with how many. */
    suspend fun countries(): List<Country> = withContext(Dispatchers.IO) {
        val array = list("countries?hidebroken=true")
        (0 until array.length()).mapNotNull { k ->
            val o = array.getJSONObject(k)
            val code = o.optString("iso_3166_1").uppercase()
            if (code.length == 2) Country(code, o.optInt("stationcount")) else null
        }.distinctBy { it.code }
    }

    /** The languages most stations broadcast in, as the directory spells them, the most used first. */
    suspend fun languages(): List<String> = withContext(Dispatchers.IO) {
        val array = list("languages?hidebroken=true&order=stationcount&reverse=true&limit=80")
        (0 until array.length()).map { array.getJSONObject(it).optString("name").trim() }.filter { it.isNotEmpty() }.distinct()
    }

    /** Asks the servers in turn for /json/[path]; the one that answers is asked first next time. */
    private fun request(path: String): JSONArray {
        val list = servers ?: lookUpServers()
        var failure: Exception? = null
        for (server in list) {
            try {
                val array = fetch("https://$server/json/$path")
                servers = listOf(server) + (list - server)
                return array
            } catch (e: IOException) {
                failure = e
            } catch (e: org.json.JSONException) {
                failure = e
            }
        }
        throw failure ?: IOException("no server")
    }

    private fun fetch(url: String): JSONArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "Radio/0.1.0")
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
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

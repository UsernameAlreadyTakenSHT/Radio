package io.github.usernamealreadytakensht.radio.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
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
    private const val BASE = "https://de1.api.radio-browser.info/json"

    suspend fun search(name: String, countryCode: String?): List<Station> = withContext(Dispatchers.IO) {
        val params = buildString {
            append("hidebroken=true&order=clickcount&reverse=true&limit=100")
            if (name.isNotBlank()) append("&name=").append(URLEncoder.encode(name.trim(), "UTF-8"))
            if (countryCode != null) append("&countrycode=").append(countryCode)
        }
        val conn = URL("$BASE/stations/search?$params").openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "RadioEbauche/0.1")
        try {
            parse(JSONArray(conn.inputStream.bufferedReader().use { it.readText() }))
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

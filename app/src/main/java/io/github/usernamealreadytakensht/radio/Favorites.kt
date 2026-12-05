package io.github.usernamealreadytakensht.radio

import android.content.Context
import io.github.usernamealreadytakensht.radio.dab.DabStation
import io.github.usernamealreadytakensht.radio.sdr.SdrMode
import io.github.usernamealreadytakensht.radio.web.ProxyConfig
import io.github.usernamealreadytakensht.radio.web.ProxyServer
import io.github.usernamealreadytakensht.radio.web.ProxyType
import io.github.usernamealreadytakensht.radio.web.Station
import io.github.usernamealreadytakensht.radio.web.StationOrder
import org.json.JSONArray
import org.json.JSONObject

/** A favourite of any source. */
sealed class Favorite {
    abstract val name: String
    abstract val key: String

    data class Web(val station: Station) : Favorite() {
        override val name get() = station.name
        override val key get() = "web:${station.uuid}"
    }

    /** [demod]: the mode on "More bands"; AM for an FM or a plain AM station. */
    data class Tuned(val mode: SdrMode, val frequencyHz: Long, override val name: String, val demod: Demod = Demod.AM) : Favorite() {
        override val key get() = "${mode.name}:$frequencyHz" + if (demod == Demod.AM) "" else ":${demod.name}"
    }

    data class Dab(val station: DabStation) : Favorite() {
        override val name get() = station.label
        override val key get() = "dab:${station.channel}:${station.sid}"
    }
}

/** Favourites, receiver settings and DAB+ scan results, kept in the app's preferences as JSON. */
class Storage(context: Context) {
    private val prefs = context.getSharedPreferences("radio", Context.MODE_PRIVATE)

    private companion object {
        /** The favourites and the results of the FM and DAB+ scans. */
        val STATION_KEYS = listOf("favorites", "fm", "dab")
    }

    fun loadFavorites(): List<Favorite> = runCatching {
        val a = JSONArray(prefs.getString("favorites", "[]"))
        (0 until a.length()).mapNotNull { parseFavorite(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun saveFavorites(list: List<Favorite>) {
        val a = JSONArray()
        list.forEach { a.put(favoriteJson(it)) }
        prefs.edit().putString("favorites", a.toString()).apply()
    }

    /** The receiver settings as they were left: source, frequencies, gain, Bias-T, AM options. */
    /**
     * Forgets everything kept here, or everything but the favourites and the stations the
     * scans found with [keepStations]. Written before returning: the app restarts right after.
     */
    fun reset(keepStations: Boolean) {
        val kept = if (keepStations) STATION_KEYS.associateWith { prefs.getString(it, null) } else emptyMap()
        // "More bands" is written as off: left out, the favourites kept would turn it back on,
        // as they do for someone coming from a version without the setting.
        val edit = prefs.edit().clear().putBoolean("moreBands", false)
        for ((key, value) in kept) if (value != null) edit.putString(key, value)
        edit.commit()
    }

    fun loadSdr(): SdrState {
        val d = SdrState()
        val s = d.copy(
            source = prefs.getString("source", null)?.let { name -> SdrSource.entries.firstOrNull { it.name == name } }
                ?: if (prefs.getBoolean("network", false)) SdrSource.NETWORK else SdrSource.LOCAL,
            host = prefs.getString("host", null) ?: d.host,
            port = prefs.getString("port", null) ?: d.port,
            fmHz = prefs.getLong("fmHz", d.fmHz),
            amHz = prefs.getLong("amHz", if (Region.americas) 1_010_000 else d.amHz),
            autoGain = prefs.getBoolean("autoGain", d.autoGain),
            gainDb = prefs.getFloat("gainDb", d.gainDb),
            directSampling = prefs.getBoolean("directSampling", d.directSampling),
            amBandwidth = prefs.getString("amBandwidth", null)
                ?.let { name -> AmBandwidth.entries.firstOrNull { it.name == name } } ?: d.amBandwidth,
            biasTee = prefs.getBoolean("biasTee", d.biasTee),
            rds = prefs.getBoolean("rds", d.rds),
            fmMono = prefs.getBoolean("fmMono", d.fmMono),
            squelchFm = prefs.getFloat("squelchFm", SQUELCH_OFF).takeIf { it > SQUELCH_OFF },
            squelchAm = prefs.getFloat("squelchAm", SQUELCH_OFF).takeIf { it > SQUELCH_OFF },
            seek = prefs.getString("seek", null)?.let { name -> SeekSensitivity.entries.firstOrNull { it.name == name } } ?: d.seek,
            ppm = prefs.getInt("ppm", d.ppm),
            region = prefs.getString("region", null)
                ?.let { name -> RegionChoice.entries.firstOrNull { it.name == name } } ?: d.region,
            demod = prefs.getString("demod", null)?.let { name -> Demod.entries.firstOrNull { it.name == name } } ?: d.demod,
            stepHz = prefs.getLong("stepHz", d.stepHz),
        )
        Region.choice = s.region
        val mw = Region.mwMin..Region.mwMax
        // Before "More bands" existed the AM tab had shortwave, a bandwidth and a squelch:
        // whoever used one of them keeps them, on "More bands".
        val more = if (prefs.contains("moreBands")) {
            prefs.getBoolean("moreBands", false)
        } else {
            s.amHz !in mw || s.amBandwidth != AmBandwidth.NORMAL || s.squelchAm != null ||
                loadFavorites().any { it is Favorite.Tuned && it.mode == SdrMode.AM && (it.frequencyHz !in mw || it.demod != Demod.AM) }
        }
        return if (more) {
            s.copy(moreBands = true, stepHz = if (prefs.contains("stepHz")) s.stepHz else defaultStep(s.amHz, s.demod))
        } else {
            // On the grid of the region, which follows the phone's country when left on Auto.
            s.copy(
                demod = Demod.AM, amBandwidth = AmBandwidth.NORMAL, squelchAm = null,
                amHz = if (s.amHz in mw) Region.snapToMw(s.amHz) else Band.MW.startHz,
            )
        }
    }

    fun saveSdr(s: SdrState) {
        prefs.edit()
            .putString("source", s.source.name).putString("host", s.host).putString("port", s.port)
            .putLong("fmHz", s.fmHz).putLong("amHz", s.amHz)
            .putBoolean("autoGain", s.autoGain).putFloat("gainDb", s.gainDb)
            .putBoolean("directSampling", s.directSampling).putString("amBandwidth", s.amBandwidth.name)
            .putBoolean("biasTee", s.biasTee).putString("region", s.region.name).putBoolean("rds", s.rds).putInt("ppm", s.ppm)
            .putBoolean("fmMono", s.fmMono).putString("seek", s.seek.name)
            .putFloat("squelchFm", s.squelchFm ?: SQUELCH_OFF).putFloat("squelchAm", s.squelchAm ?: SQUELCH_OFF)
            .putBoolean("moreBands", s.moreBands).putString("demod", s.demod.name).putLong("stepHz", s.stepHz)
            .apply()
    }

    /** Whether station logos are fetched (from each station's own site). */
    var logos: Boolean
        get() = prefs.getBoolean("logos", true)
        set(value) = prefs.edit().putBoolean("logos", value).apply()

    fun loadAlarm() = AlarmConfig(
        enabled = prefs.getBoolean("alarmOn", false),
        hour = prefs.getInt("alarmHour", 7).coerceIn(0, 23),
        minute = prefs.getInt("alarmMinute", 0).coerceIn(0, 59),
        daily = prefs.getBoolean("alarmDaily", true),
        favoriteKey = prefs.getString("alarmStation", null),
    )

    fun saveAlarm(a: AlarmConfig) {
        prefs.edit().putBoolean("alarmOn", a.enabled).putInt("alarmHour", a.hour).putInt("alarmMinute", a.minute)
            .putBoolean("alarmDaily", a.daily).putString("alarmStation", a.favoriteKey).apply()
    }

    /** Whether the webradio stations listened to are remembered. */
    var recent: Boolean
        get() = prefs.getBoolean("recent", true)
        set(value) = prefs.edit().putBoolean("recent", value).apply()

    /** The webradio stations listened to last, the latest first. */
    fun loadRecents(): List<Station> = runCatching {
        val a = JSONArray(prefs.getString("recentStations", "[]"))
        (0 until a.length()).mapNotNull { (parseFavorite(a.getJSONObject(it)) as? Favorite.Web)?.station }
    }.getOrDefault(emptyList())

    fun saveRecents(list: List<Station>) {
        val a = JSONArray()
        list.forEach { a.put(favoriteJson(Favorite.Web(it))) }
        prefs.edit().putString("recentStations", a.toString()).apply()
    }

    /** Whether DAB+ audio is evened out as the station asks (dynamic range compression). */
    var dabDrc: Boolean
        get() = prefs.getBoolean("dabDrc", true)
        set(value) = prefs.edit().putBoolean("dabDrc", value).apply()

    /** Whether the line of reception figures shows under the DAB+ station. */
    var dabDetails: Boolean
        get() = prefs.getBoolean("dabDetails", true)
        set(value) = prefs.edit().putBoolean("dabDetails", value).apply()

    /** Whether the pictures DAB+ stations send are received and shown. */
    var slideshow: Boolean
        get() = prefs.getBoolean("slideshow", true)
        set(value) = prefs.edit().putBoolean("slideshow", value).apply()

    /** The proxy for web traffic. */
    fun loadProxy(): ProxyConfig {
        val type = ProxyType.entries.firstOrNull { it.name == prefs.getString("proxyType", null) } ?: ProxyType.NONE
        fun list(key: String) = prefs.getString(key, null)?.lines()?.filter { it.isNotEmpty() }
            ?.map { line -> ProxyServer(line.substringBefore('\t'), line.substringAfter('\t', "")) }
        val http = list("proxyHttp")
        val socks = list("proxySocks")
        // Before several proxies could be set: one address, of the kind chosen.
        val single = ProxyServer(prefs.getString("proxyHost", "") ?: "", prefs.getString("proxyPort", "") ?: "")
            .takeIf { http == null && socks == null && it.host.isNotEmpty() }
        return ProxyConfig(
            type = type,
            http = http ?: listOfNotNull(single.takeIf { type == ProxyType.HTTP }),
            socks = socks ?: listOfNotNull(single.takeIf { type == ProxyType.SOCKS }),
            direct = prefs.getBoolean("proxyDirect", false),
        )
    }

    fun saveProxy(p: ProxyConfig) {
        fun lines(servers: List<ProxyServer>) = servers.joinToString("\n") { "${it.host}\t${it.port}" }
        prefs.edit().putString("proxyType", p.type.name).putString("proxyHttp", lines(p.http)).putString("proxySocks", lines(p.socks))
            .putBoolean("proxyDirect", p.direct).apply()
    }

    /** The webradio filters; the country is kept only when it is not the phone's. */
    fun loadWebFilters(d: WebState): WebState = d.copy(
        countryOnly = prefs.getBoolean("webCountryOnly", d.countryOnly),
        countryCode = prefs.getString("webCountry", null) ?: d.countryCode,
        language = prefs.getString("webLanguage", null),
        genre = prefs.getString("webGenre", null),
        minBitrate = prefs.getInt("webBitrate", d.minBitrate),
        order = StationOrder.entries.firstOrNull { it.name == prefs.getString("webOrder", null) } ?: d.order,
    )

    fun saveWebFilters(s: WebState) {
        prefs.edit()
            .putBoolean("webCountryOnly", s.countryOnly)
            .putString("webCountry", s.countryCode.takeIf { it != java.util.Locale.getDefault().country })
            .putString("webLanguage", s.language)
            .putString("webGenre", s.genre)
            .putInt("webBitrate", s.minBitrate)
            .putString("webOrder", s.order.name)
            .apply()
    }

    fun loadFmStations(): List<FmStation> = runCatching {
        val a = JSONArray(prefs.getString("fm", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> FmStation(o.getLong("hz"), o.optString("name").ifEmpty { null }) } }
    }.getOrDefault(emptyList())

    fun saveFmStations(list: List<FmStation>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("hz", it.hz).put("name", it.name ?: "")) }
        prefs.edit().putString("fm", a.toString()).apply()
    }

    fun loadDabStations(): List<DabStation> = runCatching {
        val a = JSONArray(prefs.getString("dab", "[]"))
        (0 until a.length()).map { dabStation(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun saveDabStations(list: List<DabStation>) {
        val a = JSONArray()
        list.forEach { a.put(dabJson(it)) }
        prefs.edit().putString("dab", a.toString()).apply()
    }

    private fun dabJson(s: DabStation) = JSONObject()
        .put("channel", s.channel).put("ensemble", s.ensemble).put("sid", s.sid)
        .put("label", s.label).put("bitrate", s.bitrateKbps)

    private fun dabStation(o: JSONObject) = DabStation(
        o.getString("channel"), o.getString("ensemble"), o.getInt("sid"), o.getString("label"), o.optInt("bitrate"),
    )

    private fun favoriteJson(f: Favorite): JSONObject = when (f) {
        is Favorite.Web -> JSONObject().put("type", "web")
            .put("uuid", f.station.uuid).put("name", f.station.name).put("url", f.station.url)
            .put("favicon", f.station.favicon ?: "").put("tags", f.station.tags)
            .put("codec", f.station.codec).put("bitrate", f.station.bitrate)
        is Favorite.Tuned -> JSONObject().put("type", f.mode.name).put("hz", f.frequencyHz).put("name", f.name)
            .apply { if (f.demod != Demod.AM) put("demod", f.demod.name) }
        is Favorite.Dab -> dabJson(f.station).put("type", "dab")
    }

    private fun parseFavorite(o: JSONObject): Favorite? = when (o.getString("type")) {
        "web" -> Favorite.Web(
            Station(
                o.getString("uuid"), o.getString("name"), o.getString("url"),
                o.optString("favicon").ifEmpty { null }, o.optString("tags"), o.optString("codec"), o.optInt("bitrate"),
            ),
        )
        "FM", "AM" -> Favorite.Tuned(
            SdrMode.valueOf(o.getString("type")), o.getLong("hz"), o.getString("name"),
            Demod.entries.firstOrNull { it.name == o.optString("demod") } ?: Demod.AM,
        )
        "dab" -> Favorite.Dab(dabStation(o))
        else -> null
    }
}

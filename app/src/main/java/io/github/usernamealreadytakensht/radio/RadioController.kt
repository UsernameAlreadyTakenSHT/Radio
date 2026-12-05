package io.github.usernamealreadytakensht.radio

import java.util.Locale
import android.app.Application
import android.content.Context
import android.os.SystemClock
import io.github.usernamealreadytakensht.radio.dab.DabChannel
import io.github.usernamealreadytakensht.radio.dab.DabReceiver
import io.github.usernamealreadytakensht.radio.dab.DabStation
import io.github.usernamealreadytakensht.radio.dab.DabStatus
import io.github.usernamealreadytakensht.radio.dab.DAB_CHANNELS
import io.github.usernamealreadytakensht.radio.dab.dabChannel
import io.github.usernamealreadytakensht.radio.dsp.RdsInfo
import io.github.usernamealreadytakensht.radio.dsp.bandPeaks
import io.github.usernamealreadytakensht.radio.sdr.Gain
import io.github.usernamealreadytakensht.radio.sdr.RtlSdrDriver
import io.github.usernamealreadytakensht.radio.sdr.SdrMode
import io.github.usernamealreadytakensht.radio.sdr.SdrReceiver
import io.github.usernamealreadytakensht.radio.sdr.UsbKey
import io.github.usernamealreadytakensht.radio.sdr.UsbKeyException
import io.github.usernamealreadytakensht.radio.ui.formatFrequency
import io.github.usernamealreadytakensht.radio.web.RadioBrowser
import io.github.usernamealreadytakensht.radio.web.Country
import io.github.usernamealreadytakensht.radio.web.ProxyConfig
import io.github.usernamealreadytakensht.radio.web.ProxyServer
import io.github.usernamealreadytakensht.radio.web.ProxyType
import io.github.usernamealreadytakensht.radio.web.Station
import io.github.usernamealreadytakensht.radio.web.StationFilters
import io.github.usernamealreadytakensht.radio.web.StationOrder
import io.github.usernamealreadytakensht.radio.web.WebCache
import io.github.usernamealreadytakensht.radio.web.WebProxy
import io.github.usernamealreadytakensht.radio.ui.Logos
import io.github.usernamealreadytakensht.radio.web.WebPlayer
import kotlinx.coroutines.CoroutineScope
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/** The name of a country from its ISO 3166 code, in the phone's language. */
fun countryName(code: String): String =
    runCatching { Locale.Builder().setRegion(code).build().displayCountry }.getOrDefault("").ifEmpty { code.ifEmpty { "My country" } }

/** How many recent webradio stations are kept. */
const val RECENT_STATIONS = 15

/** How long a webradio station must play to count as listened to. */
private const val RECENT_AFTER_MS = 10_000L

data class WebState(
    val query: String = "",
    /** Only the stations of [countryCode], or those of the whole world. */
    val countryOnly: Boolean = true,
    /** The phone's country, unless another was picked. */
    val countryCode: String = Locale.getDefault().country,
    /** As the directory spells it ("french"), or null for any. */
    val language: String? = null,
    /** Least bit rate wanted, in kbit/s; 0 for any. */
    val minBitrate: Int = 0,
    val order: StationOrder = StationOrder.POPULAR,
    /** What the country and language filters offer, loaded when the filters are opened. */
    val countries: List<Country> = emptyList(),
    val languages: List<String> = emptyList(),
    val listsLoading: Boolean = false,
    /** Where web traffic goes through, see [WebProxy]. */
    val proxy: ProxyConfig = ProxyConfig(),
    /** Size of the logos and directory answers kept on the device, see [WebCache]. */
    val cacheBytes: Long = 0,
    /** Genre to browse, one of [RadioBrowser.GENRES], or null for all. */
    val genre: String? = null,
    /** Show the stations' logos, fetched from their own sites. */
    val logos: Boolean = true,
    /** Remember the stations listened to, see [RadioController.recents]. */
    val recent: Boolean = true,
    val loading: Boolean = false,
    val stations: List<Station> = emptyList(),
    val error: String? = null,
) {
    /** How many filters differ from a plain search of the phone's country. */
    val activeFilters: Int
        get() = listOf(
            genre != null,
            !countryOnly || countryCode != Locale.getDefault().country,
            language != null,
            minBitrate > 0,
            order != StationOrder.POPULAR,
        ).count { it }
}

/** Stored for "no squelch". */
const val SQUELCH_OFF = -1000f

/**
 * How much a frequency must stand out of the noise for the search to stop on it: [seekDb]
 * for the seek, [scanDb] for the FM scan, which compares each frequency with its neighbours.
 */
enum class SeekSensitivity(val label: String, val seekDb: Float, val scanDb: Float) {
    ALL("All", 6f, 5f),
    NORMAL("Normal", 10f, 8f),
    STRONG("Strong only", 16f, 14f),
}

/** [LOCAL]: the key on this phone, driven by the app; [DRIVER]: through the "RTL-SDR driver" app; [NETWORK]: an rtl_tcp server. */
enum class SdrSource { LOCAL, DRIVER, NETWORK }

/** An FM station found by a scan of the band; [name] from RDS when it sends one. */
data class FmStation(val hz: Long, val name: String?)

/** AM channel filter: half-bandwidth in Hz. */
enum class AmBandwidth(val hz: Double, val label: String) {
    NARROW(3_000.0, "Narrow"),
    NORMAL(5_000.0, "Normal"),
    WIDE(8_000.0, "Wide"),
}

data class SeekRange(val min: Long, val max: Long, val step: Long, val limit: Int)

data class SdrState(
    val source: SdrSource = SdrSource.LOCAL,
    val host: String = "192.168.1.10",
    val port: String = "1234",
    val fmHz: Long = 98_000_000,
    val amHz: Long = 1_008_000,
    val autoGain: Boolean = true,
    val gainDb: Float = 30f,
    /** HF through the RTL2832's Q branch, for keys without an upconverter (V3). */
    val directSampling: Boolean = false,
    val amBandwidth: AmBandwidth = AmBandwidth.NORMAL,
    /** 4.5 V on the antenna socket, for active antennas only. */
    val biasTee: Boolean = false,
    val region: RegionChoice = RegionChoice.AUTO,
    /** Correction of the key's crystal, in parts per million. */
    val ppm: Int = 0,
    /** Read the station name and text in FM. */
    val rds: Boolean = true,
    /** Level in dBFS under which FM is muted; null for no squelch. */
    val squelchFm: Float? = null,
    /** The same in AM, where levels are lower. */
    val squelchAm: Float? = null,
    /** The AM tab is "More bands": any frequency the key receives, in [demod]. */
    val moreBands: Boolean = false,
    val demod: Demod = Demod.AM,
    /** What the − and + buttons and the seek move by, on "More bands". */
    val stepHz: Long = 9_000,
    /** FM stays mono, even on a stereo station. */
    val fmMono: Boolean = false,
    /** Which stations the seek and the FM scan stop on. */
    val seek: SeekSensitivity = SeekSensitivity.NORMAL,
    /** What RDS says about the FM station being received. */
    val rdsInfo: RdsInfo? = null,
    /** Frequency [signalDb] was measured on. */
    val signalHz: Long = 0,
    val fmStations: List<FmStation> = emptyList(),
    /** What the FM band scan is doing, null when it is not running; 0–1 in [scanFraction]. */
    val scanProgress: String? = null,
    val scanFraction: Float = 0f,
    /** Mode being received; null when stopped. */
    val activeMode: SdrMode? = null,
    val connecting: Boolean = false,
    val seeking: Boolean = false,
    val tuner: String? = null,
    val signalDb: Float? = null,
    val stereo: Boolean = false,
    val error: String? = null,
) {
    fun frequency(mode: SdrMode) = if (mode == SdrMode.FM) fmHz else amHz
    fun squelch(mode: SdrMode) = if (mode == SdrMode.FM) squelchFm else squelchAm

    /** The AM tab as "More bands". */
    fun more(mode: SdrMode) = mode == SdrMode.AM && moreBands

    /** Whether the tab of its mode lists [f]: plain AM keeps to its medium-wave stations. */
    fun lists(f: Favorite.Tuned) =
        f.mode == SdrMode.FM || moreBands || (f.demod == Demod.AM && f.frequencyHz in Region.mwMin..Region.mwMax)

    /**
     * Lowest and highest frequency and step of a seek of [mode] from where it is tuned, and
     * the steps after which it gives up: on "More bands" it stays in the band, on the grid
     * of the step, for about a minute and a half.
     */
    fun seekRange(mode: SdrMode): SeekRange {
        val hz = frequency(mode)
        if (!more(mode)) return tuningBand(mode, hz).let { (min, max, step) -> SeekRange(min, max, step, Int.MAX_VALUE) }
        val band = Band.of(hz)
        return SeekRange((band.minHz + stepHz - 1) / stepHz * stepHz, band.maxHz / stepHz * stepHz, stepHz, 600)
    }

    /** A seek by steps of 10 or 100 Hz would stop on every side of every station. */
    fun canSeek(mode: SdrMode) = !more(mode) || stepHz >= 1_000

    /** "FM", "AM", or the mode chosen on "More bands". */
    fun label(mode: SdrMode) = if (mode == SdrMode.FM) "FM" else demod.label
    val gain get() = Gain(if (autoGain) null else (gainDb * 10).roundToInt())
}

data class DabState(
    val stations: List<DabStation> = emptyList(),
    val scanning: Boolean = false,
    val scanProgress: String? = null,
    /** 0–1 while scanning. */
    val scanFraction: Float? = null,
    /** Station playing, or the channel being scanned. */
    val playing: DabStation? = null,
    val connecting: Boolean = false,
    val status: DabStatus? = null,
    val error: String? = null,
    /** Whether the stations' pictures (slideshow) are received. */
    val slideshow: Boolean = true,
    /** Whether DAB+ audio is evened out as the station asks. */
    val drc: Boolean = true,
    /** Whether the line of reception figures shows under the station. */
    val details: Boolean = true,
    /** The last picture the station playing sent, decoded. */
    val picture: Bitmap? = null,
) {
    /** Clears everything the scan shows, whatever ended it. */
    fun scanEnded() = copy(scanning = false, scanProgress = null, scanFraction = null)
}

/**
 * Everything the app plays and knows, for the screen to show and command. There is one for the
 * whole process, not one per screen: with [ListeningService] in the foreground, FM, AM and DAB+
 * go on when the app is swiped away, and the screen finds them again when it comes back.
 */
class RadioController private constructor(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val storage = Storage(app)

    /** What to start again when a call ends, and the title shown meanwhile. */
    private var resume: (() -> Unit)? = null
    private var pausedTitle = ""

    /**
     * A call, another player or unplugged headphones stop FM, AM and DAB+. After a call (the
     * sound was only borrowed) what was playing starts again.
     */
    private val focus = AudioFocus(app, onLost = ::pauseForFocus, onGain = {
        val start = resume
        resume = null
        start?.invoke()
    })

    private fun pauseForFocus(transient: Boolean) {
        val s = _sdr.value
        val d = _dab.value
        val mode = s.activeMode
        val station = d.playing.takeIf { !d.scanning }
        resume = when {
            !transient -> null
            // The driver app is opened by a screen of this app: not from the background, where
            // a call usually leaves it. Better stopped than "resumes after the call" for ever.
            mode != null && s.source == SdrSource.DRIVER -> null
            station != null && s.source == SdrSource.DRIVER -> null
            mode != null -> { -> requestSdr(mode) }
            station != null -> { -> playDab(station) }
            else -> null
        }
        pausedTitle = when {
            mode != null -> s.rdsInfo?.name ?: "${s.label(mode)} ${formatFrequency(mode, s.frequency(mode))}"
            else -> station?.label ?: ""
        }
        stopSdr()
        stopDab()
    }

    // ---- Favourites ----

    private val _favorites = MutableStateFlow(storage.loadFavorites())
    val favorites = _favorites.asStateFlow()

    fun isFavorite(key: String) = _favorites.value.any { it.key == key }

    fun toggleFavorite(f: Favorite) {
        val list = _favorites.updateAndGet { list ->
            if (list.any { it.key == f.key }) list.filterNot { it.key == f.key } else list + f
        }
        storage.saveFavorites(list)
        dropOrphanAlarm()
    }

    // ---- Alarm ----

    private val _alarm = MutableStateFlow(storage.loadAlarm())
    val alarm = _alarm.asStateFlow()

    /**
     * The favourites the alarm can start by itself: the webradio ones. FM, AM and DAB+ need
     * the key, whose driver app only the screen can open.
     */
    val alarmChoices: StateFlow<List<Favorite>> =
        _favorites.map { list -> list.filterIsInstance<Favorite.Web>() }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun setAlarm(change: (AlarmConfig) -> AlarmConfig) {
        val alarm = _alarm.updateAndGet(change)
        storage.saveAlarm(alarm)
        Alarm.schedule(app, alarm)
    }

    /** After a restart or a change of the clock: the system alarm is set again. */
    fun rescheduleAlarm() = Alarm.schedule(app, _alarm.value)

    /**
     * The alarm's station is no longer a favourite: the alarm is turned off and forgets it.
     * Left on, it would wake the phone to play nothing, with a switch that shows "off" and
     * cannot turn it off, and would ring again the day the station is starred once more.
     */
    private fun dropOrphanAlarm() {
        val key = _alarm.value.favoriteKey ?: return
        if (_favorites.value.none { it is Favorite.Web && it.key == key }) setAlarm { it.copy(enabled = false, favoriteKey = null) }
    }

    /** The alarm fires: its station starts, and the alarm is set for tomorrow or turned off. */
    fun ringAlarm() {
        val a = _alarm.value
        val station = _favorites.value.firstOrNull { it.key == a.favoriteKey }.takeIf { a.enabled }
        if (station is Favorite.Web) playWeb(station.station, insist = true)
        setAlarm { if (it.daily) it else it.copy(enabled = false) }
    }

    fun playFavorite(f: Favorite) = when (f) {
        is Favorite.Web -> playWeb(f.station)
        is Favorite.Tuned -> playTuned(f.mode, f.frequencyHz, f.demod)
        is Favorite.Dab -> playDab(f.station)
    }

    // ---- Sleep timer ----

    private val _sleepAt = MutableStateFlow<Long?>(null)

    /** elapsedRealtime at which everything stops, or null. */
    val sleepAt = _sleepAt.asStateFlow()
    private var sleepJob: Job? = null

    fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null) {
            _sleepAt.value = null
            return
        }
        _sleepAt.value = SystemClock.elapsedRealtime() + minutes * 60_000L
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            _sleepAt.value = null
            stopAll()
        }
    }

    // ---- Webradio ----

    private val _web = MutableStateFlow(storage.loadWebFilters(WebState(logos = storage.logos, recent = storage.recent, proxy = storage.loadProxy())))
    val web = _web.asStateFlow()

    private val webPlayer = WebPlayer(app)
    val nowPlaying = webPlayer.nowPlaying

    private var searchJob: Job? = null

    init {
        // The system forgets its alarms when the app is updated.
        rescheduleAlarm()
        dropOrphanAlarm()
        // Before the first connection.
        WebProxy.config = _web.value.proxy
        WebCache.init(app.cacheDir)
        search()
        scope.launch {
            ListeningService.commands.collect {
                when (it) {
                    ListeningService.Command.STOP -> stopAll()
                    ListeningService.Command.NEXT -> skip(1)
                    ListeningService.Command.PREVIOUS -> skip(-1)
                }
            }
        }
    }

    fun setQuery(query: String) = _web.update { it.copy(query = query) }

    /** Picks a genre, or drops it when it is the current one. */
    fun toggleGenre(genre: String) = filter { it.copy(genre = genre.takeIf { g -> g != it.genre }) }

    fun setLogos(on: Boolean) {
        storage.logos = on
        _web.update { it.copy(logos = on) }
    }

    /** Measures the cache, for the Settings page. */
    fun refreshCacheSize() {
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { WebCache.size() }
            _web.update { it.copy(cacheBytes = bytes) }
        }
    }

    fun clearCache() {
        scope.launch {
            withContext(Dispatchers.IO) { WebCache.clear() }
            Logos.forget()
            _web.update { it.copy(cacheBytes = 0, countries = emptyList(), languages = emptyList()) }
        }
    }

    /** The route the last web connection took, see [WebProxy.use]. */
    val proxyUse = WebProxy.use

    /** The kind of proxy tried first; a first entry to fill in comes with it. */
    fun setProxyType(type: ProxyType) = setProxy {
        val p = it.copy(type = type)
        if (type != ProxyType.NONE && p.servers(type).isEmpty()) p.withServers(type, listOf(blankProxy(type))) else p
    }

    private fun blankProxy(kind: ProxyType) = ProxyServer(port = kind.defaultPort.toString())

    private fun editProxy(kind: ProxyType, index: Int, change: (ProxyServer) -> ProxyServer) = setProxy(typed = true) {
        it.withServers(kind, it.servers(kind).mapIndexed { i, s -> if (i == index) change(s) else s })
    }

    /** One more proxy of [kind], tried after those already there. */
    fun addProxy(kind: ProxyType) = setProxy { it.withServers(kind, it.servers(kind) + blankProxy(kind)) }

    fun removeProxy(kind: ProxyType, index: Int) = setProxy { it.withServers(kind, it.servers(kind).filterIndexed { i, _ -> i != index }) }

    fun setProxyHost(kind: ProxyType, index: Int, host: String) = editProxy(kind, index) { it.copy(host = host.trim()) }

    fun setProxyPort(kind: ProxyType, index: Int, port: String) = editProxy(kind, index) { it.copy(port = port.filter(Char::isDigit).take(5)) }

    /** Whether to connect without a proxy once none answers. */
    fun setProxyDirect(on: Boolean) = setProxy { it.copy(direct = on) }

    private var proxyApply: Job? = null

    /**
     * New settings cut the connections under way, a stream that plays included, which then
     * connects again the new way. An address being [typed] is applied once the typing stops:
     * "10.0.0.1" on the way to "10.0.0.12" is not a proxy to send anything to.
     */
    private fun setProxy(typed: Boolean = false, change: (ProxyConfig) -> ProxyConfig) {
        val proxy = _web.updateAndGet { it.copy(proxy = change(it.proxy)) }.proxy
        storage.saveProxy(proxy)
        proxyApply?.cancel()
        if (typed) {
            proxyApply = scope.launch {
                delay(PROXY_TYPING_MS)
                WebProxy.config = proxy
            }
        } else {
            WebProxy.config = proxy
        }
    }

    fun setCountryOnly(on: Boolean) = filter { it.copy(countryOnly = on) }

    /** A country by its code, or the whole world with null. */
    fun setCountry(code: String?) = filter { if (code == null) it.copy(countryOnly = false) else it.copy(countryOnly = true, countryCode = code) }

    fun setLanguage(language: String?) = filter { it.copy(language = language) }

    fun setMinBitrate(kbps: Int) = filter { it.copy(minBitrate = kbps) }

    fun setOrder(order: StationOrder) = filter { it.copy(order = order) }

    fun resetFilters() = filter {
        it.copy(genre = null, countryOnly = true, countryCode = Locale.getDefault().country, language = null, minBitrate = 0, order = StationOrder.POPULAR)
    }

    /** Changes a filter, remembers it and searches again. */
    private fun filter(change: (WebState) -> WebState) {
        storage.saveWebFilters(_web.updateAndGet(change))
        search()
    }

    /** Fetches the countries and languages the filters offer, once. */
    fun loadFilterLists() {
        val s = _web.value
        if (s.listsLoading || (s.countries.isNotEmpty() && s.languages.isNotEmpty())) return
        _web.update { it.copy(listsLoading = true) }
        scope.launch {
            val countries = runCatching { RadioBrowser.countries() }.getOrDefault(emptyList())
            val languages = runCatching { RadioBrowser.languages() }.getOrDefault(emptyList())
            _web.update { it.copy(countries = countries, languages = languages, listsLoading = false) }
        }
    }

    fun search() {
        searchJob?.cancel()
        val s = _web.value
        searchJob = scope.launch {
            _web.update { it.copy(loading = true, error = null) }
            val filters = StationFilters(
                countryCode = s.countryCode.takeIf { s.countryOnly && it.isNotEmpty() },
                tag = s.genre,
                language = s.language,
                minBitrate = s.minBitrate,
                order = s.order,
            )
            // What this search gave last time shows at once; the directory's answer replaces it.
            val saved = RadioBrowser.savedSearch(s.query, filters)
            if (saved != null) _web.update { it.copy(stations = saved) }
            try {
                val stations = RadioBrowser.search(s.query, filters)
                _web.update { it.copy(loading = false, stations = stations) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val through = if (WebProxy.active) " through the proxy" else ""
                val kept = if (saved != null) " Showing the list saved earlier." else ""
                _web.update { it.copy(loading = false, error = "Station directory unreachable$through: ${e.message}.$kept") }
            }
        }
    }

    /**
     * Next or previous station, from the notification or a headset: among the favourites and
     * the scanned stations of what is playing, or a seek when there are none.
     */
    private fun skip(direction: Int) {
        val s = _sdr.value
        val d = _dab.value
        val mode = s.activeMode
        if (mode != null) {
            // The stations the tab lists, each with its mode on "More bands", in the order of the dial.
            val order = compareBy<Pair<Long, Demod>>({ it.first }, { it.second.ordinal })
            val current = s.frequency(mode) to if (mode == SdrMode.AM) s.demod else Demod.AM
            val known = (
                _favorites.value.filterIsInstance<Favorite.Tuned>().filter { it.mode == mode && s.lists(it) }
                    .map { it.frequencyHz to it.demod } +
                    if (mode == SdrMode.FM) s.fmStations.map { it.hz to Demod.AM } else emptyList()
                ).distinct().sortedWith(order)
            val target = if (direction > 0) {
                known.firstOrNull { order.compare(it, current) > 0 } ?: known.firstOrNull()
            } else {
                known.lastOrNull { order.compare(it, current) < 0 } ?: known.lastOrNull()
            }
            if (target != null) {
                if (target != current) playTuned(mode, target.first, target.second)
            } else if (s.canSeek(mode)) {
                val range = s.seekRange(mode)
                seek(mode, direction, range.min, range.max, range.step, range.limit)
            }
        } else if (d.playing != null && d.stations.size > 1) {
            val at = d.stations.indexOfFirst { it.channel == d.playing.channel && it.sid == d.playing.sid }
            playDab(d.stations[(at + direction + d.stations.size) % d.stations.size])
        }
    }

    /** [insist]: started from the background by the alarm, see [WebPlayer.play]. */
    fun playWeb(station: Station, insist: Boolean = false) {
        resume = null
        stopSdr()
        stopDab()
        webPlayer.play(station, insist)
        // Listened to for a while, without an error: worth remembering. A station only tried is not.
        recentJob?.cancel()
        if (_web.value.recent) {
            recentJob = scope.launch {
                delay(RECENT_AFTER_MS)
                val now = nowPlaying.value
                if (now?.station == station.name && now.error == null) {
                    val list = _recents.updateAndGet { old -> (listOf(station) + old.filterNot { it.uuid == station.uuid }).take(RECENT_STATIONS) }
                    storage.saveRecents(list)
                }
            }
        }
    }

    // ---- Recent webradio stations ----

    private val _recents = MutableStateFlow(if (storage.recent) storage.loadRecents() else emptyList())

    /** The webradio stations listened to last, the latest first. */
    val recents = _recents.asStateFlow()
    private var recentJob: Job? = null

    fun removeRecent(station: Station) {
        storage.saveRecents(_recents.updateAndGet { list -> list.filterNot { it.uuid == station.uuid } })
    }

    fun clearRecents() {
        _recents.value = emptyList()
        storage.saveRecents(emptyList())
    }

    /** Turned off, the list is forgotten. */
    fun setRecent(on: Boolean) {
        storage.recent = on
        _web.update { it.copy(recent = on) }
        if (!on) {
            recentJob?.cancel()
            clearRecents()
        }
    }

    // ---- Connection to the key ----

    /** Set while the UI must start the driver app; it then calls [onDriverResult]. */
    private val _driverRequest = MutableStateFlow(false)
    val driverRequest = _driverRequest.asStateFlow()
    private var pendingStart: ((String, Int) -> Unit)? = null
    private var pendingFail: ((String) -> Unit)? = null
    private var keyJob: Job? = null
    private var keyRelease: Job? = null

    /**
     * Lets go of the key on this phone a moment after the last receiver stopped: the tuner
     * goes to sleep, and other apps can have the key. Not at once: FM to DAB+ keeps it.
     */
    private fun releaseKeyLater() {
        keyRelease?.cancel()
        keyRelease = scope.launch {
            delay(KEY_RELEASE_MS)
            if (!receiver.running && !dab.running && keyJob?.isActive != true) withContext(Dispatchers.IO) { UsbKey.close() }
        }
    }

    /**
     * Gives up a start that waits for the key to open, for the USB permission or for the
     * driver app: a stop asked meanwhile must not be followed by the station starting anyway,
     * with nothing on screen to stop it.
     */
    private fun cancelPendingStart() {
        keyJob?.cancel()
        pendingStart = null
        pendingFail = null
        _driverRequest.value = false
    }

    /** Gets an rtl_tcp server (opening the key on this phone, or starting the driver app), then runs [start]. */
    private fun withServer(start: (host: String, port: Int) -> Unit, fail: (String) -> Unit) {
        val s = _sdr.value
        keyRelease?.cancel()
        keyJob?.cancel()
        if (s.source == SdrSource.LOCAL) {
            // The key serves one client: the receivers let go of it first.
            receiver.stop()
            dab.stop()
            keyJob = scope.launch {
                try {
                    val port = UsbKey.open(app)
                    start(UsbKey.HOST, port)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Android's own refusals too: a key unplugged just as it is opened.
                    stopSdr()
                    stopDab()
                    fail((e as? UsbKeyException)?.message ?: "Could not open the key")
                }
            }
        } else if (s.source == SdrSource.NETWORK) {
            val port = s.port.toIntOrNull()
            if (s.host.isEmpty() || port == null || port !in 1..65535) {
                fail("Invalid rtl_tcp server address or port")
            } else {
                start(s.host, port)
            }
        } else {
            // The driver serves one client: let go of the key before asking it to start again.
            receiver.stop()
            dab.stop()
            pendingStart = start
            pendingFail = fail
            _driverRequest.value = true
        }
    }

    fun onDriverResult(error: String?) {
        _driverRequest.value = false
        val start = pendingStart
        val fail = pendingFail
        pendingStart = null
        pendingFail = null
        if (error == null) {
            start?.invoke(RtlSdrDriver.HOST, RtlSdrDriver.PORT)
        } else {
            // Nothing receives any more: what the screen shows must say so.
            stopSdr()
            stopDab()
            fail?.invoke(error)
        }
    }

    private fun updateNotification() {
        val s = _sdr.value
        val d = _dab.value
        val mode = s.activeMode
        // Title and second line of the notification, the lock screen and Bluetooth displays.
        val shown: Pair<String, String>? = when {
            mode != null -> {
                val frequency = "${s.label(mode)} ${formatFrequency(mode, s.frequency(mode))}"
                val name = s.rdsInfo?.name
                (name ?: frequency) to (s.rdsInfo?.text ?: if (name != null) frequency else "")
            }
            d.scanning -> "DAB+" to "Scanning for stations"
            // The notification stays during a call: the service keeps the app alive to resume.
            resume != null && d.playing == null -> pausedTitle to "Paused, resumes after the call"
            d.playing != null -> d.playing.label to (d.status?.text ?: "${d.status?.standard ?: "DAB+"} · ${d.playing.ensemble}")
            else -> null
        }
        // The station's picture illustrates the notification and the lock screen.
        val art = d.picture.takeIf { mode == null && d.playing != null && !d.scanning }
        ListeningService.update(app, shown?.first, shown?.second ?: "", art)
        // Not while scanning: a scan plays nothing.
        focus.setActive(s.activeMode != null || d.playing != null || resume != null)
    }

    // ---- FM / AM ----

    private val _sdr = MutableStateFlow(
        storage.loadSdr().also { Region.choice = it.region }.copy(fmStations = storage.loadFmStations()),
    )
    val sdr = _sdr.asStateFlow()

    private fun saveSettings() = storage.saveSdr(_sdr.value)

    private val receiver = SdrReceiver(object : SdrReceiver.Listener {
        override fun onConnected(tuner: String) = _sdr.update { it.copy(connecting = false, tuner = tuner) }
        override fun onSignal(db: Float, stereo: Boolean, rds: RdsInfo?, frequencyHz: Long) {
            val before = _sdr.value.rdsInfo
            _sdr.update { it.copy(signalDb = db, stereo = stereo, rdsInfo = rds, signalHz = frequencyHz) }
            val name = rds?.name
            if (name != before?.name || rds?.text != before?.text) updateNotification()
            if (name != null && name != before?.name) nameFmStation(frequencyHz, name)
        }

        override fun onStopped(error: String?) {
            _sdr.update { it.copy(activeMode = null, connecting = false, signalDb = null, rdsInfo = null, error = error) }
            updateNotification()
            // Stopped by itself, on an error: the key is let go of all the same.
            scope.launch { releaseKeyLater() }
        }
    })

    fun setSource(source: SdrSource) {
        _sdr.update { it.copy(source = source) }
        saveSettings()
    }

    fun setHost(host: String) {
        _sdr.update { it.copy(host = host.trim()) }
        saveSettings()
    }

    fun setPort(port: String) {
        _sdr.update { it.copy(port = port.filter(Char::isDigit).take(5)) }
        saveSettings()
    }

    fun setDirectSampling(on: Boolean) {
        _sdr.update { it.copy(directSampling = on) }
        saveSettings()
        restartIfActive(SdrMode.AM)
    }

    fun setAmBandwidth(b: AmBandwidth) {
        _sdr.update { it.copy(amBandwidth = b) }
        saveSettings()
        restartIfActive(SdrMode.AM)
    }

    /** Bands kept in memory: where each one was left, to come back to. */
    private val leftAt = HashMap<Band, Long>()

    /**
     * "More bands" on or off. Off, the AM tab is medium-wave AM again and what only
     * "More bands" shows goes back to its usual value.
     */
    fun setMoreBands(on: Boolean) {
        _sdr.update {
            when {
                on -> it.copy(moreBands = true, demod = Demod.AM, stepHz = defaultStep(it.amHz, Demod.AM))
                else -> it.copy(
                    moreBands = false,
                    demod = Demod.AM,
                    amBandwidth = AmBandwidth.NORMAL,
                    squelchAm = null,
                    amHz = if (it.amHz in Region.mwMin..Region.mwMax) it.amHz else Band.MW.startHz,
                )
            }
        }
        saveSettings()
        restartIfActive(SdrMode.AM)
    }

    fun setDemod(demod: Demod) {
        val before = _sdr.value.demod
        if (demod == before) return
        _sdr.update {
            // In and out of single sideband the step follows: fine for the one, by channel for the others.
            it.copy(demod = demod, stepHz = if (demod.sideband != before.sideband) defaultStep(it.amHz, demod) else it.stepHz)
        }
        saveSettings()
        restartIfActive(SdrMode.AM)
    }

    fun setStep(hz: Long) {
        _sdr.update { it.copy(stepHz = hz) }
        saveSettings()
    }

    /** Goes to [band], where it was left or where it starts. */
    fun selectBand(band: Band) {
        val now = _sdr.value.amHz
        if (Band.of(now) == band) return
        leftAt[Band.of(now)] = now
        tuneBands(leftAt[band]?.takeIf { Band.of(it) == band } ?: band.startHz)
    }

    /** A frequency typed or a band chosen on "More bands": mode and step become those used there. */
    fun tuneBands(hz: Long) {
        val to = hz.coerceIn(BANDS_MIN_HZ, BANDS_MAX_HZ)
        val before = _sdr.value
        val demod = if (Band.of(to) != Band.of(before.amHz) || defaultDemod(to) != defaultDemod(before.amHz)) defaultDemod(to) else before.demod
        _sdr.update { it.copy(demod = demod, stepHz = defaultStep(to, demod)) }
        tune(SdrMode.AM, to)
        if (demod != before.demod) restartIfActive(SdrMode.AM)
    }

    fun setPpm(ppm: Int) {
        _sdr.update { it.copy(ppm = ppm) }
        saveSettings()
        receiver.setPpm(ppm)
        dab.setPpm(ppm)
    }

    fun setSquelch(mode: SdrMode, db: Float?) {
        val s = _sdr.updateAndGet { if (mode == SdrMode.FM) it.copy(squelchFm = db) else it.copy(squelchAm = db) }
        saveSettings()
        if (s.activeMode == mode) receiver.setSquelch(db)
    }

    fun setFmMono(on: Boolean) {
        _sdr.update { it.copy(fmMono = on) }
        saveSettings()
        receiver.setMono(on)
    }

    fun setSeekSensitivity(seek: SeekSensitivity) {
        _sdr.update { it.copy(seek = seek) }
        saveSettings()
    }

    fun setRds(on: Boolean) {
        _sdr.update { it.copy(rds = on, rdsInfo = null) }
        saveSettings()
        receiver.setRds(on)
    }

    fun setBiasTee(on: Boolean) {
        _sdr.update { it.copy(biasTee = on) }
        saveSettings()
        // Applied by whichever receiver runs, without reconnecting.
        receiver.setBiasTee(on)
        dab.setBiasTee(on)
    }

    /** Medium-wave grid and FM de-emphasis; the latter needs the FM chain rebuilt. */
    fun setRegion(region: RegionChoice) {
        Region.choice = region
        val before = _sdr.value.amHz
        val s = _sdr.updateAndGet {
            val r = it.copy(region = region)
            val mw = Region.mwMin..Region.mwMax
            when {
                // Plain AM lives on the medium-wave grid, which just changed: 1008 kHz and steps
                // of 10 would pass 2 kHz beside every station.
                !r.moreBands -> r.copy(amHz = if (r.amHz in mw) Region.snapToMw(r.amHz) else Band.MW.startHz)
                // The same on "More bands" for whoever is on that grid.
                r.amHz in mw && r.demod == Demod.AM && (r.stepHz == 9_000L || r.stepHz == 10_000L) ->
                    r.copy(amHz = Region.snapToMw(r.amHz), stepHz = Region.mwStep)
                else -> r
            }
        }
        saveSettings()
        if (s.amHz != before && s.activeMode == SdrMode.AM) {
            receiver.tune(s.amHz)
            updateNotification()
        }
        restartIfActive(SdrMode.FM)
    }

    private fun restartIfActive(mode: SdrMode) {
        if (_sdr.value.activeMode == mode) requestSdr(mode)
    }

    /** Starts FM or AM on the configured source. */
    fun requestSdr(mode: SdrMode) {
        resume = null
        withServer({ host, port -> startSdr(mode, host, port) }, ::onSdrError)
    }

    private fun startSdr(mode: SdrMode, host: String, port: Int) {
        webPlayer.stop()
        stopDab()
        val s = _sdr.updateAndGet {
            it.copy(activeMode = mode, connecting = true, tuner = null, signalDb = null, stereo = false, rdsInfo = null, error = null)
        }
        receiver.start(
            host, port, mode, s.frequency(mode), s.gain, s.directSampling, s.amBandwidth.hz, s.biasTee, s.rds, s.ppm, s.fmMono,
            s.squelch(mode), s.demod,
        )
        updateNotification()
    }

    private fun onSdrError(message: String) {
        _sdr.update { it.copy(activeMode = null, connecting = false, error = message) }
        updateNotification()
    }

    fun stopSdr() {
        cancelPendingStart()
        seekJob?.cancel()
        fmScanJob?.cancel()
        receiver.stop()
        releaseKeyLater()
        _sdr.update { it.copy(activeMode = null, connecting = false, seeking = false, signalDb = null, stereo = false, rdsInfo = null) }
        updateNotification()
    }

    /** A frequency chosen by hand: ends a seek in progress. */
    fun tune(mode: SdrMode, hz: Long) {
        seekJob?.cancel()
        fmScanJob?.cancel()
        setFrequency(mode, hz)
    }

    fun setFrequency(mode: SdrMode, hz: Long) {
        val s = _sdr.updateAndGet { if (mode == SdrMode.FM) it.copy(fmHz = hz, rdsInfo = null) else it.copy(amHz = hz) }
        saveSettings()
        if (s.activeMode == mode) {
            receiver.tune(hz)
            updateNotification()
        }
    }

    fun setAutoGain(auto: Boolean) {
        val s = _sdr.updateAndGet { it.copy(autoGain = auto) }
        saveSettings()
        receiver.setGain(s.gain)
        dab.setGain(s.gain)
    }

    fun setGainDb(db: Float) {
        val s = _sdr.updateAndGet { it.copy(gainDb = db) }
        saveSettings()
        receiver.setGain(s.gain)
        dab.setGain(s.gain)
    }

    private var seekJob: Job? = null

    /** Tunes to [hz] and waits for the first level measured there; null if reception stopped. */
    private suspend fun levelAt(mode: SdrMode, hz: Long): Float? {
        setFrequency(mode, hz)
        val s = withTimeoutOrNull(2_000) {
            _sdr.first { it.activeMode != mode || (it.signalHz == hz && it.signalDb != null) }
        }
        return s?.takeIf { it.activeMode == mode }?.signalDb
    }

    // ---- FM band scan ----

    private var fmScanJob: Job? = null

    /** Tunes to a station of the list or a favourite, starting the receiver if need be. */
    fun playTuned(mode: SdrMode, hz: Long, demod: Demod = Demod.AM) {
        // A favourite of "More bands" comes back in its mode.
        val other = mode == SdrMode.AM && _sdr.value.demod != demod
        // The step is the one of where it lands: from medium wave to aviation, 9 kHz would be off.
        if (mode == SdrMode.AM) _sdr.update { it.copy(demod = demod, stepHz = defaultStep(hz, demod)) }
        tune(mode, hz)
        if (_sdr.value.activeMode != mode || other) requestSdr(mode)
    }

    /** Where the scan started from, to go back to when it ends or is stopped. */
    private var fmScanReturn: Long? = null

    fun stopFmScan() {
        fmScanJob?.cancel()
        fmScanReturn?.let { if (_sdr.value.activeMode == SdrMode.FM) setFrequency(SdrMode.FM, it) }
        fmScanReturn = null
    }

    /**
     * Measures every 100 kHz step of the FM band in silence, keeps the frequencies that stand
     * out, then listens to each for its RDS name.
     */
    fun scanFm() {
        seekJob?.cancel()
        fmScanJob?.cancel()
        fmScanJob = scope.launch {
            val mode = SdrMode.FM
            fmScanReturn = _sdr.value.fmHz
            _sdr.update { it.copy(scanProgress = "Connecting…", scanFraction = 0f, error = null) }
            try {
                if (_sdr.value.activeMode != mode) requestSdr(mode)
                val ready = withTimeoutOrNull(20_000) {
                    _sdr.first { (it.activeMode == mode && !it.connecting && it.signalDb != null) || it.error != null }
                }
                if (ready == null || ready.error != null) return@launch
                receiver.setMuted(true)

                val steps = ((FM_MAX_HZ - FM_MIN_HZ) / FM_STEP_HZ).toInt() + 1
                val levels = FloatArray(steps)
                for (k in 0 until steps) {
                    val hz = FM_MIN_HZ + k * FM_STEP_HZ
                    _sdr.update { it.copy(scanProgress = formatFrequency(mode, hz), scanFraction = 0.7f * k / steps) }
                    levels[k] = levelAt(mode, hz) ?: return@launch
                }
                val found = bandPeaks(levels, _sdr.value.seek.scanDb).map { FM_MIN_HZ + it * FM_STEP_HZ }

                // RDS takes a second or two to spell a name; stations without it cost the full wait.
                val stations = ArrayList<FmStation>()
                for ((k, hz) in found.withIndex()) {
                    _sdr.update {
                        it.copy(scanProgress = "Station ${k + 1}/${found.size}", scanFraction = 0.7f + 0.3f * k / found.size)
                    }
                    levelAt(mode, hz) ?: return@launch
                    val named = if (!_sdr.value.rds) null else withTimeoutOrNull(FM_NAME_WAIT_MS) {
                        _sdr.first { it.activeMode != mode || (it.signalHz == hz && it.rdsInfo?.name != null) }
                    }
                    stations += FmStation(hz, named?.takeIf { it.activeMode == mode }?.rdsInfo?.name)
                }
                if (stations.isEmpty()) {
                    _sdr.update { it.copy(error = "No FM station found. Check the antenna or raise the gain.") }
                } else {
                    storage.saveFmStations(stations)
                    _sdr.update { it.copy(fmStations = stations) }
                }
                stopFmScan()
            } finally {
                // Cancelled by a stop or by tuning by hand: whoever cancelled sets the frequency.
                receiver.setMuted(false)
                _sdr.update { it.copy(scanProgress = null) }
            }
        }
    }

    /** RDS gave a name while listening: the station of the list at this frequency takes it. */
    private fun nameFmStation(hz: Long, name: String) {
        val list = _sdr.value.fmStations
        if (list.none { it.hz == hz && it.name != name }) return
        val renamed = list.map { if (it.hz == hz) it.copy(name = name) else it }
        _sdr.update { it.copy(fmStations = renamed) }
        storage.saveFmStations(renamed)
    }

    /**
     * Steps [direction] (±1) through the band until the channel power stands out from the
     * quietest level met on the way, then on while it rises: the first step that stands out
     * is often the edge of the station, not its frequency.
     * Gives up after [limit] steps: VHF and UHF are too wide to go round.
     */
    fun seek(mode: SdrMode, direction: Int, min: Long, max: Long, step: Long, limit: Int = Int.MAX_VALUE) {
        if (_sdr.value.activeMode != mode) return
        seekJob?.cancel()
        seekJob = scope.launch {
            _sdr.update { it.copy(seeking = true) }
            var floor = Float.MAX_VALUE
            var f = _sdr.value.frequency(mode)
            fun next(from: Long): Long {
                val n = from + direction * step
                return if (n > max) min else if (n < min) max else n
            }
            suspend fun levelAt(hz: Long) = levelAt(mode, hz)
            try {
                repeat(minOf((max - min) / step, limit.toLong()).toInt()) {
                    f = next(f)
                    val level = levelAt(f) ?: return@launch
                    if (it >= 2 && level > floor + _sdr.value.seek.seekDb) {
                        var best = f
                        var bestLevel = level
                        var probe = f
                        for (k in 0 until SEEK_PEAK_STEPS) {
                            probe = next(probe)
                            val l = levelAt(probe) ?: return@launch
                            if (l <= bestLevel) break
                            best = probe
                            bestLevel = l
                        }
                        if (probe != best) setFrequency(mode, best)
                        return@launch
                    }
                    floor = minOf(floor, level)
                }
            } finally {
                _sdr.update { it.copy(seeking = false) }
            }
        }
    }

    // ---- DAB+ ----

    private val _dab = MutableStateFlow(DabState(stations = storage.loadDabStations(), slideshow = storage.slideshow, drc = storage.dabDrc, details = storage.dabDetails))
    val dabState = _dab.asStateFlow()

    private val dab = DabReceiver(object : DabReceiver.Listener {
        override fun onStatus(status: DabStatus) {
            val old = _dab.value
            val before = old.status
            val slide = status.slide.takeIf { old.slideshow }
            // Decoded once, here on the receiver's thread; a file that does not decode shows nothing.
            val picture = when {
                slide == null -> null
                slide === before?.slide -> old.picture
                else -> decodeSlide(slide.bytes)
            }
            _dab.update { it.copy(status = status, connecting = false, picture = picture) }
            if (status.text != before?.text || status.standard != before?.standard || picture !== old.picture) updateNotification()
        }
        override fun onStopped(error: String?) {
            scanJob?.cancel()
            _dab.update { it.copy(playing = null, connecting = false, status = null, picture = null, error = error).scanEnded() }
            updateNotification()
            scope.launch { releaseKeyLater() }
        }
    })

    private var scanJob: Job? = null

    /** A slide as a bitmap, scaled down when a station sends something far larger than the 320×240 of the standard. */
    private fun decodeSlide(bytes: ByteArray): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1280) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    fun setDabDrc(on: Boolean) {
        storage.dabDrc = on
        _dab.update { it.copy(drc = on) }
        dab.setDrc(on)
    }

    fun setDabDetails(on: Boolean) {
        storage.dabDetails = on
        _dab.update { it.copy(details = on) }
    }

    fun setSlideshow(on: Boolean) {
        storage.slideshow = on
        _dab.update { it.copy(slideshow = on, picture = if (on) it.picture else null) }
        dab.setSlideshow(on)
        updateNotification()
    }

    private fun startDab(channel: DabChannel, sid: Int?, then: (() -> Unit)? = null) {
        withServer({ host, port ->
            webPlayer.stop()
            stopSdr()
            val s = _sdr.value
            dab.start(host, port, channel, sid, s.gain, s.biasTee, s.ppm, _dab.value.slideshow, _dab.value.drc)
            then?.invoke()
            updateNotification()
        }) { error ->
            _dab.update { it.copy(connecting = false, playing = null, error = error).scanEnded() }
        }
    }

    fun playDab(station: DabStation) {
        resume = null
        val channel = dabChannel(station.channel) ?: return
        scanJob?.cancel()
        _dab.update { it.copy(playing = station, error = null, connecting = !dab.running, picture = null).scanEnded() }
        if (dab.running) {
            dab.select(channel, station.sid)
            updateNotification()
        } else {
            startDab(channel, station.sid)
        }
    }

    /** Tries every Band III channel and keeps the services found. */
    fun scanDab() {
        resume = null
        scanJob?.cancel()
        _dab.update { it.copy(scanning = true, playing = null, scanProgress = "Connecting…", error = null, connecting = true) }
        startDab(DAB_CHANNELS.first(), null) {
            scanJob = scope.launch { runScan() }
        }
    }

    private suspend fun runScan() {
        val found = ArrayList<DabStation>()
        // Channels gone through to the end: only their stations are replaced.
        val scanned = HashSet<String>()
        var complete = false
        try {
            for ((index, channel) in DAB_CHANNELS.withIndex()) {
                // The receiver stopped (key unplugged, server gone): its error is already shown.
                if (!dab.running) return
                _dab.update {
                    it.copy(
                        scanProgress = "Channel ${channel.name} (${index + 1}/${DAB_CHANNELS.size}) · ${found.size} stations",
                        scanFraction = index.toFloat() / DAB_CHANNELS.size,
                    )
                }
                dab.select(channel, null)
                val synced = withTimeoutOrNull(2_500) {
                    _dab.first { it.status?.channel == channel.name && it.status.synced && it.status.ficQuality > 50 }
                }
                if (synced == null) {
                    scanned += channel.name
                    continue
                }
                // Wait for every label, or give up after a few seconds with what is there.
                withTimeoutOrNull(8_000) {
                    _dab.first { st ->
                        val e = st.status?.ensemble
                        e != null && e.label != null && e.services.isNotEmpty() &&
                            e.services.all { s -> s.label != "%04X".format(s.sid) }
                    }
                }
                val e = _dab.value.status?.ensemble
                for (s in e?.services.orEmpty()) {
                    found += DabStation(channel.name, e?.label ?: channel.name, s.sid, s.label, e?.subchannels?.get(s.subchannelId)?.bitrateKbps ?: 0)
                }
                scanned += channel.name
            }
            complete = true
        } finally {
            if (found.isNotEmpty()) {
                // A scan stopped half-way keeps what it found, and the earlier stations of the
                // channels it did not reach.
                val order = DAB_CHANNELS.withIndex().associate { (index, c) -> c.name to index }
                val stations = (_dab.value.stations.filterNot { it.channel in scanned } + found)
                    .sortedBy { order[it.channel] ?: Int.MAX_VALUE }
                storage.saveDabStations(stations)
                _dab.update { it.copy(stations = stations) }
            } else if (complete) {
                // Keep the stations of an earlier scan: maybe the antenna was just badly placed.
                _dab.update {
                    it.copy(error = "No DAB+ station found. Check the antenna (vertical, near a window) or raise the gain.")
                }
            }
            _dab.update { it.scanEnded() }
            // Unless a station was chosen meanwhile: the receiver is then playing it.
            if (_dab.value.playing == null) {
                dab.stop()
                releaseKeyLater()
                _dab.update { it.copy(status = null, connecting = false) }
            }
            updateNotification()
        }
    }

    fun stopDab() {
        cancelPendingStart()
        scanJob?.cancel()
        dab.stop()
        releaseKeyLater()
        _dab.update { it.copy(playing = null, connecting = false, status = null).scanEnded() }
        updateNotification()
    }

    fun stopAll() {
        resume = null
        stopSdr()
        stopDab()
        webPlayer.stop()
    }

    /**
     * Back to how the app was when installed: settings, proxy, alarm, recent stations and
     * cache, and with [keepStations] off the favourites and the stations found too.
     * The app then starts again, which is the sure way for every screen to forget.
     */
    fun resetEverything(keepStations: Boolean) {
        stopAll()
        Alarm.schedule(app, _alarm.value.copy(enabled = false))
        scope.launch {
            withContext(Dispatchers.IO) {
                // Now, not in a few seconds as after a stop: the app is about to end.
                UsbKey.close()
                WebCache.clear()
                storage.reset(keepStations)
            }
            app.packageManager.getLaunchIntentForPackage(app.packageName)?.component?.let {
                app.startActivity(android.content.Intent.makeRestartActivityTask(it))
            }
            Runtime.getRuntime().exit(0)
        }
    }

    companion object {
        /** How long the key on this phone stays open after the last receiver stopped. */
        const val KEY_RELEASE_MS = 3_000L
        @Volatile private var instance: RadioController? = null

        /** The process's controller, created on first use (on the main thread). */
        fun get(context: Context): RadioController = instance ?: synchronized(this) {
            instance ?: RadioController(context.applicationContext as Application).also { instance = it }
        }

        private const val FM_NAME_WAIT_MS = 2_500L
        private const val PROXY_TYPING_MS = 1_200L

        /** Steps tried past the first that stands out, looking for the strongest. */
        private const val SEEK_PEAK_STEPS = 3
    }
}

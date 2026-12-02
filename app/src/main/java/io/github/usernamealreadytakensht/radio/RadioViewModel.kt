package io.github.usernamealreadytakensht.radio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.usernamealreadytakensht.radio.sdr.Gain
import io.github.usernamealreadytakensht.radio.sdr.SdrMode
import io.github.usernamealreadytakensht.radio.sdr.SdrReceiver
import io.github.usernamealreadytakensht.radio.web.RadioBrowser
import io.github.usernamealreadytakensht.radio.web.Station
import io.github.usernamealreadytakensht.radio.web.WebPlayer
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

data class WebState(
    val query: String = "",
    val franceOnly: Boolean = true,
    val loading: Boolean = false,
    val stations: List<Station> = emptyList(),
    val error: String? = null,
)

enum class SdrSource { LOCAL, NETWORK }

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
    /** Mode being received; null when stopped. */
    val activeMode: SdrMode? = null,
    val connecting: Boolean = false,
    val tuner: String? = null,
    val signalDb: Float? = null,
    val error: String? = null,
) {
    fun frequency(mode: SdrMode) = if (mode == SdrMode.FM) fmHz else amHz
    val gain get() = Gain(if (autoGain) null else (gainDb * 10).roundToInt())
}

class RadioViewModel(app: Application) : AndroidViewModel(app) {

    // ---- Webradio ----

    private val _web = MutableStateFlow(WebState())
    val web = _web.asStateFlow()

    private val webPlayer = WebPlayer(app)
    val nowPlaying = webPlayer.nowPlaying

    private var searchJob: Job? = null

    init {
        search()
    }

    fun setQuery(query: String) = _web.update { it.copy(query = query) }

    fun setFranceOnly(on: Boolean) {
        _web.update { it.copy(franceOnly = on) }
        search()
    }

    fun search() {
        searchJob?.cancel()
        val s = _web.value
        searchJob = viewModelScope.launch {
            _web.update { it.copy(loading = true, error = null) }
            try {
                val stations = RadioBrowser.search(s.query, if (s.franceOnly) "FR" else null)
                _web.update { it.copy(loading = false, stations = stations) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _web.update { it.copy(loading = false, error = "Annuaire injoignable : ${e.message}") }
            }
        }
    }

    fun playWeb(station: Station) {
        stopSdr()
        webPlayer.play(station)
    }

    // ---- FM / AM through the RTL-SDR key ----

    private val _sdr = MutableStateFlow(SdrState())
    val sdr = _sdr.asStateFlow()

    private val receiver = SdrReceiver(object : SdrReceiver.Listener {
        override fun onConnected(tuner: String) = _sdr.update { it.copy(connecting = false, tuner = tuner) }
        override fun onSignal(db: Float) = _sdr.update { it.copy(signalDb = db) }
        override fun onStopped(error: String?) =
            _sdr.update { it.copy(activeMode = null, connecting = false, signalDb = null, error = error) }
    })

    fun setSource(source: SdrSource) = _sdr.update { it.copy(source = source) }
    fun setHost(host: String) = _sdr.update { it.copy(host = host.trim()) }
    fun setPort(port: String) = _sdr.update { it.copy(port = port.filter(Char::isDigit).take(5)) }
    fun setDirectSampling(on: Boolean) = _sdr.update { it.copy(directSampling = on) }

    fun startSdr(mode: SdrMode, host: String, port: Int) {
        webPlayer.stop()
        val s = _sdr.updateAndGet { it.copy(activeMode = mode, connecting = true, tuner = null, signalDb = null, error = null) }
        receiver.start(host, port, mode, s.frequency(mode), s.gain, s.directSampling)
    }

    /** Starts on the network source; the local one goes through the driver app first. */
    fun startNetwork(mode: SdrMode) {
        val s = _sdr.value
        val port = s.port.toIntOrNull()
        if (s.host.isEmpty() || port == null || port !in 1..65535) {
            _sdr.update { it.copy(error = "Adresse ou port du serveur rtl_tcp invalide") }
            return
        }
        startSdr(mode, s.host, port)
    }

    fun onSdrError(message: String) = _sdr.update { it.copy(activeMode = null, connecting = false, error = message) }

    fun stopSdr() {
        receiver.stop()
        _sdr.update { it.copy(activeMode = null, connecting = false, signalDb = null) }
    }

    fun setFrequency(mode: SdrMode, hz: Long) {
        val s = _sdr.updateAndGet { if (mode == SdrMode.FM) it.copy(fmHz = hz) else it.copy(amHz = hz) }
        if (s.activeMode == mode) receiver.tune(hz)
    }

    fun setAutoGain(auto: Boolean) {
        val s = _sdr.updateAndGet { it.copy(autoGain = auto) }
        receiver.setGain(s.gain)
    }

    fun setGainDb(db: Float) {
        val s = _sdr.updateAndGet { it.copy(gainDb = db) }
        receiver.setGain(s.gain)
    }

    fun stopAll() {
        stopSdr()
        webPlayer.stop()
    }

    override fun onCleared() {
        receiver.stop()
        webPlayer.release()
    }
}

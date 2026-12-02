package io.github.usernamealreadytakensht.radio.web

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit

enum class ProxyType(val label: String, val defaultPort: Int) {
    NONE("None", 0),
    HTTP("HTTP", 8080),
    SOCKS("SOCKS5", 1080),
}

/** One proxy of the settings; [port] as typed. */
data class ProxyServer(val host: String = "", val port: String = "") {
    /** Null while the address or the port is missing. Unresolved: the name is looked up when connecting. */
    fun address(): InetSocketAddress? {
        val number = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        if (host.isBlank()) return null
        return InetSocketAddress.createUnresolved(host.trim(), number)
    }
}

/**
 * The proxies chosen in Settings: up to [MAX] of each kind, in the order to try them. [type]
 * is the kind tried first; the other kind backs it up. [direct]: whether to connect without
 * a proxy once none of them answers.
 */
data class ProxyConfig(
    val type: ProxyType = ProxyType.NONE,
    val http: List<ProxyServer> = emptyList(),
    val socks: List<ProxyServer> = emptyList(),
    val direct: Boolean = false,
) {
    fun servers(kind: ProxyType) = if (kind == ProxyType.HTTP) http else socks

    fun withServers(kind: ProxyType, servers: List<ProxyServer>) =
        if (kind == ProxyType.HTTP) copy(http = servers.take(MAX)) else copy(socks = servers.take(MAX))

    /** The kinds in the order they are tried; empty without a proxy. */
    val kinds: List<ProxyType>
        get() = when (type) {
            ProxyType.NONE -> emptyList()
            ProxyType.HTTP -> listOf(ProxyType.HTTP, ProxyType.SOCKS)
            ProxyType.SOCKS -> listOf(ProxyType.SOCKS, ProxyType.HTTP)
        }

    /**
     * The ways out, in the order to try them: the proxies of [type], those of the other kind,
     * then no proxy at all if [direct] allows it. Entries left incomplete are skipped. Empty
     * with [type] NONE, and also when proxies are wanted but none is usable: nothing may
     * connect then.
     */
    fun routes(): List<Proxy> {
        val routes = ArrayList<Proxy>()
        for (kind in kinds) {
            val java = if (kind == ProxyType.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS
            servers(kind).mapNotNullTo(routes) { s -> s.address()?.let { Proxy(java, it) } }
        }
        if (type != ProxyType.NONE && direct) routes += Proxy.NO_PROXY
        return routes.distinct()
    }

    companion object {
        const val MAX = 3
    }
}

/** Web traffic could not leave as the settings ask; the message is for the user. */
class ProxyException(message: String) : IOException(message)

/** Which proxies failed lately, and so in what order to try the routes. */
class ProxyHealth(private val now: () -> Long = System::nanoTime) {
    private val failedAt = HashMap<Proxy, Long>()

    @Synchronized
    fun failed(proxy: Proxy) {
        failedAt[proxy] = now()
    }

    @Synchronized
    fun worked(proxy: Proxy) {
        failedAt.remove(proxy)
    }

    @Synchronized
    fun reset() = failedAt.clear()

    /**
     * [routes] without those that failed in the last [RETRY_NS]: a proxy that is down is not
     * waited for again at every connection, and gets another chance later. When all of them
     * failed, all of them are tried again.
     */
    @Synchronized
    fun order(routes: List<Proxy>): List<Proxy> {
        val time = now()
        val fresh = routes.filter { p -> failedAt[p]?.let { time - it >= RETRY_NS } ?: true }
        return fresh.ifEmpty { routes }
    }

    companion object {
        val RETRY_NS = TimeUnit.MINUTES.toNanos(5)
    }
}

/** The route the last connection took: its name, its rank in the list (0: the first choice). */
data class ProxyUse(val label: String, val rank: Int, val direct: Boolean) {
    /** What to tell the user when it is not the first choice; null when it is. */
    val notice: String?
        get() = when {
            direct -> "No proxy answered: connected directly, without a proxy"
            rank > 0 -> "The first proxy did not answer: connected through $label"
            else -> null
        }
}

/**
 * The app's web traffic (the station directory, the streams, the logos) and the proxies of
 * the settings. Every connection goes through [client], which tries the proxies in order
 * and moves on when one does not answer; a proxy that answers while the site behind it does
 * not is kept. Without [ProxyConfig.direct], nothing ever connects without a proxy: Android's
 * own HTTP stack would, silently, which is why it is not used. The connection to an rtl_tcp
 * server is a plain socket and stays direct.
 */
object WebProxy {
    @Volatile var config = ProxyConfig()
        set(value) {
            if (field == value) return
            field = value
            health.reset()
            _use.value = null
            // Connections made the old way are not handed to the new settings.
            synchronized(this) { client = null }
        }

    /** True when web traffic goes through the proxies of the settings. */
    val active get() = config.type != ProxyType.NONE

    internal val health = ProxyHealth()

    private val _use = MutableStateFlow<ProxyUse?>(null)

    /** The route of the last connection, null before the first one or without proxies. */
    val use = _use.asStateFlow()

    /** The proxy the connection being made on this thread must take. */
    private val forced = ThreadLocal<Proxy?>()

    internal val selector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val current = config
            if (current.type == ProxyType.NONE) return system?.select(uri) ?: listOf(Proxy.NO_PROXY)
            // Never an empty list, which would mean "no proxy" to the HTTP client.
            val proxy = forced.get() ?: health.order(current.routes()).firstOrNull() ?: BLOCKED
            return listOf(proxy)
        }

        override fun connectFailed(uri: URI?, address: SocketAddress?, failure: IOException?) {
            if (!active) system?.connectFailed(uri, address, failure)
        }
    }

    /** The phone's own choice of proxy (a Wi-Fi network's, for instance), used without ours. */
    private val system: ProxySelector? = ProxySelector.getDefault()

    /** A proxy on a port nothing listens on: where a connection goes when no route is allowed. */
    private val BLOCKED = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 1))

    /** Whether something listens at the proxy's own address: tells a proxy that is down from a site that is. */
    internal var probe: (Proxy) -> Boolean = { proxy ->
        val address = proxy.address() as InetSocketAddress
        runCatching {
            Socket().use { it.connect(InetSocketAddress(address.hostString, address.port), PROBE_MS) }
        }.isSuccess
    }

    private val failover = Interceptor { chain ->
        val current = config
        if (current.type == ProxyType.NONE) return@Interceptor chain.proceed(chain.request())
        val routes = current.routes()
        if (routes.isEmpty()) throw ProxyException("No proxy is set, and connecting without one is off in Settings")
        var response: Response? = null
        for (proxy in health.order(routes)) {
            forced.set(proxy)
            try {
                response = chain.proceed(chain.request())
            } catch (e: IOException) {
                // No proxy, or a proxy that is there: the site itself did not answer.
                if (proxy.type() == Proxy.Type.DIRECT || probe(proxy)) throw e
                health.failed(proxy)
                continue
            } finally {
                forced.remove()
            }
            health.worked(proxy)
            _use.value = ProxyUse(describe(proxy), routes.indexOf(proxy), proxy.type() == Proxy.Type.DIRECT)
            break
        }
        response ?: throw ProxyException(
            if (current.direct) "None of the proxies answered" else "None of the proxies answered, and connecting without one is off in Settings",
        )
    }

    private var client: OkHttpClient? = null

    /**
     * The HTTP client for every web connection. Rebuilt when the settings change, so that
     * no connection made the old way is reused.
     */
    @Synchronized
    fun client(): OkHttpClient = client ?: OkHttpClient.Builder()
        .proxySelector(selector)
        .addInterceptor(failover)
        .connectionPool(ConnectionPool())
        .connectTimeout(CONNECT_MS.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(READ_MS.toLong(), TimeUnit.MILLISECONDS)
        .build()
        .also { client = it }

    /** "SOCKS5 127.0.0.1:9050", or "no proxy". */
    fun describe(proxy: Proxy): String {
        val address = proxy.address() as? InetSocketAddress ?: return "no proxy"
        val kind = if (proxy.type() == Proxy.Type.SOCKS) ProxyType.SOCKS else ProxyType.HTTP
        return "${kind.label} ${address.hostString}:${address.port}"
    }

    /** The reason a connection failed, when it is one of ours: already worded for the user. */
    fun reason(error: Throwable?): String? {
        var e = error
        while (e != null) {
            if (e is ProxyException) return e.message
            e = e.cause
        }
        return null
    }

    const val CONNECT_MS = 5_000
    const val READ_MS = 10_000
    private const val PROBE_MS = 3_000
}

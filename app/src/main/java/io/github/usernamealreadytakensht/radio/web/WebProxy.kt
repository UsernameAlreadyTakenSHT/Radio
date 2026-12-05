package io.github.usernamealreadytakensht.radio.web

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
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
 *
 * Each route has its own HTTP client, with the proxy written in it rather than chosen by a
 * ProxySelector: OkHttp does not ask a selector for an address whose host name java.net.URI
 * cannot read (an underscore is enough) and connects directly instead. A client of its own
 * also means a connection of its own: none made through one route is reused for another.
 */
object WebProxy {
    @Volatile var config = ProxyConfig()
        set(value) {
            if (field == value) return
            field = value
            health.reset()
            _use.value = null
            // Nothing made the old way goes on: what is under way is cut (a stream that plays
            // connects again, the new way) and no connection is kept.
            val old = synchronized(this) {
                front = null
                routeClients.values.toList().also { routeClients.clear() }
            }
            // Closing a socket is network work: not for the main thread, which the settings come from.
            val calls = under.toList()
            Thread({
                for (call in calls) call.cancel()
                for (c in old) c.connectionPool.evictAll()
            }, "proxy-cut").start()
        }

    /** True when web traffic goes through the proxies of the settings. */
    val active get() = config.type != ProxyType.NONE

    internal val health = ProxyHealth()

    private val _use = MutableStateFlow<ProxyUse?>(null)

    /** The route of the last connection, null before the first one or without proxies. */
    val use = _use.asStateFlow()

    /** Whether something listens at the proxy's own address: tells a proxy that is down from a site that is. */
    internal var probe: (Proxy) -> Boolean = { proxy ->
        val address = proxy.address() as InetSocketAddress
        runCatching {
            Socket().use { it.connect(InetSocketAddress(address.hostString, address.port), PROBE_MS) }
        }.isSuccess
    }

    /** The calls made on the routes and not over yet, a stream being played among them. */
    private val under: MutableSet<Call> = ConcurrentHashMap.newKeySet()

    private val ended = object : EventListener() {
        override fun callEnd(call: Call) {
            under -= call
        }

        override fun callFailed(call: Call, ioe: IOException) {
            under -= call
        }
    }

    /** Cancelling a call of [client] cancels what it started on a route. */
    private val cancelled = object : EventListener() {
        override fun canceled(call: Call) {
            for (c in under.toList()) if (c.request().tag(Call::class.java) === call) c.cancel()
        }
    }

    private var front: OkHttpClient? = null
    private val routeClients = HashMap<Proxy?, OkHttpClient>()

    /** The client that connects through [proxy] and nothing else; null for the phone's own choice, without proxies of ours. */
    @Synchronized
    private fun routeClient(proxy: Proxy?): OkHttpClient = routeClients.getOrPut(proxy) {
        OkHttpClient.Builder()
            .apply { if (proxy != null) proxy(proxy) }
            .connectionPool(ConnectionPool())
            .eventListener(ended)
            .connectTimeout(CONNECT_MS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(READ_MS.toLong(), TimeUnit.MILLISECONDS)
            .build()
    }

    /** Sends the request of [chain] through [proxy], redirections included. */
    private fun send(chain: Interceptor.Chain, proxy: Proxy?, settings: ProxyConfig): Response {
        val request = chain.request().newBuilder().tag(Call::class.java, chain.call()).build()
        val call = routeClient(proxy).newCall(request)
        under += call
        // The settings changed between the choice of the route and here: the cut that goes
        // with the change has not seen this call, which would go out the old way.
        if (chain.call().isCanceled() || config != settings) call.cancel()
        try {
            return call.execute()
        } catch (e: IOException) {
            under -= call
            throw e
        }
    }

    private val failover = Interceptor { chain ->
        val current = config
        if (current.type == ProxyType.NONE) return@Interceptor send(chain, null, current)
        val routes = current.routes()
        if (routes.isEmpty()) throw ProxyException("No proxy is set, and connecting without one is off in Settings")
        val blamed = ArrayList<Proxy>()
        var response: Response? = null
        for (proxy in health.order(routes)) {
            // The settings changed meanwhile: these routes may not be allowed any more.
            if (config != current) throw IOException("The proxy settings changed")
            try {
                response = send(chain, proxy, current)
            } catch (e: IOException) {
                if (proxy.type() == Proxy.Type.DIRECT) {
                    // Not even without a proxy: the network is down, or the site. The proxies
                    // that did not answer just before are not to blame, and come first again.
                    blamed.forEach(health::worked)
                    throw e
                }
                // Given up by the caller, or a proxy that is there: the site itself did not answer.
                if (chain.call().isCanceled() || probe(proxy)) throw e
                health.failed(proxy)
                blamed += proxy
                continue
            }
            health.worked(proxy)
            _use.value = ProxyUse(describe(proxy), routes.indexOf(proxy), proxy.type() == Proxy.Type.DIRECT)
            break
        }
        response ?: throw ProxyException(
            if (current.direct) "None of the proxies answered" else "None of the proxies answered, and connecting without one is off in Settings",
        )
    }

    /**
     * The HTTP client for every web connection. It connects to nothing itself: [failover]
     * answers each call with a call on the client of a route. Rebuilt, like those, when the
     * settings change.
     */
    @Synchronized
    fun client(): OkHttpClient = front ?: OkHttpClient.Builder()
        .addInterceptor(failover)
        .eventListener(cancelled)
        .build()
        .also { front = it }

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

package io.github.usernamealreadytakensht.radio.web

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

enum class ProxyType(val label: String, val defaultPort: Int) {
    NONE("None", 0),
    HTTP("HTTP", 8080),
    SOCKS("SOCKS5", 1080),
}

/** The proxy chosen in Settings; [port] as typed. */
data class ProxyConfig(val type: ProxyType = ProxyType.NONE, val host: String = "", val port: String = "") {
    /** Null when there is no proxy, or not enough to reach one. */
    fun toProxy(): Proxy? {
        val number = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        if (type == ProxyType.NONE || host.isBlank()) return null
        // Unresolved: the name is looked up when connecting, and a changed address is followed.
        val address = InetSocketAddress.createUnresolved(host.trim(), number)
        return Proxy(if (type == ProxyType.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS, address)
    }
}

/**
 * Sends the app's web traffic (the station directory, the streams, the logos) through the proxy
 * of the settings. It replaces the process's proxy selector, which every HTTP connection asks,
 * the player's included; anything else, such as the connection to an rtl_tcp server, stays
 * direct. Without a proxy of ours, the system's own (a Wi-Fi network's, for instance) applies.
 */
object WebProxy {
    @Volatile var config = ProxyConfig()

    /** True when web traffic goes through the proxy of the settings. */
    val active get() = config.toProxy() != null

    private var system: ProxySelector? = null
    private var installed = false

    internal val selector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val scheme = uri?.scheme?.lowercase()
            val proxy = config.toProxy()
            if (proxy != null && (scheme == "http" || scheme == "https")) return listOf(proxy)
            return system?.select(uri) ?: listOf(Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, address: SocketAddress?, failure: IOException?) {
            if (!active) system?.connectFailed(uri, address, failure)
        }
    }

    /** To call before the first connection of the process, with the saved [config]. */
    @Synchronized
    fun install(config: ProxyConfig) {
        this.config = config
        if (installed) return
        installed = true
        system = ProxySelector.getDefault()
        ProxySelector.setDefault(selector)
    }
}

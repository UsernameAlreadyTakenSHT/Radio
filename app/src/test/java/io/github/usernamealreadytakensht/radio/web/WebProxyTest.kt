package io.github.usernamealreadytakensht.radio.web

import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

class WebProxyTest {
    private val servers = ArrayList<ServerSocket>()

    @After
    fun reset() {
        WebProxy.config = ProxyConfig()
        servers.forEach { runCatching { it.close() } }
    }

    /**
     * A web server on a local port, which also does as an HTTP proxy for plain http: it
     * answers "ok" to whatever is asked. With [answer] false it hangs up instead, as a proxy
     * that is there but cannot reach the site. Counts the connections it got.
     */
    private fun server(answer: Boolean = true): Pair<Int, AtomicInteger> {
        val socket = ServerSocket(0).also { servers += it }
        val hits = AtomicInteger()
        Thread {
            while (true) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                hits.incrementAndGet()
                client.use { c ->
                    if (answer) {
                        val reader = c.getInputStream().bufferedReader()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray())
                    }
                }
            }
        }.apply { isDaemon = true }.start()
        return socket.localPort to hits
    }

    /** A port nothing listens on. */
    private fun deadPort(): Int = ServerSocket(0).use { it.localPort }

    private fun local(port: Int) = ProxyServer("127.0.0.1", port.toString())

    private fun get(port: Int): String =
        WebProxy.client().newCall(Request.Builder().url("http://127.0.0.1:$port/").build()).execute().use { it.body!!.string() }

    @Test
    fun routesFollowTheOrderOfTheSettings() {
        val config = ProxyConfig(
            type = ProxyType.SOCKS,
            http = listOf(ProxyServer("proxy.example", "8080"), ProxyServer("", "8080")),
            socks = listOf(ProxyServer(" 127.0.0.1 ", "9050"), ProxyServer("backup.example", "70000"), ProxyServer("tor.example", "9150")),
        )
        // The kind chosen first, then the other; entries left incomplete are skipped.
        assertEquals(
            listOf("SOCKS5 127.0.0.1:9050", "SOCKS5 tor.example:9150", "HTTP proxy.example:8080"),
            config.routes().map(WebProxy::describe),
        )
        // The proxy's own name is not looked up here.
        assertTrue(config.routes().all { (it.address() as InetSocketAddress).isUnresolved })
        assertEquals(Proxy.Type.SOCKS, config.routes().first().type())
        assertEquals(listOf("HTTP proxy.example:8080", "SOCKS5 127.0.0.1:9050", "SOCKS5 tor.example:9150"),
            config.copy(type = ProxyType.HTTP).routes().map(WebProxy::describe))

        // Going without a proxy comes last, and only when allowed.
        assertEquals(Proxy.NO_PROXY, config.copy(direct = true).routes().last())
        assertFalse(Proxy.NO_PROXY in config.routes())
        // Without a kind chosen, the lists and the switch mean nothing.
        assertTrue(config.copy(type = ProxyType.NONE, direct = true).routes().isEmpty())
        // No more than three of a kind.
        assertEquals(3, config.withServers(ProxyType.HTTP, List(5) { ProxyServer("p$it.example", "8080") }).http.size)
    }

    @Test
    fun aProxyThatFailedIsLeftAloneForAWhile() {
        var now = 0L
        val health = ProxyHealth { now }
        val a = Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("a.example", 1080))
        val b = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("b.example", 8080))
        val routes = listOf(a, b, Proxy.NO_PROXY)
        assertEquals(routes, health.order(routes))
        health.failed(a)
        assertEquals(listOf(b, Proxy.NO_PROXY), health.order(routes))
        // Later, it gets another chance, first as before.
        now += ProxyHealth.RETRY_NS
        assertEquals(routes, health.order(routes))
        // When everything failed, everything is tried again rather than nothing.
        health.failed(a)
        health.failed(b)
        assertEquals(listOf(a, b), health.order(listOf(a, b)))
        health.worked(a)
        assertEquals(listOf(a), health.order(listOf(a, b)))
    }

    @Test
    fun theNextProxyTakesOverWhenTheFirstIsDown() {
        val (site, siteHits) = server()
        val (proxy, proxyHits) = server()
        WebProxy.config = ProxyConfig(ProxyType.HTTP, http = listOf(local(deadPort()), local(proxy)))
        assertEquals("ok", get(site))
        assertEquals(1, proxyHits.get())
        // Through the proxy, not around it.
        assertEquals(0, siteHits.get())
        val use = WebProxy.use.value!!
        assertEquals(1, use.rank)
        assertFalse(use.direct)
        assertTrue(use.notice!!.contains("HTTP 127.0.0.1:$proxy"))

        // The proxy that is down is not asked again at once.
        assertEquals("ok", get(site))
        assertEquals(2, proxyHits.get())
    }

    @Test
    fun theOtherKindBacksUpTheKindChosen() {
        val (site, _) = server()
        val (proxy, proxyHits) = server()
        WebProxy.config = ProxyConfig(ProxyType.SOCKS, socks = listOf(local(deadPort()), local(deadPort())), http = listOf(local(proxy)))
        assertEquals("ok", get(site))
        assertEquals(1, proxyHits.get())
        assertEquals(2, WebProxy.use.value!!.rank)
    }

    @Test
    fun nothingConnectsWithoutAProxyUnlessAllowed() {
        val (site, siteHits) = server()
        WebProxy.config = ProxyConfig(ProxyType.SOCKS, socks = listOf(local(deadPort())), http = listOf(local(deadPort())))
        try {
            get(site)
            fail("connected without a proxy")
        } catch (e: IOException) {
            assertTrue(WebProxy.reason(e)!!.contains("None of the proxies answered"))
        }
        assertEquals(0, siteHits.get())
        assertNull(WebProxy.use.value)

        // Proxies wanted, none filled in: the same, nothing leaves.
        WebProxy.config = ProxyConfig(ProxyType.HTTP, http = listOf(ProxyServer("", "8080")))
        try {
            get(site)
            fail("connected without a proxy")
        } catch (e: IOException) {
            assertNotNull(WebProxy.reason(e))
        }
        assertEquals(0, siteHits.get())
        // What the selector answers when asked outside a connection of ours: never "no proxy".
        assertFalse(Proxy.NO_PROXY in WebProxy.selector.select(URI("http://127.0.0.1:$site/")))
    }

    @Test
    fun goesWithoutAProxyAsALastResortWhenAllowed() {
        val (site, siteHits) = server()
        WebProxy.config = ProxyConfig(ProxyType.HTTP, http = listOf(local(deadPort())), direct = true)
        assertEquals("ok", get(site))
        assertEquals(1, siteHits.get())
        val use = WebProxy.use.value!!
        assertTrue(use.direct)
        assertTrue(use.notice!!.contains("without a proxy"))
    }

    @Test
    fun aProxyThatAnswersIsNotBlamedForTheSite() {
        val (site, siteHits) = server()
        val (first, firstHits) = server(answer = false)
        val (second, secondHits) = server()
        WebProxy.config = ProxyConfig(ProxyType.HTTP, http = listOf(local(first), local(second)), direct = true)
        try {
            get(site)
            fail("the first proxy gave nothing")
        } catch (e: IOException) {
            // The site's failure, as far as the app can tell: not one of ours.
            assertNull(WebProxy.reason(e))
        }
        assertTrue(firstHits.get() >= 1)
        assertEquals(0, secondHits.get())
        assertEquals(0, siteHits.get())
    }

    @Test
    fun withoutProxiesTheConnectionIsDirect() {
        val (site, siteHits) = server()
        // Lists filled in, but no kind chosen.
        WebProxy.config = ProxyConfig(ProxyType.NONE, http = listOf(local(deadPort())))
        assertFalse(WebProxy.active)
        assertEquals("ok", get(site))
        assertEquals(1, siteHits.get())
        assertNull(WebProxy.use.value)
    }
}

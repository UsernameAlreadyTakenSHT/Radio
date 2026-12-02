package io.github.usernamealreadytakensht.radio.web

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

class WebProxyTest {
    @After
    fun reset() {
        WebProxy.config = ProxyConfig()
    }

    private fun select(uri: String) = WebProxy.selector.select(URI(uri)).single()

    @Test
    fun webTrafficGoesThroughTheProxy() {
        WebProxy.config = ProxyConfig(ProxyType.SOCKS, " 127.0.0.1 ", "9050")
        assertTrue(WebProxy.active)
        for (uri in listOf("https://de1.api.radio-browser.info/json/stations", "http://stream.example/live.mp3")) {
            val proxy = select(uri)
            assertEquals(Proxy.Type.SOCKS, proxy.type())
            val address = proxy.address() as InetSocketAddress
            assertEquals("127.0.0.1", address.hostString)
            assertEquals(9050, address.port)
            // The proxy's own name is not looked up here.
            assertTrue(address.isUnresolved)
        }
        WebProxy.config = ProxyConfig(ProxyType.HTTP, "proxy.example", "8080")
        assertEquals(Proxy.Type.HTTP, select("https://example.org/logo.png").type())
    }

    @Test
    fun theKeyStaysDirect() {
        WebProxy.config = ProxyConfig(ProxyType.SOCKS, "127.0.0.1", "9050")
        // What a plain socket, such as the one to an rtl_tcp server, asks the selector.
        assertEquals(Proxy.NO_PROXY, select("socket://192.168.1.20:1234"))
    }

    @Test
    fun incompleteSettingsMeanNoProxy() {
        assertNull(ProxyConfig().toProxy())
        assertNull(ProxyConfig(ProxyType.HTTP, "", "8080").toProxy())
        assertNull(ProxyConfig(ProxyType.HTTP, "proxy.example", "").toProxy())
        assertNull(ProxyConfig(ProxyType.HTTP, "proxy.example", "70000").toProxy())
        assertNull(ProxyConfig(ProxyType.NONE, "proxy.example", "8080").toProxy())
        WebProxy.config = ProxyConfig(ProxyType.HTTP, "proxy.example", "")
        assertFalse(WebProxy.active)
        assertEquals(Proxy.NO_PROXY, select("https://example.org/"))
    }
}

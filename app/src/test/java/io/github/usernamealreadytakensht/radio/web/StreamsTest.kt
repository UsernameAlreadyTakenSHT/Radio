package io.github.usernamealreadytakensht.radio.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamsTest {
    @Test
    fun onlyWebAddressesArePlayed() {
        for (url in listOf("http://radio.example/live.mp3", "https://radio.example:8443/;", "HTTP://radio.example/list.m3u8", " https://a_b.example/x ")) {
            assertTrue(url, playableStream(url))
        }
        for (url in listOf(
            "", "radio.example/live", "udp://239.0.0.1:5000", "file:///sdcard/secret.mp3", "content://media/external/audio/1",
            "rtsp://radio.example/live", "android.resource://x/raw/a", "asset:///a.mp3", "data:audio/mp3;base64,AAAA", "http://",
            "https://radio.example/live.mpd", "https://radio.example/live.ism/Manifest", "http://radio.example/a.ISM",
        )) {
            assertFalse(url, playableStream(url))
        }
    }
}

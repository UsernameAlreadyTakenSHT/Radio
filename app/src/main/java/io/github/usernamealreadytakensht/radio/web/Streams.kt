package io.github.usernamealreadytakensht.radio.web

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Whether [url] is a stream the player may be given: http or https and nothing else. The
 * directory is edited by anyone, and the player would otherwise open "udp://", "file://" or
 * "content://" addresses too: a name looked up and packets sent around the proxies, or a
 * file of the phone read. DASH, SmoothStreaming and RTSP are left out as well: the app
 * carries no player for them.
 */
fun playableStream(url: String): Boolean {
    val parsed = url.trim().toHttpUrlOrNull() ?: return false
    val path = parsed.encodedPath.lowercase()
    return !path.endsWith(".mpd") && !path.endsWith(".ism") && !path.endsWith(".ism/manifest")
}

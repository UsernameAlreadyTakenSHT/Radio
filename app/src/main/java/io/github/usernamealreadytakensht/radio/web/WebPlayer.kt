package io.github.usernamealreadytakensht.radio.web

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the webradio plays; [title] is the stream's ICY title (current song), when it sends one. */
data class NowPlaying(val station: String, val title: String? = null, val error: String? = null)

/** Drives the player of [PlaybackService] through a MediaController. */
class WebPlayer(private val context: Context) {
    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val future = MediaController.Builder(
        context,
        SessionToken(context, ComponentName(context, PlaybackService::class.java)),
    ).buildAsync()

    init {
        withController { c ->
            c.addListener(object : Player.Listener {
                override fun onMediaMetadataChanged(m: MediaMetadata) {
                    val title = m.title?.toString()?.takeIf { it.isNotBlank() }
                    _nowPlaying.update { np -> np?.copy(title = title?.takeIf { it != np.station }) }
                }

                override fun onPlayerError(error: PlaybackException) {
                    val message = if (PlaybackService.isConnectionLoss(error)) {
                        "Connection lost, reconnecting…"
                    } else {
                        "Unplayable stream (${error.errorCodeName})"
                    }
                    _nowPlaying.update { it?.copy(error = message) }
                }

                // Back on air, after a reconnection for instance.
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) _nowPlaying.update { it?.copy(error = null) }
                }
            })
            // The service outlives the screen: take over the stream it may still be playing.
            val item = c.currentMediaItem
            if (_nowPlaying.value == null && item != null && c.playWhenReady) {
                val station = item.mediaMetadata.station?.toString() ?: "Webradio"
                val title = c.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() && it != station }
                _nowPlaying.value = NowPlaying(station, title)
            }
        }
    }

    private fun withController(block: (MediaController) -> Unit) =
        future.addListener({ block(future.get()) }, ContextCompat.getMainExecutor(context))

    fun play(station: Station) {
        _nowPlaying.value = NowPlaying(station.name)
        withController { c ->
            c.setMediaItem(
                MediaItem.Builder()
                    .setMediaId(station.uuid)
                    .setUri(station.url)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setStation(station.name)
                            .setArtist(station.name)
                            .setArtworkUri(station.favicon?.toUri())
                            .build(),
                    )
                    .build(),
            )
            c.prepare()
            c.play()
        }
    }

    fun stop() {
        // Always sent: the service may be playing something this object has not seen yet.
        _nowPlaying.value = null
        withController { c ->
            c.stop()
            c.clearMediaItems()
        }
    }

    fun release() = MediaController.releaseFuture(future)
}

package io.github.usernamealreadytakensht.radio.web

import android.content.Intent
import io.github.usernamealreadytakensht.radio.Storage
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/** Plays webradio in the background, with the media notification and lock-screen controls. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var retries = 0

    /** Connects again to a stream that dropped, if it is still meant to play. */
    private val retry = Runnable {
        val player = session?.player ?: return@Runnable
        if (player.mediaItemCount > 0 && player.playWhenReady) {
            player.seekToDefaultPosition()
            player.prepare()
        }
    }

    private fun retryLater() {
        if (retries < RETRY_DELAYS_MS.size) handler.postDelayed(retry, RETRY_DELAYS_MS[retries++])
    }

    override fun onCreate() {
        super.onCreate()
        // The service can start before the screen: the proxy must be in place for the streams.
        WebProxy.install(Storage(this).loadProxy())
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        // A live stream that stops did not finish: the network dropped (a tunnel, Wi-Fi to
        // mobile data) or the server closed the connection. Try again, less and less often.
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (isConnectionLoss(error)) retryLater()
            }

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> retries = 0
                    Player.STATE_ENDED -> if (player.playWhenReady) retryLater()
                    else -> {}
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                handler.removeCallbacks(retry)
                retries = 0
            }
        })
        session = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(retry)
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        private val RETRY_DELAYS_MS = longArrayOf(1_000, 3_000, 6_000, 12_000, 25_000, 50_000)

        /** Errors of a connection that failed or dropped, as opposed to a stream that cannot be played. */
        fun isConnectionLoss(error: PlaybackException) = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            PlaybackException.ERROR_CODE_TIMEOUT,
            -> true
            else -> false
        }
    }
}

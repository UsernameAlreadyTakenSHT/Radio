package io.github.usernamealreadytakensht.radio.web

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import io.github.usernamealreadytakensht.radio.Storage
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.github.usernamealreadytakensht.radio.ui.Logos
import java.io.IOException
import java.util.concurrent.Executors

/** Plays webradio in the background, with the media notification and lock-screen controls. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var retries = 0
    private var exo: ExoPlayer? = null
    private var alarmStream = false

    private fun attributes(alarm: Boolean) = AudioAttributes.Builder()
        .setUsage(if (alarm) C.USAGE_ALARM else C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    private fun setAlarmStream(on: Boolean) {
        if (on == alarmStream) return
        alarmStream = on
        exo?.setAudioAttributes(attributes(on), true)
    }

    /** True while [retry] puts the station back: not a change of station. */
    private var reconnecting = false

    /**
     * Keeps the phone awake between a drop and the next attempt, screen off: without it the
     * delays below only run once something else wakes the phone.
     */
    private val awake by lazy {
        (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "radio:reconnect")
            .apply { setReferenceCounted(false) }
    }

    /**
     * Connects again to a stream that dropped, if it is still meant to play. The station is
     * given to the player anew: a stream that ended cleanly leaves it a length, the time
     * played so far, and the same item prepared again would not be seen to end before having
     * played that long, with no sound and no error in between.
     */
    private val retry = Runnable {
        val player = session?.player ?: return@Runnable
        val item = player.currentMediaItem
        if (item != null && player.playWhenReady) {
            reconnecting = true
            player.setMediaItem(item)
            reconnecting = false
            player.prepare()
        }
    }

    /**
     * Less and less often, then every [RETRY_DELAYS_MS]' last for as long as the station is
     * meant to play. The phone is kept awake for the first attempts only: a network that
     * stays down for minutes is not worth the battery.
     */
    private fun retryLater() {
        val delay = RETRY_DELAYS_MS[minOf(retries, RETRY_DELAYS_MS.size - 1)]
        if (retries < RETRY_DELAYS_MS.size) awake.acquire(delay + AWAKE_MARGIN_MS)
        retries++
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, delay)
    }

    private fun backOnAir() {
        retries = 0
        if (awake.isHeld) awake.release()
    }

    override fun onCreate() {
        super.onCreate()
        // The service can start before the screen: the proxy must be in place for the streams.
        WebProxy.config = Storage(this).loadProxy()
        // The streams go out like the rest of the web traffic: through WebProxy's client, and its
        // proxies. Nothing but that client: the player's usual source also opens udp, file and
        // content addresses, which a playlist can name.
        val http = OkHttpDataSource.Factory { request -> WebProxy.client().newCall(request) }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http))
            .setAudioAttributes(attributes(alarm = false), true)
            .setHandleAudioBecomingNoisy(true)
            // Processor and Wi-Fi stay on while a stream plays with the screen off.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exo = player
        current = this
        // A live stream that stops did not finish: the network dropped (a tunnel, Wi-Fi to
        // mobile data) or the server closed the connection. Try again, less and less often.
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (isConnectionLoss(error)) retryLater()
            }

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> backOnAir()
                    Player.STATE_ENDED -> if (player.playWhenReady) retryLater()
                    else -> {}
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reconnecting) return
                handler.removeCallbacks(retry)
                backOnAir()
            }
        })
        session = MediaSession.Builder(this, player).setBitmapLoader(artwork).setCallback(guard).build()
    }

    /**
     * The station's logo for the notification and the lock screen. Left to itself, the media
     * session fetches it with Android's own HTTP stack: around the proxies, and whatever the
     * "Station logos" switch says. Here it comes from [Logos], or not at all.
     */
    private val artwork = object : BitmapLoader {
        private val worker = Executors.newSingleThreadExecutor()
        private val storage by lazy { Storage(this@PlaybackService) }

        private fun later(make: () -> Bitmap?): ListenableFuture<Bitmap> {
            val future = SettableFuture.create<Bitmap>()
            worker.execute {
                val bitmap = runCatching(make).getOrNull()
                if (bitmap != null) future.set(bitmap) else future.setException(IOException("no picture"))
            }
            return future
        }

        override fun supportsMimeType(mimeType: String) = true

        override fun decodeBitmap(data: ByteArray) = later { BitmapFactory.decodeByteArray(data, 0, data.size) }

        override fun loadBitmap(uri: Uri) = later { if (storage.logos) Logos.bitmap(uri.toString()) else null }
    }

    /**
     * The session is open to other apps, as the lock screen, a headset or a car need it to
     * be. The system and what it trusts (a car, a watch, the Bluetooth stack) keep the usual
     * commands, less the choice of what is played. Any other app may pause, resume, stop
     * and see what plays, and no more: not the volume, which at zero would silence a stream
     * that goes on. Only this app chooses what is played, and only web addresses are.
     */
    private val guard = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            if (controller.packageName != packageName) {
                result.setAvailablePlayerCommands(
                    if (controller.isTrusted) {
                        MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                            .remove(Player.COMMAND_SET_MEDIA_ITEM)
                            .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                            .build()
                    } else {
                        Player.Commands.Builder()
                            .addAll(
                                Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP,
                                Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE,
                            )
                            .build()
                    },
                )
            }
            return result.build()
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val fine = controller.packageName == packageName &&
                mediaItems.all { item -> item.localConfiguration?.uri?.toString()?.let(::playableStream) == true }
            return if (fine) Futures.immediateFuture(mediaItems) else Futures.immediateFailedFuture(UnsupportedOperationException())
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(retry)
        if (awake.isHeld) awake.release()
        if (current === this) current = null
        exo = null
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        /** The running service, for [useAlarmStream]; touched on the main thread only. */
        private var current: PlaybackService? = null

        /**
         * Plays as an alarm (alarm volume, alarm stream) or as media. Since Android 17 an app
         * woken in the background may only sound through the alarm stream, and only with the
         * exact alarm permission: what the radio alarm needs. To call on the main thread,
         * before the station starts.
         */
        fun useAlarmStream(on: Boolean) {
            current?.setAlarmStream(on)
        }

        private val RETRY_DELAYS_MS = longArrayOf(1_000, 3_000, 6_000, 12_000, 25_000, 50_000)

        /** Time left to an attempt to connect, on top of the wait before it. */
        private const val AWAKE_MARGIN_MS = 20_000L

        /** Errors of a connection that failed or dropped, as opposed to a stream that cannot be played. */
        fun isConnectionLoss(error: PlaybackException) = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            PlaybackException.ERROR_CODE_TIMEOUT,
            -> true
            // "Bad gateway", "unavailable", "gateway timeout": what a proxy, or the station's
            // own front server, answers while the stream behind it cannot be reached.
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode in 502..504
            else -> false
        }
    }
}

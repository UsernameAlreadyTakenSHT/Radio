package io.github.usernamealreadytakensht.radio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Keeps the app alive while FM, AM or DAB+ plays with the screen off or the app swiped away
 * (the webradio has its own media service): a foreground service with a media notification.
 * Its media session gives the lock screen, the headset buttons and Bluetooth the same three
 * commands as the notification: previous station, stop, next station.
 */
class ListeningService : Service() {
    enum class Command { STOP, NEXT, PREVIOUS }

    private var session: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "radio").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onStop() {
                    commandFlow.tryEmit(Command.STOP)
                }

                // A radio does not pause: the headset's play/pause button stops it.
                override fun onPause() {
                    commandFlow.tryEmit(Command.STOP)
                }

                override fun onSkipToNext() {
                    commandFlow.tryEmit(Command.NEXT)
                }

                override fun onSkipToPrevious() {
                    commandFlow.tryEmit(Command.PREVIOUS)
                }
            })
            isActive = true
        }
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                commandFlow.tryEmit(Command.STOP)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_NEXT -> {
                commandFlow.tryEmit(Command.NEXT)
                return START_NOT_STICKY
            }
            ACTION_PREVIOUS -> {
                commandFlow.tryEmit(Command.PREVIOUS)
                return START_NOT_STICKY
            }
            // Only stops if no newer start is waiting behind this one.
            ACTION_END -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: getString(R.string.app_name)
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: ""
        session?.run {
            setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, text)
                    .apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ART, it) } }
                    .build(),
            )
            setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS,
                    )
                    .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                    .build(),
            )
        }
        val notification = notification(title, text)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(ID, notification)
        }
        return START_NOT_STICKY
    }

    private fun action(icon: Int, label: String, action: String, request: Int): Notification.Action {
        val intent = PendingIntent.getService(
            this, request, Intent(this, ListeningService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, intent).build()
    }

    private fun notification(title: String, text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Radio listening", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        @Suppress("DEPRECATION")
        return builder
            .setSmallIcon(R.drawable.ic_radio)
            .setContentTitle(title)
            .setContentText(text)
            .setLargeIcon(art)
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(R.drawable.ic_previous, "Previous station", ACTION_PREVIOUS, 2))
            .addAction(action(R.drawable.ic_stop, "Stop", ACTION_STOP, 1))
            .addAction(action(R.drawable.ic_next, "Next station", ACTION_NEXT, 3))
            .setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    companion object {
        private const val ID = 1
        private const val CHANNEL = "listening"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_TEXT = "text"
        private const val ACTION_STOP = "stop"
        private const val ACTION_NEXT = "next"
        private const val ACTION_PREVIOUS = "previous"
        private const val ACTION_END = "end"

        /** True between a start request and the request to end. */
        private var wanted = false

        /** Picture shown with the notification and on the lock screen; too large to travel in an intent. */
        @Volatile private var art: Bitmap? = null

        private val commandFlow = MutableSharedFlow<Command>(extraBufferCapacity = 4)

        /** What the notification, the lock screen or a headset asks for. */
        val commands: SharedFlow<Command> = commandFlow

        /**
         * Shows [title], [text] and the picture [art] in the notification and the media session,
         * or ends the service when [title] is null.
         *
         * Ending goes through a start command too. Android kills the app when a service asked
         * with startForegroundService is stopped before its onStartCommand has run, which
         * stopService does when the receiver fails within milliseconds (connection refused).
         * Commands are delivered in order, so the "end" always comes after the notification.
         */
        @Synchronized
        fun update(context: Context, title: String?, text: String = "", art: Bitmap? = null) {
            this.art = art
            val intent = Intent(context, ListeningService::class.java)
            if (title != null) {
                wanted = true
                runCatching {
                    ContextCompat.startForegroundService(context, intent.putExtra(EXTRA_TITLE, title).putExtra(EXTRA_TEXT, text))
                }
            } else if (wanted) {
                wanted = false
                runCatching { context.startService(intent.setAction(ACTION_END)) }
            }
        }
    }
}

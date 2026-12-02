package io.github.usernamealreadytakensht.radio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Keeps the app alive while FM, AM or DAB+ plays with the screen off (the webradio has its
 * own media service): a foreground service with a notification and a Stop button.
 */
class ListeningService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRequests.tryEmit(Unit)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            // Only stops if no newer start is waiting behind this one.
            ACTION_END -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: getString(R.string.app_name)
        val notification = notification(text)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(ID, notification)
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Radio listening", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ListeningService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        @Suppress("DEPRECATION")
        return builder
            .setSmallIcon(R.drawable.ic_radio)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_radio), "Stop", stop).build())
            .build()
    }

    companion object {
        private const val ID = 1
        private const val CHANNEL = "listening"
        private const val EXTRA_TEXT = "text"
        private const val ACTION_STOP = "stop"
        private const val ACTION_END = "end"

        /** True between a start request and the request to end. */
        private var wanted = false

        private val stopRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        /** Emits when the notification's Stop button is pressed. */
        val stops: SharedFlow<Unit> = stopRequests

        /**
         * Shows [text] in the notification, or ends the service when null.
         *
         * Ending goes through a start command too. Android kills the app when a service asked
         * with startForegroundService is stopped before its onStartCommand has run, which
         * stopService does when the receiver fails within milliseconds (connection refused).
         * Commands are delivered in order, so the "end" always comes after the notification.
         */
        @Synchronized
        fun update(context: Context, text: String?) {
            val intent = Intent(context, ListeningService::class.java)
            if (text != null) {
                wanted = true
                runCatching { ContextCompat.startForegroundService(context, intent.putExtra(EXTRA_TEXT, text)) }
            } else if (wanted) {
                wanted = false
                runCatching { context.startService(intent.setAction(ACTION_END)) }
            }
        }
    }
}

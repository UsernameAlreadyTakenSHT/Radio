package io.github.usernamealreadytakensht.radio

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.util.Calendar
import java.util.TimeZone

/** The radio alarm: a favourite that starts by itself at [hour]:[minute]. */
data class AlarmConfig(
    val enabled: Boolean = false,
    val hour: Int = 7,
    val minute: Int = 0,
    /** Every day, or only the next time. */
    val daily: Boolean = true,
    /** [Favorite.key] of the station to start. */
    val favoriteKey: String? = null,
) {
    /** The next time the clock shows [hour]:[minute] after [nowMs], in milliseconds since the epoch. */
    fun nextTime(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val c = Calendar.getInstance(zone)
        c.timeInMillis = nowMs
        c.set(Calendar.HOUR_OF_DAY, hour)
        c.set(Calendar.MINUTE, minute)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= nowMs) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }
}

/**
 * Hands the alarm to the system, as an alarm clock: it fires on time even when the phone
 * sleeps, shows in the status bar, and lets the app start playing from the background.
 */
object Alarm {
    private const val ACTION_RING = "io.github.usernamealreadytakensht.radio.ALARM"

    private fun ring(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, AlarmReceiver::class.java).setAction(ACTION_RING),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Sets the system alarm for the next time of [config], or removes it when it is off. */
    fun schedule(context: Context, config: AlarmConfig) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val ring = ring(context)
        manager.cancel(ring)
        if (!config.enabled || config.favoriteKey == null) return
        val at = config.nextTime(System.currentTimeMillis())
        val show = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        try {
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), ring)
        } catch (_: SecurityException) {
            // Exact alarms refused (Android 12 with the permission taken back): a few minutes late at worst.
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring)
        }
    }

    internal fun isRing(intent: Intent) = intent.action == ACTION_RING
}

/**
 * Starts the station when the alarm fires, and sets the alarm again when the system has
 * forgotten it (restart, update of the app) or when the clock changed (time set, another
 * time zone).
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Alarm.isRing(intent)) {
            // Kept alive until the playback service is up and in the foreground.
            val pending = goAsync()
            RadioController.get(context).ringAlarm()
            Handler(Looper.getMainLooper()).postDelayed({ pending.finish() }, 8_000)
        } else {
            // Straight from what is saved: starting the whole app here would have it ask the
            // station directory at every restart of the phone, opened or not.
            Alarm.schedule(context, Storage(context).loadAlarm())
        }
    }
}

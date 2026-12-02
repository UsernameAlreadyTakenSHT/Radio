package io.github.usernamealreadytakensht.radio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * Audio focus and unplugged headphones for FM, AM and DAB+, which play through their own
 * AudioTrack (the webradio's player handles both by itself). [onLost] runs on the main thread
 * when a call or another player takes the sound, or when the headphones go.
 */
class AudioFocus(private val context: Context, private val onLost: () -> Unit) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var active = false

    // Ducking (a notification, a navigation prompt) is left to the system.
    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) main.post(onLost)
    }

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onLost()
    }

    /** Takes the focus while the radio plays, gives it back when it stops. */
    @Synchronized
    @Suppress("DEPRECATION")
    fun setActive(on: Boolean) {
        if (on == active) return
        active = on
        if (on) {
            manager.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            ContextCompat.registerReceiver(
                context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } else {
            manager.abandonAudioFocus(listener)
            runCatching { context.unregisterReceiver(noisy) }
        }
    }
}

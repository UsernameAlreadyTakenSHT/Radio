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
 * AudioTrack (the webradio's player handles both by itself). Both callbacks run on the main
 * thread: [onLost] when a call or another player takes the sound or the headphones go, with
 * `transient` true when the sound is only borrowed (a call) and [onGain] will follow.
 */
class AudioFocus(
    private val context: Context,
    private val onLost: (transient: Boolean) -> Unit,
    private val onGain: () -> Unit,
) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var active = false

    // Ducking (a notification, a navigation prompt) is left to the system.
    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> main.post { onLost(false) }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> main.post { onLost(true) }
            AudioManager.AUDIOFOCUS_GAIN -> main.post { onGain() }
        }
    }

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onLost(false)
    }

    /** Takes the focus while the radio plays or waits to resume, gives it back when it stops. */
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

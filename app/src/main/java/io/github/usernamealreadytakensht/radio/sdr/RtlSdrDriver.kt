package io.github.usernamealreadytakensht.radio.sdr

import android.content.Intent
import androidx.core.net.toUri
import io.github.usernamealreadytakensht.radio.dsp.IQ_RATE

/**
 * The "RTL-SDR driver" app (package marto.rtl_tcp_andro) opens the USB key and serves it as
 * rtl_tcp on localhost. Starting it is an activity result: RESULT_OK once the server listens.
 *
 * The other way to a key on this phone, beside the app's own driver ([UsbKey]). Which tuners
 * it handles depends on the librtlsdr it ships.
 */
object RtlSdrDriver {
    const val PACKAGE = "marto.rtl_tcp_andro"
    const val HOST = "127.0.0.1"
    const val PORT = 14423

    fun intent(): Intent = Intent(Intent.ACTION_VIEW, "iqsrc://-a $HOST -p $PORT -n 1 -s $IQ_RATE".toUri())

    fun errorMessage(data: Intent?): String =
        data?.getStringExtra("detailed_exception_message")
            ?: "The driver could not open the key (is it plugged in, and USB access granted?)"
}

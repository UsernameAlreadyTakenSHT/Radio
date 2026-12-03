package io.github.usernamealreadytakensht.radio.sdr

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.annotation.Keep
import androidx.core.content.ContextCompat
import io.github.usernamealreadytakensht.radio.R
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** A failure of the key on this phone, already worded for the user. */
class UsbKeyException(message: String) : Exception(message)

/** The native side (src/main/cpp/radio_usb.c): librtlsdr over libusb, served as rtl_tcp. */
@Keep
internal object NativeKey {
    init {
        System.loadLibrary("radiousb")
    }

    /**
     * Opens the key behind a USB file descriptor and serves it to the clients that send the
     * 16 bytes of [token] first; the loopback port it is served on, or a negative error.
     */
    external fun open(fd: Int, token: ByteArray): Int

    /** Whether a key is open and still answers. */
    external fun alive(): Boolean

    external fun close()
}

/**
 * The RTL-SDR key plugged into this phone, driven by the app itself. Android opens the USB
 * device, the native library drives it and serves it as rtl_tcp on a loopback port: the
 * receivers then read it like any rtl_tcp server.
 */
object UsbKey {
    const val HOST = "127.0.0.1"

    private var connection: UsbDeviceConnection? = null
    private var port = 0
    private var deviceName: String? = null
    private var token: ByteArray? = null

    /**
     * What to send first when connecting to [port], if that is where the key is served: the
     * secret that keeps the other apps of the phone away from the key. Null for any other port.
     */
    fun token(port: Int): ByteArray? = synchronized(this) { token.takeIf { port != 0 && port == this.port } }

    /** USB identifiers of the keys librtlsdr drives, from res/xml/rtlsdr_keys.xml. */
    private fun known(context: Context): Set<Pair<Int, Int>> {
        val ids = HashSet<Pair<Int, Int>>()
        val parser = context.resources.getXml(R.xml.rtlsdr_keys)
        try {
            while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "usb-device") {
                    val vendor = parser.getAttributeIntValue(null, "vendor-id", -1)
                    val product = parser.getAttributeIntValue(null, "product-id", -1)
                    if (vendor >= 0 && product >= 0) ids += vendor to product
                }
            }
        } finally {
            parser.close()
        }
        return ids
    }

    private fun find(context: Context, manager: UsbManager): UsbDevice? {
        val ids = known(context)
        return manager.deviceList.values.firstOrNull { (it.vendorId to it.productId) in ids }
    }

    /** Whether a key is plugged in. */
    fun present(context: Context): Boolean {
        val manager = context.getSystemService(UsbManager::class.java) ?: return false
        return find(context, manager) != null
    }

    /**
     * Opens the key, asking for the USB permission if need be, and serves it. Returns the
     * port to connect to on [HOST]. A key already open and still answering is kept.
     */
    suspend fun open(context: Context): Int {
        val app = context.applicationContext
        val manager = app.getSystemService(UsbManager::class.java)
            ?: throw UsbKeyException("This phone cannot drive USB devices")
        val device = find(app, manager)
            ?: throw UsbKeyException("No RTL-SDR key found: plug it into the phone, with a USB OTG adapter if needed")
        if (!manager.hasPermission(device) && !askPermission(app, manager, device)) {
            throw UsbKeyException("USB access to the key was refused")
        }
        return withContext(Dispatchers.IO) {
            synchronized(this@UsbKey) {
                if (port != 0 && deviceName == device.deviceName && NativeKey.alive()) return@synchronized port
                closeLocked()
                val opened = manager.openDevice(device) ?: throw UsbKeyException("Android could not open the key")
                val secret = ByteArray(16).also(SecureRandom()::nextBytes)
                val served = try {
                    NativeKey.open(opened.fileDescriptor, secret)
                } catch (e: UnsatisfiedLinkError) {
                    opened.close()
                    throw UsbKeyException("The key's driver is missing from this build of the app")
                }
                if (served <= 0) {
                    opened.close()
                    throw UsbKeyException(describe(served))
                }
                connection = opened
                token = secret
                port = served
                deviceName = device.deviceName
                served
            }
        }
    }

    /** Lets go of the key. Blocks for a moment: not for the main thread. */
    fun close() = synchronized(this) { closeLocked() }

    private fun closeLocked() {
        if (port != 0) runCatching { NativeKey.close() }
        connection?.close()
        connection = null
        token = null
        port = 0
        deviceName = null
    }

    /** The errors of libusb and of the native side, in plain words. */
    private fun describe(code: Int) = when (code) {
        -3 -> "Android refused access to the key"
        -4 -> "The key was unplugged"
        -6 -> "The key is in use by another app"
        -100 -> "Could not serve the key inside the app"
        -101 -> "Not enough memory to open the key"
        else -> "The key did not answer as an RTL-SDR (error $code): unplug it and plug it in again"
    }

    private suspend fun askPermission(context: Context, manager: UsbManager, device: UsbDevice): Boolean =
        suspendCancellableCoroutine { continuation ->
            val action = "${context.packageName}.USB_PERMISSION"
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    runCatching { context.unregisterReceiver(this) }
                    if (continuation.isActive) continuation.resume(manager.hasPermission(device))
                }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            continuation.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
            // Mutable: Android adds the device and the answer. Named package: required of a mutable intent.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val answer = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags)
            manager.requestPermission(device, answer)
        }
}

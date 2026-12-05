package io.github.usernamealreadytakensht.radio

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo

/**
 * The phone's own FM radio app, when it has one. Android has no public API for the FM tuner
 * that some phones carry (the headphone cable as antenna): each maker keeps it for its own
 * app. So the app is only launched, not driven.
 */
object BuiltInFm {
    /** Package names used by the FM apps of the main makers and chip vendors. */
    val PACKAGES = listOf(
        "com.android.fmradio", "com.android.FMRadio", "com.mediatek.FMRadio",
        "com.caf.fmradio", "com.codeaurora.fmradio", "com.qualcomm.fmradio",
        "com.sec.android.app.fm", "com.samsung.android.app.fm",
        "com.miui.fm", "com.miui.fmradio",
        "com.motorola.fmplayer", "com.motorola.android.fmradio",
        "com.huawei.android.FMRadio", "com.hihonor.fmradio",
        "com.sonyericsson.fmradio", "com.sonymobile.fmradio",
        "com.lge.fmradio", "com.htc.fm", "com.asus.fmradio", "com.lenovo.fm",
        "com.oppo.fmradio", "com.coloros.fmradio", "com.oneplus.fmradio", "com.realme.fmradio",
        "com.hmdglobal.app.fmradio", "com.zte.fmradio", "com.tcl.fmradio",
    )

    private val LABEL = Regex("""(^|\W)(FM|Radio FM|FM Radio)(\W|$)""", RegexOption.IGNORE_CASE)

    data class App(val label: String, val launch: Intent)

    fun find(context: Context): App? {
        val pm = context.packageManager
        for (p in PACKAGES) {
            val intent = pm.getLaunchIntentForPackage(p) ?: continue
            val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrDefault("FM Radio")
            return App(label, intent)
        }
        // Otherwise an app that came with the phone and is named like an FM radio. One the
        // user installed is an internet radio ("Radio FM"), not the phone's tuner.
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        for (info in pm.queryIntentActivities(main, 0)) {
            val pkg = info.activityInfo.packageName
            if (pkg == context.packageName) continue
            if (info.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0) continue
            val label = info.loadLabel(pm).toString()
            if (LABEL.containsMatchIn(label)) {
                val intent = pm.getLaunchIntentForPackage(pkg) ?: continue
                return App(label, intent)
            }
        }
        return null
    }
}

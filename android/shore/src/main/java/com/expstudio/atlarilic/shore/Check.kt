package com.expstudio.atlarilic.shore

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.expstudio.atlarilic.kit.*

/** One page that shows what each of our apps still needs from Android, and opens the right place to allow it. */
object Check {
    private const val AT = "com.expstudio.atlarilic."
    class Need(val title: String, val why: String, val app: String, val ok: (Helm) -> Boolean, val fix: (Helm) -> Unit)
    private fun has(h: Helm, app: String) = runCatching { h.packageManager.getApplicationInfo(AT + app, 0).enabled }.getOrDefault(false)
    private fun perm(h: Helm, app: String, p: String) = h.packageManager.checkPermission(p, AT + app) == PackageManager.PERMISSION_GRANTED
    private fun details(h: Helm, app: String) = runCatching { h.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$AT$app"))) }.onFailure { h.note("Android did not open it") }
    private fun secure(h: Helm, k: String) = Settings.Secure.getString(h.contentResolver, k).orEmpty()
    val all = listOf(
        Need("Atla can see and use the screen", "So it can do things in apps for you", "fathom", { Allow.ours(it) || secure(it, "enabled_accessibility_services").contains(AT + "fathom") }) { runCatching { it.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } },
        Need("Atla on the side key", "Hold the side key or swipe from a corner to call Atla", "fathom", { secure(it, "assistant").startsWith(AT + "fathom") }) { h -> runCatching { h.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }.recoverCatching { h.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } },
        Need("Atla hears you", "The microphone, only while Atla listens", "fathom", { perm(it, "fathom", "android.permission.RECORD_AUDIO") }) { details(it, "fathom") },
        Need("Camera takes pictures", "The camera and the microphone for videos", "shutter", { perm(it, "shutter", "android.permission.CAMERA") && perm(it, "shutter", "android.permission.RECORD_AUDIO") }) { details(it, "shutter") },
        Need("AtlaDrop finds phones", "Nearby devices, to link two phones straight to each other", "beacon", { perm(it, "beacon", if (android.os.Build.VERSION.SDK_INT >= 33) "android.permission.NEARBY_WIFI_DEVICES" else "android.permission.ACCESS_FINE_LOCATION") }) { details(it, "beacon") },
        Need("AtlaDrop can ask you", "Notifications, so you can say yes to files that come in", "beacon", { android.os.Build.VERSION.SDK_INT < 33 || perm(it, "beacon", "android.permission.POST_NOTIFICATIONS") }) { details(it, "beacon") },
        Need("Files can see your files", "All files, so the file manager shows everything", "harbor", { perm(it, "harbor", "android.permission.MANAGE_EXTERNAL_STORAGE") || Allow.ours(it) }) { h -> runCatching { h.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${AT}harbor"))) }.onFailure { details(h, "harbor") } },
    )
    fun mine(h: Helm) = all.filter { has(h, it.app) }
    fun missing(h: Helm) = mine(h).count { !runCatching { it.ok(h) }.getOrDefault(false) }
}
fun Helm.check() = open("Check that everything works") {
    val l = Check.mine(this@check); val bad = l.filter { !runCatching { it.ok(this@check) }.getOrDefault(false) }
    ring(if (bad.isEmpty()) "All set" else "${bad.size}", if (bad.isEmpty()) "everything works" else if (bad.size == 1) "thing to allow" else "things to allow", if (l.isEmpty()) 1f else (l.size - bad.size).toFloat() / l.size, if (bad.isEmpty()) Pearl.look.good else Pearl.look.accent)
    text("Tap a line to open the place where Android lets you allow it. Come back here to see it turn green.")
    for (n in l) { val ok = runCatching { n.ok(this@check) }.getOrDefault(false)
        row(n.title, if (ok) "Works" else n.why, if (ok) R.drawable.ic_check else R.drawable.ic_warn, tint = if (ok) Pearl.look.good else Pearl.look.warn) { n.fix(this@check) } }
    head("Also"); row("Floating over other apps", "For Atla's drop and the Macros button. Android shows it per app.", R.drawable.ic_window) { runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) } }
}

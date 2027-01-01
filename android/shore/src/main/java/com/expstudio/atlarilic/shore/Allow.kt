package com.expstudio.atlarilic.shore

import android.app.Activity
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.Toast
import com.expstudio.atlarilic.kit.*

/** On Atlarilic OS everything here is allowed from the start. On any other Android the user switches each thing on once, and this knows how. */
object Allow {
    private const val ME = "com.expstudio.atlarilic.shore"
    fun ours(c: Context) = c.packageManager.hasSystemFeature("com.expstudio.atlarilic.os")
    fun settings(c: Context) = Settings.System.canWrite(c)
    fun quiet(c: Context) = c.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
    fun badges(c: Context) = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners")?.contains(c.packageName) == true
    /** Given once from a computer. Then Android's deeper settings open up too. */
    fun deep(c: Context) = c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == 0
    fun isHome(c: Context) = c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == c.packageName

    /** What Android lets a normal app change after the user said yes. */
    private val OPEN = setOf("screen_off_timeout", "screen_brightness_mode", "screen_brightness", "accelerometer_rotation", "font_scale", "sound_effects_enabled", "dtmf_tone", "haptic_feedback_enabled", "time_12_24", "auto_caps", "auto_punctuate", "show_password", "vibrate_when_ringing", "ringtone", "notification_sound", "alarm_alert")
    fun open(space: String, key: String) = space == "system" && key in OPEN
    fun works(c: Context, i: Sys) = ours(c) || when (i.kind) { "page" -> true; "part" -> i.key == "volumes" || i.key == "tones"; "night" -> false; else -> open(i.space, i.key) || i.space != "system" && deep(c) }
    /** Android's own page for what only Android may change. */
    fun page(group: String) = when (group) { "Screen" -> Settings.ACTION_DISPLAY_SETTINGS; "Lock screen", "Privacy and security" -> Settings.ACTION_SECURITY_SETTINGS; "Sound and vibration" -> Settings.ACTION_SOUND_SETTINGS; "Notifications" -> "android.settings.NOTIFICATION_SETTINGS"; "Internet and devices" -> Settings.ACTION_WIRELESS_SETTINGS
        "Battery and background" -> Settings.ACTION_BATTERY_SAVER_SETTINGS; "Keyboard and pointer" -> Settings.ACTION_INPUT_METHOD_SETTINGS; "Seeing, hearing and touch" -> Settings.ACTION_ACCESSIBILITY_SETTINGS; "Date and language" -> Settings.ACTION_DATE_SETTINGS; "Apps and accounts" -> Settings.ACTION_APPLICATION_SETTINGS; "For developers" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS; else -> Settings.ACTION_SETTINGS }

    fun go(c: Context, vararg l: Intent): Boolean = l.any { i -> runCatching { c.startActivity(if (c is Activity) i else i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
    fun go(c: Context, page: String) { if (!go(c, Intent(page), Intent(Settings.ACTION_SETTINGS))) say(c, "This phone does not have that page") }
    private fun say(c: Context, t: String) = Toast.makeText(c, t, Toast.LENGTH_LONG).show()
    private fun mine(a: String) = Intent(a, Uri.parse("package:$ME"))
    fun askSettings(c: Context) { say(c, "Switch it on here once, then come back"); if (!go(c, mine(Settings.ACTION_MANAGE_WRITE_SETTINGS), Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS))) say(c, "This phone does not have that page") }
    fun askQuiet(c: Context) { say(c, "Switch on Home here once, then come back"); go(c, Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) }
    fun askHands(c: Context) { say(c, "Find Atlarilic gestures here and switch it on"); go(c, Settings.ACTION_ACCESSIBILITY_SETTINGS) }

    private var asked = 0L
    /** Makes this the home screen. Android asks in a small window, and where it does not, its list opens. */
    fun home(a: Activity) {
        if (isHome(a)) return say(a, "This already is your home screen")
        if (Build.VERSION.SDK_INT >= 29) { val m = a.getSystemService(RoleManager::class.java); asked = System.currentTimeMillis()
            if (m.isRoleAvailable(RoleManager.ROLE_HOME) && runCatching { @Suppress("DEPRECATION") a.startActivityForResult(m.createRequestRoleIntent(RoleManager.ROLE_HOME), 9) }.isSuccess) return }
        list(a)
    }
    /** Some phones close that window at once. Then there is still the list. */
    fun answered(a: Activity, ok: Boolean) { if (!ok && !isHome(a) && System.currentTimeMillis() - asked < 900) list(a) }
    private fun list(a: Activity) { say(a, "Choose Home here"); if (!go(a, Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Intent.createChooser(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), "Home screen"))) say(a, "Press the home button and choose Home") }

    private class One(val name: String, val why: String, val icon: Int, val on: Boolean, val ask: (Activity) -> Unit)
    private fun all(c: Context) = listOf(
        One("Home screen", "Press the home button and Atlarilic is there", R.drawable.ic_grid, isHome(c), ::home),
        One("Gestures and side panel", "Also warm light, extra dim, stay awake, screenshots and the water panel over every app", R.drawable.ic_app, Hands.now != null, ::askHands),
        One("Brightness and screen", "Also text size, turning, screen time and ringtones", R.drawable.ic_sun, settings(c), ::askSettings),
        One("Quiet", "No calls or messages for a while", R.drawable.ic_block, quiet(c), ::askQuiet),
        One("Music and badges", "Shows what plays, and dots on apps with news", R.drawable.ic_bell, badges(c)) { go(it, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) })
    fun count(c: Context) = all(c).let { "${it.count { o -> o.on }} of ${it.size} are on" }
    fun rows(col: Col, a: Activity) = with(col) { for (o in all(a)) row(o.name, if (o.on) "On" else o.why, if (o.on) R.drawable.ic_check else o.icon, tint = if (o.on) Pearl.look.good else Pearl.look.accent) { if (o.on && o.name == "Home screen") go(a, Settings.ACTION_HOME_SETTINGS) else o.ask(a) }
        if (!ours(a) && Build.VERSION.SDK_INT >= 33 && (Hands.now == null || !badges(a))) row("Is a switch grey?", "Android guards apps from outside its shop. Tap here, then the three dots at the top, then \"Allow restricted settings\"", R.drawable.ic_info) { go(a, mine(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)) } }

    /** Warm light and extra dim for Androids that keep the real ones to themselves: a coloured glass over the screen. */
    fun glass(c: Context) = !ours(c) && !deep(c)
    fun has(k: String) = P.data("glass_$k") != null
    fun turn(c: Context, k: String, on: Boolean) { val h = Hands.now ?: return askHands(c); P.save("glass_$k", if (on) "1" else null); h.film() }
}

/** The coloured glass. Touches go through it. */
class Film(c: Context) : View(c) {
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(c: android.graphics.Canvas) { if (Allow.has("warm")) c.drawColor(Color.argb(P.i("glass_warm") * 255 / 100, 255, 128, 20)); if (Allow.has("dim")) c.drawColor(Color.argb(P.i("glass_dim") * 255 / 100, 0, 0, 0)) }
}

package com.expstudio.atlarilic.beacon

import android.app.*
import android.content.*
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Setup {
    fun load(): JSONObject = runCatching { JSONObject(P.data("config") ?: "") }.getOrDefault(JSONObject()).also { for (k in listOf("services", "watches", "backups")) if (!it.has(k)) it.put(k, JSONArray()) }
    fun save(o: JSONObject) = P.save("config", o.toString())
    val on get() = P.data("on") == "1"
    fun switch(c: Context, v: Boolean) { P.save("on", if (v) "1" else null); poke(c) }
    fun poke(c: Context) { if (on) c.startForegroundService(Intent(c, Run::class.java)) else c.stopService(Intent(c, Run::class.java)) }
    fun init(c: Context) { P.init(c); Native.ask("beacon.init", "dir" to File(c.filesDir, "beacon").path) }
}
class Boot : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { P.init(c); if (P.b("boot") && Setup.on) Setup.poke(c) } }

/** Holds the servers up. Pauses them, and says why, when the phone needs a rest. */
class Run : Service() {
    private var cpu: PowerManager.WakeLock? = null; private var wifi: WifiManager.WifiLock? = null; private var applied = ""; private var battery = 100; private var heat = 0; private var charging = false; private var local = false
    private val power = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { battery = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1); heat = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10; charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0; check() } }
    private val net = object : ConnectivityManager.NetworkCallback() { override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = seen(c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)); override fun onLost(n: Network) = seen(false); private fun seen(v: Boolean) { Native.ui.post { local = v; applied = ""; check() } } }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); Setup.init(this); getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("run", "Servers", NotificationManager.IMPORTANCE_LOW)); show("Starting"); registerReceiver(power, IntentFilter(Intent.ACTION_BATTERY_CHANGED)); getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(net) }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { applied = ""; check(); return START_STICKY }
    private fun show(t: String) { val n = Notification.Builder(this, "run").setSmallIcon(R.drawable.mark_beacon).setContentTitle("Beacon").setContentText(t).setOngoing(true).setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, Main::class.java), 67108864)).build(); if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n) }
    private fun rest(): String? = when { !charging && battery < P.i("battery_min") -> "Paused: battery at $battery%"; heat >= P.i("hot_max") -> "Paused: the battery is $heat °C"; P.b("wifi_only") && !local -> "Paused: no Wi-Fi or cable"; else -> null }
    private fun check() {
        val r = rest(); val cfg = Setup.load(); val key = "$r|$cfg|${P.b("wake")}"; if (key == applied) return; applied = key; why = r
        lock(r == null && P.b("wake"))
        Native.run({ Native.arr("beacon.apply", "config" to if (r == null) cfg else JSONObject()) }, { show("Could not start: $it") }) { bad -> problems = List(bad.length()) { bad.getJSONArray(it).let { x -> x.getString(0) to x.getString(1) } }.toMap(); val n = cfg.getJSONArray("services").objects().count { it.optBoolean("on") } - problems.size; show(r ?: (count(n, "server") + " running" + if (problems.isEmpty()) "" else ", ${problems.size} with a problem")) }
    }
    private fun lock(v: Boolean) { if (v && cpu == null) { cpu = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "beacon:run").apply { acquire() }; @Suppress("DEPRECATION") run { wifi = applicationContext.getSystemService(WifiManager::class.java)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "beacon:run")?.apply { runCatching { acquire() } } } } else if (!v) { cpu?.release(); cpu = null; runCatching { wifi?.release() }; wifi = null } }
    override fun onDestroy() { unregisterReceiver(power); getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(net); lock(false); why = null; problems = emptyMap(); Native.run({ Native.ask("beacon.apply", "config" to JSONObject()) }) {} }
    companion object { var why: String? = null; var problems: Map<String, String> = emptyMap() }
}

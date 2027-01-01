package com.expstudio.atlarilic.kit

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Hands an app to Android to install, and waits for the answer. Apps that are part of the system may do it alone. For everybody else Android asks the person first. */
object Adding {
    internal val waits = ConcurrentHashMap<Int, CompletableFuture<String>>()
    internal val asked: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    /** Not from the main thread. Throws with words for people when it did not work. */
    fun install(c: Context, pkg: String, size: Long, open: () -> InputStream) {
        val pi = c.packageManager.packageInstaller; val w = CompletableFuture<String>()
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(pkg); setInstallReason(PackageManager.INSTALL_REASON_USER); if (size > 0) setSize(size) }); waits[id] = w
        try {
            pi.openSession(id).use { s -> open().use { i -> s.openWrite("app", 0, if (size > 0) size else -1).use { o -> i.copyTo(o, 1 shl 16); s.fsync(o) } }
                s.commit(PendingIntent.getBroadcast(c, id, Intent(c, Added::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender) }
            val r = try { w.get(6, TimeUnit.MINUTES) } catch (e: TimeoutException) { "Android's question was not answered" }; if (r.isNotEmpty()) throw EngineError(r)
        } catch (e: Exception) { runCatching { pi.abandonSession(id) }; throw e } finally { waits.remove(id); asked.remove(id) }
    }
}

/** Android's answer. Not open to other apps. */
class Added : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1); val w = Adding.waits[id] ?: return
        w.complete(when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> ""
            PackageInstaller.STATUS_PENDING_USER_ACTION -> { @Suppress("DEPRECATION") val q = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT); Adding.asked += id
                if (q != null && runCatching { c.startActivity(q.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return; "Android could not ask you" }
            PackageInstaller.STATUS_FAILURE_STORAGE -> "There is not enough free space"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "It does not fit this phone"
            PackageInstaller.STATUS_FAILURE_ABORTED -> if (id in Adding.asked) "Not installed, because you said no" else "Antivirus stopped it"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Antivirus stopped it"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "Another version is installed. Remove that one first"
            else -> "Android did not take it"
        })
    }
}

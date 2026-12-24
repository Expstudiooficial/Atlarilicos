package com.expstudio.atlarilic.forge

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import com.expstudio.atlarilic.kit.P
import com.expstudio.atlarilic.kit.Pearl
import com.expstudio.atlarilic.kit.R
import com.expstudio.atlarilic.kit.sheet
import org.json.JSONObject

/** "May this app run code?" Only our own provider can open it, so an app cannot change what it says. */
class Ask : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Pearl.load(this)
        // Nothing may float over the buttons.
        if (android.os.Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true) else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val pkg = intent.getStringExtra("pkg") ?: return finish(); val key = Allowed.key(this, pkg) ?: return finish(); val why = intent.getStringArrayExtra("why"); val net = intent.getBooleanExtra("net", false)
        val name = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg); var ok = false
        sheet(if (why != null) "Look at this code first" else "Let $name run code?") { d ->
            if (why != null) { text("$name wants to run ${intent.getStringExtra("lang")} code that looks unusual:"); why.forEach { row(it, icon = R.drawable.ic_bug, tint = Pearl.look.danger, f = null) }; text("It would still run in the sandbox. Allow it only if you trust $name.") }
            else { text("$name wants to build and run its own programs, such as ${intent.getStringExtra("lang")}. They run in a sandbox: they cannot see your files, your messages or other apps. Every program is checked first."); if (net) text("These programs also want to use the internet.", Pearl.look.ink) }
            fun yes(online: Boolean) { ok = true; if (why != null) Allowed.see(key, intent.getStringExtra("hash") ?: ""); val now = Allowed.get(key) ?: JSONObject(); Allowed.set(key, now.put("run", true).put("net", online || now.optBoolean("net")).put("never", false)); d.dismiss() }
            button(if (net) "Allow, with internet" else if (why != null) "Run this code" else "Allow") { yes(net) }
            button("Not now", false) { d.dismiss() }
            if (why == null) button("Never for this app", false) { Allowed.set(key, JSONObject().put("run", false).put("net", false).put("never", true)); d.dismiss() }
        }.setOnDismissListener { setResult(if (ok) RESULT_OK else RESULT_CANCELED); finish() }
    }
}

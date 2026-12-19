package wegisk

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import com.topjohnwu.superuser.Shell
import org.json.JSONArray
import org.json.JSONObject
import java.util.Properties
import java.util.zip.ZipFile

/** Magisk 31.1 (database v13), on the owner profile. All calls run on the serial IO worker. */
class WatchStore(private val app: Context) {
    private fun local(command: String): List<String> {
        val result = Shell.cmd(command).exec()
        check(result.isSuccess) { "Magisk operation failed" }
        return result.out
    }
    private fun sql(statement: String) = local("magisk --sqlite '$statement'").map { line ->
        line.split('|').associate { it.substringBefore('=') to it.substringAfter('=') }
    }
    private fun setting(s: Setting) = sql("SELECT value FROM settings WHERE key=\"${s.key}\"")
        .singleOrNull()?.get("value")?.toInt() ?: s.initial
    private fun policies() = sql("SELECT uid,policy FROM policies WHERE until=0").associate {
        it.getValue("uid").toInt() to it.getValue("policy").toInt()
    }
    @Suppress("DEPRECATION")
    private fun apps(): List<ApplicationInfo> {
        val pm = app.packageManager
        return pm.getInstalledApplications(0).filter {
            it.uid in 10000..19999 && it.uid != Process.myUid() && it.enabled &&
                pm.getPackagesForUid(it.uid)?.singleOrNull() == it.packageName
        }
    }
    private fun version(): Int = if (Process.myUid() < 100000 && Shell.getShell().isRoot)
        Shell.cmd("magisk -V").exec().out.firstOrNull()?.toIntOrNull() ?: 0 else 0
    fun requireManager() = check(version() >= 31100) { "Owner root and Magisk 31.1+ required" }
    fun status(): JSONObject {
        val code = version()
        val out = JSONObject().put("model", Build.MODEL).put("code", code)
            .put("api", Build.VERSION.SDK_INT).put("manager", app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode)
        if (code < 31100) return out
        val modules = local("for d in /data/adb/modules/*; do [ -f \"${'$'}d/module.prop\" ] || continue; " +
            "state=active; [ ! -f \"${'$'}d/disable\" ] || state=disabled; [ ! -f \"${'$'}d/remove\" ] || state=removing; " +
            "echo \"${'$'}{d##*/} · ${'$'}state\"; done; true")
        out.put("modules", JSONArray(modules.take(128).map { it.take(110) }))
        val rules = policies()
        val list = apps().sortedWith(compareBy({ it.uid !in rules }, { it.packageName }))
        out.put("apps", JSONArray().apply {
            for (a in list.take(300)) put(JSONObject().put("uid", a.uid).put("pkg", a.packageName)
                .put("policy", rules[a.uid] ?: 0))
        })
        for (s in Setting.entries) out.put(s.key, setting(s))
        return out
    }
    fun prepareSetting(req: JSONObject): Change {
        val s = Setting.entries.single { it.key == req.getString("key") }
        val value = req.getInt("value")
        val old = setting(s)
        val title = "${s.title}\n${s.choice(old)} → ${s.choice(value)}"
        return Change(title) {
            requireManager()
            check(setting(s) == old) { "Setting changed; refresh" }
            sql("REPLACE INTO settings (key,value) VALUES(\"${s.key}\",$value)")
            check(setting(s) == value)
            "Saved · reboot watch to apply"
        }
    }
    fun preparePolicy(req: JSONObject): Change {
        val uid = req.getInt("uid")
        val pkg = req.getString("pkg")
        fun match() = apps().single { it.uid == uid && it.packageName == pkg }
        match()
        val before = policies()[uid] ?: 0
        val allow = req.getBoolean("allow")
        require(if (allow) before in 0..1 else before in 2..3)
        val title = if (allow) "Grant permanent root?" else "Revoke root?"
        return Change("$title\n$pkg\nUID $uid") {
            requireManager()
            match()
            check((policies()[uid] ?: 0) == before) { "Policy changed; refresh" }
            // UID is an owner-profile Int resolved locally. Never interpolate a package or peer string.
            if (allow) {
                sql("INSERT INTO policies(uid,policy,until,logging,notification) VALUES($uid,2,0,1,1) " +
                    "ON CONFLICT(uid) DO UPDATE SET policy=2 WHERE until=0")
            } else sql("DELETE FROM policies WHERE uid=$uid AND until=0")
            check(policies()[uid] == (if (allow) 2 else null))
            "Superuser policy saved"
        }
    }
    fun prepareModule(transfer: Transfer): Change {
        val file = transfer.file
        val id = ZipFile(file).use { zip ->
            val prop = requireNotNull(zip.getEntry("module.prop")) { "Missing module.prop" }
            require(prop.size in 1..16384)
            val p = Properties()
            zip.getInputStream(prop).use { p.load(it) }
            requireNotNull(p.getProperty("id")).also { require(it.matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,95}"))) }
        }
        return Change("Install $id?\nRuns as root. Only approve trusted ZIPs.\nSHA-256\n${transfer.hash.chunked(8).joinToString(" ")}") {
            requireManager()
            transfer.verify()
            check(file.parentFile == app.cacheDir && file.name.matches(Regex("incoming[0-9]+[.]zip")))
            local("magisk --install-module '${file.absolutePath}'")
            "Installed · reboot watch to activate"
        }
    }
}
class Change(val title: String, val apply: () -> String)

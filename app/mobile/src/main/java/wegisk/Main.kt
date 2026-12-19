package wegisk

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock.elapsedRealtime
import android.util.Base64
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

class Main : Panel(false) {
    private val io = Executors.newSingleThreadExecutor()
    private val client by lazy { Wearable.getMessageClient(applicationContext) }
    private val nodes by lazy { Wearable.getNodeClient(applicationContext) }
    private var watch = ""
    private var token = ""
    private var data: JSONObject? = null
    private var note = "On the watch, open Wegisk and tap Link phone. Keep both devices nearby."
    private var screen = "Overview"
    private var selected = ""
    private var allApps = false
    private val picker = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null && selected.isNotEmpty()) stage(uri, selected)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        selected = savedInstanceState?.getString("selected").orEmpty()
        io.execute { cacheDir.listFiles()?.filter { it.name.startsWith("picked") }?.forEach { it.delete() } }
        show()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("selected", selected); super.onSaveInstanceState(outState)
    }
    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }
    private fun busy(label: String) {
        reset(); text("WEGISK   /   $screen", accent = true); text(label, true)
    }
    private fun work(label: String, block: () -> Unit) {
        busy(label)
        io.execute {
            try { block() } catch (e: Exception) {
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    note = e.message?.take(170) ?: "Connection lost. Check watch and refresh."
                    if (e is java.util.concurrent.ExecutionException || e is java.util.concurrent.TimeoutException) {
                        data = null; screen = "Overview"; note = "No response. Check the result on your watch before retrying."
                    }
                    show()
                }
            }
        }
    }
    private fun call(op: String, arg: JSONObject = JSONObject()): JSONObject {
        val request = arg.put("op", op).put("token", token).toString().toByteArray()
        val bytes = Tasks.await(client.sendRequest(watch, PATH, request), 22, SECONDS)
        val response = JSONObject(bytes.decodeToString())
        if (response.has("error")) error(response.getString("error"))
        return response
    }
    private fun sync(result: String? = null) {
        val snapshot = call("status")
        token = snapshot.getString("token")
        runOnUiThread {
            data = snapshot; note = result ?: "Connected · ${snapshot.optString("result")}"
            if (!snapshot.has("apps")) screen = "Overview"
            show()
        }
    }
    private fun refresh() = work("Looking for a watch…") {
        val peers = Tasks.await(nodes.connectedNodes, 10, SECONDS).filter { it.isNearby }
        check(peers.isNotEmpty()) { "No nearby watch. Check Bluetooth and the watch link." }
        if (peers.size == 1) { watch = peers.single().id; sync() }
        else runOnUiThread {
            reset(); text("Choose watch", true)
            peers.forEach { node -> action(node.displayName) { work("Connecting…") { watch = node.id; sync() } } }
        }
    }
    private fun awaitDecision(reply: JSONObject) {
        val ticket = reply.getString("ticket")
        runOnUiThread { busy("Review on your watch") }
        val end = elapsedRealtime() + TIMEOUT + 5000
        while (elapsedRealtime() < end) {
            Thread.sleep(1800)
            val result = call("result", JSONObject().put("ticket", ticket))
            if (result.getBoolean("done")) { sync(result.getString("result")); return }
        }
        error("Timed out. Check your watch before retrying.")
    }
    private fun request(op: String, arg: JSONObject) = work("Sending request…") { awaitDecision(call(op, arg)) }
    private fun go(page: String) { screen = page; show() }
    private fun show() {
        reset(); text("WEGISK    /    ${data?.optString("model") ?: "PHONE"}", accent = true)
        text(screen, true); text(note)
        if (screen != "Overview") action("‹  Overview") { go("Overview") }
        val d = data
        when (screen) {
            "Overview" -> {
                action("Refresh watch", true) { refresh() }
                if (d != null) {
                    val code = d.getInt("code")
                    text("Android API ${d.getInt("api")}  ·  Wegisk ${d.getLong("manager")}")
                    if (d.has("apps")) {
                        text("Magisk $code", true)
                        action("Modules   ·   ${d.getJSONArray("modules").length()}") { go("Modules") }
                        action("Superuser permissions") { go("Superuser") }
                        action("Magisk settings") { go("Settings") }
                    } else text("Needs Magisk 31.1+ and owner root access on watch.")
                }
                action("Updates") { go("Updates") }
            }
            "Modules" -> {
                action("Install or update from ZIP", true) { pick("module") }
                text("Install only trusted ZIPs. Modules run as root. Reboot the watch after installation.")
                val list = d!!.getJSONArray("modules")
                for (i in 0 until list.length()) text(list.getString(i))
            }
            "Superuser" -> {
                text("Changes require approval on the watch. Grants are permanent until revoked.")
                action(if (allApps) "Show policies only" else "Show eligible watch apps") { allApps = !allApps; show() }
                val apps = d!!.getJSONArray("apps")
                var count = 0
                for (i in 0 until apps.length()) {
                    val a = apps.getJSONObject(i)
                    val policy = a.getInt("policy")
                    if (policy == 0 && !allApps) continue
                    val allow = policy < 2
                    val pkg = a.getString("pkg")
                    text("$pkg · ${listOf("No rule", "Denied", "Allowed", "Restricted").getOrNull(policy)}")
                    action(if (allow) "Request root grant" else "Revoke root") {
                        request("policy", JSONObject().put("pkg", pkg).put("uid", a.getInt("uid")).put("allow", allow))
                    }
                    count++
                }
                if (count == 0) text("No saved app policies")
            }
            "Settings" -> {
                text("Changes may require a watch reboot.")
                for (s in Setting.entries) {
                    val value = d!!.getInt(s.key)
                    text(s.title, true); text("Current · ${s.choice(value)}")
                    s.choices.forEachIndexed { i, choice -> if (i != value) action("Set to $choice") {
                        request("setting", JSONObject().put("key", s.key).put("value", i))
                    } }
                }
            }
            "Updates" -> {
                text("Choose a newer Wegisk APK signed with your existing key. Android confirms installation.")
                action("Check releases") { checkReleases() }
                action("Open GitHub releases") { open("https://github.com/wohdek21/Wegisk/releases") }
                action("Update phone from APK") { pick("mobile") }
                if (d != null) action("Send watch update APK") { pick("wear") }
                text("Magisk core", true)
                text("Core upgrades require separate device maintenance. Wegisk does not patch boot images.")
                action("Magisk release notes") { open("https://github.com/topjohnwu/Magisk/releases/latest") }
            }
        }
    }
    private fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { notifyUser("No browser available") }
    }
    private fun checkReleases() = work("Checking GitHub…") {
        val conn = URI("https://api.github.com/repos/wohdek21/Wegisk/releases/latest").toURL().openConnection() as HttpURLConnection
        conn.connectTimeout = 8000; conn.readTimeout = 8000
        val status = try {
            if (conn.responseCode == 404) "No published Wegisk release yet."
            else "Latest release · " + JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getString("tag_name")
        } finally { conn.disconnect() }
        runOnUiThread { note = status; show() }
    }
    private fun pick(kind: String) {
        selected = kind
        picker.launch(arrayOf("*/*"))
    }
    private fun stage(uri: Uri, kind: String) = work("Checking file…") {
        require(uri.scheme == "content")
        val file = File.createTempFile("picked", if (kind == "module") ".zip" else ".apk", cacheDir)
        try {
            requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                file.outputStream().use { out ->
                    val block = ByteArray(BLOCK); var total = 0
                    while (true) {
                        val n = input.read(block); if (n < 0) break
                        total += n; require(total <= LIMIT) { "32 MiB maximum" }; out.write(block, 0, n)
                    }
                }
            }
            val label = when (kind) {
                "module" -> "Module ZIP · runs as root"
                "mobile" -> checkApk(file, kind)
                else -> "Watch APK · verified on watch"
            }
            val hash = file.digest()
            runOnUiThread {
                reset(); text(label, true); text("${file.length()} bytes\nSHA-256\n${hash.chunked(8).joinToString(" ")}")
                action("Cancel") { file.delete(); show() }
                if (kind == "mobile") action("Open installer", true) {
                    runCatching { installUpdate(file) }.onFailure { notifyUser("Could not start installer") }; show()
                } else action("Send for watch approval", true) { send(file, kind, hash) }
            }
        } catch (e: Exception) { file.delete(); throw e }
    }
    private fun send(file: File, kind: String, hash: String) = work("Starting transfer…") {
        try {
            val length = file.length()
            val id = call("start", JSONObject().put("length", length).put("hash", hash).put("kind", kind)).getString("id")
            file.inputStream().use { input ->
                var offset = 0L; val buf = ByteArray(BLOCK)
                while (offset < length) {
                    val n = input.read(buf); require(n > 0)
                    call("block", JSONObject().put("id", id).put("offset", offset).put("data", Base64.encodeToString(buf, 0, n, Base64.NO_WRAP)))
                    offset += n
                    val percent = offset * 100 / length
                    runOnUiThread { busy("Sending · $percent%") }
                }
            }
            awaitDecision(call("finish", JSONObject().put("id", id)))
        } finally { file.delete() }
    }
}

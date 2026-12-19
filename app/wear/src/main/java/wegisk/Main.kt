package wegisk

import android.app.KeyguardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock.elapsedRealtime
import android.util.Base64
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

class Main : Panel(true) {
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val store by lazy { WatchStore(applicationContext) }
    private val client by lazy { Wearable.getMessageClient(applicationContext) }
    private val nodes by lazy { Wearable.getNodeClient(applicationContext) }
    private val lock by lazy { getSystemService(KeyguardManager::class.java) }
    @Volatile private var session: Session? = null
    private var authenticating: Session? = null
    private var snapshot = JSONObject()
    private var message = "Checking Magisk…"
    private val auth = registerForActivityResult(StartActivityForResult()) { result ->
        val s = authenticating ?: return@registerForActivityResult
        authenticating = null
        s.resolve(result.resultCode == RESULT_OK)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        worker.execute { cacheDir.listFiles()?.filter { it.name.startsWith("incoming") }?.forEach { it.delete() } }
        refresh()
    }
    private fun refresh() {
        render()
        worker.execute {
            val result = runCatching { store.status() }
            runOnUiThread {
                snapshot = result.getOrNull() ?: JSONObject()
                message = result.exceptionOrNull()?.message ?: ""
                if (session == null) render()
            }
        }
    }
    private fun render() {
        reset()
        text("WEGISK", accent = true)
        val code = snapshot.optInt("code", 0)
        text(if (code >= 31100) "Magisk $code" else "Watch", heading = true)
        if (message.isNotEmpty()) text(message)
        if (snapshot.has("code")) {
            if (code >= 31100) {
                val mods = snapshot.getJSONArray("modules")
                text("${mods.length()} modules · Zygisk ${Setting.ZYGISK.choice(snapshot.getInt("zygisk"))}")
            } else text("Needs Magisk 31.1+ and owner root access")
            action("Link phone", true) { connect() }
            text("${snapshot.getString("model")} · API ${snapshot.getInt("api")}")
        }
        action("Refresh") { refresh() }
    }
    private fun connect() {
        reset(); text("Finding phone…")
        nodes.connectedNodes.addOnCompleteListener(this) { task ->
            val phone = if (task.isSuccessful) task.result.singleOrNull { it.isNearby } else null
            if (phone == null) {
                message = "Connect one nearby phone"; render(); return@addOnCompleteListener
            }
            val s = Session(phone.id, phone.displayName)
            session = s
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            client.addRpcService(s.rpc, PATH, phone.id).addOnCompleteListener { registered ->
                if (session !== s) client.removeRpcService(s.rpc)
                else if (!registered.isSuccessful) disconnect("Link failed")
                else { s.draw(); s.tick() }
            }
        }
    }
    private fun disconnect(note: String) {
        val s = session ?: return
        session = null
        client.removeRpcService(s.rpc)
        worker.execute { s.discard() }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        message = note
        render()
    }
    override fun onStop() {
        if (authenticating == null) disconnect("Link closed")
        super.onStop()
    }
    override fun onDestroy() {
        disconnect("Closed")
        handler.removeCallbacksAndMessages(null)
        worker.shutdown()
        super.onDestroy()
    }
    private inner class Session(val peer: String, val name: String) {
        private val token = nonce()
        private val end = elapsedRealtime() + 10 * 60_000L
        private var transfer: Transfer? = null
        @Volatile private var pending: Change? = null
        @Volatile private var expiry = 0L
        @Volatile private var note = "Ready · tap Refresh on phone"
        private var ticket = ""
        private var done = false
        private var activeUpload = ""
        private var uploadDeadline = 0L
        private fun valid() = session === this && elapsedRealtime() < end
        private fun nearby() = Tasks.await(nodes.connectedNodes, 5, SECONDS).any { it.id == peer && it.isNearby }
        val rpc = MessageClient.RpcService { source, path, data ->
            if (source != peer || path != PATH || !valid()) null else Tasks.call(worker) {
                runCatching {
                    require(valid() && data.size <= 70_000 && !lock.isDeviceLocked)
                    val req = JSONObject(data.decodeToString())
                    val response = handle(req).toString().toByteArray()
                    require(response.size < 90_000) { "Snapshot too large" }
                    response
                }.getOrElse { e -> JSONObject().put("error", e.message?.take(120) ?: "Request rejected").toString().toByteArray() }
            }
        }
        fun tick() {
            if (session !== this) return
            if (!valid()) { disconnect("Session expired"); return }
            if (pending != null && elapsedRealtime() >= expiry && authenticating == null && !resolving) resolve(false)
            handler.postDelayed({ tick() }, 2000)
        }
        fun discard() { transfer?.file?.delete(); transfer = null; activeUpload = "" }
        private fun handle(r: JSONObject): JSONObject {
            val op = r.getString("op")
            if (op == "status") {
                check(nearby()) { "Phone must be nearby" }
                return store.status().put("token", token).put("result", note)
            }
            require(r.getString("token") == token) { "Refresh the link" }
            if (op == "result") {
                require(ticket.isNotEmpty() && r.getString("ticket") == ticket)
                return JSONObject().put("done", done).put("result", note)
            }
            check(pending == null) { "Review the pending action on the watch" }
            if (op == "block") {
                require(r.getString("id") == activeUpload && elapsedRealtime() < uploadDeadline)
                requireNotNull(transfer).append(r.getLong("offset"), Base64.decode(r.getString("data"), Base64.NO_WRAP))
                return JSONObject()
            }
            check(nearby()) { "Phone must be nearby" }
            if (op == "start") {
                discard()
                transfer = Transfer(cacheDir, r.getString("kind"), r.getLong("length"), r.getString("hash"))
                activeUpload = nonce(); uploadDeadline = elapsedRealtime() + 5 * 60_000L
                note = "Receiving file…"; runOnUiThread { draw() }
                return JSONObject().put("id", activeUpload)
            }
            if (op != "finish") discard()
            if (op != "finish" || transfer?.kind != "wear") store.requireManager()
            val change = when (op) {
                "setting" -> store.prepareSetting(r)
                "policy" -> store.preparePolicy(r)
                "finish" -> {
                    require(r.getString("id") == activeUpload && elapsedRealtime() < uploadDeadline)
                    val t = requireNotNull(transfer)
                    activeUpload = ""; t.verify()
                    if (t.kind == "module") store.prepareModule(t) else {
                        val label = checkApk(t.file, "wear")
                        Change("Update watch?\n$label") {
                            t.verify()
                            runOnUiThread {
                                runCatching { installUpdate(t.file) }.onFailure { notifyUser("No APK installer available") }
                            }
                            "Finish in watch installer"
                        }
                    }
                }
                else -> error("Unsupported action")
            }
            check(valid() && lock.isDeviceSecure) { "Set a watch screen lock first" }
            done = false; ticket = nonce(); expiry = elapsedRealtime() + TIMEOUT
            note = "Waiting for watch"; pending = change
            runOnUiThread { draw() }
            return JSONObject().put("ticket", ticket)
        }
        fun draw() {
            if (!valid() || resolving) return
            reset(); text(name, accent = true)
            val change = pending
            if (change == null) {
                text("Linked", true); text(note); action("Disconnect") { disconnect("Link closed"); refresh() }
                text("Closes after 10 min or on exit")
            } else {
                text(change.title)
                action("Reject") { resolve(false) }
                action("Confirm with PIN", true) {
                    @Suppress("DEPRECATION")
                    val intent = lock.createConfirmDeviceCredentialIntent("Wegisk", change.title)
                    if (intent == null) resolve(false) else {
                        authenticating = this
                        runCatching { auth.launch(intent) }.onFailure { authenticating = null; resolve(false) }
                    }
                }
            }
        }
        @Volatile private var resolving = false
        fun resolve(approved: Boolean) {
            if (!valid() || resolving) return
            resolving = true
            reset(); text("Finishing…")
            worker.execute {
                val change = pending ?: return@execute
                note = runCatching {
                    if (!approved || !nearby() || !valid() || lock.isDeviceLocked || elapsedRealtime() >= expiry) "Request declined or expired"
                    else change.apply.invoke()
                }.getOrElse { "Failed: ${it.message?.take(90)}" }
                // APK handoff uses the main thread. Clean after the installer intent has been sent.
                val staged = transfer
                transfer = null; pending = null; done = true; resolving = false
                runOnUiThread { staged?.file?.delete(); draw() }
            }
        }
    }
}

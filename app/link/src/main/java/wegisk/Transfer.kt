package wegisk

import java.io.File
import java.security.MessageDigest
import java.util.UUID

const val PATH = "/wegisk/v1"
const val LIMIT = 32 * 1024 * 1024
const val BLOCK = 48 * 1024
const val TIMEOUT = 120_000L
fun nonce() = UUID.randomUUID().toString()
fun File.digest(): String {
    val md = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

/** Staging only. No path, executable command or file name comes from the peer. */
class Transfer(dir: File, val kind: String, private val length: Long, val hash: String) {
    init {
        require(kind == "module" || kind == "wear")
        require(length in 1..LIMIT.toLong() && hash.matches(Regex("[a-f0-9]{64}")))
    }
    val file = File.createTempFile("incoming", if (kind == "module") ".zip" else ".apk", dir)
    fun append(offset: Long, bytes: ByteArray) {
        require(offset == file.length() && bytes.size in 1..BLOCK && offset + bytes.size <= length)
        file.appendBytes(bytes)
    }
    fun verify() = require(file.length() == length && file.digest() == hash) { "File mismatch" }
}

enum class Setting(val key: String, val title: String, val choices: List<String>, val initial: Int) {
    ZYGISK("zygisk", "Zygisk", listOf("Off", "On"), 0),
    NAMESPACE("mnt_ns", "Mount namespace", listOf("Global", "Requester", "Isolated"), 1);
    fun choice(value: Int) = choices.getOrNull(value) ?: error("Unsupported setting")
}

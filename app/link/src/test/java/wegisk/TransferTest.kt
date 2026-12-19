package wegisk

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TransferTest {
    @get:Rule val folder = TemporaryFolder()
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private fun create() = Transfer(folder.root, "module", 3, hash)
    @Test fun acceptsExactFile() {
        val t = create()
        t.append(0, "ab".toByteArray()); t.append(2, "c".toByteArray()); t.verify()
    }
    @Test fun rejectsMalformedUploads() {
        for (size in listOf(-1L, 0L, LIMIT + 1L)) {
            assertThrows(IllegalArgumentException::class.java) { Transfer(folder.root, "module", size, hash) }
        }
        assertThrows(IllegalArgumentException::class.java) { Transfer(folder.root, "boot", 1, hash) }
        assertThrows(IllegalArgumentException::class.java) { Transfer(folder.root, "wear", 1, "") }
    }
    @Test fun rejectsTruncationReplayOverflowAndTamper() {
        val t = create()
        t.append(0, byteArrayOf(97))
        assertThrows(IllegalArgumentException::class.java) { t.verify() }
        for (offset in listOf(0L, 2L)) assertThrows(IllegalArgumentException::class.java) { t.append(offset, byteArrayOf(0)) }
        assertThrows(IllegalArgumentException::class.java) { t.append(1, ByteArray(3)) }
        t.append(1, ByteArray(2))
        assertThrows(IllegalArgumentException::class.java) { t.verify() }
    }
    @Test fun rejectsOutOfRangeSettings() {
        for (s in Setting.entries) {
            assertEquals(s.choices[s.initial], s.choice(s.initial))
            assertThrows(IllegalStateException::class.java) { s.choice(-1) }
            assertThrows(IllegalStateException::class.java) { s.choice(s.choices.size) }
        }
    }
}

package io.github.crossbowcraft13.openvoice.memory

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Memory(val id: Long, val text: String, val savedAt: Long)

/** Encrypts and decrypts the memory file. Replaced by a plain version in unit tests. */
interface Vault {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray
}

/** AES-256-GCM with a key that never leaves the Android Keystore. */
class KeystoreVault(private val alias: String = "openvoice-memory") : Vault {
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
            }.generateKey()
    }

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(ALGORITHM).apply { init(Cipher.ENCRYPT_MODE, key) }
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, IV_BYTES))
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private companion object {
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

/** Things the user asked OpenVoice to remember. */
class MemoryStore(private val load: () -> ByteArray?, private val save: (ByteArray) -> Unit, private val vault: Vault) {

    constructor(context: Context) : this(AtomicFile(File(context.filesDir, "memories.bin")), KeystoreVault())

    private constructor(file: AtomicFile, vault: Vault) : this(
        load = { if (file.baseFile.exists()) file.readFully() else null },
        save = { bytes ->
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (e: java.io.IOException) {
                file.failWrite(stream)
                throw e
            }
        },
        vault = vault,
    )

    private val items = MutableStateFlow(read())
    val memories: StateFlow<List<Memory>> = items

    private fun read(): List<Memory> = try {
        load()?.let { bytes ->
            val array = JSONArray(String(vault.open(bytes)))
            List(array.length()) { i ->
                array.getJSONObject(i).run { Memory(getLong("id"), getString("text"), getLong("savedAt")) }
            }
        } ?: emptyList()
    } catch (e: Exception) {
        // The key is lost when a backup is restored to another phone. Nothing can bring the text back.
        Log.w("OpenVoice", "Saved memories could not be read", e)
        emptyList()
    }

    private fun write(new: List<Memory>) {
        val array = JSONArray()
        for (m in new) array.put(JSONObject().put("id", m.id).put("text", m.text).put("savedAt", m.savedAt))
        save(vault.seal(array.toString().toByteArray()))
        items.value = new
    }

    @Synchronized
    fun add(text: String, now: Long): Memory {
        val memory = Memory((items.value.maxOfOrNull { it.id } ?: 0) + 1, text.trim(), now)
        write(items.value + memory)
        return memory
    }

    @Synchronized
    fun delete(id: Long) = write(items.value.filter { it.id != id })

    @Synchronized
    fun clear() = write(emptyList())

    /** Memories that share meaning with [query], best first. The newest wins a tie, so corrections work. */
    fun search(query: String): List<Memory> {
        val wanted = keywords(query)
        if (wanted.isEmpty()) return emptyList()
        return items.value
            .map { it to keywords(it.text).let { have -> wanted.count { w -> have.any { sameWord(it, w) } }.toDouble() / wanted.size } }
            .filter { it.second >= 0.6 }
            .sortedWith(compareByDescending<Pair<Memory, Double>> { it.second }.thenByDescending { it.first.id })
            .map { it.first }
    }

    companion object {
        private val filler = setOf(
            "a", "an", "the", "is", "are", "was", "were", "am", "be", "do", "does", "did", "i", "me", "my", "mine", "you", "your",
            "what", "what's", "whats", "who", "who's", "where", "where's", "when", "when's", "which", "how", "that", "this", "it",
            "to", "of", "in", "on", "at", "for", "and", "or", "tell", "remember", "know", "about", "please", "can", "have", "has",
            "i'm", "it's", "'s", "called", "name's",
        )

        /** "park" also finds "parked". */
        internal fun sameWord(a: String, b: String) =
            a == b || (minOf(a.length, b.length) >= 4 && (a.startsWith(b) || b.startsWith(a)))

        internal fun keywords(text: String): Set<String> =
            text.lowercase().replace('’', '\'').split(Regex("[^\\p{L}\\p{N}']+"))
                .filter { it.isNotEmpty() && it !in filler }
                .map { it.removeSuffix("'s").let { w -> if (w.length > 3) w.removeSuffix("s") else w } }
                .toSet()

        /** "my locker code is 4271" is read back as "your locker code is 4271". */
        fun toSecondPerson(text: String): String {
            val swaps = mapOf(
                "i" to "you", "i'm" to "you're", "i've" to "you've", "i'll" to "you'll", "me" to "you", "my" to "your",
                "mine" to "yours", "myself" to "yourself", "am" to "are",
            )
            return text.replace('’', '\'').replace(Regex("[\\p{L}']+")) { swaps[it.value.lowercase()] ?: it.value }
                .replaceFirstChar { it.uppercase() }
        }
    }
}

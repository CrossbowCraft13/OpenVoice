package io.github.crossbowcraft13.openvoice.chat

import android.content.Context
import android.util.Log
import io.github.crossbowcraft13.openvoice.memory.KeystoreVault
import io.github.crossbowcraft13.openvoice.memory.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.lang.ref.SoftReference
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * One thing said in the conversation. A [passing] line is shown for now, but never saved or sent to a
 * cloud model. [locked] lines were said while the phone was locked, perhaps by someone else.
 */
data class Line(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val at: Long = 0,
    val locked: Boolean = false,
    val passing: Boolean = false,
)

/**
 * The whole conversation, encrypted on the phone and never cut off. It is split into files of
 * [PER_FILE] lines, so saving stays quick however long it gets. Only the newest part is kept in memory.
 */
class ChatLog(private val folder: File, private val keyVault: Vault) {
    constructor(context: Context) : this(File(context.filesDir, "chat"), KeystoreVault("openvoice-chat"))

    /** Null when this phone can't keep a key. The conversation then lasts until the app closes. */
    private var vault: Vault? = openVault()
    private val unsaved = mutableSetOf<Long>()

    /** Files read before, for as long as there is memory to spare. */
    private val known = ConcurrentHashMap<Long, SoftReference<List<Line>>>()
    private val state = MutableStateFlow(files().takeLast(2).flatMap { read(it).orEmpty() })
    private var firstLoaded = files().takeLast(2).firstOrNull() ?: 0L

    /** Skips a file that can't be read, so that it is never written over. */
    private var nextId = (files().lastOrNull() ?: -1).let { last -> state.value.lastOrNull()?.id?.takeIf { it / PER_FILE == last }?.plus(1) ?: ((last + 1) * PER_FILE) }

    /** The newest lines, and older ones after [loadOlder]. */
    val lines: StateFlow<List<Line>> = state

    @Synchronized
    fun add(fromUser: Boolean, text: String, at: Long, locked: Boolean = false, passing: Boolean = false): Long {
        val id = nextId++
        if (state.value.size >= MAX_LOADED && unsaved.isEmpty()) unload()
        state.value += Line(id, fromUser, text, at, locked, passing)
        unsaved += id / PER_FILE
        return id
    }

    @Synchronized
    fun update(id: Long, text: String) = change(id) { it.copy(text = text) }

    @Synchronized
    fun remove(id: Long) = change(id) { null }

    private fun change(id: Long, new: (Line) -> Line?) {
        val all = state.value
        val at = all.indexOfLast { it.id == id }
        if (at < 0) return
        state.value = all.toMutableList().apply { new(all[at])?.let { set(at, it) } ?: removeAt(at) }
        unsaved += id / PER_FILE
    }

    /** Writes what has changed. */
    @Synchronized
    fun save() {
        for (file in unsaved.toList()) {
            if (write(file, state.value.filter { it.id / PER_FILE == file && !it.passing && it.text.isNotBlank() })) unsaved -= file
        }
    }

    /** Brings the part before the loaded one into [lines]. False when there is none. */
    @Synchronized
    fun loadOlder(): Boolean {
        val file = files().lastOrNull { it < firstLoaded } ?: return false
        state.value = read(file).orEmpty() + state.value
        firstLoaded = file
        return true
    }

    private fun unload() {
        val keep = state.value[state.value.size - MAX_LOADED / 2].id / PER_FILE
        state.value = state.value.filter { it.id / PER_FILE >= keep }
        firstLoaded = keep
    }

    /** Everything from [id] on, oldest first. Reads files only as far as the caller goes. */
    fun from(id: Long): Sequence<Line> {
        val (files, loaded) = snapshot()
        return files.asSequence().filter { it >= id / PER_FILE }.flatMap { read(it).orEmpty() }.plus(loaded).filter { it.id >= id }
    }

    /** Everything before [id], newest first. */
    fun before(id: Long): Sequence<Line> {
        val (files, loaded) = snapshot()
        return loaded.asReversed().asSequence()
            .plus(files.asReversed().asSequence().flatMap { read(it).orEmpty().asReversed() })
            .filter { it.id < id }
    }

    @Synchronized
    private fun snapshot(): Pair<List<Long>, List<Line>> = files().filter { it < firstLoaded } to state.value.filter { it.text.isNotBlank() }

    /** Removes every line before [end] that [matches], also from the files. */
    @Synchronized
    fun erase(end: Long, matches: (Line) -> Boolean) {
        val gone = { line: Line -> line.id < end && matches(line) }
        for (file in files().filter { it < firstLoaded }) {
            val lines = read(file) ?: continue
            val kept = lines.filterNot(gone)
            if (kept.size < lines.size && !write(file, kept)) throw IOException("The conversation could not be changed")
        }
        val removed = state.value.filter(gone)
        if (removed.isEmpty()) return
        state.value -= removed.toSet()
        unsaved += removed.map { it.id / PER_FILE }
        save()
    }

    @Synchronized
    fun clear() {
        folder.deleteRecursively()
        vault = openVault()
        unsaved.clear()
        known.clear()
        state.value = emptyList()
        firstLoaded = 0
        nextId = 0
    }

    /** Keeps something next to the conversation, with the same key. */
    @Synchronized
    internal fun writeExtra(name: String, text: String) = seal(File(folder, name), text)
    internal fun readExtra(name: String): String? = open(File(folder, name))

    private fun file(number: Long) = File(folder, "lines-%06d.bin".format(java.util.Locale.ROOT, number))
    private fun files(): List<Long> = folder.list().orEmpty()
        .mapNotNull { Regex("lines-(\\d+)\\.bin").matchEntire(it)?.groupValues?.get(1)?.toLong() }.sorted()

    @Synchronized
    private fun read(number: Long): List<Line>? = known[number]?.get() ?: open(file(number))?.let { text ->
        val array = JSONArray(text)
        List(array.length()) { i ->
            array.getJSONObject(i).run { Line(getLong("id"), getBoolean("user"), getString("text"), getLong("at"), optBoolean("locked")) }
        }.also { known[number] = SoftReference(it) }
    }

    private fun write(number: Long, lines: List<Line>): Boolean {
        known -= number
        if (lines.isEmpty()) return !file(number).exists() || file(number).delete()
        val array = JSONArray()
        for (line in lines) array.put(
            JSONObject().put("id", line.id).put("user", line.fromUser).put("text", line.text).put("at", line.at)
                .apply { if (line.locked) put("locked", true) },
        )
        return seal(file(number), array.toString())
    }

    private fun open(file: File): String? = try {
        if (file.exists()) vault?.open(file.readBytes())?.decodeToString() else null
    } catch (e: Exception) {
        Log.w("OpenVoice", "Part of the conversation could not be read", e)
        null
    }

    private fun seal(file: File, text: String): Boolean {
        val bytes = (vault ?: return false).seal(text.toByteArray())
        return try {
            replace(file, bytes)
            true
        } catch (e: IOException) {
            Log.w("OpenVoice", "The conversation could not be saved", e)
            false
        }
    }

    /** Never leaves half a file behind. */
    private fun replace(file: File, bytes: ByteArray) {
        folder.mkdirs()
        val temporary = File(folder, "${file.name}.new")
        temporary.outputStream().use {
            it.write(bytes)
            it.fd.sync()
        }
        if (!temporary.renameTo(file)) throw IOException("Could not replace ${file.name}")
    }

    private fun openVault(): Vault? = try {
        val file = File(folder, "key.bin")
        val saved = if (file.exists()) try {
            keyVault.open(file.readBytes())
        } catch (e: Exception) {
            // Nothing can bring the text back without its key. Set aside rather than deleted, in case that is wrong.
            Log.w("OpenVoice", "The saved conversation could not be opened", e)
            File("${folder.path}-unreadable").let { it.deleteRecursively(); folder.renameTo(it) }
            null
        } else null
        ContentVault(saved ?: ByteArray(32).also { SecureRandom().nextBytes(it); replace(file, keyVault.seal(it)) })
    } catch (e: Exception) {
        Log.e("OpenVoice", "The conversation can't be saved on this phone", e)
        null
    }

    /**
     * AES-256-GCM with a key that is itself sealed by the Android Keystore. The Keystore is too slow
     * to go through years of conversation with.
     */
    private class ContentVault(key: ByteArray) : Vault {
        private val key = SecretKeySpec(key, "AES")

        override fun seal(plain: ByteArray): ByteArray {
            val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
            return iv + cipher(Cipher.ENCRYPT_MODE, iv).doFinal(plain)
        }

        override fun open(sealed: ByteArray): ByteArray =
            cipher(Cipher.DECRYPT_MODE, sealed.copyOf(IV_BYTES)).doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)

        private fun cipher(mode: Int, iv: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, iv)) }
    }

    companion object {
        private const val IV_BYTES = 12
        const val PER_FILE = 100L
        private const val MAX_LOADED = 600
    }
}

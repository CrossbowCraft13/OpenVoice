package io.github.crossbowcraft13.openvoice.llm

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

data class ChatMessage(val role: String, val text: String)

/** The messages don't fit in the model's context. Nothing has been written yet. */
class TooLongException : IllegalStateException("That is too long for the language model")

/** Runs a GGUF language model on the phone's processor with llama.cpp. */
class LlamaEngine(private val context: Context) {
    private val lock = Mutex()
    private var handle = 0L
    private var loadedPath: String? = null

    /**
     * Streams the reply in pieces of whole characters. What [messages] share with the last call is not
     * read again, so keep the start of a conversation the same. Loads [model] first when needed.
     */
    suspend fun chat(model: File, messages: List<ChatMessage>, maxTokens: Int = 320, onText: (String) -> Unit) =
        lock.withLock {
            withContext(Dispatchers.Default) {
                load(model)
                val engine = handle
                val decoder = Utf8Assembler(onText)
                // Native code cannot see coroutine cancellation, so a sibling passes it on.
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        nativeCancel(engine)
                    }
                }
                try {
                    val result = nativeChat(
                        engine,
                        messages.map { it.role.toByteArray() }.toTypedArray(),
                        messages.map { it.text.toByteArray() }.toTypedArray(),
                        maxTokens, 0.6f, decoder,
                    )
                    decoder.finish()
                    if (result == -1) throw TooLongException()
                    check(result >= 0) { "The language model failed" }
                } finally {
                    withContext(NonCancellable) { watcher.cancelAndJoin() }
                }
            }
        }

    private fun load(model: File) {
        if (handle != 0L && loadedPath == model.path) return
        unloadNow()
        start(context)
        // Efficiency cores slow the others down, so leave some out.
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        handle = nativeLoad(model.path.toByteArray(), CONTEXT_TOKENS, threads)
        check(handle != 0L) { "The language model file could not be opened" }
        loadedPath = model.path
        Log.i("OpenVoice", "Loaded ${model.name} with $threads threads")
    }

    suspend fun unload() = lock.withLock { unloadNow() }

    private fun unloadNow() {
        if (handle != 0L) nativeFree(handle)
        handle = 0
        loadedPath = null
    }

    companion object {
        /** Models that would need too much memory for this get half, see nativeLoad. */
        private const val CONTEXT_TOKENS = 4096
        private var started = false

        @Synchronized
        private fun start(context: Context) {
            if (started) return
            System.loadLibrary("openvoice_llama")
            nativeStart(context.applicationInfo.nativeLibraryDir.toByteArray())
            started = true
        }

        @JvmStatic private external fun nativeStart(libraryDir: ByteArray)
        @JvmStatic private external fun nativeLoad(path: ByteArray, contextSize: Int, threads: Int): Long
        @JvmStatic private external fun nativeCancel(handle: Long)
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeChat(
            handle: Long, roles: Array<ByteArray>, contents: Array<ByteArray>,
            maxTokens: Int, temperature: Float, sink: Utf8Assembler,
        ): Int
    }
}

/** Joins token bytes into text, holding back a character until all of its bytes have arrived. */
class Utf8Assembler(private val onText: (String) -> Unit) {
    private val waiting = ByteArrayOutputStream()

    fun onBytes(bytes: ByteArray) {
        waiting.write(bytes)
        val all = waiting.toByteArray()
        val whole = completeLength(all)
        if (whole == 0) return
        waiting.reset()
        waiting.write(all, whole, all.size - whole)
        onText(String(all, 0, whole, Charsets.UTF_8))
    }

    fun finish() {
        if (waiting.size() > 0) onText(String(waiting.toByteArray(), Charsets.UTF_8))
        waiting.reset()
    }

    private fun completeLength(bytes: ByteArray): Int {
        for (back in 1..minOf(4, bytes.size)) {
            val b = bytes[bytes.size - back].toInt() and 0xFF
            if (b and 0xC0 == 0x80) continue
            val needed = when {
                b < 0x80 -> 1
                b >= 0xF0 -> 4
                b >= 0xE0 -> 3
                else -> 2
            }
            return if (back >= needed) bytes.size else bytes.size - back
        }
        return bytes.size
    }
}

package io.github.crossbowcraft13.openvoice.llm

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import io.github.crossbowcraft13.openvoice.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

data class ModelOffer(
    val title: String,
    val about: String,
    val url: String,
    val sha256: String,
    val bytes: Long,
    val memoryGb: Int,
) {
    val fileName: String get() = url.substringAfterLast('/')
}

sealed interface ModelState {
    data object Missing : ModelState
    data class Downloading(val progress: Float) : ModelState
    data object Checking : ModelState
    data object Ready : ModelState
    data class Failed(val reason: String) : ModelState
}

/** The optional language models: which exist, fetching them, and which one is in use. */
class LanguageModels(private val context: Context, private val settings: Settings, private val scope: CoroutineScope) {
    private val folder: File get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "models").apply { mkdirs() }
    private val downloads = context.getSystemService(DownloadManager::class.java)
    private val store = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val jobs = mutableMapOf<String, Job>()

    private val state = MutableStateFlow(OFFERS.associate { it.fileName to stateOnDisk(it) })
    val states: StateFlow<Map<String, ModelState>> = state

    /** The model that answers questions, or null when none is installed. */
    val active: File?
        get() = settings.current.modelFile?.let { File(folder, it) }?.takeIf { it.isFile }

    val phoneMemoryGb: Int = ActivityManager.MemoryInfo()
        .also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        .let { Math.round(it.totalMem / 1e9).toInt() }

    val recommended: ModelOffer? = OFFERS.lastOrNull { it.memoryGb <= phoneMemoryGb }

    init {
        // Pick up downloads that finished or continued while the app was closed.
        for (offer in OFFERS) store.getLong(offer.fileName, -1).takeIf { it >= 0 }?.let { follow(offer, it) }
    }

    private fun partial(offer: ModelOffer) = File(folder, offer.fileName + ".part")
    private fun stateOnDisk(offer: ModelOffer) =
        if (File(folder, offer.fileName).isFile) ModelState.Ready else ModelState.Missing

    fun download(offer: ModelOffer) {
        if (jobs[offer.fileName]?.isActive == true) return
        if (folder.usableSpace < offer.bytes * 11 / 10) {
            set(offer, ModelState.Failed("Not enough free storage"))
            return
        }
        partial(offer).delete()
        val request = DownloadManager.Request(offer.url.toUri())
            .setTitle("OpenVoice: ${offer.title}")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationUri(Uri.fromFile(partial(offer)))
        val id = downloads.enqueue(request)
        store.edit().putLong(offer.fileName, id).apply()
        follow(offer, id)
    }

    fun cancel(offer: ModelOffer) {
        jobs.remove(offer.fileName)?.cancel()
        forgetDownload(offer)
        set(offer, stateOnDisk(offer))
    }

    fun use(offer: ModelOffer) = settings.update { it.copy(modelFile = offer.fileName) }

    fun delete(offer: ModelOffer) {
        File(folder, offer.fileName).delete()
        if (settings.current.modelFile == offer.fileName) settings.update { it.copy(modelFile = null) }
        set(offer, ModelState.Missing)
    }

    /** Copies the user's own GGUF file into the app and starts using it. */
    suspend fun import(source: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val target = File(folder, IMPORTED)
            val temporary = File(folder, "$IMPORTED.part")
            try {
                requireNotNull(context.contentResolver.openInputStream(source)).use { input ->
                    val magic = ByteArray(4)
                    require(input.read(magic) == 4 && String(magic) == "GGUF") { "That is not a GGUF model file" }
                    temporary.outputStream().use {
                        it.write(magic)
                        input.copyTo(it, 1 shl 20)
                    }
                }
                check(temporary.renameTo(target)) { "Could not save the model" }
            } finally {
                temporary.delete()
            }
            settings.update { it.copy(modelFile = IMPORTED) }
        }
    }

    private fun set(offer: ModelOffer, value: ModelState) {
        state.value += offer.fileName to value
    }

    private fun forgetDownload(offer: ModelOffer) {
        store.getLong(offer.fileName, -1).takeIf { it >= 0 }?.let { downloads.remove(it) }
        store.edit().remove(offer.fileName).apply()
    }

    private fun follow(offer: ModelOffer, id: Long) {
        jobs[offer.fileName] = scope.launch(Dispatchers.IO) {
            while (true) {
                val query = DownloadManager.Query().setFilterById(id)
                val (status, done) = downloads.query(query)?.use {
                    if (!it.moveToFirst()) null
                    else it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) to
                        it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                } ?: (DownloadManager.STATUS_FAILED to 0L)
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        set(offer, ModelState.Checking)
                        val part = partial(offer)
                        // Moved before the download record is dropped, because dropping it deletes the file.
                        val checked = File(folder, offer.fileName + ".check")
                        val good = part.renameTo(checked) && sha256(checked) == offer.sha256 &&
                            checked.renameTo(File(folder, offer.fileName))
                        checked.delete()
                        forgetDownload(offer)
                        if (good) {
                            set(offer, ModelState.Ready)
                            use(offer)
                        } else {
                            set(offer, ModelState.Failed("The download was damaged. Please try again."))
                        }
                        return@launch
                    }
                    DownloadManager.STATUS_FAILED -> {
                        forgetDownload(offer)
                        set(offer, ModelState.Failed("The download failed. Check your connection and try again."))
                        return@launch
                    }
                    else -> set(offer, ModelState.Downloading((done.toFloat() / offer.bytes).coerceIn(0f, 1f)))
                }
                delay(700)
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val IMPORTED = "imported.gguf"

        /** Smallest first. */
        val OFFERS: List<ModelOffer> = listOf(
            ModelOffer(
                title = "Quick", about = "Qwen2.5 0.5B. Fast, for short and simple questions.",
                url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
                sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db", bytes = 491_400_032, memoryGb = 3,
            ),
            ModelOffer(
                title = "Better answers", about = "Qwen2.5 1.5B. Knows more and takes longer to reply.",
                url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
                sha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e", bytes = 1_117_320_736, memoryGb = 6,
            ),
        )
    }
}

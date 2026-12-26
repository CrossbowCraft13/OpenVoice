package io.github.crossbowcraft13.openvoice.llm

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import io.github.crossbowcraft13.openvoice.Settings
import io.github.crossbowcraft13.openvoice.download.Download
import io.github.crossbowcraft13.openvoice.download.DownloadState
import io.github.crossbowcraft13.openvoice.download.Downloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

data class ModelOffer(val about: String, val memoryGb: Int, val download: Download) {
    val title: String get() = download.title
    val fileName: String get() = download.fileName
    val bytes: Long get() = download.bytes
}

/** The optional language models: which exist, fetching them, and which one is in use. */
class LanguageModels(private val context: Context, private val settings: Settings, private val scope: CoroutineScope) {
    private val folder: File get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "models").apply { mkdirs() }
    private val downloader = Downloader(
        context, scope, OFFERS.map { it.download }, { folder },
        isInstalled = { File(folder, it.fileName).isFile },
        install = { item, file ->
            check(file.renameTo(File(folder, item.fileName))) { "Could not save the model" }
            settings.update { it.copy(modelFile = item.fileName) }
        },
    )
    val states: StateFlow<Map<String, DownloadState>> = downloader.states

    /** The model that answers questions, or null when none is installed. */
    val active: File?
        get() = settings.current.modelFile?.let { File(folder, it) }?.takeIf { it.isFile }

    val phoneMemoryGb: Int = ActivityManager.MemoryInfo()
        .also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        .let { Math.round(it.totalMem / 1e9).toInt() }

    val recommended: ModelOffer? = OFFERS.lastOrNull { it.memoryGb <= phoneMemoryGb }

    fun download(offer: ModelOffer) = downloader.start(offer.download)

    fun cancel(offer: ModelOffer) = downloader.cancel(offer.download)

    fun use(offer: ModelOffer) = settings.update { it.copy(modelFile = offer.fileName) }

    fun delete(offer: ModelOffer) {
        File(folder, offer.fileName).delete()
        if (settings.current.modelFile == offer.fileName) settings.update { it.copy(modelFile = null) }
        downloader.refresh(offer.download)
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

    companion object {
        const val IMPORTED = "imported.gguf"

        /** Smallest first. */
        val OFFERS: List<ModelOffer> = listOf(
            ModelOffer(
                about = "Qwen2.5 0.5B. Fast, for short and simple questions.", memoryGb = 3,
                Download(
                    "Quick", "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
                    sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db", bytes = 491_400_032,
                ),
            ),
            ModelOffer(
                about = "Qwen2.5 1.5B. Knows more and takes longer to reply.", memoryGb = 6,
                Download(
                    "Better answers", "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
                    sha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e", bytes = 1_117_320_736,
                ),
            ),
        )
    }
}

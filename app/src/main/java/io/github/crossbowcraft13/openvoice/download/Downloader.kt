package io.github.crossbowcraft13.openvoice.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest

/** [spaceNeeded] is the free storage it takes to download and install the file. */
data class Download(val title: String, val url: String, val sha256: String, val bytes: Long, val spaceNeeded: Long = bytes * 11 / 10) {
    val fileName: String get() = url.substringAfterLast('/')
}

sealed interface DownloadState {
    data object Missing : DownloadState
    data class Downloading(val progress: Float) : DownloadState
    data object Checking : DownloadState
    data object Ready : DownloadState
    data class Failed(val reason: String) : DownloadState
}

/** Fetches big optional files with Android's download manager and checks them before [install] gets them. */
class Downloader(
    context: Context,
    private val scope: CoroutineScope,
    all: List<Download>,
    private val folder: () -> File,
    private val isInstalled: (Download) -> Boolean,
    private val install: (Download, File) -> Unit,
) {
    private val manager = context.getSystemService(DownloadManager::class.java)
    private val store = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val jobs = mutableMapOf<String, Job>()

    private val state = MutableStateFlow(all.associate { it.fileName to stateOnDisk(it) })

    /** By file name. */
    val states: StateFlow<Map<String, DownloadState>> = state

    init {
        // Pick up downloads that finished or continued while the app was closed.
        for (item in all) store.getLong(item.fileName, -1).takeIf { it >= 0 }?.let { follow(item, it) }
    }

    private fun partial(item: Download) = File(folder(), item.fileName + ".part")
    private fun stateOnDisk(item: Download) = if (isInstalled(item)) DownloadState.Ready else DownloadState.Missing

    fun start(item: Download) {
        if (jobs[item.fileName]?.isActive == true) return
        if (folder().usableSpace < item.spaceNeeded) {
            set(item, DownloadState.Failed("Not enough free storage"))
            return
        }
        partial(item).delete()
        val request = DownloadManager.Request(item.url.toUri())
            .setTitle("OpenVoice: ${item.title}")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationUri(Uri.fromFile(partial(item)))
        val id = manager.enqueue(request)
        store.edit().putLong(item.fileName, id).apply()
        follow(item, id)
    }

    fun cancel(item: Download) {
        jobs.remove(item.fileName)?.cancel()
        forget(item)
        refresh(item)
    }

    /** Call after installing or deleting [item] by other means. */
    fun refresh(item: Download) = set(item, stateOnDisk(item))

    private fun set(item: Download, value: DownloadState) = state.update { it + (item.fileName to value) }

    private fun forget(item: Download) {
        store.getLong(item.fileName, -1).takeIf { it >= 0 }?.let { manager.remove(it) }
        store.edit().remove(item.fileName).apply()
    }

    private fun follow(item: Download, id: Long) {
        jobs[item.fileName] = scope.launch(Dispatchers.IO) {
            while (true) {
                val query = DownloadManager.Query().setFilterById(id)
                val (status, done) = manager.query(query)?.use {
                    if (!it.moveToFirst()) null
                    else it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) to
                        it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                } ?: (DownloadManager.STATUS_FAILED to 0L)
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        set(item, DownloadState.Checking)
                        set(item, finish(item))
                        return@launch
                    }
                    DownloadManager.STATUS_FAILED -> {
                        forget(item)
                        set(item, DownloadState.Failed("The download failed. Check your connection and try again."))
                        return@launch
                    }
                    else -> set(item, DownloadState.Downloading((done.toFloat() / item.bytes).coerceIn(0f, 1f)))
                }
                delay(700)
            }
        }
    }

    private fun finish(item: Download): DownloadState {
        // Moved before the download record is dropped, because dropping it deletes the file.
        val checked = File(folder(), item.fileName + ".check")
        return try {
            val good = partial(item).renameTo(checked) && sha256(checked) == item.sha256
            forget(item)
            if (good) {
                install(item, checked)
                DownloadState.Ready
            } else DownloadState.Failed("The download was damaged. Please try again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("OpenVoice", "Could not install ${item.fileName}", e)
            DownloadState.Failed("Could not install the download. Please try again.")
        } finally {
            checked.delete()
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
}

package io.github.crossbowcraft13.openvoice.update

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import io.github.crossbowcraft13.openvoice.BuildConfig
import io.github.crossbowcraft13.openvoice.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

sealed interface UpdateState {
    /** Nothing newer is known. [checked] is true right after looking. */
    data class None(val checked: Boolean = false) : UpdateState
    data object Checking : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    data class Ready(val release: Release) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val reason: String) : UpdateState
}

/**
 * Keeps OpenVoice up to date from its GitHub releases.
 *
 * Android checks that an update is signed with the same key as the installed app, so nobody else can publish one.
 * From Android 12 an app may update itself without a dialog, once the user has let it install apps.
 */
class Updater(private val context: Context, private val settings: Settings, private val scope: CoroutineScope) {
    private val store = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val folder: File get() = File(context.cacheDir, "update").apply { mkdirs() }
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val installer = context.packageManager.packageInstaller
    private val working = Mutex()

    private val state = MutableStateFlow(onDisk())
    val states: StateFlow<UpdateState> = state

    val allowedToInstall: Boolean get() = context.packageManager.canRequestPackageInstalls()
    val installsSilently: Boolean get() = Build.VERSION.SDK_INT >= 31 && allowedToInstall

    /** The newest version found so far, if this one is older. */
    private val known: Release?
        get() = store.getString(KNOWN, null)
            ?.let { runCatching { Release.fromJson(it) }.getOrNull() }
            ?.takeIf { it.isNewerThan(BuildConfig.VERSION_NAME) }

    private fun apk(release: Release) = File(folder, "${release.sha256}.apk")

    private fun onDisk(): UpdateState {
        val release = known
        return when {
            release == null -> UpdateState.None()
            apk(release).isFile -> UpdateState.Ready(release)
            else -> UpdateState.Available(release)
        }
    }

    /** Follows the setting: checks in the background while automatic updates are on. */
    fun start() {
        if (known == null) folder.deleteRecursively()
        scope.launch {
            settings.flow.map { it.autoUpdate }.distinctUntilChanged().collect { on ->
                if (!on) {
                    jobs.cancel(UpdateJobs.CHECK)
                    jobs.cancel(UpdateJobs.INSTALL)
                } else if (jobs.getPendingJob(UpdateJobs.CHECK) == null) {
                    jobs.schedule(
                        job(UpdateJobs.CHECK).setPeriodic(CHECK_EVERY_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build(),
                    )
                }
            }
        }
    }

    private fun job(id: Int) = JobInfo.Builder(id, ComponentName(context, UpdateJobs::class.java))

    /** Looks for a newer version now. */
    fun checkNow() {
        scope.launch { working.withLock { attempt { check() } } }
    }

    /** After a failure: picks up where it stopped. */
    fun tryAgain() = if (known == null) checkNow() else update()

    /** The user asked for the update: fetch it if needed and install it. */
    fun update() {
        scope.launch {
            working.withLock {
                attempt {
                    val release = known ?: return@attempt
                    download(release)
                    install(release)
                }
            }
        }
    }

    /** The background check. Downloads only when that costs the user nothing. */
    suspend fun checkInBackground(unmetered: Boolean) = working.withLock {
        attempt(quiet = true) {
            check()
            val release = known ?: return@attempt
            if (store.getString(REFUSED, null) == release.sha256) return@attempt
            if (unmetered) download(release)
            if (unmetered && installsSilently) {
                // Installing closes the app, so wait until the phone is not in use.
                jobs.schedule(job(UpdateJobs.INSTALL).setRequiresDeviceIdle(true).build())
            } else if (store.getString(ANNOUNCED, null) != release.sha256) {
                UpdateNotices.available(context, release)
                store.edit { putString(ANNOUNCED, release.sha256) }
            }
        }
    }

    suspend fun installInBackground() = working.withLock {
        attempt(quiet = true) {
            val release = known ?: return@attempt
            if (installsSilently && apk(release).isFile) install(release)
        }
    }

    /** Runs one step and turns what can go wrong into something to show, unless the user didn't ask for it. */
    private suspend fun attempt(quiet: Boolean = false, step: suspend () -> Unit) = withContext(Dispatchers.IO) {
        try {
            step()
        } catch (e: IOException) {
            Log.w(TAG, "Update failed", e)
            state.value = UpdateState.Failed("Could not reach the update server. Check your connection and try again.")
        } catch (e: JSONException) {
            Log.w(TAG, "Unexpected answer", e)
            state.value = UpdateState.Failed("The update server sent something unexpected. Try again later.")
        } catch (e: UnusableUpdate) {
            Log.w(TAG, "Update refused", e)
            state.value = UpdateState.Failed(e.message!!)
        } finally {
            // Stopped halfway, for example because the network went away.
            val halfway = state.value is UpdateState.Checking || state.value is UpdateState.Downloading
            if (halfway || (quiet && state.value is UpdateState.Failed)) state.value = onDisk()
        }
    }

    private fun check() {
        state.value = UpdateState.Checking
        val connection = open(BuildConfig.UPDATE_FEED)
        val answer = try {
            // GitHub answers 404 while nothing has been released.
            if (connection.responseCode == HttpURLConnection.HTTP_NOT_FOUND) null
            else connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        val release = answer?.let(Release::fromGitHub)
        store.edit { if (release == null) remove(KNOWN) else putString(KNOWN, release.toJson()) }
        folder.listFiles()?.filter { release == null || !it.name.startsWith(release.sha256) }?.forEach { it.delete() }
        state.value = onDisk().let { if (it is UpdateState.None) UpdateState.None(checked = true) else it }
    }

    private suspend fun download(release: Release) {
        val done = apk(release)
        if (done.isFile) return
        val part = File(folder, "${release.sha256}.part")
        if (part.length() >= release.bytes) part.delete()
        if (folder.usableSpace < (release.bytes - part.length()) * 2) throw UnusableUpdate("There is not enough free storage for the update.")
        val have = part.length()
        state.value = UpdateState.Downloading(release, have.toFloat() / release.bytes)
        val connection = open(release.url)
        try {
            if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")
            val resumed = connection.responseCode == HttpURLConnection.HTTP_PARTIAL
            var size = if (resumed) have else 0L
            connection.inputStream.use { input ->
                FileOutputStream(part, resumed).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        size += n
                        if (size > release.bytes) break
                        state.value = UpdateState.Downloading(release, size.toFloat() / release.bytes)
                    }
                }
            }
            if (size < release.bytes) throw IOException("Got $size of ${release.bytes} bytes")
        } finally {
            connection.disconnect()
        }
        if (sha256(part) != release.sha256) {
            part.delete()
            throw UnusableUpdate("The download was damaged. Please try again.")
        }
        if (!isUpgrade(part)) {
            part.delete()
            refuse(release)
            throw UnusableUpdate("Version ${release.version} was not published correctly, so it was not installed.")
        }
        if (!part.renameTo(done)) throw IOException("Could not save the update")
        state.value = UpdateState.Ready(release)
    }

    /** Guards against a release that holds the wrong file, which would otherwise be installed again and again. */
    private fun isUpgrade(file: File): Boolean {
        val new = context.packageManager.getPackageArchiveInfo(file.path, 0) ?: return false
        val installed = context.packageManager.getPackageInfo(context.packageName, 0)
        return new.packageName == context.packageName &&
            PackageInfoCompat.getLongVersionCode(new) > PackageInfoCompat.getLongVersionCode(installed)
    }

    private fun install(release: Release) {
        state.value = UpdateState.Installing(release)
        try {
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            params.setSize(release.bytes)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            installer.openSession(installer.createSession(params)).use { session ->
                session.openWrite("OpenVoice.apk", 0, release.bytes).use { output ->
                    apk(release).inputStream().use { it.copyTo(output, 1 shl 16) }
                    session.fsync(output)
                }
                // Android fills in the result, so this one has to be mutable.
                val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val result = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION_RESULT)
                session.commit(
                    PendingIntent.getBroadcast(context, 0, result, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender,
                )
            }
        } catch (e: IOException) {
            Log.w(TAG, "Could not hand over the update", e)
            throw UnusableUpdate("Android could not take the update. Check that there is enough free storage.")
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to install", e)
            throw UnusableUpdate("Android did not allow the update. Allow OpenVoice to install updates in its settings and try again.")
        }
    }

    /** Android is showing its own dialog, or the user closed it. Either way the update can be started again. */
    fun waitingForUser() {
        state.value = onDisk()
    }

    /** Android turned the update down. Success is never reported here, because it replaces this process. */
    fun installFailed(status: Int, detail: String?) {
        Log.w(TAG, "Install failed with $status: $detail")
        val release = known ?: return
        val hopeless = status == PackageInstaller.STATUS_FAILURE_CONFLICT ||
            status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE || status == PackageInstaller.STATUS_FAILURE_INVALID
        if (hopeless) {
            refuse(release)
            apk(release).delete()
        }
        state.value = UpdateState.Failed(
            when (status) {
                PackageInstaller.STATUS_FAILURE_STORAGE -> "There is not enough free storage for the update."
                PackageInstaller.STATUS_FAILURE_BLOCKED -> "Something on this phone blocked the update, such as Play Protect."
                PackageInstaller.STATUS_FAILURE_CONFLICT ->
                    "Version ${release.version} is signed with a different key than this one, so Android can't install it as an update."
                else -> "Android could not install version ${release.version}."
            },
        )
    }

    /** Stops the background check from fetching a broken release over and over. The user can still try it. */
    private fun refuse(release: Release) = store.edit { putString(REFUSED, release.sha256) }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 30_000
        // The default names the phone model.
        setRequestProperty("User-Agent", "OpenVoice")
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

    private class UnusableUpdate(message: String) : Exception(message)

    private companion object {
        const val TAG = "OpenVoice"
        const val KNOWN = "known"
        const val REFUSED = "refused"
        const val ANNOUNCED = "announced"
        const val CHECK_EVERY_MS = 12 * 60 * 60 * 1000L
    }
}

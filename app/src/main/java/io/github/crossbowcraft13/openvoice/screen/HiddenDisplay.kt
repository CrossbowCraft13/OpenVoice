package io.github.crossbowcraft13.openvoice.screen

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import io.github.crossbowcraft13.openvoice.BuildConfig
import io.github.crossbowcraft13.openvoice.actions.PhoneException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/** Lets the agent use apps on a screen the user doesn't see. Needs the Shizuku app, see [HiddenDisplayService]. */
class HiddenDisplay(private val context: Context) {
    enum class State { UNSUPPORTED, MISSING, STOPPED, NOT_ALLOWED, READY }

    private val current = MutableStateFlow(look())
    val state: StateFlow<State> = current
    val ready: Boolean get() = look() == State.READY

    private var helper: IHiddenDisplay? = null
    private var connecting: CompletableDeferred<IHiddenDisplay>? = null

    private val arguments = Shizuku.UserServiceArgs(ComponentName(context.packageName, HiddenDisplayService::class.java.name))
        .daemon(false).processNameSuffix("background").tag("background").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = binder?.takeIf { it.pingBinder() }?.let(IHiddenDisplay.Stub::asInterface) ?: return
            helper = service
            connecting?.complete(service)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            helper = null
        }
    }

    init {
        if (Build.VERSION.SDK_INT >= MIN_SDK) {
            Shizuku.addBinderReceivedListenerSticky { refresh() }
            Shizuku.addBinderDeadListener { helper = null; refresh() }
            Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        }
    }

    /** Looks again, for example after the user comes back from Shizuku. */
    fun refresh() {
        current.value = look()
    }

    private fun look(): State = when {
        Build.VERSION.SDK_INT < MIN_SDK -> State.UNSUPPORTED
        !Shizuku.pingBinder() -> if (context.packageManager.getLaunchIntentForPackage(SHIZUKU) == null) State.MISSING else State.STOPPED
        // Older versions can't start the helper.
        runCatching { Shizuku.isPreV11() || Shizuku.getVersion() < 13 }.getOrDefault(true) -> State.STOPPED
        runCatching { Shizuku.checkSelfPermission() }.getOrNull() == PackageManager.PERMISSION_GRANTED -> State.READY
        else -> State.NOT_ALLOWED
    }

    fun askPermission() {
        if (look() == State.NOT_ALLOWED) runCatching { Shizuku.requestPermission(1) }.onFailure { Log.w("OpenVoice", "Shizuku didn't ask", it) }
    }

    private suspend fun connect(): IHiddenDisplay {
        helper?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        val waiting = CompletableDeferred<IHiddenDisplay>().also { connecting = it }
        Shizuku.bindUserService(arguments, connection)
        return withTimeoutOrNull(15_000) { waiting.await() } ?: throw IllegalStateException("Shizuku did not start the helper")
    }

    private suspend fun <T> ask(action: suspend () -> T): T = withContext(Dispatchers.IO) {
        try {
            action()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: PhoneException) {
            throw e
        } catch (e: Exception) {
            Log.w("OpenVoice", "Working in the background failed", e)
            throw PhoneException("Working in the background failed. Open the app with where set to screen instead, if the task needs it.")
        }
    }

    /** Starts an app out of sight and returns the display it is on. */
    suspend fun launch(app: ComponentName): Int = ask {
        val helper = connect()
        val size = context.resources.displayMetrics
        // Apps are laid out for a phone held upright.
        val (narrow, wide) = listOf(size.widthPixels, size.heightPixels).sorted()
        val display = helper.open(narrow, wide, size.densityDpi)
        helper.launch(app.flattenToString())?.let {
            Log.w("OpenVoice", "Could not start $app in the background: $it")
            throw PhoneException("This app can't be opened in the background.")
        }
        display
    }

    suspend fun back() = ask { connect().back() }

    /** Ends the apps on the hidden display. */
    suspend fun close() {
        val helper = helper ?: return
        withContext(Dispatchers.IO) { runCatching { helper.close() }.onFailure { Log.w("OpenVoice", "The hidden display didn't close", it) } }
    }

    companion object {
        const val SHIZUKU = "moe.shizuku.privileged.api"

        /** The first version where a hidden app can't take the keyboard away from the one in front. */
        private const val MIN_SDK = 34
    }
}

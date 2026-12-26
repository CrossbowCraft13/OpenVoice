package io.github.crossbowcraft13.openvoice.screen

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs in a process of its own that Shizuku starts with the rights of Android's shell. Ordinary apps
 * may not open other apps on a display of their own, the shell may. scrcpy creates its displays the same way.
 */
@Keep
@SuppressLint("PrivateApi", "WrongConstant")
class HiddenDisplayService @Keep constructor(private val context: Context) : IHiddenDisplay.Stub() {
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val frames by lazy { HandlerThread("frames").apply { start() } }

    @Synchronized
    override fun open(width: Int, height: Int, dpi: Int): Int {
        display?.let { return it.display.displayId }
        // Without somewhere to draw, the display counts as switched off and apps on it pause.
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(frames.looper))
        try {
            // Android checks that the package belongs to the caller, which is the shell here.
            val manager = context.createPackageContext("com.android.shell", 0).getSystemService(DisplayManager::class.java)
            val display = manager.createVirtualDisplay("OpenVoice", width, height, dpi, reader.surface, FLAGS)
                ?: throw IllegalStateException("Android refused the display")
            this.reader = reader
            this.display = display
            hideKeyboardOn(display.display.displayId)
            return display.display.displayId
        } catch (e: Exception) {
            if (display == null) reader.close() else close()
            Log.e("OpenVoice", "No hidden display", e)
            // Only a few kinds of exception reach the app.
            throw IllegalStateException(e.toString())
        }
    }

    /** Otherwise the keyboard for a hidden text field would come up on the user's screen. */
    private fun hideKeyboardOn(id: Int) {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, Context.WINDOW_SERVICE)
        val windows = Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        Class.forName("android.view.IWindowManager").getMethod("setDisplayImePolicy", Int::class.java, Int::class.java).invoke(windows, id, IME_POLICY_HIDE)
    }

    override fun launch(component: String): String? {
        val id = display?.display?.displayId ?: return "The display is closed"
        val name = ComponentName.unflattenFromString(component) ?: return "Not an app"
        val output = run(
            "am", "start", "--display", "$id", "-f", NEW_TASK_OF_ITS_OWN, "-a", "android.intent.action.MAIN",
            "-c", "android.intent.category.LAUNCHER", "-n", name.flattenToString(),
        )
        return output.takeIf { "Error" in it || "Exception" in it }
    }

    override fun back() {
        display?.let { run("input", "-d", "${it.display.displayId}", "keyevent", "4") }
    }

    private fun run(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        process.outputStream.close()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroy()
        return output
    }

    @Synchronized
    override fun close() {
        display?.release()
        display = null
        reader?.close()
        reader = null
    }

    override fun destroy() {
        close()
        exitProcess(0)
    }

    private companion object {
        /** FLAG_ACTIVITY_NEW_TASK and FLAG_ACTIVITY_MULTIPLE_TASK, so the user's own copy of the app stays as it is. */
        const val NEW_TASK_OF_ITS_OWN = "0x18000000"
        const val IME_POLICY_HIDE = 2

        /** Those after the first two are not in Android's public documentation. */
        const val FLAGS = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
            (1 shl 6) or // supports touch
            (1 shl 7) or // rotates with its content
            (1 shl 8) or // closes its apps when removed, instead of moving them to the user's screen
            (1 shl 10) or // trusted, so apps can open their own further screens there
            (1 shl 13) or // no touch sounds
            (1 shl 14) // keeps its own focus, so the user can go on typing elsewhere
    }
}

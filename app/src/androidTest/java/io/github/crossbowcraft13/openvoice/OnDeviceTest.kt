package io.github.crossbowcraft13.openvoice

import android.Manifest
import android.app.UiAutomation
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.crossbowcraft13.openvoice.assistant.AssistantService
import io.github.crossbowcraft13.openvoice.assistant.Phase
import io.github.crossbowcraft13.openvoice.llm.ChatMessage
import io.github.crossbowcraft13.openvoice.llm.LlamaEngine
import io.github.crossbowcraft13.openvoice.screen.ScreenControlService
import io.github.crossbowcraft13.openvoice.speech.AudioInput
import io.github.crossbowcraft13.openvoice.speech.Ears
import io.github.crossbowcraft13.openvoice.speech.Microphone
import io.github.crossbowcraft13.openvoice.speech.SAMPLE_RATE
import io.github.crossbowcraft13.openvoice.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Runs the real app on a device, with the real models. Recordings stand in for a person speaking. */
@RunWith(AndroidJUnit4::class)
class OnDeviceTest {
    @get:Rule
    val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as OpenVoiceApp

    // Without this flag, Android switches accessibility services off while tests run.
    private val automation: UiAutomation =
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private lateinit var activity: ActivityScenario<MainActivity>

    @Before fun open() {
        app.settings.update { Preferences(setupDone = true, wakeWord = false) }
        app.assistant.clearConversation()
        app.memory.clear()
        activity = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun close() {
        app.settings.update { it.copy(wakeWord = false) }
        waitUntil("listening to stop") { app.assistant.phase.value == Phase.OFF }
        AssistantService.inputFactory = ::Microphone
        activity.close()
    }

    @Test fun answersAfterTheWakePhraseInOneBreath() {
        AssistantService.inputFactory = { Recording("wake_and_time.wav") }
        app.settings.update { it.copy(wakeWord = true) }
        waitUntil("an answer") { replies().any { it.startsWith("It's ") } }
        assertTrue(app.assistant.lines.value.first().text.contains("time", ignoreCase = true))
        screenshot("voice")
    }

    @Test fun listensWhenTheMicrophoneIsTapped() {
        AssistantService.inputFactory = { Recording("set_volume.wav") }
        AssistantService.listen(app)
        waitUntil("the volume reply") { replies().contains("Volume at 50 percent.") }
        val audio = app.getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        assertEquals(Math.round(max * 0.5f), audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    @Test fun ordinaryTalkDoesNotWakeIt() {
        val ears = Ears(app.assets, Recording("set_volume.wav", thenSilence = false))
        assertFalse(ears.awaitWakePhrase(WakeSensitivity.HIGH) { false })
        ears.release()
    }

    @Test fun remembersThings() {
        assertEquals("Okay, I'll remember that.", ask("Remember that my locker code is 4271"))
        assertEquals("Your locker code is 4271.", ask("What is my locker code?"))
        assertEquals("Forgotten: Your locker code is 4271.", ask("Forget my locker code"))
    }

    @Test fun setsATimer() {
        assertEquals("Timer set for 5 minutes.", ask("Set a timer for five minutes"))
    }

    @Test fun messagesAskFirstAndCanBeCancelled() {
        app.settings.update { it.copy(confirmMessages = true) }
        assertEquals("Call 555 0100?", ask("Call 555 0100"))
        assertEquals("Okay, never mind.", ask("No"))
        assertEquals(null, app.assistant.question.value)
    }

    @Test fun controlsOtherApps() {
        turnOnScreenControl()
        ask("Open settings and scroll down")
        waitUntil("the settings app") { automation.rootInActiveWindow?.packageName == "com.android.settings" }
        ask("Scroll up")
        ask("Tap Network and internet")
        waitUntil("the network page") {
            ScreenControlService.instance!!.readScreen().any { it.contains("Internet") || it.contains("Airplane", ignoreCase = true) }
        }
        screenshot("network")
        assertTrue(ask("What's on my screen?").startsWith("On the screen: "))
        ask("Go home")
        waitUntil("the home screen") { automation.rootInActiveWindow?.packageName != "com.android.settings" }
    }

    @Test fun languageModelAnswers() = runBlocking {
        // Put any small chat model here with adb to run this one.
        val model = File(app.getExternalFilesDir(null), "models/test.gguf")
        assumeTrue("No test model on this device", model.isFile)
        val reply = StringBuilder()
        LlamaEngine(app).run {
            chat(model, listOf(ChatMessage("user", "What is the capital of France? Answer with one word."))) { reply.append(it) }
            unload()
        }
        assertTrue(reply.toString(), reply.contains("Paris"))
    }

    @Test fun screensLookRight() {
        ask("What is 15 times 4")
        screenshot("home")
        activity.close()
        app.settings.update { it.copy(setupDone = false) }
        activity = ActivityScenario.launch(MainActivity::class.java)
        screenshot("setup")
    }

    private fun replies() = app.assistant.lines.value.filter { !it.fromUser }.map { it.text }

    private fun ask(text: String): String {
        runBlocking { app.assistant.submit(text).join() }
        return replies().last()
    }

    private fun turnOnScreenControl() {
        val name = "${app.packageName}/${ScreenControlService::class.java.name}"
        shell("settings put secure enabled_accessibility_services $name")
        shell("settings put secure accessibility_enabled 1")
        waitUntil("screen control") { ScreenControlService.instance != null }
    }

    private fun shell(command: String) =
        android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }

    private fun screenshot(name: String) {
        SystemClock.sleep(1_500)
        val folder = File(app.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { automation.takeScreenshot()?.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitUntil(what: String, seconds: Int = 90, ready: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (!ready()) {
            check(SystemClock.elapsedRealtime() < end) { "Waited $seconds seconds for $what. Conversation: ${app.assistant.lines.value}" }
            SystemClock.sleep(200)
        }
    }

    /** Plays a 16 kHz mono WAV from the test assets at normal speed, then silence. */
    private inner class Recording(name: String, private val thenSilence: Boolean = true) : AudioInput {
        private val samples = instrumentation.context.assets.open(name).use { it.readBytes() }
            .let { ByteBuffer.wrap(it, 44, it.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer() }
        private val lead = SAMPLE_RATE / 2
        private var at = -lead

        override fun open() = Unit
        override fun close() = Unit
        override fun read(buffer: FloatArray): Boolean {
            if (at >= samples.limit() && !thenSilence) return false
            for (i in buffer.indices) {
                buffer[i] = if (at in 0 until samples.limit()) samples.get(at) / 32768f else 0f
                at++
            }
            SystemClock.sleep(buffer.size * 1000L / SAMPLE_RATE)
            return true
        }
    }
}

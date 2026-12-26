package io.github.crossbowcraft13.openvoice

import android.app.UiAutomation
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.crossbowcraft13.openvoice.assistant.AssistantService
import io.github.crossbowcraft13.openvoice.assistant.Phase
import io.github.crossbowcraft13.openvoice.chat.ChatLog
import io.github.crossbowcraft13.openvoice.cloud.Provider
import io.github.crossbowcraft13.openvoice.command.ScrollDirection
import io.github.crossbowcraft13.openvoice.llm.ChatMessage
import io.github.crossbowcraft13.openvoice.llm.LlamaEngine
import io.github.crossbowcraft13.openvoice.screen.HiddenDisplay
import io.github.crossbowcraft13.openvoice.screen.ScreenControlService
import io.github.crossbowcraft13.openvoice.speech.AudioInput
import io.github.crossbowcraft13.openvoice.speech.Ears
import io.github.crossbowcraft13.openvoice.speech.Microphone
import io.github.crossbowcraft13.openvoice.speech.NaturalEngine
import io.github.crossbowcraft13.openvoice.speech.NaturalVoice
import io.github.crossbowcraft13.openvoice.speech.SAMPLE_RATE
import io.github.crossbowcraft13.openvoice.speech.Tone
import io.github.crossbowcraft13.openvoice.speech.WakePhrases
import io.github.crossbowcraft13.openvoice.ui.MainActivity
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList

/** Runs the real app on a device, with the real models. Recordings stand in for a person speaking. */
@RunWith(AndroidJUnit4::class)
class OnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as OpenVoiceApp

    // Without this flag, Android switches accessibility services off while tests run.
    private val automation: UiAutomation
        get() = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private lateinit var activity: ActivityScenario<MainActivity>

    @Before fun open() {
        shell("pm grant ${app.packageName} android.permission.RECORD_AUDIO")
        app.settings.update { Preferences(setupDone = true, wakeWord = false) }
        app.assistant.clearConversation()
        app.memory.clear()
        Provider.entries.forEach(app.cloud::disconnect)
        activity = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun close() {
        app.assistant.stopWork()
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

    /** One wake phrase is enough for the whole conversation. It ends when nobody says anything more. */
    @Test fun keepsTheConversationGoing() {
        val talk = Conversation("wake_and_time.wav", "set_volume.wav", "set_volume.wav", "set_volume.wav")
        AssistantService.inputFactory = { talk }
        app.settings.update { it.copy(wakeWord = true) }
        waitUntil("four answers", 180) { replies().size == 4 }
        assertTrue(replies()[0], replies()[0].startsWith("It's "))
        assertEquals(List(3) { "Volume at 50 percent." }, replies().drop(1))
        waitUntil("the conversation to end", 60) { app.assistant.phase.value == Phase.WAITING }
        assertFalse(app.assistant.expectsMore)
        assertEquals(4, replies().size)
    }

    @Test fun waitsForTheWakePhraseWhenToldTo() {
        val talk = Conversation("wake_and_time.wav", "set_volume.wav")
        AssistantService.inputFactory = { talk }
        app.settings.update { it.copy(wakeWord = true, keepTalking = false) }
        waitUntil("an answer") { replies().any { it.startsWith("It's ") } }
        waitUntil("the wake phrase to be needed") { app.assistant.phase.value == Phase.WAITING }
        SystemClock.sleep(5_000)
        assertEquals(1, replies().size)
    }

    @Test fun listensAgainAfterAnotherAppUsedTheMicrophone() {
        val recording = Recording("wake_and_time.wav")
        var refusals = 2
        AssistantService.inputFactory = {
            object : AudioInput by recording {
                override fun open() = check(refusals-- <= 0) { "Another app is using the microphone" }
            }
        }
        app.settings.update { it.copy(wakeWord = true) }
        waitUntil("the problem to show") { AssistantService.problem.value != null }
        waitUntil("an answer") { replies().any { it.startsWith("It's ") } }
        assertNull(AssistantService.problem.value)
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
        assertNull(ears.awaitWakePhrase(listOf(WakePhrases.DEFAULT, "Hey Jarvis"), WakeSensitivity.HIGH) { false })
        ears.release()
    }

    @Test fun answersToACustomWakePhrase() {
        AssistantService.inputFactory = { Recording("jarvis_and_time.wav") }
        app.settings.update { it.copy(wakeWord = true, wakePhrases = listOf("Computer", "Hey Jarvis")) }
        waitUntil("an answer") { replies().any { it.startsWith("It's ") } }
        val asked = app.assistant.lines.value.first().text
        assertFalse(asked, asked.contains("Jarvis", ignoreCase = true))
    }

    @Test fun onlyChosenPhrasesWakeIt() {
        val ears = Ears(app.assets, Recording("wake_and_time.wav", thenSilence = false))
        assertNull(ears.awaitWakePhrase(listOf("Hey Jarvis"), WakeSensitivity.NORMAL) { false })
        ears.release()
    }

    @Test fun tryingOutReportsThePhraseWithoutRunningACommand() {
        AssistantService.inputFactory = { Recording("jarvis_and_time.wav") }
        AssistantService.tryingOut = true
        try {
            app.settings.update { it.copy(wakeWord = true, wakePhrases = listOf("Hey Jarvis")) }
            waitUntil("the phrase") { AssistantService.heard.value?.phrase == "Hey Jarvis" }
            SystemClock.sleep(3_000)
            assertEquals(Phase.WAITING, app.assistant.phase.value)
            assertTrue(app.assistant.lines.value.isEmpty())
        } finally {
            AssistantService.tryingOut = false
        }
    }

    @Test fun addsAWakePhraseInSettings() {
        AssistantService.inputFactory = { Recording("set_volume.wav") }
        app.settings.update { it.copy(wakeWord = true) }
        tap("Settings")
        tap("Add your own")
        waitUntil("the text box") { find { it.isEditable } != null }
        find { it.isEditable }!!.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Hey Jarvis") },
        )
        screenshot("add-wake-word")
        tap("Add")
        waitUntil("the new phrase") { app.settings.current.wakePhrases == listOf("Hey Jarvis", WakePhrases.DEFAULT) }
        waitUntil("the try out dialog") { AssistantService.tryingOut }
        screenshot("try-wake-word")
        tap("Done")
        waitUntil("the dialog to close") { !AssistantService.tryingOut }
        screenshot("wake-words")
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

    /** A stand-in for a cloud model. Its answers follow a script, everything else is the real app. */
    @Test fun agentUsesOtherAppsAndAsksFirst() {
        turnOnScreenControl()
        val model = ScriptedModel(
            { """{"name":"open_app","input":{"name":"Settings"}}""" },
            { seen ->
                val row = Regex("\\[(\\d+)] [^\\n]*Network").find(seen)?.groupValues?.get(1) ?: error("No network row in: $seen")
                """{"name":"tap","input":{"item":$row,"about":"Opening network settings"}}"""
            },
            { """{"name":"screenshot","input":{}}""" },
            { """{"name":"tap","input":{"x":100,"y":400,"about":"Deleting everything"}}""" },
            { "You're on the network page." },
        )
        model.use {
            val connected = runBlocking { app.cloud.connect(Provider.CUSTOM, "", "http://127.0.0.1:${model.port}") }
            assertEquals(listOf("scripted"), connected.getOrThrow().map { it.id })
            app.settings.update { it.copy(cloudModel = "scripted", agentControl = AgentControl.ASK) }

            val job = app.assistant.submit("Please find where I can change my network options")
            waitUntil("the question") { model.failure?.let { throw AssertionError(it) }; app.assistant.work.value?.question != null }
            assertTrue(app.assistant.work.value!!.question!!, app.assistant.work.value!!.question!!.contains("Deleting everything"))
            assertEquals("com.android.settings", automation.rootInActiveWindow?.packageName)
            screenshot("agent-asks")
            // The buttons on the floating bar are what the user would press.
            val no = android.graphics.Rect()
            waitUntil("the No button", 20) {
                ScreenControlService.instance!!.windows.mapNotNull { it.root }.flatMap { it.findAccessibilityNodeInfosByText("No") }
                    .firstOrNull { it.text?.toString() == "No" && it.isClickable }?.getBoundsInScreen(no) != null
            }
            shell("input tap ${no.centerX()} ${no.centerY()}")
            runBlocking { job.join() }

            assertEquals(null, model.failure)
            assertEquals("You're on the network page.", replies().last())
            assertTrue("The network page was not read", model.seen[2].contains("Internet") || model.seen[2].contains("Airplane"))
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                assertTrue(model.seen[3], model.seen[3].startsWith("Screenshot, "))
                val messages = JSONObject(model.requests[3]).getJSONArray("messages")
                val url = messages.getJSONObject(messages.length() - 1).getJSONArray("content").getJSONObject(1).getJSONObject("image_url").getString("url")
                val jpeg = java.util.Base64.getDecoder().decode(url.removePrefix("data:image/jpeg;base64,"))
                val picture = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                assertEquals(1_280, maxOf(picture.width, picture.height))
            }
            assertTrue(model.seen[4], model.seen[4].contains("The user said no"))
        }
    }

    /** Uses the hidden display where the phone allows it. Elsewhere the app is opened on the screen and the user's own comes back. */
    @Test fun agentWorksInTheBackground() {
        turnOnScreenControl()
        // The test script installs and starts Shizuku on these versions, so the hidden display has to work there.
        val outOfSight = android.os.Build.VERSION.SDK_INT >= 34
        if (outOfSight) waitUntil("Shizuku", 30) { app.hiddenDisplay.refresh(); app.hiddenDisplay.state.value == HiddenDisplay.State.READY }
        val fronts = CopyOnWriteArrayList<String?>()
        val model = ScriptedModel(
            { """{"name":"open_app","input":{"name":"Settings","where":"background"}}""" },
            { seen ->
                fronts += automation.rootInActiveWindow?.packageName?.toString()
                val row = Regex("\\[(\\d+)] [^\\n]*Network").find(seen)?.groupValues?.get(1) ?: error("No network row in: $seen")
                """{"name":"tap","input":{"item":$row,"about":"Checking the network page"}}"""
            },
            { """{"name":"screenshot","input":{}}""" },
            { """{"name":"press","input":{"key":"back"}}""" },
            { seen ->
                if (outOfSight) screenshot("agent-background")
                val row = Regex("\\[(\\d+)] [^\\n]*Search").find(seen)?.groupValues?.get(1) ?: error("Not back on the first page: $seen")
                """{"name":"tap","input":{"item":$row,"about":"Opening the search"}}"""
            },
            // The search belongs to another app, which can take seconds to start here.
            { """{"name":"wait","input":{"seconds":4}}""" },
            { seen ->
                val field = Regex("\\[(\\d+)] text field").find(seen)?.groupValues?.get(1) ?: error("In front: ${automation.rootInActiveWindow?.packageName}. No search field in: $seen")
                """{"name":"type_text","input":{"text":"battery","item":$field,"about":"Searching the settings"}}"""
            },
            { "Your network page is fine." },
        )
        model.use {
            runBlocking { app.cloud.connect(Provider.CUSTOM, "", "http://127.0.0.1:${model.port}") }.getOrThrow()
            app.settings.update { it.copy(cloudModel = "scripted", agentControl = AgentControl.FULL) }
            var visible = true
            val job = app.assistant.submit("Please check my network options")
            waitUntil("the agent to finish", 180) { visible = visible && app.isVisible.value; job.isCompleted }

            assertEquals(null, model.failure)
            assertEquals("Your network page is fine.", replies().last())
            assertTrue(model.seen[2], model.seen[2].contains("Internet") || model.seen[2].contains("Airplane"))
            assertTrue(model.seen[3], model.seen[3].startsWith("Screenshot, ") || android.os.Build.VERSION.SDK_INT < 30)
            assertTrue(model.seen[7], model.seen[7].contains("battery", ignoreCase = true))
            if (outOfSight) {
                assertTrue(model.seen[1], model.seen[1].startsWith("Opened Settings in the background"))
                assertTrue("OpenVoice left the screen", visible)
                val displays = app.getSystemService(android.hardware.display.DisplayManager::class.java)
                waitUntil("the hidden display to close", 10) { displays.displays.none { it.name == "OpenVoice" } }
            } else assertEquals("com.android.settings", fronts.single())
            waitUntil("OpenVoice to be back in front", 10) { app.isVisible.value }
        }
    }

    /** While nothing happens on the user's screen, the bar stays small and leaves the app in front alone. */
    @Test fun quietWorkShowsASmallBar() {
        turnOnScreenControl()
        val model = ScriptedModel({ SystemClock.sleep(6_000); "It's all done." })
        model.use {
            runBlocking { app.cloud.connect(Provider.CUSTOM, "", "http://127.0.0.1:${model.port}") }.getOrThrow()
            app.settings.update { it.copy(cloudModel = "scripted", agentControl = AgentControl.FULL) }
            shell("input keyevent KEYCODE_HOME")
            waitUntil("the home screen", 20) { !app.isVisible.value }
            val job = app.assistant.submit("Please think about something for a while")
            val stop = android.graphics.Rect()
            waitUntil("the Stop button", 5) {
                ScreenControlService.instance!!.windows.mapNotNull { it.root }.flatMap { it.findAccessibilityNodeInfosByText("Stop") }
                    .firstOrNull { it.isClickable }?.getBoundsInScreen(stop) != null
            }
            screenshot("agent-quiet")
            assertTrue("The bar is as wide as the screen: $stop", stop.right < app.resources.displayMetrics.widthPixels * 0.9)
            runBlocking { job.join() }
            assertEquals(null, model.failure)
        }
    }

    @Test fun agentCanBeStopped() {
        turnOnScreenControl()
        ScriptedModel({ """{"name":"wait","input":{"seconds":30}}""" }).use { model ->
            runBlocking { app.cloud.connect(Provider.CUSTOM, "", "http://127.0.0.1:${model.port}") }.getOrThrow()
            app.settings.update { it.copy(cloudModel = "scripted", agentControl = AgentControl.FULL) }
            val job = app.assistant.submit("Please wait for something to happen")
            waitUntil("the agent to wait") { app.assistant.work.value?.step == "Waiting" }
            app.assistant.stopWork()
            waitUntil("the agent to stop", 10) { job.isCompleted }
            assertEquals("Stopped.", replies().last())
            assertEquals(null, app.assistant.work.value)
        }
    }

    @Test fun languageModelAnswers() = runBlocking {
        // Push any small chat model here with adb to run this one.
        val model = File("/data/local/tmp/openvoice-test.gguf")
        assumeTrue("No test model on this device", model.canRead())
        val reply = StringBuilder()
        LlamaEngine(app).run {
            chat(model, listOf(ChatMessage("user", "What is the capital of France? Answer with one word."))) { reply.append(it) }
            unload()
        }
        assertTrue(reply.toString(), reply.contains("Paris"))
    }

    /** The second question goes on from what the model has already read, the third one has to go back. */
    @Test fun languageModelFollowsTheConversation() = runBlocking {
        val model = File("/data/local/tmp/openvoice-test.gguf")
        assumeTrue("No test model on this device", model.canRead())
        val llama = LlamaEngine(app)
        val messages = mutableListOf(
            ChatMessage("system", "You are a helpful assistant. Answer in one short sentence. " + "The user likes long walks by the sea. ".repeat(30)),
            ChatMessage("user", "My dog is called Biscuit."),
        )
        suspend fun ask(): String = StringBuilder().also { reply -> llama.chat(model, messages, 40) { reply.append(it) } }.toString()
        val first = SystemClock.elapsedRealtime()
        messages += ChatMessage("assistant", ask())
        val second = SystemClock.elapsedRealtime()
        messages += ChatMessage("user", "What is my dog called?")
        val name = ask()
        val third = SystemClock.elapsedRealtime()
        android.util.Log.i("OpenVoice", "First answer ${second - first} ms, second ${third - second} ms")
        assertTrue(name, name.contains("Biscuit"))
        assertTrue("${second - first} ms, then ${third - second} ms", third - second < second - first)
        messages.subList(1, messages.size).clear()
        messages += ChatMessage("user", "What is the capital of France?")
        val capital = ask()
        assertTrue(capital, capital.contains("Paris"))
        llama.unload()
    }

    @Test fun theChatIsStillThereAfterARestart() {
        ask("What is 15 times 4")
        val saved = ChatLog(app).lines.value
        assertEquals(listOf("What is 15 times 4", "That's 60."), saved.map { it.text })
        File(app.filesDir, "chat").listFiles()!!.forEach { assertFalse(it.name, it.readBytes().decodeToString().contains("times")) }
    }

    /** The service refuses the conversation halfway, so a new one has to take over without losing the thread. */
    @Test fun agentGoesOnWhenTheConversationGetsTooLong() {
        ask("Set volume to 40")
        ScriptedModel(
            { "Nice to meet you, Hunter." },
            { TOO_LONG },
            { "It was Hunter." },
            { """{"name":"search_conversation","input":{"query":"volume"}}""" },
            { seen -> if ("Set volume to 40" in seen) "You asked for 40." else "Not found: $seen" },
        ).use { model ->
            runBlocking { app.cloud.connect(Provider.CUSTOM, "", "http://127.0.0.1:${model.port}") }.getOrThrow()
            app.settings.update { it.copy(cloudModel = "scripted") }
            assertEquals("Nice to meet you, Hunter.", ask("Hello there, people call me Hunter"))
            assertEquals("It was Hunter.", ask("Which name did I give you"))
            fun messages(request: Int) = JSONObject(model.requests[request]).getJSONArray("messages")
            assertTrue(model.requests[0], messages(0).getJSONObject(1).getString("content").contains("Set volume to 40"))
            assertEquals(4, messages(1).length())
            // One message that holds everything, in place of the three before.
            assertEquals(2, messages(2).length())
            val fresh = messages(2).getJSONObject(1).getString("content")
            assertTrue(fresh, fresh.contains("people call me Hunter") && fresh.endsWith("Which name did I give you"))
            assertEquals("You asked for 40.", ask("How loud did I want it"))
            assertEquals(null, model.failure)
        }
    }

    /** Downloads the voices (129 MB) unless they are already on the device. */
    @Test fun naturalVoicesSpeak() {
        if (app.voices.installed == null) {
            app.voices.download()
            waitUntil("the voices", seconds = 600) { app.voices.installed != null }
        }
        app.settings.update { it.copy(voice = NaturalVoice.ATLAS.name, tone = Tone.FORMAL) }
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).build()
        val engine = NaturalEngine(attributes)
        for (tone in listOf(Tone.NATURAL, Tone.FORMAL)) {
            val result = CompletableDeferred<Boolean>()
            val start = SystemClock.elapsedRealtime()
            engine.speak("Good evening. The timer is set for ten minutes.", app.voices.installed!!, NaturalVoice.ATLAS, tone.speed, tone.pitch) {
                result.complete(it)
            }
            // The JARVIS dashboard moves with this.
            var loudest = 0f
            val played = runBlocking {
                withTimeout(120_000) {
                    while (!result.isCompleted) {
                        loudest = maxOf(loudest, engine.level() ?: 0f)
                        delay(20)
                    }
                    result.await()
                }
            }
            assertTrue("Nothing was played", played)
            assertTrue("The loudness stayed at $loudest", loudest > 0.1f)
            assertNull(engine.level())
            val took = SystemClock.elapsedRealtime() - start
            Log.i("OpenVoice", "Natural voice, ${tone.title}: $took ms")
            assertTrue("Finished after $took ms, before the words could be heard", took > 1_500)
        }
        engine.unload()

        // Stopping must cut a long reply short.
        runBlocking {
            app.speaker.enqueue("This is a long reply. ".repeat(40), 1f)
            delay(3_000)
            app.speaker.stop()
            withTimeout(1_000) { app.speaker.awaitSilence() }
        }

        tap("Settings")
        tap("Voice")
        waitUntil("the list of voices") { find { it.text?.toString() == "Atlas" } != null }
        screenshot("voices")
    }

    @Test fun screensLookRight() {
        ask("What is 15 times 4")
        screenshot("home")
        activity.close()
        app.settings.update { it.copy(setupDone = false) }
        activity = ActivityScenario.launch(MainActivity::class.java)
        screenshot("setup")
    }

    @Test fun jarvisShowsTheAssistantAndMoves() {
        app.settings.update { it.copy(jarvis = true) }
        val start = SystemClock.elapsedRealtime()
        ask("What is 15 times 4")
        fun picture() = automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        var first = picture()
        // The core glows nearly white in the upper middle of the screen, and the threads around it drift.
        val area = (first.height / 5 until first.height * 3 / 5 step 4).flatMap { y -> (first.width / 4 until first.width * 3 / 4 step 4).map { x -> x to y } }
        fun brightest() = area.maxOf { (x, y) -> android.graphics.Color.luminance(first.getPixel(x, y)) }
        // An emulator without a graphics card can take a while to prepare the shader.
        while (brightest() <= 0.7f && SystemClock.elapsedRealtime() - start < 30_000) {
            SystemClock.sleep(250)
            first = picture()
        }
        Log.i("OpenVoice", "The assistant showed after ${SystemClock.elapsedRealtime() - start} ms, brightness ${brightest()}")
        screenshot("jarvis")
        assertTrue("No glowing core, the brightest point is ${brightest()}", brightest() > 0.7f)
        SystemClock.sleep(1_500)
        val second = picture()
        val moved = area.count { (x, y) -> first.getPixel(x, y) != second.getPixel(x, y) }
        assertTrue("Only $moved of ${area.size} points changed", moved > area.size / 10)
        assertEquals(listOf("What is 15 times 4"), app.activityLog.entries.value.map { it.text })
        app.settings.update { it.copy(chosenTheme = AppTheme.SUNSET, glass = true) }
        screenshot("jarvis-glass")
    }

    @Test fun themesLookRight() {
        ask("What is 15 times 4")
        app.settings.update { it.copy(chosenTheme = AppTheme.NEBULA, glass = true) }
        screenshot("home-glass")
    }

    @Test fun cloudSettingsLookRight() {
        turnOnScreenControl()
        val screen = ScreenControlService.instance!!
        runBlocking { assertTrue(screen.tap("Settings")) }
        app.settings.update { it.copy(agentControl = AgentControl.ASK) }
        runBlocking { repeat(2) { screen.scroll(ScrollDirection.DOWN) } }
        screenshot("phone-control")
        runBlocking { repeat(2) { screen.scroll(ScrollDirection.DOWN) } }
        screenshot("phone-control-more")
        waitUntil("the cloud section") {
            (screen.readScreen().any { it == "Set up" }).also { if (!it) runBlocking { screen.scroll(ScrollDirection.UP) } }
        }
        SystemClock.sleep(1_000)
        runBlocking { assertTrue(screen.tap("Set up")) }
        waitUntil("the providers") { screen.readScreen().any { it.contains("OpenRouter") } }
        runBlocking { assertTrue(screen.tap("Connect")) }
        waitUntil("the sign-in button") { screen.readScreen().any { it == "Sign in with OpenRouter" } }
        screenshot("cloud")
    }

    private fun find(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || match(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { search(node.getChild(it)) }
        }
        return search(automation.rootInActiveWindow)
    }

    /** Taps the button labelled exactly [label]. Compose may put the label on a child of the button. */
    private fun tap(label: String) {
        fun button(): AccessibilityNodeInfo? {
            var node = find { it.text?.toString() == label || it.contentDescription?.toString() == label }
            while (node != null && !node.isClickable) node = node.parent
            return node
        }
        waitUntil("\"$label\"") { button()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }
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

    /** Plays the next recording each time the microphone opens again, then only silence. */
    private inner class Conversation(vararg names: String) : AudioInput {
        private val recordings = names.map { Recording(it) }
        private var at = 0
        private var open = false

        override fun open() {
            open = true
        }

        override fun close() {
            if (open) at++
            open = false
        }

        override fun read(buffer: FloatArray): Boolean {
            recordings.getOrNull(at)?.let { return it.read(buffer) }
            buffer.fill(0f)
            SystemClock.sleep(buffer.size * 1000L / SAMPLE_RATE)
            return true
        }
    }

    /** Speaks just enough of the OpenAI format. Each step gets the newest tool result and gives a tool call or a final text. */
    private class ScriptedModel(private vararg val steps: (String) -> String) : AutoCloseable {
        private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val requests = CopyOnWriteArrayList<String>()
        val seen = CopyOnWriteArrayList<String>()

        @Volatile
        var failure: String? = null

        private val worker = thread {
            while (!server.isClosed) {
                val visitor = try { server.accept() } catch (_: IOException) { break }
                try {
                    visitor.use(::serve)
                } catch (e: Exception) {
                    failure = e.toString()
                }
            }
        }

        private fun serve(visitor: Socket) {
            val input = visitor.getInputStream().buffered()
            fun line() = buildString { while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) } }
            val first = line()
            var size = 0
            while (true) {
                val header = line().ifEmpty { break }
                if (header.startsWith("Content-Length:", ignoreCase = true)) size = header.substringAfter(':').trim().toInt()
            }
            val body = ByteArray(size).also { java.io.DataInputStream(input).readFully(it) }.decodeToString()
            var status = "200 OK"
            val answer = if (first.startsWith("GET /v1/models")) """{"data":[{"id":"scripted"}]}""" else {
                val messages = JSONObject(body).getJSONArray("messages")
                val result = (messages.length() - 1 downTo 0).map(messages::getJSONObject).firstOrNull { it.getString("role") == "tool" }
                requests += body
                seen += result?.getString("content").orEmpty()
                val step = steps[requests.size - 1](seen.last())
                if (step == TOO_LONG) status = "400 Bad Request"
                val message = JSONObject().put("role", "assistant")
                if (step.startsWith("{")) JSONObject(step).let { call ->
                    message.put("content", JSONObject.NULL).put(
                        "tool_calls",
                        JSONArray().put(
                            JSONObject().put("id", "call-${requests.size}").put("type", "function").put(
                                "function", JSONObject().put("name", call.getString("name")).put("arguments", call.getJSONObject("input").toString()),
                            ),
                        ),
                    )
                } else message.put("content", step)
                if (step == TOO_LONG) """{"error":{"message":"This model's maximum context length is 4096 tokens"}}"""
                else JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message))).toString()
            }.toByteArray()
            visitor.getOutputStream().run {
                write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${answer.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(answer)
                flush()
            }
        }

        override fun close() {
            server.close()
            worker.join(2_000)
        }
    }

    private companion object {
        const val TOO_LONG = "too long"
    }
}

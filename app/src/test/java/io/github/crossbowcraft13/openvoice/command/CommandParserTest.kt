package io.github.crossbowcraft13.openvoice.command

import io.github.crossbowcraft13.openvoice.command.Command.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandParserTest {
    private fun check(said: String, vararg expected: Command) =
        assertEquals("\"$said\"", expected.toList(), CommandParser.parse(said))

    @Test fun opensApps() {
        check("Open Spotify.", OpenApp("Spotify"))
        check("Can you please launch the Camera app?", OpenApp("Camera"))
        check("go to YouTube", OpenApp("YouTube"))
    }

    @Test fun timers() {
        check("Set a timer for 5 minutes.", SetTimer(300))
        check("set a timer for five minutes", SetTimer(300))
        check("Start a ten minute timer", SetTimer(600))
        check("timer for an hour and a half", SetTimer(5400))
        check("Set a 30-second timer", SetTimer(30))
        check("set a timer for 1 hour and 15 minutes", SetTimer(4500))
    }

    @Test fun alarms() {
        check("Set an alarm for 7:30am.", SetAlarm(ClockTime(7, 30)))
        check("Set in alarm for 7:30 a.m.", SetAlarm(ClockTime(7, 30)))
        check("Wake me up at 6", SetAlarm(ClockTime(6, 0, explicit = false)))
        check("set an alarm for half past eight tonight", SetAlarm(ClockTime(20, 30)))
        check("wake me up in 20 minutes", SetTimer(1200))
        check("set an alarm for 7 in the morning", SetAlarm(ClockTime(7, 0)))
        check("show my alarms", ShowAlarms)
    }

    @Test fun volume() {
        check("Turn the volume up.", ChangeVolume(VolumeChange.UP))
        check("Purring the volume up.", ChangeVolume(VolumeChange.UP))
        check("turn down the volume", ChangeVolume(VolumeChange.DOWN))
        check("Set the volume to 50%.", SetVolume(50))
        check("set volume to half", SetVolume(50))
        check("turn the volume down to 20 percent", SetVolume(20))
        check("mute", ChangeVolume(VolumeChange.MUTE))
        check("unmute the phone", ChangeVolume(VolumeChange.UNMUTE))
    }

    @Test fun flashlight() {
        check("Turn on the flashlight.", Flashlight(true))
        check("Purl on the flashlight.", Flashlight(true))
        check("turn the torch off", Flashlight(false))
        check("turn off the flash light", Flashlight(false))
    }

    @Test fun media() {
        check("Play music", Media(MediaKey.PLAY))
        check("pause", Media(MediaKey.PAUSE))
        check("Next song", Media(MediaKey.NEXT))
        check("previous track", Media(MediaKey.PREVIOUS))
        check("play Bohemian Rhapsody", PlayMusic("Bohemian Rhapsody"))
    }

    @Test fun messagesKeepTheirText() {
        check("Send a message to John saying I'm running late.", SendMessage("John", "I'm running late"))
        check("send a text to Mom saying hi and turn on the lights", SendMessage("Mom", "hi and turn on the lights"))
        check("Text Sarah I'll be there at 5", SendMessage("Sarah", "I'll be there at 5"))
        check("tell Mom I'm on my way", SendMessage("Mom", "I'm on my way"))
        check("Text Dad", SendMessage("Dad", null))
        check("send a message to Aunt May", SendMessage("Aunt May", null))
        check("tell me a story", Ask("tell me a story"))
    }

    @Test fun calls() {
        check("Call Mom.", Call("Mom"))
        check("call 555-0100", Call("555-0100"))
    }

    @Test fun screenControl() {
        check("Go back.", System(SystemAction.BACK))
        check("go home", System(SystemAction.HOME))
        check("Show notifications.", System(SystemAction.NOTIFICATIONS))
        check("Take a screenshot", System(SystemAction.SCREENSHOT))
        check("Scroll down", Scroll(ScrollDirection.DOWN))
        check("tap on the Send button", Tap("Send"))
        check("What's on my screen?", ReadScreen)
        check("type hello world", TypeText("hello world"))
    }

    @Test fun memory() {
        check("Remember that my locker code is 4271.", Remember("my locker code is 4271"))
        check("forget my locker code", Forget("my locker code"))
        check("what do you know about me?", ListMemories)
        check("What is my locker code?", Ask("What is my locker code"))
    }

    @Test fun facts() {
        check("What time is it?", TellTime)
        check("But time is it?", TellTime)
        check("what's the date today", TellDate)
        check("What's the battery level?", TellBattery)
        check("help", Help)
    }

    @Test fun math() {
        check("what is 15 times 4", Calculate("15 * 4", 60.0))
        check("What's 20% of 85?", Calculate("20 / 100 * 85", 17.0))
        check("what is the square root of 81", Calculate("sqrt 81", 9.0))
        check("twenty five plus two times three", Calculate("25 + 2 * 3", 31.0))
    }

    @Test fun settingsPages() {
        check("open settings", OpenSettings(SettingsPage.MAIN))
        check("open wifi settings", OpenSettings(SettingsPage.WIFI))
        check("turn off Bluetooth", OpenSettings(SettingsPage.BLUETOOTH))
        check("turn Wi-Fi on", OpenSettings(SettingsPage.WIFI))
    }

    @Test fun webAndMaps() {
        check("Search the web for pasta recipes.", WebSearch("pasta recipes"))
        check("google salt and pepper", WebSearch("salt and pepper"))
        check("Navigate to Central Park.", Navigate("Central Park"))
    }

    @Test fun severalStepsAtOnce() {
        check("Open YouTube and turn the volume down.", OpenApp("YouTube"), ChangeVolume(VolumeChange.DOWN))
        check("open settings, then scroll down and then tap Display", OpenSettings(SettingsPage.MAIN), Scroll(ScrollDirection.DOWN), Tap("Display"))
        check("turn on the flashlight and text Mom I'm outside and waiting", Flashlight(true), SendMessage("Mom", "I'm outside and waiting"))
        check("open salt and pepper", OpenApp("salt and pepper"))
    }

    @Test fun questionsFallThrough() {
        check("Why is the sky blue?", Ask("Why is the sky blue"))
        check("who wrote hamlet", Ask("who wrote hamlet"))
        check("what is love", Ask("what is love"))
    }

    @Test fun yesAndNo() {
        check("Yes.", Yes); check("yeah", Yes); check("send it", Yes)
        check("No.", No); check("cancel", No); check("never mind", No)
    }

    @Test fun stripsWakePhraseTails() {
        for (heard in listOf(
            "One voice, what time is it?", "And boys, what time is it?", "Voice. What time is it?", "Open voice. What time is it?",
            "Invoice, what time is it?", "Ben Voice, what time is it?", "Hey OpenVoice, what time is it?", "The voice, what time is it?", "Is, what time is it?", "Is what time is it?",
            "What time is it?",
        )) assertEquals(heard, listOf(TellTime), CommandParser.parse(CommandParser.stripWakePhrase(heard)))
        assertTrue(CommandParser.stripWakePhrase("Hey open voice.").isEmpty())
        assertEquals("open invoices", CommandParser.stripWakePhrase("open invoices"))
    }
}

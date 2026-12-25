package io.github.crossbowcraft13.openvoice.command

enum class VolumeChange { UP, DOWN, MUTE, UNMUTE }
enum class MediaKey { PLAY, PAUSE, NEXT, PREVIOUS }
enum class ScrollDirection { UP, DOWN, LEFT, RIGHT }
enum class SettingsPage { MAIN, WIFI, BLUETOOTH, SOUND, DISPLAY, BATTERY, APPS, LOCATION, ACCESSIBILITY }

enum class SystemAction { BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, LOCK_SCREEN, SCREENSHOT }

/** Everything OpenVoice can be asked to do. */
sealed interface Command {
    // Apps and phone functions
    data class OpenApp(val name: String) : Command
    data class SetTimer(val seconds: Int) : Command
    data class SetAlarm(val time: ClockTime) : Command
    data object ShowAlarms : Command
    data class ChangeVolume(val change: VolumeChange) : Command
    data class SetVolume(val percent: Int) : Command
    data class Flashlight(val on: Boolean) : Command
    data class Media(val key: MediaKey) : Command
    data class PlayMusic(val query: String) : Command
    data class Call(val who: String) : Command
    data class SendMessage(val who: String, val body: String?) : Command
    data class WebSearch(val query: String) : Command
    data class Navigate(val place: String) : Command
    data class OpenSettings(val page: SettingsPage) : Command

    // Screen control, through the accessibility service
    data class System(val action: SystemAction) : Command
    data class Tap(val label: String) : Command
    data class Scroll(val direction: ScrollDirection) : Command
    data class TypeText(val text: String) : Command
    data object ReadScreen : Command

    // Memory
    data class Remember(val fact: String) : Command
    data class Forget(val query: String) : Command
    data object ListMemories : Command

    // Answered on the spot
    data object TellTime : Command
    data object TellDate : Command
    data object TellBattery : Command
    data class Calculate(val expression: String, val result: Double) : Command
    data object Help : Command

    // Conversation control
    data object Repeat : Command
    data object Yes : Command
    data object No : Command

    /** A question or sentence no built-in command covers. Goes to memory, skills, then the language model. */
    data class Ask(val text: String) : Command
}

/** A time of day. [explicit] is false when "7:30" was said without am or pm. */
data class ClockTime(val hour: Int, val minute: Int, val explicit: Boolean = true)

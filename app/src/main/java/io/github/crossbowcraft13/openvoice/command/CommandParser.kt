package io.github.crossbowcraft13.openvoice.command

/** Turns what the user said into one or more [Command]s. Pure Kotlin, so it runs in unit tests. */
object CommandParser {

    // The recognizer hears the tail of the wake phrase in many ways: "Voice,", "Hey open boys", "Invoice.".
    private val wakePhrase = Regex(
        "^(?:(?:hey|hay|hi|okay|ok|a|and|the|ben)[, ]+)?(?:(?:open|one|and|the|ben|hope in|oh pen)[, ]+)?(?:openvoice|open voice|invoice|voice|voices|boys)\\b[,.!?]*\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val politeStart = Regex(
        "^(?:please|can you|could you|would you|will you|i want you to|i'd like you to|okay|ok|hey|so|um|uh)\\b[, ]*",
        RegexOption.IGNORE_CASE,
    )
    private val politeEnd = Regex("[, ]*\\b(?:please|for me|thanks|thank you)$", RegexOption.IGNORE_CASE)

    /**
     * Cleans up a sentence recorded right after the wake phrase, which usually starts with the
     * end of that phrase. Often only a scrap of "voice" is left, heard as "Is," or "Ice.".
     */
    fun stripWakePhrase(text: String): String {
        val t = text.trim()
        val stripped = t.replaceFirst(wakePhrase, "").trim()
        if (stripped != t) return stripped
        return t.replaceFirst(scrap, "").trim()
    }

    private val scrap = Regex("^(?:\\w{1,6}[,.!?]+\\s+(?=\\w)|(?:is|ice|its|it's)\\s+(?=(?:what|open|set|turn|call|text|why|who|how|when|where)\\b))", RegexOption.IGNORE_CASE)

    fun parse(text: String): List<Command> {
        val clean = tidy(text)
        if (clean.isEmpty()) return emptyList()
        val whole = parseOne(clean)
        // These take free text, which may contain "and".
        val freeText = whole is Command.SendMessage || whole is Command.Remember || whole is Command.TypeText ||
            whole is Command.WebSearch || whole is Command.Calculate || whole is Command.SetTimer || whole is Command.Forget
        if (freeText) return listOf(whole)
        val parts = clean.split(Regex(",? and then |,? then |, and |, | and ", RegexOption.IGNORE_CASE))
            .map { tidy(it) }.filter { it.isNotEmpty() }
        if (parts.size > 1) {
            val commands = parts.map { parseOne(it) }
            if (commands.none { it is Command.Ask }) return commands
            // "Open settings and tell Mom I'm late": the last part owns the free text after it.
            val split = Regex("^(.+?),? (?:and then|and|then) (.+)$", RegexOption.IGNORE_CASE).find(clean)
            if (split != null) {
                val first = parseOne(tidy(split.groupValues[1]))
                val rest = parse(split.groupValues[2])
                if (first !is Command.Ask && rest.none { it is Command.Ask }) return listOf(first) + rest
            }
        }
        return listOf(whole)
    }

    private fun tidy(text: String): String {
        var t = text.replace('’', '\'').trim().trimEnd('.', '!', '?', ',', ' ')
        while (true) {
            val next = t.replaceFirst(politeStart, "").replaceFirst(politeEnd, "").trim()
            // "Okay" and "thanks" on their own still mean something.
            if (next == t || next.isEmpty()) return t
            t = next
        }
    }

    private class Rule(pattern: String, val build: (List<String>) -> Command?) {
        val regex = Regex("^(?:$pattern)$", RegexOption.IGNORE_CASE)
    }

    private fun rule(pattern: String, build: (List<String>) -> Command?) = Rule(pattern, build)

    private val rules: List<Rule> = listOf(
        // Conversation
        rule("yes|yeah|yep|yup|sure|okay|ok|confirm|do it|send it|go ahead|correct|that's right|yes .{0,20}") { Command.Yes },
        rule("no|nope|nah|cancel|cancel that|never ?mind|don't|stop|stop it|don't send it|no .{0,20}") { Command.No },
        rule("help|what can you do|what can i say|what do you do|show me what you can do") { Command.Help },
        rule("repeat|repeat that|say that again|what did you say|pardon|come again") { Command.Repeat },

        // Memory comes before anything that could swallow its text
        rule("remember (?:that )?(.+)") { Command.Remember(it[0]) },
        rule("(?:make a note|take a note|note down|note)(?: that|:)? (.+)") { Command.Remember(it[0]) },
        rule("forget (?:about |that |what i said about )?(.+)") { Command.Forget(it[0]) },
        rule("what (?:do|did) you remember(?: about me)?|what do you know about me|(?:show|list|read)(?: me)? (?:my |your )?(?:memories|notes)") { Command.ListMemories },

        // Messages and calls
        rule("(?:send|write) (?:a |an )?(?:text |sms )?(?:message|text|sms)(?: message)? to (.+?)[, ]+(?:saying|that says|say|and say|telling (?:him|her|them))(?: that)?[, ]+(.+)") { Command.SendMessage(it[0], it[1]) },
        rule("(?:send|write) (?:a |an )?(?:text |sms )?(?:message|text|sms)(?: message)? to ([^,:]+)[,:] ?(.+)") { Command.SendMessage(it[0], it[1]) },
        rule("(?:send|write) (?:a |an )?(?:text |sms )?(?:message|text|sms)(?: message)? to (.+)") { Command.SendMessage(it[0], null) },
        rule("(?:text|message) (.+?)[, ]+(?:saying|that says|say|and say|that)[, ]+(.+)") { Command.SendMessage(it[0], it[1]) },
        rule("(?:text|message|tell) (\\S+?),? ((?:i|i'm|i'll|i've|we|we're|we'll|he|she|they|it|it's|don't|can|could|are|is|where|when|what|happy|see|on|good|please|hello|hi|hey)\\b.*)") { m ->
            Command.SendMessage(m[0], m[1]).takeUnless { m[0].lowercase() in setOf("me", "us") }
        },
        rule("(?:text|message) (.+)") { Command.SendMessage(it[0], null) },
        rule("(?:call|dial|phone|ring)(?: up)? (.+)") { Command.Call(it[0]) },

        // Typing on screen
        rule("(?:type|enter|write)(?: in| out| the text)? (.+)") { Command.TypeText(it[0]) },

        // Timers and alarms
        rule("(?:.*\\b)?timer\\b(?: for| of)? ?(.*)") { m -> Numbers.parseDuration(m[0])?.let { Command.SetTimer(it) } },
        rule("(.+?)[- ]timer") { m -> Numbers.parseDuration(m[0])?.let { Command.SetTimer(it) } },
        rule("(?:show|open|what are|list)(?: me)?(?: my)? (?:alarms|timers)") { Command.ShowAlarms },
        rule("(?:.*\\balarm\\b|wake me(?: up)?)(.*)") { m -> alarm(m[0]) },

        // Volume
        rule("(?:.*\\b)?(?:set|change|put|turn|make|adjust)?(?: the| my)? ?volume (?:up |down )?(?:to|at) (.+)") { m -> Numbers.parsePercent(m[0])?.let { Command.SetVolume(it) } },
        rule("(?:.*\\b)?volume (?:up|higher|louder)|(?:turn|crank) up the (?:volume|sound|music)|(?:raise|increase) the volume|(?:turn|make) it (?:up|louder)|louder") { Command.ChangeVolume(VolumeChange.UP) },
        rule("(?:.*\\b)?volume (?:down|lower|quieter)|turn down the (?:volume|sound|music)|(?:lower|reduce|decrease) the volume|(?:turn|make) it (?:down|quieter)|quieter") { Command.ChangeVolume(VolumeChange.DOWN) },
        rule("unmute(?: .*)?|turn (?:the )?sound (?:back )?on") { Command.ChangeVolume(VolumeChange.UNMUTE) },
        rule("mute(?: .*)?|silence|turn (?:the )?(?:sound|volume) off|turn off the (?:sound|volume)") { Command.ChangeVolume(VolumeChange.MUTE) },
        rule("(?:max|maximum|full) volume") { Command.SetVolume(100) },

        // Flashlight. "Turn" is often misheard, so only the end has to match.
        rule("(?:.*\\b)?(?:on|enable|start)\\b.*\\b(?:flash ?light|torch)|.*\\b(?:flash ?light|torch) on|(?:flash ?light|torch)") { Command.Flashlight(true) },
        rule("(?:.*\\b)?(?:off|disable|stop)\\b.*\\b(?:flash ?light|torch)|.*\\b(?:flash ?light|torch) off") { Command.Flashlight(false) },

        // Media
        rule("(?:next|skip)(?: (?:the |this )?(?:song|track|one|video))?|play the next (?:song|track|one)|skip (?:it|this)") { Command.Media(MediaKey.NEXT) },
        rule("(?:previous|last)(?: (?:song|track|one))|play the (?:previous|last) (?:song|track|one)|go back a (?:song|track)") { Command.Media(MediaKey.PREVIOUS) },
        rule("(?:pause|stop)(?: (?:the |this |my )?(?:music|song|track|video|playback|podcast|playing))?") { Command.Media(MediaKey.PAUSE) },
        rule("(?:play|resume|unpause|continue)(?: (?:the |my |some )?(?:music|song|track|video|playback|podcast|playing))?") { Command.Media(MediaKey.PLAY) },
        rule("play (.+?)(?: on .+)?") { Command.PlayMusic(it[0]) },

        // Screen control
        rule("(?:take|grab|capture)(?: a| the)? (?:screen ?shot|screen)|screen ?shot") { Command.System(SystemAction.SCREENSHOT) },
        rule("(?:go |navigate )?back") { Command.System(SystemAction.BACK) },
        rule("(?:go |take me )?(?:to )?(?:the )?home(?: ?screen)?|close (?:the |this )?app") { Command.System(SystemAction.HOME) },
        rule("(?:show |open )?(?:me )?(?:the |my )?(?:recents|recent apps|app switcher)|switch apps?") { Command.System(SystemAction.RECENTS) },
        rule("(?:show|open|check|pull down|read)?(?: me)?(?: the| my| a)? ?notifications?(?: shade| panel)?") { Command.System(SystemAction.NOTIFICATIONS) },
        rule("(?:show |open )?(?:the )?quick settings") { Command.System(SystemAction.QUICK_SETTINGS) },
        rule("lock (?:the |my )?(?:screen|phone)|lock it") { Command.System(SystemAction.LOCK_SCREEN) },
        rule("(?:scroll|swipe|page)(?: the (?:screen|page))? (up|down|left|right)(?: .*)?") { Command.Scroll(ScrollDirection.valueOf(it[0].uppercase())) },
        rule("(?:tap|click|press|select|hit|touch)(?: on)?(?: the)? (.+?)(?: button| icon| tab)?") { Command.Tap(it[0]) },
        rule("(?:what's|what is) on (?:my |the |this )?screen|(?:read|describe)(?: me)?(?: out)? (?:my |the |this )?(?:screen|page)|what do you see|what am i looking at") { Command.ReadScreen },

        // Settings, before the general "open" rule
        rule("(?:open |show |go to |turn on |turn off |enable |disable |toggle )?(?:the |my )?(.+?) settings|(?:open |go to )?settings(?: for| page)? ?(.*)") { m -> settings(m[0].ifEmpty { m[1] }) },
        rule("(?:turn (?:on|off)|enable|disable|toggle|switch (?:on|off))(?: the| my)? (wi-?fi|wi fi|bluetooth|location|gps)|(?:turn|switch)(?: the| my)? (wi-?fi|wi fi|bluetooth|location|gps) (?:on|off)") { m -> settings(m[0].ifEmpty { m[1] }) },

        // Quick facts
        rule("(?:what's|what is|tell me)?(?: the)? ?(?:current )?time(?: is it)?(?: now| right now)?|what time is it(?: now| right now)?|.{0,8}\\btime is it") { Command.TellTime },
        rule("(?:what's|what is|tell me) (?:the |today's )?(?:date|day)(?: today| is it| is it today)?|what (?:day|date) is (?:it|today)(?: today)?|what's today") { Command.TellDate },
        rule("(?:.*\\b)?battery(?: (?:level|percentage|life|status|left|is left|do i have(?: left)?))?|how much (?:battery|charge) .*") { Command.TellBattery },

        // Web and maps
        rule("(?:search|look)(?: up)?(?: on)?(?: the)? (?:web|internet|google|online)(?: for)? (.+)") { Command.WebSearch(it[0]) },
        rule("(?:google|search for|look up|search) (.+)") { Command.WebSearch(it[0]) },
        rule("(?:navigate|directions|take me|drive|get directions|give me directions|show me the way|how do i get) to (.+)") { Command.Navigate(it[0]) },
        rule("where is the nearest (.+)|find (?:the nearest|a|an) (.+?) near(?:by| me)") { m -> Command.Navigate(m[0].ifEmpty { m[1] }) },

        // Apps last, because the name can be anything
        rule("(?:open|launch|start|run|go to|show me|switch to)(?: up)?(?: the| my)? (.+?)(?: app| application)?") { Command.OpenApp(it[0]) },
    )

    private fun parseOne(text: String): Command {
        for (rule in rules) {
            val match = rule.regex.find(text) ?: continue
            rule.build(match.groupValues.drop(1).map { it.trim() })?.let { return it }
        }
        val question = text.replaceFirst(Regex("^(?:what's|what is|how much is|calculate|compute|solve)\\s+", RegexOption.IGNORE_CASE), "")
        Calculator.evaluate(question)?.let { (expression, value) -> return Command.Calculate(expression, value) }
        return Command.Ask(text)
    }

    private fun alarm(text: String): Command? {
        // "in 20 minutes" is a length of time, not a time of day.
        if (Regex("\\bin\\b").containsMatchIn(text) && !text.contains("in the", ignoreCase = true)) {
            Numbers.parseDuration(text)?.let { return Command.SetTimer(it) }
        }
        return Numbers.parseClockTime(text)?.let { Command.SetAlarm(it) }
    }

    private fun settings(name: String): Command {
        val n = name.lowercase().replace(Regex("[- ]"), "")
        return Command.OpenSettings(
            when {
                n.isEmpty() || n in setOf("the", "phone", "system", "app") -> SettingsPage.MAIN
                n.contains("wifi") || n.contains("network") || n.contains("internet") -> SettingsPage.WIFI
                n.contains("bluetooth") -> SettingsPage.BLUETOOTH
                n.contains("sound") || n.contains("volume") -> SettingsPage.SOUND
                n.contains("display") || n.contains("brightness") || n.contains("screen") -> SettingsPage.DISPLAY
                n.contains("battery") -> SettingsPage.BATTERY
                n.contains("apps") -> SettingsPage.APPS
                n.contains("location") || n.contains("gps") -> SettingsPage.LOCATION
                n.contains("accessibility") -> SettingsPage.ACCESSIBILITY
                else -> SettingsPage.MAIN
            },
        )
    }
}

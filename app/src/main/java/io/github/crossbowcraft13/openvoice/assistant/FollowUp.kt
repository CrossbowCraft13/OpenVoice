package io.github.crossbowcraft13.openvoice.assistant

import io.github.crossbowcraft13.openvoice.command.Command
import io.github.crossbowcraft13.openvoice.command.CommandParser
import io.github.crossbowcraft13.openvoice.command.SystemAction

/** Understands what people say when a conversation goes on without a wake phrase. */
internal object FollowUp {
    /** Asked in turn after a finished task, so that a long conversation doesn't sound like a machine. */
    private val offers = listOf("Anything else?", "What else can I do?", "Anything else you need?")

    fun offer(number: Int) = offers[number % offers.size]

    private val goodbyes = alternatives(
        "no", "nope", "nah", "not (?:right |just )?now", "not at the moment", "not today", "thanks(?: a lot| so much)?", "thank you(?: very much| so much)?",
        "that(?:'s| is|'ll be| will be) (?:all|it|everything)(?: i need(?:ed)?)?", "nothing(?: else)?", "(?:i'm|we're|i am|we are) (?:all )?(?:good|fine|done|okay|ok|set)",
        "all (?:good|done|set)", "good ?bye", "bye(?: bye)?", "good ?night", "see you(?: later)?", "stop(?: listening)?", "cancel", "never ?mind",
    )
    private val fillers = alternatives("okay", "ok", "well", "oh", "um", "uh", "for now", "for today", "then", "so much", "i think", "i guess")
    private val yes = Regex("(?:(?:yes|yeah|yep|yup|sure|okay|ok|actually|please|there is|i do)(?: |$))+")
    private val startsWithYes = Regex("^(?:yes|yeah|yep|yup|sure)\\b[,.! ]*(?:please\\b[,.! ]*)?(?:and |also )?", RegexOption.IGNORE_CASE)
    private val startsWithNo = Regex("^(?:no|nope|nah)\\b[,.! ]*(?:but |just )?", RegexOption.IGNORE_CASE)
    private val generalOffer = Regex(
        "\\b(?:anything|something|what) else\\b[^.!?]*\\?$|\\b(?:can|may|could) i (?:help|assist)(?: you)?(?: with)?(?: anything| something)?(?: today| now)?\\?$",
        RegexOption.IGNORE_CASE,
    )
    private val pointer = Regex(
        "(?:it|that|this|them|those|these|him|her)(?: one| again)?|the (?:first|second|third|fourth|fifth|last|next|other|same|cheapest|nearest|best)(?: one)?|another one",
        RegexOption.IGNORE_CASE,
    )

    private fun alternatives(vararg phrases: String) = Regex("^(?:${phrases.joinToString("|")})(?: |$)")

    private fun words(text: String) = text.lowercase().replace('\u2019', '\'').replace(Regex("[^a-z0-9' ]"), " ").replace(Regex(" +"), " ").trim()

    /** Whether [text] only says that there is nothing more to do, such as "no thanks, that's all". */
    fun isGoodbye(text: String): Boolean {
        var left = words(text)
        var said = false
        while (left.isNotEmpty()) {
            val goodbye = goodbyes.find(left)
            val match = goodbye ?: fillers.find(left) ?: return false
            said = said || goodbye != null
            left = left.substring(match.range.last + 1)
        }
        return said
    }

    /** "Yes" to being asked for more, without saying what. */
    fun isOnlyYes(text: String) = yes.matches(words(text))

    /** Takes the answer to "Anything else?" off the start of the request that follows it. */
    fun request(text: String): String {
        val rest = text.trim().replaceFirst(startsWithYes, "")
        if (rest.isNotBlank() && rest != text.trim()) return rest
        // "No, I meant Tuesday" corrects something, but "no, set a timer" is a request.
        val other = text.trim().replaceFirst(startsWithNo, "")
        val commands = CommandParser.parse(other)
        val isRequest = commands.isNotEmpty() && commands.none { it is Command.Ask || it == Command.Yes || it == Command.No }
        return if (isRequest) other else text
    }

    /** Whether a model already asked what OpenVoice asks by itself. */
    fun isOffer(reply: String) = generalOffer.containsMatchIn(reply.trimEnd())

    /** Whether [command] did something, rather than tell the user something. */
    fun isTask(command: Command) = when (command) {
        is Command.Ask, is Command.Calculate, Command.TellTime, Command.TellDate, Command.TellBattery, Command.Help, Command.Repeat,
        Command.Yes, Command.No, Command.ReadScreen, Command.ListMemories -> false
        else -> true
    }

    /** After these the user is done with OpenVoice for the moment. */
    fun endsTalk(command: Command) = command == Command.System(SystemAction.LOCK_SCREEN)

    /** Whether [command] only makes sense together with what was said before, such as "open it" or "call her". */
    fun pointsBack(command: Command): Boolean {
        val about = when (command) {
            is Command.OpenApp -> command.name
            is Command.PlayMusic -> command.query
            is Command.WebSearch -> command.query
            is Command.Navigate -> command.place
            is Command.Call -> command.who
            is Command.SendMessage -> command.who
            else -> return false
        }
        return pointer.matches(about.trim())
    }
}

package io.github.crossbowcraft13.openvoice.assistant

import android.os.SystemClock
import android.util.Log
import io.github.crossbowcraft13.openvoice.Settings
import io.github.crossbowcraft13.openvoice.actions.AppNotFoundException
import io.github.crossbowcraft13.openvoice.actions.Contact
import io.github.crossbowcraft13.openvoice.actions.Phone
import io.github.crossbowcraft13.openvoice.actions.PhoneException
import io.github.crossbowcraft13.openvoice.agent.Agent
import io.github.crossbowcraft13.openvoice.agent.Hands
import io.github.crossbowcraft13.openvoice.chat.ChatMemory
import io.github.crossbowcraft13.openvoice.chat.Line
import io.github.crossbowcraft13.openvoice.chat.Room
import io.github.crossbowcraft13.openvoice.cloud.CloudException
import io.github.crossbowcraft13.openvoice.command.Calculator
import io.github.crossbowcraft13.openvoice.command.ClockTime
import io.github.crossbowcraft13.openvoice.command.Command
import io.github.crossbowcraft13.openvoice.command.CommandParser
import io.github.crossbowcraft13.openvoice.command.MediaKey
import io.github.crossbowcraft13.openvoice.command.SettingsPage
import io.github.crossbowcraft13.openvoice.command.SystemAction
import io.github.crossbowcraft13.openvoice.command.VolumeChange
import io.github.crossbowcraft13.openvoice.llm.ChatMessage
import io.github.crossbowcraft13.openvoice.llm.LanguageModels
import io.github.crossbowcraft13.openvoice.llm.LlamaEngine
import io.github.crossbowcraft13.openvoice.llm.TooLongException
import io.github.crossbowcraft13.openvoice.memory.MemoryStore
import io.github.crossbowcraft13.openvoice.screen.ScreenControlService
import io.github.crossbowcraft13.openvoice.skill.Skill
import io.github.crossbowcraft13.openvoice.speech.Speaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

enum class Phase { OFF, WAITING, LISTENING, THINKING, SPEAKING }

/**
 * What the agent is doing right now, and the question it is waiting on, if any.
 * It is [quiet] while nothing happens on the user's screen.
 */
data class Work(val step: String, val question: String? = null, val quiet: Boolean = false)

/** Takes what the user said or typed, does it, and replies. */
class Assistant(
    private val settings: Settings,
    private val memory: MemoryStore,
    private val phone: Phone,
    private val speaker: Speaker,
    private val llama: LlamaEngine,
    private val models: LanguageModels,
    private val agent: Agent,
    private val chat: ChatMemory,
    private val skills: List<Skill>,
    private val scope: CoroutineScope,
) {
    val lines: StateFlow<List<Line>> = chat.log.lines
    val phase = MutableStateFlow(Phase.OFF)

    /** Set while OpenVoice waits for the answer to its own question. */
    private val openQuestion = MutableStateFlow<Question?>(null)
    val question: StateFlow<Question?> = openQuestion

    private val currentWork = MutableStateFlow<Work?>(null)

    /** Set while the agent is busy. */
    val work: StateFlow<Work?> = currentWork
    private var approval: CompletableDeferred<Boolean>? = null

    /** The question has been read out, so the microphone may open for the answer. */
    @Volatile
    var hearsApproval = false
        private set

    @Volatile
    private var task: Job? = null

    /** The model ended with a question, so the next thing the user says belongs to it. */
    @Volatile
    var agentAsked = false
        private set

    /** The conversation goes on, so the microphone opens again without a wake phrase. */
    @Volatile
    var expectsMore = false
        private set

    /** Something was done for the user in this turn, so OpenVoice asks what else there is to do. */
    private var didTask = false
    private var saidGoodbye = false
    private var offers = 0

    sealed interface Question {
        /** What is still to be done once the question is settled. */
        val rest: List<Command>

        data class SendThis(val to: Contact, val body: String, override val rest: List<Command>) : Question
        data class CallThem(val who: Contact, override val rest: List<Command>) : Question
        data class WhatToSay(val who: String, override val rest: List<Command>) : Question
    }

    private val busy = Mutex()

    /** Summarizing older parts of the chat in the background. */
    private var tidying: Job? = null
    private var tidyAgainAt = 0L

    /** Gets smaller if the model on the phone turns out to hold less. */
    @Volatile
    private var phoneRoom = Room.PHONE
    private var lastReply = ""

    /** For text typed in the app. */
    fun submit(text: String) = scope.launch { handle(text) }

    fun clearConversation() {
        chat.clear()
        dropQuestion()
        agent.forget()
    }

    /** The user said nothing more, so the conversation is over for now. */
    fun dropQuestion() {
        openQuestion.value = null
        agentAsked = false
        expectsMore = false
    }

    /** The user's answer to the question in [work]. */
    fun answerApproval(yes: Boolean) {
        approval?.complete(yes)
    }

    /** Understands a spoken answer to the question in [work]. Anything unclear leaves it open. */
    fun answerApproval(spoken: String) {
        when (CommandParser.parse(spoken).singleOrNull()) {
            Command.Yes -> answerApproval(true)
            Command.No -> answerApproval(false)
            else -> Unit
        }
    }

    /** Ends whatever is being done at the moment. */
    fun stopWork() {
        task?.cancel()
        speaker.stop()
    }

    /** Does what [text] says. When it was [spoken], the conversation can go on afterwards, see [expectsMore]. */
    suspend fun handle(text: String, spoken: Boolean = false) = busy.withLock {
        val before = phase.value
        val continued = spoken && expectsMore
        expectsMore = false
        didTask = false
        saidGoodbye = false
        phone.startedSound = false
        tidying?.cancelAndJoin()
        val turn = addLine(true, text)
        chat.log.save()
        phase.value = Phase.THINKING
        task = currentCoroutineContext().job
        try {
            withContext(Dispatchers.Default) {
                respond(text, turn, continued)
                if (spoken && didTask && canGoOn() && openQuestion.value == null && !agentAsked) speak(FollowUp.offer(offers++))
            }
            speaker.awaitSilence()
            // A call or a video may have started while it was talking.
            expectsMore = spoken && canGoOn()
        } finally {
            task = null
            chat.log.save()
            tidying = scope.launch {
                // Hearing the user well needs the processor too, so this waits until they have had time to go on.
                if (expectsMore) delay(TIDY_DELAY_MS)
                tidyChat()
            }
            // The voice loop sets the next phase itself.
            if (before == Phase.OFF || before == Phase.WAITING) phase.value = before
        }
    }

    /** Whatever plays now would be taken for the user speaking. */
    private fun canGoOn() = settings.current.keepTalking && !saidGoodbye && !phone.startedSound && !phone.isMakingSound()

    private suspend fun respond(text: String, turn: Long, continued: Boolean) {
        val asked = openQuestion.value
        openQuestion.value = null
        val answersAgent = agentAsked
        agentAsked = false
        if (continued && asked == null && !answersAgent) {
            if (FollowUp.isGoodbye(text)) {
                saidGoodbye = true
                say(if (text.contains("thank", ignoreCase = true)) "You're welcome." else "Okay.")
                return
            }
            if (FollowUp.isOnlyYes(text)) {
                say("What can I do?")
                return
            }
        }
        var commands = CommandParser.parse(if (continued && asked == null) FollowUp.request(text) else text)
        // "Yes" and "no, the other one" answer what a model said.
        if (asked == null && (continued || answersAgent) && commands.singleOrNull().let { it == Command.Yes || it == Command.No }) {
            commands = listOf(Command.Ask(text))
        }
        if (asked == null && agent.ready && belongsToAgent(commands, answersAgent, agent.controlsScreen, agent.canResearch)) {
            askAgent(text, turn)
            return
        }
        val answer = commands.singleOrNull()
        val replies = mutableListOf<String>()
        val todo: List<Command> = when {
            asked == null -> commands
            answer == Command.No -> {
                say("Okay, never mind.")
                return
            }
            asked is Question.WhatToSay -> listOf(Command.SendMessage(asked.who, text.trim().trimEnd('.'))) + asked.rest
            answer == Command.Yes -> {
                replies += attempt {
                    when (asked) {
                        is Question.SendThis -> send(asked.to, asked.body)
                        is Question.CallThem -> call(asked.who)
                        is Question.WhatToSay -> null
                    }.also { didTask = true }
                }.orEmpty()
                asked.rest
            }
            else -> commands // The user moved on to something else.
        }
        if (todo.isEmpty() && replies.isEmpty()) {
            say("Sorry, I didn't catch that.")
            return
        }
        for ((i, command) in todo.withIndex()) {
            if (command is Command.Ask) {
                if (replies.isNotEmpty()) say(replies.joinToString(" "))
                replies.clear()
                answer(command.text, turn)
            } else {
                try {
                    attempt { execute(command, todo.drop(i + 1), turn).also { if (FollowUp.isTask(command)) didTask = true } }?.let { replies += it }
                    if (FollowUp.endsTalk(command)) saidGoodbye = true
                } catch (e: AppNotFoundException) {
                    // "Go to the cheapest flight to Paris" sounds like an app name to the parser.
                    if (agent.controlsScreen) {
                        askAgent(text, turn)
                        return
                    }
                    replies += e.message!!
                }
            }
            if (openQuestion.value != null) break
        }
        // What was just forgotten, or read from another app, doesn't belong in the saved chat.
        say(replies.filter { it.isNotEmpty() }.joinToString(" "), passing = todo.any { it is Command.Forget || it == Command.ReadScreen })
    }

    private suspend fun attempt(action: suspend () -> String?): String? = try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: AppNotFoundException) {
        throw e
    } catch (e: PhoneException) {
        e.message
    } catch (e: Exception) {
        Log.e("OpenVoice", "Command failed", e)
        "Sorry, something went wrong with that."
    }

    /** Does [command] and returns what to say about it. */
    private suspend fun execute(command: Command, rest: List<Command>, turn: Long): String? {
        if (command.isPrivate && phone.isLocked()) throw PhoneException("Please unlock your phone first.")
        return when (command) {
            is Command.OpenApp -> "Opening ${phone.openApp(command.name)}."
            is Command.SetTimer -> {
                phone.setTimer(command.seconds)
                "Timer set for ${speakDuration(command.seconds)}."
            }
            is Command.SetAlarm -> {
                val time = nextOccurrence(command.time, LocalTime.now())
                phone.setAlarm(time)
                "Alarm set for ${speakTime(LocalTime.of(time.hour, time.minute))}."
            }
            Command.ShowAlarms -> {
                phone.showAlarms()
                "Here are your alarms."
            }
            is Command.ChangeVolume -> {
                phone.changeVolume(command.change)
                when (command.change) {
                    VolumeChange.UP -> "Volume up."
                    VolumeChange.DOWN -> "Volume down."
                    VolumeChange.MUTE -> "Muted."
                    VolumeChange.UNMUTE -> "Sound is back on."
                }
            }
            is Command.SetVolume -> {
                phone.setVolume(command.percent)
                "Volume at ${command.percent} percent."
            }
            is Command.Flashlight -> {
                phone.setFlashlight(command.on)
                if (command.on) "Flashlight on." else "Flashlight off."
            }
            is Command.Media -> {
                phone.pressMediaKey(command.key)
                if (command.key == MediaKey.PAUSE) "Paused." else "Okay."
            }
            is Command.PlayMusic -> {
                phone.playFromSearch(command.query)
                "Playing ${command.query}."
            }
            is Command.Call -> {
                val contact = phone.findContact(command.who)
                if (!settings.current.confirmMessages) return call(contact)
                openQuestion.value = Question.CallThem(contact, rest)
                "Call ${contact.name}?"
            }
            is Command.SendMessage -> prepareMessage(command, rest)
            is Command.WebSearch -> {
                phone.searchWeb(command.query)
                "Here's what the web says about ${command.query}."
            }
            is Command.Navigate -> {
                phone.navigate(command.place)
                "Here's the way to ${command.place}."
            }
            is Command.OpenSettings -> {
                phone.openSettings(command.page)
                // Android does not let apps switch these themselves.
                if (command.page == SettingsPage.WIFI || command.page == SettingsPage.BLUETOOTH || command.page == SettingsPage.LOCATION) {
                    "Here's the switch."
                } else "Opening settings."
            }

            is Command.System -> {
                screen().perform(command.action)?.let { throw PhoneException(it) }
                when (command.action) {
                    SystemAction.SCREENSHOT -> "Screenshot taken."
                    SystemAction.NOTIFICATIONS -> "Here are your notifications."
                    else -> "Okay."
                }
            }
            is Command.Tap ->
                if (screen().tap(command.label)) "Done." else "I can't see ${command.label} on the screen."
            is Command.Scroll -> if (screen().scroll(command.direction)) "" else "I couldn't scroll here."
            is Command.TypeText ->
                if (screen().type(command.text)) "Typed." else "I can't see a place to type."
            Command.ReadScreen -> describeScreen(screen().readScreen())

            is Command.Remember -> {
                memory.add(command.fact, System.currentTimeMillis())
                "Okay, I'll remember that."
            }
            is Command.Forget -> {
                val found = memory.search(command.query).firstOrNull() ?: return "I don't have anything saved about that."
                memory.delete(found.id)
                chat.forget(found.text, turn)
                agent.forget()
                "Forgotten: ${MemoryStore.toSecondPerson(found.text)}."
            }
            Command.ListMemories -> memory.memories.value.let { all ->
                if (all.isEmpty()) "You haven't asked me to remember anything yet."
                else "I remember: " + all.takeLast(8).joinToString(". ") { MemoryStore.toSecondPerson(it.text) } + "."
            }

            Command.TellTime -> "It's ${speakTime(LocalTime.now())}."
            Command.TellDate -> "It's ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, MMMM d"))}."
            Command.TellBattery -> phone.battery().let { (percent, charging) ->
                "Your battery is at $percent percent" + if (charging) " and charging." else "."
            }
            is Command.Calculate -> "That's ${Calculator.format(command.result)}."
            Command.Help -> HELP + skills.joinToString("") { " ${it.example}." }
            Command.Repeat -> lastReply.ifEmpty { "I haven't said anything yet." }
            Command.Yes, Command.No -> "Okay."
            is Command.Ask -> null
        }
    }

    private val Command.isPrivate: Boolean
        get() = this is Command.Call || this is Command.SendMessage || this is Command.Tap || this is Command.TypeText ||
            this is Command.Forget || this == Command.ReadScreen || this == Command.ListMemories || this == Command.Repeat

    private fun screen(): ScreenControlService = ScreenControlService.instance
        ?: throw PhoneException("Turn on screen control for OpenVoice in its settings, then I can do that.")

    private fun prepareMessage(command: Command.SendMessage, rest: List<Command>): String {
        val contact = phone.findContact(command.who)
        val body = command.body ?: run {
            openQuestion.value = Question.WhatToSay(command.who, rest)
            return "What should I say to ${contact.name}?"
        }
        val text = body.replaceFirstChar { it.uppercase() }
        // Without SMS permission the messaging app opens, and the user presses send there.
        if (!settings.current.confirmMessages || !phone.has(android.Manifest.permission.SEND_SMS)) return send(contact, text)
        openQuestion.value = Question.SendThis(contact, text, rest)
        return "Send \"$text\" to ${contact.name}?"
    }

    private fun send(to: Contact, body: String): String {
        if (phone.isLocked()) throw PhoneException("Please unlock your phone first.")
        return if (phone.sendMessage(to, body)) "Message sent to ${to.name}." else "Your message to ${to.name} is ready to send."
    }

    private fun call(contact: Contact): String {
        phone.call(contact)
        return "Calling ${contact.name}."
    }

    private fun describeScreen(items: List<String>): String {
        if (items.isEmpty()) return "I can't read any text on this screen."
        val text = StringBuilder("On the screen: ")
        for (item in items) {
            if (text.length > 500) return text.append("and more.").toString()
            text.append(item.take(160).trimEnd('.')).append(". ")
        }
        return text.trim().toString()
    }

    private suspend fun askAgent(text: String, turn: Long) {
        val line = addLine(false, "")
        var narration: Job? = null
        val hands = object : Hands {
            override suspend fun step(text: String, aloud: Boolean, quiet: Boolean) {
                didTask = true
                currentWork.value = Work(text, quiet = quiet)
                updateLine(line, "$text\u2026")
                // Steps can be faster than speech, so the ones that come while it talks are only shown.
                if (!aloud || !settings.current.speakSteps || !settings.current.speakReplies || speaker.isBusy) return
                speak("$text.")
                narration?.cancel()
                narration = scope.launch {
                    speaker.awaitSilence()
                    if (currentWork.value?.question == null) phase.value = Phase.THINKING
                }
            }

            override suspend fun approve(question: String): Boolean {
                val answer = CompletableDeferred<Boolean>().also { approval = it }
                val before = currentWork.value
                narration?.cancel()
                currentWork.value = Work(before?.step.orEmpty(), question)
                updateLine(line, question)
                speak(question)
                return try {
                    withTimeoutOrNull(APPROVAL_MS) {
                        // A tap on the button may come before the question has been read out.
                        val spoken = launch {
                            speaker.awaitSilence()
                            hearsApproval = true
                        }
                        answer.await().also { spoken.cancel() }
                    } ?: false
                } finally {
                    hearsApproval = false
                    approval = null
                    speaker.stop()
                    currentWork.value = before
                    phase.value = Phase.THINKING
                }
            }

            override suspend fun command(command: Command): String = execute(command, emptyList(), turn).orEmpty().ifEmpty { "Done." }
        }
        currentWork.value = Work("Thinking", quiet = true)
        val reply = try {
            agent.run(text, turn, phone.isLocked(), hands)
        } catch (e: CancellationException) {
            updateLine(line, "Stopped.")
            throw e
        } catch (e: CloudException) {
            didTask = false
            "${e.message}."
        } catch (e: Exception) {
            didTask = false
            Log.e("OpenVoice", "The agent failed", e)
            "Sorry, something went wrong with that."
        } finally {
            narration?.cancel()
            currentWork.value = null
        }
        updateLine(line, reply)
        lastReply = reply
        noteQuestion(reply)
        speak(ReplyText.plain(reply))
    }

    private fun noteQuestion(reply: String) {
        // "Anything else?" is no question for the model, because OpenVoice understands the answer itself.
        val offered = settings.current.keepTalking && FollowUp.isOffer(reply)
        if (offered) didTask = false
        agentAsked = !offered && reply.trimEnd().endsWith('?')
    }

    /** Questions: first the user's own notes, then skills, then the language model. */
    private suspend fun answer(text: String, turn: Long) {
        val locked = phone.isLocked()
        val known = memory.search(text)
        if (known.isNotEmpty()) {
            say(if (locked) "Please unlock your phone first." else MemoryStore.toSecondPerson(known.first().text) + ".")
            return
        }
        for (skill in skills) {
            attempt { skill.answer(text) }?.let {
                say(it)
                return
            }
        }
        if (agent.ready) {
            askAgent(text, turn)
            return
        }
        val model = models.active
        if (model == null) {
            say("I can't answer that yet. Add a language model in settings and I can, without going online.")
            return
        }
        try {
            chat(model, text, turn, locked)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("OpenVoice", "The language model failed", e)
            say("${e.message ?: "The language model failed"}.")
        }
    }

    private suspend fun chat(model: java.io.File, question: String, turn: Long, locked: Boolean) = coroutineScope {
        val facts = if (locked) emptyList() else memory.memories.value.takeLast(12)
        // The start stays the same from one question to the next, because the model then doesn't read it again.
        val now = LocalDateTime.now()
        val time = now.format(DateTimeFormatter.ofPattern("EEEE, MMMM d yyyy")) + when (now.hour) {
            in 5..11 -> ", in the morning"
            in 12..17 -> ", in the afternoon"
            else -> ", in the evening or at night"
        }
        val pieces = Channel<String>(Channel.UNLIMITED)
        launch {
            try {
                while (true) {
                    val earlier = chat.recall(question, turn, phoneRoom, System.currentTimeMillis(), locked, forCloud = false)
                    val prompt = buildString {
                        append("You are OpenVoice, a friendly voice assistant that runs entirely on the user's phone, without internet. ")
                        append("Your answers are read aloud, so use one to three short plain sentences without lists or symbols. ")
                        append("If you are not sure, say so. ").append(settings.current.tone.wording).append("It is $time.")
                        if (facts.isNotEmpty()) append(" The user told you: ").append(facts.joinToString("; ") { it.text }).append('.')
                        if (earlier.digest.isNotEmpty()) append("\n\n").append(earlier.digest)
                    }
                    val asked = if (earlier.excerpts.isEmpty()) question
                    else "These lines from earlier may help:\n${earlier.excerpts}\n\nAnswer this: $question"
                    val messages = listOf(ChatMessage("system", prompt)) +
                        earlier.recent.map { ChatMessage(if (it.fromUser) "user" else "assistant", it.text) } + ChatMessage("user", asked)
                    try {
                        llama.chat(model, messages) { pieces.trySend(it) }
                        break
                    } catch (e: TooLongException) {
                        if (phoneRoom.recent < 1_000) throw e
                        phoneRoom = Room(phoneRoom.recent / 2)
                    }
                }
                pieces.close()
            } catch (e: Exception) {
                pieces.close(e)
            }
        }
        val line = addLine(false, "")
        val reply = ReplyText()
        try {
            for (piece in pieces) {
                val sentence = reply.add(piece)
                updateLine(line, reply.shown)
                if (sentence.isNotEmpty()) speak(sentence)
            }
        } finally {
            if (reply.shown.isBlank()) chat.log.remove(line)
        }
        speak(reply.finish())
        lastReply = reply.shown
        noteQuestion(reply.shown)
        if (reply.shown.isBlank()) say("I don't have an answer to that.")
    }

    /** Summarizes what no longer fits the model, between questions, so that nobody has to wait for it. */
    private suspend fun tidyChat() {
        if (SystemClock.elapsedRealtime() < tidyAgainAt) return
        try {
            val brain = agent.brain
            val model = models.active
            if (brain != null) chat.tidy(agent.room(brain)) { instructions, text -> agent.summarize(brain, instructions, text) }
            else if (model != null) chat.tidy(phoneRoom) { instructions, text ->
                val summary = ReplyText()
                try {
                    llama.chat(model, listOf(ChatMessage("system", instructions), ChatMessage("user", text)), maxTokens = 200) { summary.add(it) }
                } catch (e: TooLongException) {
                    throw ChatMemory.UnusableException(e)
                }
                summary.shown
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("OpenVoice", "The conversation could not be summarized now", e)
            tidyAgainAt = SystemClock.elapsedRealtime() + 10 * 60_000L
        }
    }

    private suspend fun say(text: String, passing: Boolean = false) {
        if (text.isBlank()) return
        addLine(false, text, passing)
        lastReply = text
        speak(text)
    }

    private suspend fun speak(text: String) {
        if (text.isBlank() || !settings.current.speakReplies) return
        phase.value = Phase.SPEAKING
        speaker.enqueue(text, settings.current.speechRate)
    }

    private fun addLine(fromUser: Boolean, text: String, passing: Boolean = false): Long =
        chat.log.add(fromUser, text, System.currentTimeMillis(), phone.isLocked(), passing)

    private fun updateLine(id: Long, text: String) = chat.log.update(id, text)

    companion object {
        private const val HELP = "You can say things like: Open YouTube. Set a timer for ten minutes. Text Mom I'm on my way. " +
            "Turn on the flashlight. Remember that my locker code is 1 2 3 4. What's on my screen? Scroll down."

        private const val APPROVAL_MS = 90_000L
        private const val TIDY_DELAY_MS = 12_000L

        /**
         * Built-in commands are instant, so they stay the first choice. The agent takes over when it asked
         * something, and for tasks inside an app, such as "open YouTube and search for cats".
         */
        internal fun belongsToAgent(commands: List<Command>, answersAgent: Boolean, controlsScreen: Boolean, canResearch: Boolean): Boolean {
            val only = commands.singleOrNull()
            if (answersAgent && (only is Command.Ask || only == Command.Yes || only == Command.No)) return true
            // Only the agent knows what "open it" or "call her" is about.
            if (only != null && FollowUp.pointsBack(only)) return true
            // An answer is better than a browser full of results.
            if (canResearch && only is Command.WebSearch) return true
            if (!controlsScreen) return false
            if (only == Command.ReadScreen) return true
            return commands.firstOrNull() is Command.OpenApp && commands.drop(1).any {
                it is Command.WebSearch || it is Command.PlayMusic || it is Command.TypeText || it is Command.Tap ||
                    it is Command.SendMessage || it is Command.Navigate || it is Command.OpenApp || it is Command.Ask
            }
        }

        /** Without am or pm, the user means whichever comes next. */
        fun nextOccurrence(time: ClockTime, now: LocalTime): ClockTime {
            if (time.explicit) return time
            val hours = listOf(time.hour % 12, time.hour % 12 + 12)
            val minutesNow = now.hour * 60 + now.minute
            val hour = hours.minBy { ((it * 60 + time.minute - minutesNow - 1) + 2 * 1440) % 1440 }
            return ClockTime(hour, time.minute)
        }

        fun speakTime(time: LocalTime): String = time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

        fun speakDuration(seconds: Int): String {
            val parts = listOf(seconds / 3600 to "hour", seconds % 3600 / 60 to "minute", seconds % 60 to "second")
                .filter { it.first > 0 }.map { (n, unit) -> "$n $unit" + if (n == 1) "" else "s" }
            return if (parts.size < 2) parts.joinToString() else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        }
    }
}

/** Collects streamed text, hands it out sentence by sentence, and hides a model's private reasoning. */
class ReplyText {
    private val raw = StringBuilder()
    private var spoken = 0

    val shown: String
        get() {
            val text = raw.toString().trimStart()
            if (!text.startsWith("<think>")) return if ("<think>".startsWith(text)) "" else text.trimEnd()
            return text.substringAfter("</think>", "").trim()
        }

    /** Adds [piece] and returns any sentences that are now complete. */
    fun add(piece: String): String {
        raw.append(piece)
        val end = Regex("[.!?](?=\\s)|\\n").findAll(shown, spoken.coerceAtMost(shown.length)).lastOrNull()?.range?.last
            ?: return ""
        return cut(end + 1)
    }

    fun finish(): String = cut(shown.length)

    private fun cut(end: Int): String {
        val text = shown
        val from = spoken.coerceAtMost(end)
        spoken = end
        return plain(text.substring(from, end))
    }

    companion object {
        /** Leaves out the marks that Markdown uses, because they would be read aloud. */
        fun plain(text: String) = text.replace(Regex("[*_#`]"), "").trim()
    }
}

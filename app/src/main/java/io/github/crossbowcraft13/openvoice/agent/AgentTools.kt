package io.github.crossbowcraft13.openvoice.agent

import android.view.accessibility.AccessibilityNodeInfo
import io.github.crossbowcraft13.openvoice.AgentControl
import io.github.crossbowcraft13.openvoice.BuildConfig
import io.github.crossbowcraft13.openvoice.Settings
import io.github.crossbowcraft13.openvoice.actions.Phone
import io.github.crossbowcraft13.openvoice.actions.PhoneException
import io.github.crossbowcraft13.openvoice.chat.ChatMemory
import io.github.crossbowcraft13.openvoice.cloud.ToolCall
import io.github.crossbowcraft13.openvoice.cloud.ToolResult
import io.github.crossbowcraft13.openvoice.cloud.ToolSpec
import io.github.crossbowcraft13.openvoice.command.Command
import io.github.crossbowcraft13.openvoice.command.CommandParser
import io.github.crossbowcraft13.openvoice.command.ScrollDirection
import io.github.crossbowcraft13.openvoice.command.SystemAction
import io.github.crossbowcraft13.openvoice.memory.MemoryStore
import io.github.crossbowcraft13.openvoice.screen.ScreenContent
import io.github.crossbowcraft13.openvoice.screen.ScreenControlService
import io.github.crossbowcraft13.openvoice.screen.ScreenItem
import io.github.crossbowcraft13.openvoice.screen.Screenshot
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** The agent's connection to the rest of OpenVoice while it works on one request. */
interface Hands {
    /** Tells the user what is happening now. */
    fun step(text: String)

    /** Asks the user a yes or no question and waits. No answer counts as no. */
    suspend fun approve(question: String): Boolean

    /** Carries out one of the app's built-in commands and returns what it would say. */
    suspend fun command(command: Command): String
}

/** Everything the agent can do. Which tools it gets depends on how much control the user allows. */
class AgentTools(
    private val phone: Phone,
    private val memory: MemoryStore,
    private val recipes: RecipeBook,
    private val settings: Settings,
    private val chat: ChatMemory,
) {
    private var screen: ScreenContent<AccessibilityNodeInfo>? = null
    private var picture: Screenshot? = null

    fun specs(control: AgentControl): List<ToolSpec> = general + if (control == AgentControl.OFF) emptyList() else onScreen

    suspend fun run(call: ToolCall, hands: Hands): ToolResult = try {
        val input = call.input ?: throw PhoneException("The arguments were not valid JSON. Send them again.")
        if (phone.isLocked()) throw PhoneException("The phone is locked. Ask the user to unlock it, then stop.")
        act(call, input, hands)
    } catch (e: PhoneException) {
        ToolResult(call, e.message!!, failed = true)
    } catch (e: org.json.JSONException) {
        ToolResult(call, "Wrong arguments: ${e.message}", failed = true)
    } catch (e: IllegalArgumentException) {
        ToolResult(call, e.message ?: "Wrong arguments", failed = true)
    }

    private suspend fun act(call: ToolCall, input: JSONObject, hands: Hands): ToolResult {
        val control = settings.current.agentControl
        if (onScreen.any { it.name == call.name } && control == AgentControl.OFF) throw PhoneException("The user has turned screen control off for you.")
        fun done(text: String) = ToolResult(call, text)
        return when (call.name) {
            "open_app" -> {
                val name = input.getString("name")
                hands.step("Opening $name")
                val opened = phone.openApp(name)
                if (control == AgentControl.OFF || ScreenControlService.instance == null) done("Opened $opened.") else look(call, "Opened $opened.")
            }
            "list_apps" -> done(phone.appNames().joinToString("\n"))
            "phone_command" -> {
                val text = input.getString("command")
                val command = CommandParser.parse(text).singleOrNull()
                if (command == null || !isSimple(command)) throw PhoneException("That is not one of the commands listed for this tool.")
                hands.step(text.replaceFirstChar { it.uppercase() })
                done(hands.command(command))
            }
            "call_or_text" -> {
                val contact = phone.findContact(input.getString("who"))
                val message = input.optString("message")
                val question = if (message.isEmpty()) "Call ${contact.name}?" else "Send \u201c$message\u201d to ${contact.name}?"
                if (control != AgentControl.FULL && !hands.approve(question)) throw refused()
                hands.step(if (message.isEmpty()) "Calling ${contact.name}" else "Texting ${contact.name}")
                when {
                    message.isEmpty() -> { phone.call(contact); done("Calling ${contact.name}.") }
                    phone.sendMessage(contact, message) -> done("Sent to ${contact.name}.")
                    else -> done("The messaging app is open with the text filled in. It has not been sent.")
                }
            }
            "recall" -> {
                val query = input.optString("query")
                val found = memory.search(query).ifEmpty { memory.memories.value.takeLast(40) }
                done(if (found.isEmpty()) "Nothing is saved." else found.joinToString("\n") { "- ${it.text}" })
            }
            "search_conversation" -> done(chat.search(input.getString("query")).ifEmpty { "Nothing was found. Try other words." })
            "remember" -> {
                memory.add(input.getString("fact"), System.currentTimeMillis())
                done("Saved.")
            }
            "read_recipe" -> done(recipes.find(input.getString("name"))?.steps ?: throw PhoneException("There is no recipe with that name."))
            "save_recipe" -> {
                val about = input.getString("description")
                // What it learned could come from a page it read, so the user decides what stays.
                if (control != AgentControl.FULL && !hands.approve("Remember how to do this for next time? $about")) throw refused()
                done("Saved as ${recipes.save(input.getString("name"), about, input.getString("steps")).name}.")
            }

            "read_screen" -> {
                hands.step("Reading the screen")
                look(call, null)
            }
            "screenshot" -> {
                hands.step("Looking at the screen")
                val shot = service().screenshot() ?: throw PhoneException("This phone or app doesn't allow screenshots. Use read_screen.")
                picture = shot
                ToolResult(call, "Screenshot, ${shot.width} by ${shot.height} pixels.", jpeg = shot.jpeg)
            }
            "tap" -> tap(call, input, hands, control)
            "type_text" -> type(call, input, hands, control)
            "scroll" -> {
                val direction = ScrollDirection.valueOf(input.getString("direction").uppercase())
                notOurselves()
                hands.step("Scrolling ${direction.name.lowercase()}")
                val node = if (input.has("item")) item(input.getInt("item")).node.source else null
                val worked = if (node == null) service().scroll(direction) else {
                    val forward = direction == ScrollDirection.DOWN || direction == ScrollDirection.RIGHT
                    node.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                }
                look(call, if (worked) null else "It didn't scroll. This may be the end.")
            }
            "swipe" -> {
                notOurselves()
                hands.step("Swiping")
                val (x1, y1) = point(input, "from_x", "from_y")
                val (x2, y2) = point(input, "to_x", "to_y")
                look(call, if (service().swipe(x1, y1, x2, y2)) null else "The swipe was interrupted.")
            }
            "press" -> {
                val key = input.getString("key")
                hands.step(if (key == "back") "Going back" else "Opening ${key.replace('_', ' ')}")
                service().perform(SystemAction.valueOf(key.uppercase()))?.let { throw PhoneException(it) }
                look(call, null)
            }
            "wait" -> {
                hands.step("Waiting")
                delay(input.getInt("seconds").coerceIn(1, 30) * 1_000L)
                look(call, null)
            }
            else -> throw PhoneException("There is no tool called ${call.name}.")
        }
    }

    private suspend fun tap(call: ToolCall, input: JSONObject, hands: Hands, control: AgentControl): ToolResult {
        notOurselves()
        val target = if (input.has("item")) item(input.getInt("item")) else null
        val about = input.optString("about").take(120)
        val label = target?.label.orEmpty()
        val unexplained = label.isEmpty() && about.isBlank()
        val important = unexplained || input.optBoolean("important") || Caution.needsApproval(screen?.app.orEmpty(), label, about)
        if (control == AgentControl.ASK && important) {
            val question = when {
                unexplained -> "Tap a button that has no name?"
                label.isEmpty() -> "${about.trimEnd('.')}. Is that okay?"
                else -> "Tap \u201c${label.take(60)}\u201d? $about".trim()
            }
            if (!hands.approve(question)) throw refused()
        }
        hands.step(about.ifEmpty { "Tapping ${label.take(60).ifEmpty { "the screen" }}" })
        val long = input.optBoolean("long")
        val worked = if (target != null) service().tap(target.node.source, long) else {
            val (x, y) = point(input, "x", "y")
            service().tapAt(x, y, long)
        }
        return look(call, if (worked) null else "That was no longer there. This is the screen now.")
    }

    private suspend fun type(call: ToolCall, input: JSONObject, hands: Hands, control: AgentControl): ToolResult {
        notOurselves()
        val text = input.getString("text")
        val field = if (input.has("item")) item(input.getInt("item")) else null
        val about = input.optString("about").take(120)
        val enter = input.optBoolean("press_enter")
        val secret = field?.node?.password == true
        if (control == AgentControl.ASK && (secret || enter && (about.isBlank() || input.optBoolean("important") || Caution.needsApproval("", about)))) {
            if (!hands.approve(if (secret) "Type a password here?" else "Send \u201c${text.take(200)}\u201d?")) throw refused()
        }
        hands.step(if (secret) "Typing a password" else "Typing \u201c${text.take(60)}\u201d")
        if (!service().replaceText(field?.node?.source, text)) throw PhoneException("That is not a text field. Tap one first, or give its number.")
        val problem = if (enter) {
            delay(300)
            if (service().pressEnter()) null else "The text is in, but enter didn't work here. Tap the search or send button."
        } else null
        return look(call, problem)
    }

    /** Reads the screen after an action, so that the model doesn't have to ask for it. */
    private suspend fun look(call: ToolCall, note: String?): ToolResult {
        val now = service().settledContent()
        screen = now
        return ToolResult(call, listOfNotNull(note, now.text).joinToString("\n\n"))
    }

    private fun item(number: Int): ScreenItem<AccessibilityNodeInfo> =
        screen?.find(number) ?: throw PhoneException("There is no item $number. Call read_screen first.")

    /** Coordinates refer to the last screenshot, which is smaller than the screen. */
    private fun point(input: JSONObject, x: String, y: String): Pair<Float, Float> {
        val shot = picture ?: throw PhoneException("Take a screenshot first, then give coordinates from it.")
        return input.getDouble(x).toFloat() * shot.scale to input.getDouble(y).toFloat() * shot.scale
    }

    /** OpenVoice's own switches decide what the agent may do, so only the user operates them. */
    private fun notOurselves() {
        val front = service().rootInActiveWindow?.packageName ?: return
        if (front == BuildConfig.APPLICATION_ID) throw PhoneException("OpenVoice itself is in front. Only the user may operate it. Open another app.")
    }

    private fun refused() = PhoneException("The user said no. Don't try another way. Ask what they'd like instead.")

    private fun service(): ScreenControlService = ScreenControlService.instance
        ?: throw PhoneException("Screen control is off. Tell the user to turn it on in OpenVoice's settings.")

    private fun isSimple(command: Command) = when (command) {
        is Command.SetTimer, is Command.SetAlarm, Command.ShowAlarms, is Command.ChangeVolume, is Command.SetVolume, is Command.Flashlight,
        is Command.Media, is Command.PlayMusic, is Command.WebSearch, is Command.Navigate, is Command.OpenSettings, Command.TellBattery -> true
        else -> false
    }

    private companion object {
        class Field(val name: String, val type: String, val about: String, val needed: Boolean = true, val choices: List<String>? = null)

        fun tool(name: String, about: String, vararg fields: Field): ToolSpec {
            val properties = JSONObject()
            for (field in fields) properties.put(
                field.name,
                JSONObject().put("type", field.type).put("description", field.about).apply { field.choices?.let { put("enum", JSONArray(it)) } },
            )
            return ToolSpec(
                name, about,
                JSONObject().put("type", "object").put("properties", properties)
                    .put("required", JSONArray(fields.filter { it.needed }.map { it.name })).put("additionalProperties", false),
            )
        }

        val important = Field(
            "important", "boolean",
            "True when this sends, posts, pays, orders, deletes, installs, changes an account or security setting, or can't easily be undone.",
            needed = false,
        )

        val general = listOf(
            tool("open_app", "Opens an installed app by name. Afterwards you get its screen, if you can control the screen.", Field("name", "string", "The app's name, such as Spotify")),
            tool("list_apps", "Lists the names of all installed apps."),
            tool(
                "phone_command",
                "Runs a built-in phone command, which is faster than doing it on the screen. Write it like these: \"set a timer for 10 minutes\", " +
                    "\"set an alarm for 7:30 am\", \"show alarms\", \"volume up\", \"set volume to 40\", \"mute\", \"turn on the flashlight\", \"pause\", \"next song\", " +
                    "\"play jazz\", \"search the web for pasta recipes\", \"navigate to the airport\", \"bluetooth settings\", \"battery\".",
                Field("command", "string", "One command"),
            ),
            tool(
                "call_or_text", "Sends a text message (SMS) or makes a phone call. The user confirms first unless they allowed full control.",
                Field("who", "string", "A contact's name or a phone number"),
                Field("message", "string", "The text to send. Leave out to call instead.", needed = false),
            ),
            tool("recall", "Searches the notes the user asked OpenVoice to keep, such as facts about them and their preferences.", Field("query", "string", "Words to look for")),
            tool(
                "search_conversation", "Searches everything you and the user ever said to each other, word for word, with dates.",
                Field("query", "string", "A few words that were probably used"),
            ),
            tool("remember", "Saves a lasting fact or preference of the user. Never save passwords or things that only matter now.", Field("fact", "string", "One short sentence from the user's view, such as: my sister is called Ana")),
            tool("read_recipe", "Reads one of your saved recipes.", Field("name", "string", "The recipe's name")),
            tool(
                "save_recipe",
                "Writes down how to do something in an app after you worked it out and it succeeded, so next time is quicker. Saving under an existing name replaces it. " +
                    "Describe the way that worked and the traps, without personal details from this time.",
                Field("name", "string", "Short name, such as whatsapp-send-photo"),
                Field("description", "string", "One sentence on what it is for"),
                Field("steps", "string", "The steps, in Markdown"),
            ),
        )

        val onScreen = listOf(
            tool("read_screen", "Reads the app in front as a numbered list. Numbers are only valid until the next action. Other tools already return the new list."),
            tool("screenshot", "Takes a picture of the screen. Use it for images, maps, games, or when the list is missing something."),
            tool(
                "tap", "Taps an item from the list, or a point in the last screenshot.",
                Field("item", "integer", "The item's number", needed = false),
                Field("x", "number", "Pixels from the left of the last screenshot, when there is no item", needed = false),
                Field("y", "number", "Pixels from the top of the last screenshot", needed = false),
                Field("about", "string", "What this tap does, in a few words the user can read, such as: Opening the chat with Ana"),
                important,
                Field("long", "boolean", "Press and hold", needed = false),
            ),
            tool(
                "type_text", "Replaces the text in a field.",
                Field("text", "string", "The complete text"),
                Field("item", "integer", "The field's number. Leave out for the field being edited.", needed = false),
                Field("press_enter", "boolean", "Press enter afterwards, for example to search", needed = false),
                Field("about", "string", "What this is for, in a few words"),
                important,
            ),
            tool(
                "scroll", "Scrolls to see more in a direction.",
                Field("direction", "string", "Where to look", choices = listOf("down", "up", "left", "right")),
                Field("item", "integer", "Which scrollable area. Leave out for the main one.", needed = false),
            ),
            tool(
                "swipe", "Drags between two points of the last screenshot, for sliders and maps.",
                Field("from_x", "number", "Start"), Field("from_y", "number", "Start"), Field("to_x", "number", "End"), Field("to_y", "number", "End"),
            ),
            tool("press", "Presses a system button.", Field("key", "string", "Which one", choices = listOf("back", "home", "recents", "notifications", "quick_settings"))),
            tool("wait", "Waits for something to load, then reads the screen.", Field("seconds", "integer", "1 to 30")),
        )
    }
}

package io.github.crossbowcraft13.openvoice.agent

import io.github.crossbowcraft13.openvoice.AgentControl
import io.github.crossbowcraft13.openvoice.assistant.Assistant
import io.github.crossbowcraft13.openvoice.command.Command
import io.github.crossbowcraft13.openvoice.command.CommandParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AgentPartsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `recipes survive a restart and stay in their folder`() {
        val place = File(folder.root, "recipes")
        RecipeBook(place).save("WhatsApp: send photo", "Sends a\nphoto", "1. Open the chat\n---\n2. Tap +")
        val again = RecipeBook(place)
        assertEquals(Recipe("whatsapp-send-photo", "Sends a photo", "1. Open the chat\n---\n2. Tap +"), again.recipes.value.single())
        again.save("../../evil", "x", "y")
        assertEquals(setOf("whatsapp-send-photo.md", "evil.md"), place.list()!!.toSet())
        again.delete("whatsapp send photo")
        assertNull(again.find("whatsapp-send-photo"))
        assertThrows(IllegalArgumentException::class.java) { again.save("...", "a", "b") }
    }

    @Test fun `important steps are noticed on the button or in the description`() {
        assertTrue(Caution.needsApproval("com.whatsapp", "Send", "Opening the chat"))
        assertTrue(Caution.needsApproval("com.shop", "", "Paying for the order"))
        assertTrue(Caution.needsApproval("com.google.android.permissioncontroller", "While using the app"))
        assertFalse(Caution.needsApproval("com.whatsapp", "Ana", "Opening the chat with Ana"))
        assertFalse(Caution.needsApproval("com.android.settings", "Network & internet", "Opening network settings"))
    }

    @Test fun `the instructions fit the control the user allows`() {
        val recipe = listOf(Recipe("send-photo", "Sends a photo", "secret steps"))
        assertTrue(Agent.instructions(AgentControl.FULL, true, recipe).contains("send-photo: Sends a photo"))
        assertFalse(Agent.instructions(AgentControl.FULL, true, recipe).contains("secret steps"))
        assertTrue(Agent.instructions(AgentControl.OFF, true, emptyList()).contains("can't see or operate the screen"))
        assertTrue(Agent.instructions(AgentControl.FULL, true, emptyList()).contains("Use research"))
        assertFalse(Agent.instructions(AgentControl.FULL, false, emptyList()).contains("Use research"))
        assertFalse(Agent.instructions(AgentControl.OFF, true, emptyList()).contains("background"))
    }

    private fun goesToAgent(text: String, answers: Boolean = false, control: Boolean = true, research: Boolean = false) =
        Assistant.belongsToAgent(CommandParser.parse(text), answers, control, research)

    @Test fun `web searches are answered instead of opening a browser`() {
        assertTrue(goesToAgent("Search the web for pasta recipes", control = false, research = true))
        assertFalse(goesToAgent("Search the web for pasta recipes"))
        assertFalse(goesToAgent("Set a timer for five minutes", research = true))
    }

    @Test fun `instant commands stay instant`() {
        for (text in listOf("Open Spotify", "Set a timer for five minutes", "Open YouTube and turn the volume down", "Go home", "Scroll down"))
            assertFalse(text, goesToAgent(text))
    }

    @Test fun `tasks inside apps go to the agent`() {
        for (text in listOf("Open YouTube and search for cats", "Open Spotify and play jazz", "What's on my screen?"))
            assertTrue(text, goesToAgent(text))
        assertFalse(goesToAgent("Open YouTube and search for cats", control = false))
    }

    @Test fun `an answer goes to whoever asked`() {
        assertTrue(goesToAgent("Yes", answers = true, control = false))
        assertTrue(goesToAgent("The one on Main Street", answers = true, control = false))
        assertFalse(goesToAgent("Yes"))
        assertFalse(goesToAgent("What time is it", answers = true))
        assertEquals(listOf(Command.Yes), CommandParser.parse("Yes"))
    }
}

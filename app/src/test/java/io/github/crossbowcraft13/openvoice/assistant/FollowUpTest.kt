package io.github.crossbowcraft13.openvoice.assistant

import io.github.crossbowcraft13.openvoice.command.CommandParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowUpTest {
    @Test fun goodbyes() {
        for (text in listOf(
            "No.", "No, thanks.", "Nope, that's all.", "No that\u2019s it for now, thank you.", "I'm good.", "Nothing else.", "Okay, thank you so much!",
            "That will be all.", "Goodbye.", "Not right now", "Thanks, bye!", "Stop listening.", "Never mind.",
        )) assertTrue(text, FollowUp.isGoodbye(text))
        for (text in listOf(
            "Okay.", "Yes.", "", "No, set a timer for five minutes", "Stop the music", "Nothing works on my phone", "Thank Ana for the present",
            "What time is it?", "That's all wrong", "Cancel my alarm", "No, I meant Tuesday",
        )) assertFalse(text, FollowUp.isGoodbye(text))
    }

    @Test fun yesWithoutARequest() {
        for (text in listOf("Yes.", "Yeah, sure.", "Yes, please!", "Okay")) assertTrue(text, FollowUp.isOnlyYes(text))
        for (text in listOf("", "Yes, open YouTube", "Surely not", "No")) assertFalse(text, FollowUp.isOnlyYes(text))
    }

    @Test fun requestsAfterAnAnswer() {
        assertEquals("open YouTube.", FollowUp.request("Yes, open YouTube."))
        assertEquals("turn on the flashlight", FollowUp.request("Yeah please turn on the flashlight"))
        assertEquals("set a timer for five minutes", FollowUp.request("No, just set a timer for five minutes"))
        // The model needs to know that this corrects it.
        assertEquals("No, I meant Tuesday", FollowUp.request("No, I meant Tuesday"))
        assertEquals("What time is it?", FollowUp.request("What time is it?"))
        assertEquals("Surely it rains", FollowUp.request("Surely it rains"))
    }

    @Test fun offersFromAModel() {
        for (text in listOf("Done. Is there anything else I can help with?", "It's sent. Anything else?", "Your alarm is set. How can I help you today?", "What else can I do for you? ")) {
            assertTrue(text, FollowUp.isOffer(text))
        }
        for (text in listOf("Which Ana do you mean?", "Anything else is up to you.", "Should I send it to someone else?")) assertFalse(text, FollowUp.isOffer(text))
    }

    @Test fun pointsBackToWhatWasSaid() {
        for (text in listOf("Open it", "Call her", "Text him I'm on my way", "Play the second one", "Take me to the nearest one", "Open that again")) {
            assertTrue(text, FollowUp.pointsBack(CommandParser.parse(text).single()))
        }
        for (text in listOf("Open Italki", "Call Herbert", "Play Yesterday", "Set a timer for five minutes")) {
            assertFalse(text, FollowUp.pointsBack(CommandParser.parse(text).single()))
        }
        assertTrue(Assistant.belongsToAgent(CommandParser.parse("Open it"), answersAgent = false, controlsScreen = false, canResearch = false))
    }

    @Test fun onlyTasksAreFollowedByAnOffer() {
        for (text in listOf("Set a timer for five minutes", "Open YouTube", "Turn on the flashlight")) assertTrue(text, FollowUp.isTask(CommandParser.parse(text).single()))
        for (text in listOf("What time is it", "Why is the sky blue", "What's 3 times 4")) assertFalse(text, FollowUp.isTask(CommandParser.parse(text).single()))
        assertTrue(FollowUp.endsTalk(CommandParser.parse("Lock the phone").single()))
    }
}

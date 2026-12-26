package io.github.crossbowcraft13.openvoice.assistant

import io.github.crossbowcraft13.openvoice.chat.Line
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityLogTest {
    private val lines = MutableStateFlow<List<Line>>(emptyList())
    private val work = MutableStateFlow<Work?>(null)

    @Test fun listsRequestsAndSteps() = runTest(UnconfinedTestDispatcher()) {
        val log = ActivityLog(lines, work, backgroundScope)
        lines.value = listOf(Line(0, true, "Find a pizza place", at = 100))
        work.value = Work("Opening Maps")
        lines.value += Line(1, false, "Opening Maps…", at = 101)
        work.value = Work("Opening Maps", "Is that right?") // The same step, now with a question.
        work.value = Work("Searching")
        work.value = null
        assertEquals(listOf("Find a pizza place", "Opening Maps", "Searching"), log.entries.value.map { it.text })
        assertEquals(listOf(true, false, false), log.entries.value.map { it.fromUser })
    }

    @Test fun clearsWithTheConversation() = runTest(UnconfinedTestDispatcher()) {
        val log = ActivityLog(lines, work, backgroundScope)
        lines.value = listOf(Line(0, true, "Hello", at = 100))
        lines.value = emptyList()
        assertEquals(emptyList<ActivityLog.Entry>(), log.entries.value)
    }

    @Test fun leavesOutOldLinesAndForgottenOnes() = runTest(UnconfinedTestDispatcher()) {
        lines.value = listOf(Line(0, true, "Said yesterday", at = 100))
        val log = ActivityLog(lines, work, backgroundScope)
        lines.value += Line(1, true, "Remember that my code is 4271", at = 101)
        lines.value += Line(2, true, "Forget my code", at = 102)
        lines.value = lines.value.filter { it.id != 1L }
        assertEquals(listOf("Forget my code"), log.entries.value.map { it.text })
        lines.value = lines.value.filter { it.id != 2L } // The line before it is not a new request.
        assertEquals(emptyList<ActivityLog.Entry>(), log.entries.value)
    }

    @Test fun goesOnAfterTheConversationWasCleared() = runTest(UnconfinedTestDispatcher()) {
        val log = ActivityLog(lines, work, backgroundScope)
        lines.value = listOf(Line(0, true, "One", at = 100), Line(1, true, "Two", at = 101))
        lines.value = emptyList()
        lines.value = listOf(Line(0, true, "Three", at = 102)) // The numbers start again.
        assertEquals(listOf("Three"), log.entries.value.map { it.text })
        lines.value = listOf(Line(0, true, "Four", at = 103)) // Cleared and asked too fast to see the empty chat.
        assertEquals(listOf("Four"), log.entries.value.map { it.text })
    }
}

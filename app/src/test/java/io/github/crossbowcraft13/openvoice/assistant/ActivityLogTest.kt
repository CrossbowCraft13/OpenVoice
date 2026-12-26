package io.github.crossbowcraft13.openvoice.assistant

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
        lines.value = listOf(Line(0, true, "Find a pizza place"))
        work.value = Work("Opening Maps")
        lines.value += Line(1, false, "Opening Maps…")
        work.value = Work("Opening Maps", "Is that right?") // The same step, now with a question.
        work.value = Work("Searching")
        work.value = null
        assertEquals(listOf("Find a pizza place", "Opening Maps", "Searching"), log.entries.value.map { it.text })
        assertEquals(listOf(true, false, false), log.entries.value.map { it.fromUser })
    }

    @Test fun clearsWithTheConversation() = runTest(UnconfinedTestDispatcher()) {
        val log = ActivityLog(lines, work, backgroundScope)
        lines.value = listOf(Line(0, true, "Hello"))
        lines.value = emptyList()
        assertEquals(emptyList<ActivityLog.Entry>(), log.entries.value)
    }
}

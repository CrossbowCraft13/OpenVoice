package io.github.crossbowcraft13.openvoice.assistant

import io.github.crossbowcraft13.openvoice.chat.Line
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalTime

/** What was asked and every step taken for it, for the JARVIS dashboard. Kept in memory only. */
class ActivityLog(lines: Flow<List<Line>>, work: Flow<Work?>, scope: CoroutineScope, now: () -> LocalTime = LocalTime::now) {
    /** For a request, [saidAt] tells which line of the chat it is. The numbers of lines start again when the chat is cleared. */
    data class Entry(val id: Long, val time: LocalTime, val text: String, val fromUser: Boolean, val saidAt: Long? = null)

    private val all = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = all
    private var nextId = 0L

    init {
        fun add(text: String, fromUser: Boolean, saidAt: Long? = null) =
            all.update { (it + Entry(synchronized(this) { nextId++ }, now(), text, fromUser, saidAt)).takeLast(LIMIT) }

        scope.launch {
            // Whatever was said before this started is not today's activity.
            var newest: Line? = null
            var started = false
            lines.map { all -> all.filter { it.fromUser } }.distinctUntilChanged().collect { asked ->
                val last = asked.lastOrNull()
                val before = newest
                when {
                    !started -> newest = last
                    // An empty conversation means that the user cleared it.
                    last == null -> all.value = emptyList()
                    before == null || last.at > before.at -> {
                        // Cleared and asked again before this could see the empty chat.
                        if (before != null && last.id <= before.id) all.value = emptyList()
                        add(last.text, true, last.at)
                        newest = last
                    }
                }
                started = true
                // What the user had OpenVoice forget goes from here too. Lines before the first one are only not loaded.
                val left = asked.mapTo(HashSet()) { it.at }
                val first = asked.firstOrNull()?.at ?: 0
                all.update { entries -> entries.filter { it.saidAt == null || it.saidAt < first || it.saidAt in left } }
            }
        }
        scope.launch {
            work.map { it?.step }.distinctUntilChanged().collect { step -> if (!step.isNullOrBlank()) add(step, false) }
        }
    }

    private companion object {
        const val LIMIT = 60
    }
}

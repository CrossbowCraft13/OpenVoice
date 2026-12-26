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
    data class Entry(val id: Long, val time: LocalTime, val text: String, val fromUser: Boolean, val line: Long? = null)

    private val all = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = all
    private var nextId = 0L

    init {
        fun add(text: String, fromUser: Boolean, line: Long? = null) =
            all.update { (it + Entry(synchronized(this) { nextId++ }, now(), text, fromUser, line)).takeLast(LIMIT) }

        scope.launch {
            // Whatever was said before this started is not today's activity.
            var newest: Long? = null
            lines.map { all -> all.filter { it.fromUser } }.distinctUntilChanged().collect { asked ->
                val last = asked.lastOrNull()
                val before = newest
                newest = maxOf(before ?: -1, last?.id ?: -1)
                when {
                    before == null -> Unit
                    // An empty conversation means that the user cleared it.
                    last == null -> all.value = emptyList()
                    last.id > before -> add(last.text, true, last.id)
                }
                // What the user had OpenVoice forget goes from here too. Lines before the first one are only not loaded.
                val left = asked.mapTo(HashSet()) { it.id }
                val first = asked.firstOrNull()?.id ?: 0
                all.update { entries -> entries.filter { it.line == null || it.line < first || it.line in left } }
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

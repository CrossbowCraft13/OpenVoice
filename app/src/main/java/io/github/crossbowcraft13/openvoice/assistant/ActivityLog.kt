package io.github.crossbowcraft13.openvoice.assistant

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalTime

/** What was asked and every step taken for it, for the JARVIS dashboard. Kept in memory only. */
class ActivityLog(lines: Flow<List<Line>>, work: Flow<Work?>, scope: CoroutineScope, now: () -> LocalTime = LocalTime::now) {
    data class Entry(val id: Long, val time: LocalTime, val text: String, val fromUser: Boolean)

    private val all = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = all
    private var nextId = 0L

    init {
        fun add(text: String, fromUser: Boolean) =
            all.update { (it + Entry(synchronized(this) { nextId++ }, now(), text, fromUser)).takeLast(LIMIT) }

        scope.launch {
            // Whatever was said before this started is not today's activity.
            lines.map { all -> all.lastOrNull { it.fromUser } }.distinctUntilChanged().drop(1).collect { line ->
                // An empty conversation means that the user cleared it.
                if (line == null) all.value = emptyList() else add(line.text, true)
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

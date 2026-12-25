package io.github.crossbowcraft13.openvoice.command

/** Matches what speech recognition heard against real names on the phone. */
object Fuzzy {
    fun normalize(text: String): String =
        text.lowercase().replace("&", " and ").replace(Regex("[^\\p{L}\\p{N} ]"), "").replace(Regex("\\s+"), " ").trim()

    /** 1.0 for the same name, 0.0 for nothing in common. */
    fun score(spoken: String, name: String): Double {
        val a = normalize(spoken)
        val b = normalize(name)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        // "You Tube" and "YouTube" sound the same.
        val joinedA = a.replace(" ", "")
        val joinedB = b.replace(" ", "")
        if (joinedA == joinedB) return 0.99
        val wordsA = a.split(" ")
        val wordsB = b.split(" ")
        // A full word match such as "maps" for "Google Maps" or "John" for "John Smith".
        if (wordsB.containsAll(wordsA)) return 0.9 - 0.02 * (wordsB.size - wordsA.size)
        if (wordsA.containsAll(wordsB) && joinedB.length >= 3) return 0.8
        val whole = similarity(joinedA, joinedB)
        val word = wordsB.filter { it.length > 2 }.maxOfOrNull { similarity(joinedA, it) } ?: 0.0
        return maxOf(whole * 0.95, word * 0.85)
    }

    fun <T> best(spoken: String, options: Iterable<T>, minimum: Double = 0.68, name: (T) -> String): T? =
        options.map { it to score(spoken, name(it)) }.filter { it.second >= minimum }.maxByOrNull { it.second }?.first

    private fun similarity(a: String, b: String): Double {
        val longest = maxOf(a.length, b.length)
        return if (longest == 0) 1.0 else 1.0 - distance(a, b).toDouble() / longest
    }

    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1)
            row[0] = i
            for (j in 1..b.length) {
                val swap = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                row[j] = minOf(previous[j] + 1, row[j - 1] + 1, swap)
            }
            previous = row
        }
        return previous[b.length]
    }
}

package io.github.crossbowcraft13.openvoice.command

/** Turns spoken numbers, durations and clock times into values. */
object Numbers {
    private val units = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    ).withIndex().associate { (i, word) -> word to i }
    private val tens = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
        .withIndex().associate { (i, word) -> word to (i + 2) * 10 }
    private val scales = mapOf("hundred" to 100L, "thousand" to 1_000L, "million" to 1_000_000L)

    private fun isNumberWord(word: String) = word in units || word in tens || word in scales

    /** Replaces number words with digits: "twenty five plus two" becomes "25 plus 2". */
    fun wordsToDigits(text: String): String {
        val out = mutableListOf<String>()
        val words = text.replace(Regex("(?<=[a-zA-Z])-(?=[a-zA-Z])"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
        var i = 0
        while (i < words.size) {
            val word = words[i].lowercase().trimEnd(',', '.', '?', '!')
            if (!isNumberWord(word) || word in scales) {
                // "a hundred" is the one place where "a" is a number.
                if (word == "a" && words.getOrNull(i + 1)?.lowercase() in scales) {
                    out += "1"
                    i++
                    continue
                }
                val scale = scales[word]
                val previous = out.lastOrNull()?.toLongOrNull()
                if (scale != null && previous != null) out[out.lastIndex] = (previous * scale).toString() else out += words[i]
                i++
                continue
            }
            var total = 0L
            var current = 0L
            var last = ""
            while (i < words.size) {
                val raw = words[i].lowercase()
                val w = raw.trimEnd(',', '.', '?', '!')
                val unit = units[w]
                val ten = tens[w]
                val scale = scales[w]
                when {
                    // "four two seven one" is four numbers, "twenty five" is one.
                    unit != null && (last == "" || last == "scale" || (last == "ten" && unit in 1..9)) -> {
                        current += unit
                        last = "unit"
                    }
                    ten != null && (last == "" || last == "scale") -> {
                        current += ten
                        last = "ten"
                    }
                    scale == 100L -> {
                        current *= 100
                        last = "scale"
                    }
                    scale != null -> {
                        total += current * scale
                        current = 0
                        last = "scale"
                    }
                    w == "and" && last == "scale" && words.getOrNull(i + 1)?.lowercase()
                        .let { it in units || it in tens } -> Unit
                    else -> break
                }
                i++
                if (raw != w) break
            }
            out += (total + current).toString()
        }
        return out.joinToString(" ")
    }

    private val durationPart = Regex(
        "(\\d+(?:\\.\\d+)?)\\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)\\b(\\s+and\\s+a\\s+half)?",
    )

    /** "an hour and a half" is 5400. Returns null when there is no duration in [text]. */
    fun parseDuration(text: String): Int? {
        val t = wordsToDigits(text.lowercase())
            .replace(Regex("(\\d+) and a half (hours?|minutes?)"), "$1.5 $2")
            .replace(Regex("half an? (hour|minute)"), "0.5 $1")
            .replace(Regex("quarter of an hour"), "15 minutes")
            .replace(Regex("\\b(an?) (hour|minute|second)"), "1 $2")
            .replace("-", " ")
        var seconds = 0.0
        val parts = durationPart.findAll(t).toList()
        if (parts.isEmpty()) return null
        for (part in parts) {
            val (amount, unit, half) = part.destructured
            val size = when (unit[0]) {
                'h' -> 3600
                'm' -> 60
                else -> 1
            }
            seconds += (amount.toDouble() + if (half.isNotEmpty()) 0.5 else 0.0) * size
        }
        return seconds.toInt().takeIf { it in 1..86_400 }
    }

    /** Understands "7:30 pm", "730", "half past six", "quarter to nine", "noon" and "19:45". */
    fun parseClockTime(text: String): ClockTime? {
        val lower = text.lowercase()
        if (Regex("\\b(noon|midday)\\b").containsMatchIn(lower)) return ClockTime(12, 0)
        if (Regex("\\bmidnight\\b").containsMatchIn(lower)) return ClockTime(0, 0)
        val morning = Regex("\\ba\\.?\\s?m\\b\\.?|(?<=\\d)\\s?a\\.?m\\b|\\bmorning\\b").containsMatchIn(lower)
        val evening = Regex("\\bp\\.?\\s?m\\b\\.?|(?<=\\d)\\s?p\\.?m\\b|\\b(evening|afternoon|tonight|night)\\b").containsMatchIn(lower)
        val t = wordsToDigits(lower.replace("o'clock", " ").replace(Regex("\\boh (?=\\w)"), "0 "))

        var hour: Int
        var minute: Int
        val relative = Regex("(half|quarter|\\d{1,2})(?: minutes?)? (past|after|to|till|before) (\\d{1,2})").find(t)
        val clock = Regex("\\b(\\d{1,2})\\s?[:.]\\s?(\\d{2})(?!\\d)").find(t)
        val spaced = Regex("\\b(\\d{1,2}) (?:0 )?(\\d{1,2})\\b").find(t)
        val compact = Regex("\\b(\\d{1,2})(\\d{2})(?!\\d)").find(t)
        val plain = Regex("\\b(\\d{1,2})(?=\\b|[ap]\\.?m)").find(t)
        when {
            relative != null -> {
                val (amount, side, base) = relative.destructured
                val offset = when (amount) {
                    "half" -> 30
                    "quarter" -> 15
                    else -> amount.toInt()
                }
                hour = base.toInt()
                minute = offset
                if (side in setOf("to", "till", "before")) {
                    hour = if (hour == 1) 12 else hour - 1
                    minute = 60 - offset
                }
            }
            clock != null -> clock.destructured.let { (h, m) -> hour = h.toInt(); minute = m.toInt() }
            spaced != null -> spaced.destructured.let { (h, m) -> hour = h.toInt(); minute = m.toInt() }
            compact != null -> compact.destructured.let { (h, m) -> hour = h.toInt(); minute = m.toInt() }
            plain != null -> {
                hour = plain.groupValues[1].toInt()
                minute = 0
            }
            else -> return null
        }
        if (hour !in 0..23 || minute !in 0..59) return null
        val explicit = morning || evening || hour > 12 || hour == 0
        if (evening && hour < 12) hour += 12
        if (morning && hour == 12) hour = 0
        return ClockTime(hour, minute, explicit)
    }

    fun parsePercent(text: String): Int? {
        val t = wordsToDigits(text.lowercase())
        return when {
            Regex("\\b(max|maximum|full|all the way up)\\b").containsMatchIn(t) -> 100
            Regex("\\b(min|minimum)\\b").containsMatchIn(t) -> 0
            Regex("\\bhalf\\b").containsMatchIn(t) -> 50
            else -> Regex("\\d+").find(t)?.value?.toIntOrNull()?.coerceIn(0, 100)
        }
    }
}

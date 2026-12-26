package io.github.crossbowcraft13.openvoice.speech

import java.text.Normalizer

/** The rules for wake phrases, and taking them back out of what was heard. Pure Kotlin, so it runs in unit tests. */
object WakePhrases {
    const val DEFAULT = "Hey OpenVoice"
    const val MAX_PHRASES = 5
    const val MAX_LETTERS = 30
    private const val MIN_LETTERS = 4
    private const val MAX_WORDS = 5

    /** The phrase as it is kept and shown. */
    fun tidy(input: String): String = input.replace('’', '\'').replace(Regex("[,.!?\"“”\\s]+"), " ").trim()

    /** Why [input] can't be added to [existing], or null when it can. */
    fun problem(input: String, existing: List<String>): String? {
        val phrase = tidy(input)
        val spoken = spoken(phrase)
        val letters = spoken.count { it in 'A'..'Z' }
        return when {
            existing.size >= MAX_PHRASES -> "You can have up to $MAX_PHRASES. Remove one first."
            spoken.any { it.isDigit() } -> "Write numbers as words."
            spoken.any { it !in 'A'..'Z' && it != ' ' && it != '\'' } -> "Use only English letters."
            letters < MIN_LETTERS -> "Use at least $MIN_LETTERS letters. Shorter words are easily missed."
            letters > MAX_LETTERS || spoken.split(' ').size > MAX_WORDS -> "That's too long. Two or three words work best."
            existing.any { squash(it) == squash(phrase) } -> "You already have this one."
            else -> null
        }
    }

    /** The phrase as separate words in capitals without accents, the way the wake model was trained. */
    fun spoken(phrase: String): String = Normalizer.normalize(tidy(phrase), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("(?<=[a-z])(?=[A-Z])"), " ") // "OpenVoice" is said as two words.
        .replace('-', ' ')
        .uppercase(java.util.Locale.ROOT)
        .replace(Regex("\\s+"), " ").trim()

    /**
     * Removes [phrase] from the start of [text]. The recognizer spells it in many ways ("Hey, open
     * boys", "You're rocket"), so this drops the first words that look most like it.
     */
    fun strip(text: String, phrase: String): String {
        val words = text.trim().split(Regex("\\s+"))
        val wanted = squash(phrase)
        val length = spoken(phrase).split(' ').size
        var best = 0
        var bestScore = MIN_LIKENESS
        for (count in 1..minOf(words.size, length + 2)) {
            val heard = squash(words.take(count).joinToString(""))
            var score = 1f - distance(heard, wanted).toFloat() / maxOf(heard.length, wanted.length, 1)
            if (count < words.size && words[count - 1].last() in ",.!?") score += if (count == length) PAUSE_BONUS * 2 else PAUSE_BONUS
            if (score > bestScore) {
                best = count
                bestScore = score
            }
        }
        return words.drop(best).joinToString(" ")
    }

    private fun squash(text: String) = text.lowercase(java.util.Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1)
            row[0] = i
            for (j in 1..b.length) {
                row[j] = minOf(previous[j] + 1, row[j - 1] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            previous = row
        }
        return previous[b.length]
    }

    // Tuned on synthetic voices saying ten phrases followed by commands. A lower limit eats commands
    // when the phrase itself was not written down, a higher one leaves badly heard phrases in.
    private const val MIN_LIKENESS = 0.3f
    private const val PAUSE_BONUS = 0.1f
}

/**
 * Splits phrases into the word pieces the wake model listens for. This is SentencePiece's unigram
 * method: of all ways to cut up the text, take the one whose pieces have the highest total score.
 * wake-pieces.txt holds the pieces and scores from the bpe.model that comes with the wake model.
 */
class WakePieces(lines: Sequence<String>) {
    private val scores = lines.filter { it.isNotBlank() }.associate { it.substringBefore(' ') to it.substringAfter(' ').toFloat() }
    private val longest = scores.keys.maxOf { it.length }

    /** The pieces of [phrase] separated by spaces, or null when it has characters the model doesn't know. */
    fun split(phrase: String): String? {
        val spoken = WakePhrases.spoken(phrase).ifEmpty { return null }
        val text = "▁" + spoken.replace(' ', '▁')
        val total = FloatArray(text.length + 1) { Float.NEGATIVE_INFINITY }.also { it[0] = 0f }
        val from = IntArray(text.length + 1)
        for (end in 1..text.length) {
            for (start in maxOf(0, end - longest) until end) {
                val score = total[start] + (scores[text.substring(start, end)] ?: continue)
                if (score > total[end]) {
                    total[end] = score
                    from[end] = start
                }
            }
        }
        if (total.last() == Float.NEGATIVE_INFINITY) return null
        return generateSequence(text.length) { from[it] }.takeWhile { it > 0 }
            .map { text.substring(from[it], it) }.toList().asReversed().joinToString(" ")
    }

    /**
     * The keyword list for the wake model. Each phrase is labelled with its position in [phrases].
     * Falls back to the default phrase, because an empty list would never wake.
     */
    fun keywords(phrases: List<String>): String =
        phrases.mapIndexedNotNull { i, phrase -> split(phrase)?.let { "$it @$i" } }
            .ifEmpty { listOf(split(WakePhrases.DEFAULT) + " @0") }.joinToString("/")
}

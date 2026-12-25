package io.github.crossbowcraft13.openvoice.skill

import java.time.Clock
import java.util.Locale
import kotlin.random.Random

/**
 * Adds something new to OpenVoice. Skills see what the user said after the built-in
 * commands and before the language model. Register one in [Skills.all].
 */
interface Skill {
    val name: String

    /** Something the user can say, shown in the help text. */
    val example: String

    /** The spoken answer, or null when this skill does not apply. Called off the main thread. */
    suspend fun answer(said: String): String?
}

object Skills {
    val all: List<Skill> = listOf(ChanceSkill(), UnitSkill(), CountdownSkill())
}

/** Coins, dice and random numbers. */
class ChanceSkill(private val random: Random = Random.Default) : Skill {
    override val name = "Chance"
    override val example = "Flip a coin"

    override suspend fun answer(said: String): String? {
        val t = said.lowercase()
        if (Regex("\\b(flip|toss) (a |the )?coin\\b").containsMatchIn(t)) return if (random.nextBoolean()) "Heads." else "Tails."
        if (Regex("\\broll (a |the |some )?(die|dice)\\b").containsMatchIn(t)) return "You rolled a ${random.nextInt(1, 7)}."
        val range = Regex("\\bnumber (?:between|from) (\\d{1,9}) (?:and|to) (\\d{1,9})\\b").find(t) ?: return null
        val (a, b) = range.destructured.let { (x, y) -> x.toInt() to y.toInt() }
        return "${random.nextInt(minOf(a, b), maxOf(a, b) + 1)}."
    }
}

/** Everyday conversions such as "convert 10 miles to kilometers". */
class UnitSkill : Skill {
    override val name = "Units"
    override val example = "Convert 10 miles to kilometers"

    private class Kind(val group: String, val size: Double, val plural: String)

    private val kinds: Map<String, Kind> = buildMap {
        fun add(group: String, size: Double, plural: String, vararg names: String) =
            (names.toList() + plural).forEach { put(it, Kind(group, size, plural)) }
        add("length", 0.001, "millimeters", "mm", "millimeter", "millimetres")
        add("length", 0.01, "centimeters", "cm", "centimeter", "centimetres")
        add("length", 1.0, "meters", "m", "meter", "metres")
        add("length", 1000.0, "kilometers", "km", "kilometer", "kilometres")
        add("length", 0.0254, "inches", "inch")
        add("length", 0.3048, "feet", "ft", "foot")
        add("length", 0.9144, "yards", "yard")
        add("length", 1609.344, "miles", "mile")
        add("mass", 1.0, "grams", "g", "gram")
        add("mass", 1000.0, "kilograms", "kg", "kilogram", "kilos", "kilo")
        add("mass", 28.349523, "ounces", "oz", "ounce")
        add("mass", 453.59237, "pounds", "lb", "lbs", "pound")
        add("volume", 1.0, "milliliters", "ml", "milliliter", "millilitres")
        add("volume", 1000.0, "liters", "l", "liter", "litres")
        add("volume", 236.588, "cups", "cup")
        add("volume", 3785.41, "gallons", "gallon")
        add("volume", 14.7868, "tablespoons", "tablespoon")
        add("volume", 4.92892, "teaspoons", "teaspoon")
        add("temperature", 0.0, "degrees Celsius", "celsius", "c", "centigrade")
        add("temperature", 0.0, "degrees Fahrenheit", "fahrenheit", "f")
    }

    private val pattern = Regex(
        "(?:convert |what's |what is |how much is )?(-?\\d+(?:\\.\\d+)?) ?(?:degrees |°)?([a-z]+) (?:to|in|into) (?:degrees )?([a-z]+)",
    )
    private val reversed = Regex("how many ([a-z]+) (?:are |is )?(?:in|are in|is) (?:an? )?(\\d+(?:\\.\\d+)?)? ?([a-z]+)")

    override suspend fun answer(said: String): String? {
        val t = io.github.crossbowcraft13.openvoice.command.Numbers.wordsToDigits(said.lowercase()).trimEnd('?', '.')
        val (amount, from, to) = pattern.matchEntire(t)?.destructured?.let { (n, a, b) -> Triple(n.toDouble(), a, b) }
            ?: reversed.matchEntire(t)?.destructured?.let { (b, n, a) -> Triple(n.toDoubleOrNull() ?: 1.0, a, b) }
            ?: return null
        val source = kinds[from] ?: return null
        val target = kinds[to] ?: return null
        if (source.group != target.group) return null
        val value = when {
            source.group != "temperature" -> amount * source.size / target.size
            source.plural == target.plural -> amount
            target.plural.endsWith("Celsius") -> (amount - 32) * 5 / 9
            else -> amount * 9 / 5 + 32
        }
        return "${tidy(amount)} ${source.plural} is ${tidy(value)} ${target.plural}."
    }

    private fun tidy(value: Double) = String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
}

/** "How many days until Christmas". */
class CountdownSkill(private val clock: Clock = Clock.systemDefaultZone()) : Skill {
    override val name = "Countdown"
    override val example = "How many days until Christmas"

    private val holidays = mapOf(
        "christmas" to (12 to 25), "new year" to (1 to 1), "halloween" to (10 to 31), "valentine" to (2 to 14),
    )

    override suspend fun answer(said: String): String? {
        val wanted = Regex("how (?:many days|long)(?: is it| are there)? (?:until|till|to) (.+)").find(said.lowercase())
            ?.groupValues?.get(1) ?: return null
        val (month, day) = holidays.entries.firstOrNull { it.key in wanted }?.value ?: return null
        val today = java.time.LocalDate.now(clock)
        val thisYear = java.time.LocalDate.of(today.year, month, day)
        val next = if (thisYear.isBefore(today)) thisYear.plusYears(1) else thisYear
        return when (val days = java.time.temporal.ChronoUnit.DAYS.between(today, next)) {
            0L -> "That's today!"
            1L -> "That's tomorrow."
            else -> "$days days."
        }
    }
}

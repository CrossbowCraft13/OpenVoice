package io.github.crossbowcraft13.openvoice.command

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NumbersTest {
    @Test fun words() {
        assertEquals("25", Numbers.wordsToDigits("twenty five"))
        assertEquals("4 2 7 1", Numbers.wordsToDigits("four two seven one"))
        assertEquals("342 apples", Numbers.wordsToDigits("three hundred and forty two apples"))
        assertEquals("2000", Numbers.wordsToDigits("two thousand"))
        assertEquals("100", Numbers.wordsToDigits("a hundred"))
        assertEquals("5 and 6", Numbers.wordsToDigits("five and six"))
    }

    @Test fun durations() {
        assertEquals(1800, Numbers.parseDuration("half an hour"))
        assertEquals(5400, Numbers.parseDuration("one and a half hours"))
        assertEquals(90, Numbers.parseDuration("a minute and thirty seconds"))
        assertNull(Numbers.parseDuration("a while"))
    }

    @Test fun clockTimes() {
        assertEquals(ClockTime(19, 30), Numbers.parseClockTime("seven thirty pm"))
        assertEquals(ClockTime(8, 45, false), Numbers.parseClockTime("quarter to nine"))
        assertEquals(ClockTime(12, 0), Numbers.parseClockTime("noon"))
        assertEquals(ClockTime(0, 15), Numbers.parseClockTime("12:15 am"))
        assertEquals(ClockTime(19, 45), Numbers.parseClockTime("19:45"))
        assertEquals(ClockTime(7, 5, false), Numbers.parseClockTime("seven oh five"))
        assertEquals(ClockTime(17, 0), Numbers.parseClockTime("5 p.m."))
        assertEquals(ClockTime(17, 0), Numbers.parseClockTime("5pm"))
        assertNull(Numbers.parseClockTime("whenever"))
        assertNull(Numbers.parseClockTime("99"))
    }

    @Test fun calculator() {
        assertEquals("0.333333", Calculator.format(Calculator.evaluate("1 divided by 3")!!.second))
        assertEquals("1200", Calculator.format(Calculator.evaluate("1,000 plus 200")!!.second))
        assertEquals("2.5", Calculator.format(Calculator.evaluate("one point five plus one")!!.second))
        assertNull(Calculator.evaluate("5 divided by 0"))
        assertNull(Calculator.evaluate("the war of 1812"))
    }

    @Test fun fuzzyNames() {
        val apps = listOf("YouTube", "YouTube Music", "Google Maps", "Camera", "WhatsApp", "Spotify", "Phone")
        fun best(said: String) = Fuzzy.best(said, apps) { it }
        assertEquals("YouTube", best("you tube"))
        assertEquals("Google Maps", best("maps"))
        assertEquals("WhatsApp", best("what's app"))
        assertEquals("Spotify", best("spot a fly"))
        assertNull(best("banana"))
        assertTrue(Fuzzy.score("john", "John Smith") > Fuzzy.score("john", "Joan Smith"))
    }
}

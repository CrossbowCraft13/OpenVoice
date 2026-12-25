package io.github.crossbowcraft13.openvoice.skill

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class SkillsTest {
    @Test fun units() = runTest {
        val skill = UnitSkill()
        assertEquals("10 miles is 16.09 kilometers.", skill.answer("Convert 10 miles to kilometers"))
        assertEquals("100 degrees Fahrenheit is 37.78 degrees Celsius.", skill.answer("what's 100 degrees fahrenheit in celsius?"))
        assertEquals("1 pounds is 16 ounces.", skill.answer("how many ounces are in a pound"))
        assertNull(skill.answer("what is 10 miles in kilograms"))
        assertNull(skill.answer("why is the sky blue"))
    }

    @Test fun chance() = runTest {
        val skill = ChanceSkill()
        assertTrue(skill.answer("Flip a coin")!! in setOf("Heads.", "Tails."))
        assertTrue(skill.answer("pick a number between 5 and 7")!!.trimEnd('.').toInt() in 5..7)
        assertNull(skill.answer("what is a coin"))
    }

    @Test fun countdown() = runTest {
        val skill = CountdownSkill(Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC))
        assertEquals("5 days.", skill.answer("How many days until Christmas"))
        assertEquals("12 days.", skill.answer("how long until new year"))
    }
}

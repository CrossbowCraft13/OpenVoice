package io.github.crossbowcraft13.openvoice.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryStoreTest {
    private var disk: ByteArray? = null
    private val vault = object : Vault {
        override fun seal(plain: ByteArray) = plain.reversedArray()
        override fun open(sealed: ByteArray) = sealed.reversedArray()
    }

    private fun store() = MemoryStore({ disk }, { disk = it }, vault)

    @Test fun findsAFactByQuestion() {
        val store = store()
        store.add("my locker code is 4271", 1)
        store.add("Sarah's birthday is on May 3rd", 2)
        assertEquals("my locker code is 4271", store.search("What is my locker code").first().text)
        assertEquals("Sarah's birthday is on May 3rd", store.search("when is Sarah's birthday").first().text)
        assertTrue(store.search("why is the sky blue").isEmpty())
        assertTrue(store.search("what is my name").isEmpty())
    }

    @Test fun newestAnswerWins() {
        val store = store()
        store.add("I parked on level 2", 1)
        store.add("I parked on level 5", 2)
        assertEquals("I parked on level 5", store.search("what level did I park on").first().text)
    }

    @Test fun survivesARestart() {
        store().add("I like tea", 5)
        val again = store()
        assertEquals(listOf("I like tea"), again.memories.value.map { it.text })
        again.delete(again.memories.value.single().id)
        assertTrue(store().memories.value.isEmpty())
    }

    @Test fun damagedFileIsNotFatal() {
        disk = byteArrayOf(1, 2, 3)
        assertTrue(store().memories.value.isEmpty())
    }

    @Test fun speaksInSecondPerson() {
        assertEquals("Your locker code is 4271", MemoryStore.toSecondPerson("my locker code is 4271"))
        assertEquals("You're allergic to nuts", MemoryStore.toSecondPerson("I'm allergic to nuts"))
    }
}

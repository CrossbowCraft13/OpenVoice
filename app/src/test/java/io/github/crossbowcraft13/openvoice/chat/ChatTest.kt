package io.github.crossbowcraft13.openvoice.chat

import io.github.crossbowcraft13.openvoice.memory.Vault
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChatTest {
    @get:Rule val folder = TemporaryFolder()

    private object OpenVault : Vault {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    private object LostKey : Vault {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = error("The key is gone")
    }

    private val place get() = File(folder.root, "chat")
    private fun log(vault: Vault = OpenVault) = ChatLog(place, vault)
    private val start = 1_790_000_000_000

    /** One question and answer per number. */
    private fun ChatLog.talk(numbers: IntRange, extra: String = "") {
        for (i in numbers) {
            add(true, "Question number $i about topic$i? $extra", start + i * 60_000L)
            add(false, "The answer to $i is value${i * 7}. $extra", start + i * 60_000L)
            save()
        }
    }

    private fun ChatMemory.ask(question: String, room: Room = Room.PHONE, locked: Boolean = false, forCloud: Boolean = false, now: Long = start): Recall {
        val turn = log.add(true, question, now, locked)
        return recall(question, turn, room, now, locked, forCloud)
    }

    @Test fun `the conversation survives a restart and older lines load on request`() {
        log().talk(0 until 400)
        val again = log()
        assertEquals(200, again.lines.value.size)
        assertEquals("The answer to 399 is value2793.", again.lines.value.last().text.trim())
        while (again.loadOlder()) Unit
        assertEquals((0L until 800L).toList(), again.lines.value.map { it.id })
        assertEquals(800L, again.add(true, "Next", start))
    }

    @Test fun `nothing readable is written to storage`() {
        log().talk(0 until 3)
        for (file in place.listFiles()!!) assertFalse(file.name, file.readBytes().decodeToString().contains("Question"))
    }

    @Test fun `memory use stays small in a long conversation`() {
        val log = log()
        log.talk(0 until 2_000)
        assertTrue(log.lines.value.size <= 600)
        assertEquals(4_000, log.from(0).count())
        assertEquals(3_999L, log.before(Long.MAX_VALUE).first().id)
    }

    @Test fun `passing lines are shown but not saved`() {
        val log = log()
        log.add(true, "Forget it", start)
        log.add(false, "Forgotten: 4271", start, passing = true)
        log.save()
        assertEquals(2, log.lines.value.size)
        assertEquals(listOf("Forget it"), log().lines.value.map { it.text })
    }

    @Test fun `a lost key starts a new conversation and keeps the old files`() {
        log().talk(0 until 3)
        val new = log(LostKey)
        assertTrue(new.lines.value.isEmpty())
        assertTrue(File(folder.root, "chat-unreadable/lines-000000.bin").exists())
        new.talk(0 until 1)
        assertEquals(2, new.from(0).count())
    }

    @Test fun `clearing removes everything`() {
        val chat = ChatMemory(log())
        chat.log.talk(0 until 200)
        runBlocking { chat.tidy(Room.PHONE) { _, _ -> "A summary." } }
        chat.clear()
        assertEquals(listOf("key.bin"), place.list()!!.toList())
        assertEquals("", ChatMemory(log()).ask("What is topic3?").text())
    }

    @Test fun `what a model gets never outgrows its room`() = runBlocking {
        val chat = ChatMemory(log())
        val long = "word ".repeat(400)
        for (room in listOf(Room(1_100), Room.PHONE, Room.cloud(200_000))) {
            for (i in 0 until 300) {
                chat.log.talk(i..i, if (i % 5 == 0) long else "")
                chat.tidy(room) { _, text -> text.take(5_000) }
            }
            for (forCloud in listOf(true, false)) {
                val size = chat.ask("What was the answer about topic12?", room, forCloud = forCloud).text().length
                assertTrue("$size in $room", size in room.recent / 3..room.recent * 2)
            }
        }
    }

    @Test fun `older parts become summaries and every line is covered once`() = runBlocking {
        val chat = ChatMemory(log())
        val summarized = mutableListOf<String>()
        for (i in 0 until 300) {
            chat.log.talk(i..i)
            chat.tidy(Room.PHONE) { instructions, text ->
                if ("part of a conversation" in instructions) summarized += text
                "Summary ${summarized.size}."
            }
        }
        val recall = ChatMemory(log()).ask("Hello")
        assertTrue(recall.digest, recall.digest.contains("Summary ${summarized.size}."))
        assertEquals("The answer to 299 is value2093.", recall.recent.last().text.trim())
        val seen = summarized.flatMap { Regex("Question number (\\d+)").findAll(it).map { m -> m.groupValues[1].toInt() } } +
            recall.recent.filter { it.fromUser }.map { it.text.split(' ')[2].toInt() }
        assertEquals((0 until 300).toList(), seen)
    }

    @Test fun `the start of what the phone reads stays the same between questions`() = runBlocking {
        val chat = ChatMemory(log())
        var last: Recall? = null
        var same = 0
        for (i in 0 until 200) {
            chat.log.talk(i..i)
            chat.tidy(Room.PHONE) { _, _ -> "A summary." }
            val now = chat.recall("Hello", Long.MAX_VALUE, Room.PHONE, start, locked = false, forCloud = false)
            if (last != null && now.digest == last.digest && now.recent.take(last.recent.size) == last.recent) same++
            last = now
        }
        assertTrue("$same of 199", same > 170)
    }

    @Test fun `an old detail is found again word for word`() {
        val chat = ChatMemory(log())
        chat.log.talk(0 until 50)
        chat.log.add(true, "Sam said the best ramen is at Kintaro on Mill Street", start)
        chat.log.add(false, "Sounds tasty.", start)
        chat.log.talk(50 until 1_500)
        val recall = chat.ask("Where did Sam say the ramen was good?")
        assertTrue(recall.excerpts, recall.excerpts.contains("Kintaro on Mill Street"))
        assertTrue(recall.excerpts, recall.excerpts.contains("Sounds tasty"))
        assertTrue(chat.search("ramen Sam").contains("Kintaro"))
        assertEquals("", chat.ask("Do you like elephants?").excerpts)
    }

    @Test fun `a model that fails does not stop the chat`() = runBlocking {
        val chat = ChatMemory(log())
        chat.log.talk(0 until 200)
        chat.tidy(Room.PHONE) { _, _ -> throw ChatMemory.UnusableException(Exception()) }
        assertTrue(chat.ask("Hello").digest.contains("The user said: Question number"))
        runCatching { chat.tidy(Room.PHONE) { _, _ -> error("No connection") } }
        assertTrue(chat.ask("Hello").recent.isNotEmpty())
    }

    @Test fun `clearing while a summary is written wins`() = runBlocking {
        val chat = ChatMemory(log())
        chat.log.talk(0 until 200)
        chat.tidy(Room.PHONE) { _, _ -> chat.clear(); "Old secrets." }
        assertEquals("", chat.ask("Hello").text())
    }

    @Test fun `someone with a locked phone gets nothing from before`() {
        val chat = ChatMemory(log())
        chat.log.talk(0 until 100)
        assertEquals("", chat.ask("What was the answer about topic12?", locked = true).text())
        val next = chat.ask("And then?", locked = true)
        assertEquals(listOf("What was the answer about topic12?"), next.recent.map { it.text })
        assertEquals("", chat.ask("And then?", locked = true, now = start + 3_600_000).text())
    }

    @Test fun `forgetting reaches the chat and its summaries`() = runBlocking {
        val chat = ChatMemory(log())
        chat.log.add(true, "Remember that my locker code is 4271", start)
        chat.log.add(false, "Okay, I'll remember that.", start)
        chat.log.talk(0 until 200)
        chat.tidy(Room.PHONE) { _, _ -> "They like ramen. The locker code is 4271. They live in Oslo." }
        val turn = chat.log.add(true, "Forget my locker code", start)
        chat.forget("my locker code is 4271", turn)
        chat.log.save()
        val again = ChatMemory(log())
        assertFalse(again.log.from(0).any { "4271" in it.text })
        val digest = again.ask("Hello").digest
        assertFalse(digest, "4271" in digest)
        assertTrue(digest, "They like ramen. They live in Oslo." in digest)
        assertEquals(403, again.log.from(0).count())
    }

    @Test fun `only what gives a fact away is forgotten`() {
        assertTrue(ChatMemory.mentions("Your sister is called Ana.", "my sister is called Ana"))
        assertFalse(ChatMemory.mentions("Call my sister", "my sister is called Ana"))
        assertFalse(ChatMemory.mentions("What is my locker code?", "my locker code is 4271"))
        assertFalse(ChatMemory.mentions("Set a timer", "the"))
    }

    @Test fun `the cloud model hears what happened without it`() {
        val chat = ChatMemory(log())
        val known = chat.log.add(false, "Hi there.", start)
        chat.log.add(true, "Set a timer for five minutes", start)
        chat.log.add(false, "Timer set for 5 minutes.", start)
        chat.log.add(false, "On the screen: private", start, passing = true)
        val turn = chat.log.add(true, "Is that enough for eggs?", start)
        val missed = chat.missed(known, turn, Room.PHONE)
        assertTrue(missed, missed.endsWith("User: Set a timer for five minutes\nOpenVoice: Timer set for 5 minutes."))
        assertFalse(chat.recall("Hm", turn, Room.PHONE, start, locked = false, forCloud = true).text().contains("private"))
    }

    @Test fun `text is shortened at the end of a sentence`() {
        assertEquals("One two three. Four five.", ChatMemory.clip("One two three. Four five. Six seven eight", 30))
        assertEquals("Onetwothre\u2026", ChatMemory.clip("Onetwothreefourfive", 11))
    }

    @Test fun `years of conversation are searched quickly`() {
        val log = log()
        for (i in 0 until 50_000) log.add(i % 2 == 0, "Line $i with an ordinary amount of text about cooking, travel and the weather in town$i", start)
        log.save()
        val chat = ChatMemory(ChatLog(place, OpenVault))
        val began = System.nanoTime()
        assertTrue(chat.ask("What did we say about town1234?").excerpts.contains("town1234"))
        val ms = (System.nanoTime() - began) / 1_000_000
        println("Searched 50,000 lines in $ms ms")
        assertTrue("$ms ms", ms < 5_000)
    }
}

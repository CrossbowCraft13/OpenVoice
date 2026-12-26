package io.github.crossbowcraft13.openvoice.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenContentTest {
    private fun node(
        label: String = "", clickable: Boolean = false, editable: Boolean = false, scrollable: Boolean = false, password: Boolean = false,
        checked: Boolean? = null, kind: String = "", enabled: Boolean = true, vararg children: UiNode<Unit>,
    ) = UiNode(Unit, kind, label, clickable, editable, scrollable, password, enabled, checked, children = children.toList())

    @Test fun `a row is one item with the texts inside it`() {
        val row = node(clickable = true, children = arrayOf(node(children = arrayOf(node("Ana"), node("See you  at 7")))))
        assertEquals("App: chat\n[1] button \"Ana, See you at 7\"", ScreenContent("chat", node(children = arrayOf(row))).text)
    }

    @Test fun `buttons inside a row stay separate`() {
        val row = node(clickable = true, children = arrayOf(node("Ana"), node("Call", clickable = true)))
        assertEquals("App: chat\n[1] button \"Ana\"\n[2] button \"Call\"", ScreenContent("chat", row).text)
    }

    @Test fun `state is shown and passwords are not`() {
        val screen = ScreenContent(
            "app",
            node(
                scrollable = true,
                children = arrayOf(
                    node("Wi-Fi", clickable = true, checked = true, kind = "switch"), node("Next", clickable = true, enabled = false),
                    node("hunter2", editable = true, password = true), node("Welcome"),
                ),
            ),
        )
        assertEquals(
            "App: app\n[1] scrollable area\n[2] switch \"Wi-Fi\" (on)\n[3] button \"Next\" (disabled)\n[4] password field\n[5] text \"Welcome\"",
            screen.text,
        )
        assertEquals("Next", screen.find(3)!!.label)
        assertEquals(null, screen.find(0))
        assertEquals(null, screen.find(6))
    }

    @Test fun `a password inside a row is not read out through the row`() {
        val row = node(clickable = true, children = arrayOf(node("hunter2", password = true), node("Show")))
        assertFalse(ScreenContent("app", row).text.contains("hunter2"))
    }

    @Test fun `very long screens are cut with a note`() {
        val screen = ScreenContent("app", node(children = Array(390) { node("Line $it " + "x".repeat(200)) }))
        assertTrue(screen.text.length < 15_000)
        assertTrue(screen.text.endsWith("more items not shown. Scroll or take a screenshot.)"))
    }
}

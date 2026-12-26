package io.github.crossbowcraft13.openvoice.agent

import io.github.crossbowcraft13.openvoice.actions.PhoneException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class WebPageTest {
    @Test fun `pages become plain text`() {
        val html = "<html><head><style>p{}</style><script>if (a < b) alert('x')</script></head><body><nav>Menu</nav>" +
            "<h1>Opening\n hours</h1><p>Mon&ndash;Fri <b>9&nbsp;am</b> &amp; later &#8364;5</p><table><tr><td>Sat</td><td>10</td></tr></table></body></html>"
        assertEquals("Opening hours\nMon\u2013Fri 9 am & later \u20ac5\nSat | 10 |", WebPage.plain(html))
    }

    @Test fun `only public https addresses are read`() {
        for (address in listOf("http://example.com", "file:///etc/hosts", "https://user:pw@example.com", "https://127.0.0.1/", "https://192.168.1.1/admin", "https://[::1]/"))
            assertThrows(address, PhoneException::class.java) { runBlocking { WebPage.read(address) } }
        for (address in listOf("10.0.0.1", "100.64.0.1", "169.254.169.254", "fd00::1", "fe80::1")) assertTrue(address, WebPage.isPrivate(InetAddress.getByName(address)))
        assertFalse(WebPage.isPrivate(InetAddress.getByName("93.184.216.34")))
    }
}

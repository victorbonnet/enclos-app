package io.github.victorbonnet.enclos

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class TailnetTest {
    private fun ip(text: String) = InetAddress.getByName(text)

    @Test
    fun tailscales_ranges_are_on_the_tailnet_and_nothing_else_is() {
        for (on in listOf("100.64.0.1", "100.101.102.103", "100.127.255.254", "fd7a:115c:a1e0::1", "fd7a:115c:a1e0:ab12::9")) {
            assertTrue(on, onTailnet(ip(on)))
        }
        for (off in listOf(
            "100.63.255.255", "100.128.0.1", "1.1.1.1", "192.168.1.10", "10.0.0.1", "127.0.0.1",
            "fd7a:115c:a1e1::1", "fd00::1", "2606:4700::1111", "::1",
        )) {
            assertFalse(off, onTailnet(ip(off)))
        }
    }

    @Test
    fun a_name_is_resolved_to_its_tailnet_addresses_only() {
        val answers = mapOf(
            "mac.tail1.ts.net" to listOf("100.101.102.103", "fd7a:115c:a1e0::1"),
            "mixed.example" to listOf("203.0.113.7", "100.64.0.9"),
            "funnelled.tail1.ts.net" to listOf("203.0.113.7", "2606:4700::1111"),
        )
        val dns = TailnetDns(object : Dns {
            override fun lookup(hostname: String) = answers.getValue(hostname).map(::ip)
        })
        assertEquals(listOf(ip("100.101.102.103"), ip("fd7a:115c:a1e0::1")), dns.lookup("mac.tail1.ts.net"))
        assertEquals(listOf(ip("100.64.0.9")), dns.lookup("mixed.example"))
        // A host on the internet, whatever its name: no address to connect to.
        val refused = assertThrows(UnknownHostException::class.java) { dns.lookup("funnelled.tail1.ts.net") }
        assertEquals(OFF_TAILNET, refused.message)
    }

    @Test
    fun an_address_written_in_digits_is_checked_without_a_lookup() {
        assertTrue(isLiteral("100.64.0.1"))
        assertTrue(isLiteral("1.2"))
        assertFalse(isLiteral("mac.tail1.ts.net"))
        assertFalse(isLiteral("100.64.0.1a"))
        assertTrue(literalOnTailnet("100.64.0.1"))
        assertFalse(literalOnTailnet("203.0.113.7"))
        assertTrue(isLiteral("fd7a:115c:a1e0::1"))
        assertTrue(literalOnTailnet("fd7a:115c:a1e0::1"))
        assertFalse(literalOnTailnet("fd7a:115c:a1e1::1"))
        assertFalse(literalOnTailnet("::1"))
        assertFalse(isLiteral("mac.tail1.ts.net"))
        assertFalse(isLiteral("fe80::1%wlan0"))
        assertFalse(literalOnTailnet("fe80::1%wlan0"))
        // Forms a resolver may read as another address are not tailnet ones.
        for (odd in listOf("1.2", "100.64.1", "100.64.0.256", "100.64.0.0001", "1684275201", "100.64.0.1.")) {
            assertFalse(odd, literalOnTailnet(odd))
        }
    }
}

package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.EOFException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class ConnectionProblemTest {
    @get:Rule val compose = createComposeRule()

    @Test fun each_failure_is_told_as_what_to_do_about_it() {
        fun of(e: Throwable, refused: Boolean = false) = connectionProblem(e, refused)
        assertEquals(ConnectionProblem.Tailscale, of(UnknownHostException("Unable to resolve host \"mac.example.ts.net\"")))
        assertEquals(ConnectionProblem.Tailscale, of(UnknownHostException(OFF_TAILNET)))
        for (e in listOf(ConnectException("refused"), SocketTimeoutException("timeout"), EOFException(), ProtocolException("Expected HTTP 101 response but was '502 Bad Gateway'"))) {
            assertEquals("$e", ConnectionProblem.NotAnswering, of(e))
        }
        assertEquals("ended as the phone signed in", ConnectionProblem.NotPaired, of(EOFException(), refused = true))
        assertEquals("the phone's own network is no refusal", ConnectionProblem.NotAnswering, of(SocketTimeoutException(), refused = true))
        assertNull("a wrong certificate keeps its own words", of(SSLHandshakeException("untrusted")))
        assertNull(of(IllegalStateException("x")))
    }

    @Test fun a_literal_address_off_the_tailnet_is_told_to_turn_on_tailscale() {
        var reason: String? = null
        val connection = BridgeConnection(
            "https://192.0.2.10:8443", ByteArray(32), { error("no socket") }, { error("unused") },
            {}, {}, { reason = it },
        )
        connection.open()
        assertEquals(OFF_TAILNET, reason)
        assertEquals(ConnectionProblem.Tailscale, connection.problem)

        val ended = HostLink.Ended(reason!!, connection.problem)
        compose.setContent {
            EnclosTheme(dark = false) { HostLinkStatus(ended) }
        }
        compose.onNodeWithText("Turn on Tailscale").assertIsDisplayed()
        compose.onNodeWithText(ConnectionProblem.Tailscale.help).assertIsDisplayed()
        compose.onNodeWithText("Show details").performClick()
        compose.onNodeWithText(OFF_TAILNET).assertIsDisplayed()
    }

    @Test fun the_reason_is_kept_through_a_retry_and_its_detail_stays_available() {
        val ended = HostLink.Ended("Failed to connect to /100.64.0.1:443", ConnectionProblem.NotAnswering)
        for (link in listOf(ended, ended.reopening(), ended.reopening().reopening())) {
            assertEquals("Host not answering", link.shown())
            assertEquals("Failed to connect to /100.64.0.1:443", link.detail)
        }
        assertNull(HostLink.Connected("person").problem)
        assertEquals("closed by the bridge", HostLink.Ended("closed by the bridge").shown())
    }

    @Test fun the_inbox_names_what_the_person_can_do_when_it_is_one_thing() {
        fun lost(name: String, problem: ConnectionProblem?) = InboxHost(name, connected = false, current = false, lostAt = 0, problem = problem)
        fun text(vararg hosts: InboxHost) = inboxStatus(hosts.toList(), 0)!!.text
        assertEquals(true, text(lost("mac", ConnectionProblem.Tailscale), lost("pi", ConnectionProblem.Tailscale)).endsWith(" · Turn on Tailscale"))
        assertEquals(false, text(lost("mac", ConnectionProblem.Tailscale), lost("pi", null)).contains("Tailscale"))
        assertEquals("unreachable says it already", false, text(lost("mac", ConnectionProblem.NotAnswering)).contains("not answering"))
    }

    @Test fun a_hosts_screen_shows_the_networks_words_only_when_asked() {
        compose.setContent {
            EnclosTheme(dark = false) { HostLinkStatus(HostLink.Ended("Failed to connect to /100.64.0.1:443", ConnectionProblem.NotAnswering)) }
        }
        compose.onNodeWithText("Host not answering").assertIsDisplayed()
        compose.onNodeWithText("Failed to connect", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Show details").performClick()
        compose.onNodeWithText("Failed to connect", substring = true).assertIsDisplayed()
    }
}

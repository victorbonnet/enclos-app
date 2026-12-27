package io.github.victorbonnet.enclos

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.victorbonnet.enclos.ui.TextLink
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette
import java.io.EOFException
import java.io.IOException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** Why a host is not connected, as something the person can act on; what the network said stays beside it, as its details. */
enum class ConnectionProblem(val title: String, val help: String) {
    Tailscale(
        "Turn on Tailscale",
        "This phone cannot find the host on your tailnet. Check that Tailscale is on, and that the phone is online.",
    ),
    NotAnswering(
        "Host not answering",
        "It may be off, asleep or offline, or enclos app serve is not running there. Check too that Tailscale is connected on this phone.",
    ),

    /** The bridge says nothing to a device it does not know, so this is likely, never certain. */
    NotPaired(
        "This phone may no longer be paired",
        "The host ended the connection as this phone signed in. If it goes on, forget this host here and pair again.",
    ),
}

/** The problem behind a connection that failed with [error]; null when only its own words tell. */
internal fun connectionProblem(error: Throwable, refused: Boolean): ConnectionProblem? = when (error) {
    is EOFException -> if (refused) ConnectionProblem.NotPaired else ConnectionProblem.NotAnswering
    // Not found by name, or found off the tailnet ([TailnetDns]).
    is UnknownHostException -> ConnectionProblem.Tailscale
    // It answers, with a certificate that is not its own.
    is SSLHandshakeException, is SSLPeerUnverifiedException -> null
    is IOException -> ConnectionProblem.NotAnswering
    else -> null
}

/** [link]'s state on a host's screens: what is wrong and what to do, then the network's own words once asked for. */
@Composable
internal fun HostLinkStatus(link: HostLink?, modifier: Modifier = Modifier) {
    val problem = link.problem
    var details by remember(link.shown()) { mutableStateOf(false) }
    Column(modifier) {
        Text(link.shown(), style = Type.small, color = if (problem == null) palette.textMuted else palette.text)
        if (problem != null) {
            Text(problem.help, style = Type.small, color = palette.textMuted)
            TextLink(if (details) "Hide details" else "Show details") { details = !details }
            if (details) Text(link.detail.orEmpty(), style = Type.code, color = palette.textMuted)
        }
    }
}

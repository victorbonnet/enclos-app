package io.github.victorbonnet.enclos

import okhttp3.Dns
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

/** Why a connection is not tried: the bridge's name leads somewhere other than the tailnet. */
internal const val OFF_TAILNET =
    "its address is not on your tailnet. Check that Tailscale is on; a host reached from the internet is not paired with or connected to"

/**
 * Whether [address] is one Tailscale gives a node: `100.64.0.0/10` or
 * `fd7a:115c:a1e0::/48`. A bridge is reached at such an address only (enclos
 * ADR 0042): a name that resolves elsewhere, as a host on the internet or a
 * funnelled one does, is not a bridge the app talks to (ADR 0016).
 */
internal fun onTailnet(address: InetAddress): Boolean {
    val b = address.address.map { it.toInt() and 0xff }
    return when (address) {
        is Inet4Address -> b[0] == 100 && b[1] in 64..127
        is Inet6Address -> b.take(6) == listOf(0xfd, 0x7a, 0x11, 0x5c, 0xa1, 0xe0)
        else -> false
    }
}

/**
 * Whether [host] is a numeric address. OkHttp connects to numeric hosts
 * without asking [TailnetDns], so the connection checks it itself.
 */
internal fun isLiteral(host: String): Boolean =
    host.isNotEmpty() && (host.all { it in '0'..'9' || it == '.' } ||
        (':' in host && host.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }))

/** Whether the numeric [host] is on the tailnet; malformed addresses fail closed. */
internal fun literalOnTailnet(host: String): Boolean {
    if (':' in host) {
        if (!isLiteral(host)) return false
        val address = try { InetAddress.getByName(host) } catch (_: Exception) { return false }
        return address is Inet6Address && onTailnet(address)
    }
    if (host.isEmpty() || host.any { it !in '0'..'9' && it != '.' }) return false
    val parts = host.split('.').map { it.toIntOrNull()?.takeIf { n -> it.length <= 3 && n in 0..255 } }
    if (parts.size != 4 || parts.any { it == null }) return false
    return onTailnet(InetAddress.getByAddress(parts.map { it!!.toByte() }.toByteArray()))
}

/**
 * Resolves a bridge's name and keeps the addresses on the tailnet, so no
 * connection, a pairing's included, goes anywhere else. With none left it
 * fails as an unknown host does, saying why ([OFF_TAILNET]).
 */
internal class TailnetDns(private val system: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        system.lookup(hostname).filter(::onTailnet).ifEmpty { throw UnknownHostException(OFF_TAILNET) }
}

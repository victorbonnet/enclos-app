package io.github.victorbonnet.enclos

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.util.Log

/** How long a host has to say anything once asked, before its connection is taken for dead. */
internal const val ALIVE_WITHIN = 5_000L

/**
 * Tells, only between [start] and [stop], that the phone's default network became another one: Wi-Fi
 * to mobile data, a network after none, Tailscale turned on. It asks for nothing and wakes nothing.
 */
internal class DefaultNetwork(context: Context, private val handler: Handler, private val changed: () -> Unit) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var last: Network? = null
    private var watching = false
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = available(network)
        override fun onLost(network: Network) = lost(network)
    }

    fun start() {
        if (watching || connectivity == null) return
        // Android says the current network at once: that is no change.
        last = connectivity.activeNetwork
        try {
            connectivity.registerDefaultNetworkCallback(callback, handler)
            watching = true
        } catch (e: RuntimeException) {
            // Refused by the system (too many callbacks): the retries go on by their own delays.
            Log.w("enclos", "the network is not watched: ${e.javaClass.simpleName}")
        }
    }

    fun stop() {
        if (!watching) return
        watching = false
        connectivity?.unregisterNetworkCallback(callback)
    }

    internal fun available(network: Network) {
        // One already queued when the watch stopped says nothing more.
        if (!watching || network == last) return
        last = network
        changed()
    }

    internal fun lost(network: Network) {
        if (network == last) last = null
    }
}

/**
 * Whether an open connection still leads to its host. The phone can freeze the app, or change
 * networks, without the socket failing: it then looks open until a ping goes unanswered, up to a
 * minute later. [check] asks the host something and, when nothing at all came within
 * [ALIVE_WITHIN], says it is [dead].
 */
internal class Liveness<C : Any>(
    /** The host's authenticated connection. */
    private val connection: (String) -> C?,
    /** How many messages came over it. */
    private val heard: (C) -> Long,
    private val ask: (C) -> Boolean,
    /** Large files or a voice conversation are under way: an answer may be late, and cutting it off would cost them. */
    private val busy: (String) -> Boolean,
    private val later: (Long, () -> Unit) -> Unit,
    private val dead: (String) -> Unit,
) {
    private val checking = mutableMapOf<String, C>()

    fun check(host: String) {
        val open = connection(host) ?: return
        if (busy(host) || checking[host] === open) return
        val before = heard(open)
        if (!ask(open)) return dead(host)
        checking[host] = open
        later(ALIVE_WITHIN) {
            if (checking[host] === open) checking.remove(host)
            if (connection(host) === open && heard(open) == before && !busy(host)) dead(host)
        }
    }
}

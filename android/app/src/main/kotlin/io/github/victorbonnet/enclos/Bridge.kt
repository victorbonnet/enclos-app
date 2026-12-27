package io.github.victorbonnet.enclos

import io.github.victorbonnet.enclos.core.DeviceHandshake
import io.github.victorbonnet.enclos.core.DeviceSession
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The most a message may hold before it is sealed: one Noise transport
 * message (65,535 bytes) less its 16-byte tag (docs/protocol.md, Handshake).
 */
const val MAX_PLAINTEXT = 65_519

/** A message as it is sealed: its JSON and a line break. */
private fun line(message: JSONObject) = (message.toString() + "\n").toByteArray(Charsets.UTF_8)

/** Whether [message] fits in one Noise message, the most that goes at once. */
fun fits(message: JSONObject): Boolean = line(message).size <= MAX_PLAINTEXT

/** A protocol message: `v`, a new `id`, its `type`, then [fields]; a list becomes a JSON array. */
fun message(type: String, vararg fields: Pair<String, Any?>): JSONObject {
    val o = JSONObject().put("v", 1).put("id", UUID.randomUUID().toString()).put("type", type)
    fields.forEach { (k, v) -> if (v != null) o.put(k, if (v is List<*>) JSONArray(v) else v) }
    return o
}

internal const val HELD_TASK_ATTACHMENTS = "held_task_attachments.v1"

/**
 * What this device declares in each connection's `auth`; the bridge keeps it for that connection
 * only. [HELD_TASK_DECISIONS] opts this phone into quiet held decisions (enclos ADR 0080): its
 * host then sends it the generic `held_decision_reminder` preview ([Push.preview]) in place of an
 * immediate alert for a snapshot source's held decision. An older bridge ignores the name.
 * [PAUSE_CAPABILITY] and [PAUSE_SUBSET_CAPABILITY] let it pause and resume one sandbox.
 */
internal val DEVICE_CAPABILITIES = listOf(
    NATIVE_APPROVAL_SCOPES, TASK_EVENTS, HELD_TASK_DECISIONS, PAUSE_CAPABILITY, PAUSE_SUBSET_CAPABILITY,
    HELD_TASK_ATTACHMENTS,
)

/** The fields of the device's `auth`: its id, its signature of the handshake, and [DEVICE_CAPABILITIES]. */
internal fun authFields(device: String, signature: String): Array<Pair<String, Any?>> =
    arrayOf("device" to device, "sig" to signature, "capabilities" to DEVICE_CAPABILITIES)

/**
 * One connection to a host's bridge (docs/protocol.md, The device leg): a
 * WebSocket over the tailnet, the Noise handshake, then [first] (`auth` or
 * `pair.request`, built from the session's handshake hash), then JSON
 * messages, each sealed in a Noise transport message. [onClosed] is called
 * once, with why the connection ended, whichever side ended it: a frame
 * that does not decrypt or a `v` the app does not speak ends it, a message
 * that is not JSON or of an unknown `type` does not ([inbound]).
 */
class BridgeConnection(
    private val url: String,
    private val bridgeKey: ByteArray,
    /** The device's Noise private key, asked for on the connection's thread (unwrapping it is slow). */
    private val noisePrivate: () -> ByteArray,
    private val first: (DeviceSession) -> JSONObject,
    private val onMessage: (JSONObject) -> Unit,
    /** A message that decrypted but that the app cannot read (not JSON, no `v` or `type`), answered `bad_message`; the connection goes on. */
    private val onUnreadable: (Unreadable) -> Unit,
    private val onClosed: (String) -> Unit,
) {
    /** Serial upload lane for this connection; backpressure cannot occupy another host's lane. */
    internal val fileUpload = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)

    @Volatile private var socket: WebSocket? = null
    private var handshake: DeviceHandshake? = null
    /** Set once [first] is sealed and queued: only then may [send] seal anything. */
    @Volatile private var session: DeviceSession? = null
    private val ended = AtomicBoolean(false)
    /** How many sealed messages came: that one came shows the bridge is still there. */
    @Volatile internal var heard = 0L
        private set
    /** What the person can do about how it ended, when known: set before [onClosed] says why. */
    @Volatile internal var problem: ConnectionProblem? = null
        private set
    /** Signed in, and not a word since: how a bridge ends the connection of a device it does not know. */
    private val refused: Boolean get() = session != null && heard == 0L

    private fun end(why: String) {
        if (ended.compareAndSet(false, true)) onClosed(why)
    }

    /** Dispatch a decrypted frame, returning the reason to close on a version mismatch. */
    internal fun receivePlain(plain: String): String? {
        when (val next = inbound(plain)) {
            is Inbound.Use -> onMessage(next.message)
            is Inbound.Skip -> {
                next.answer?.let(::send)
                next.unreadable?.let(onUnreadable)
            }
            is Inbound.End -> {
                next.answer?.let(::send)
                return next.why
            }
        }
        return null
    }

    fun open() {
        // An address OkHttp cannot build a request from ends the connection,
        // as any failure does, rather than the app.
        val request = try {
            Request.Builder().url(url.replaceFirst("https://", "wss://") + "/").build()
        } catch (e: IllegalArgumentException) {
            end("not an address to connect to: $url")
            return
        }
        // An address in digits is connected to as written, with no lookup
        // for [TailnetDns] to check.
        if (isLiteral(request.url.host) && !literalOnTailnet(request.url.host)) {
            problem = ConnectionProblem.Tailscale
            end(OFF_TAILNET)
            return
        }
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
                try {
                    val h = DeviceHandshake(noisePrivate(), bridgeKey)
                    handshake = h
                    webSocket.send(h.hello().toByteString())
                } catch (e: Exception) {
                    fail(webSocket, "handshake: ${e.message}")
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                try {
                    val s = session
                    if (s == null) {
                        val opened = handshake!!.finish(bytes.toByteArray())
                        // The first message takes the session's first nonce:
                        // it is sealed and queued before any other send can
                        // see the session.
                        synchronized(this@BridgeConnection) {
                            webSocket.send(opened.encrypt(line(first(opened))).toByteString())
                            session = opened
                        }
                    } else {
                        // Counted on the socket's own thread alone.
                        heard += 1
                        // A bad or unknown message is answered, and the
                        // connection goes on; another `v` ends it
                        // (docs/protocol.md, Messages).
                        receivePlain(String(s.decrypt(bytes.toByteArray()), Charsets.UTF_8))?.let { fail(webSocket, it) }
                    }
                } catch (e: Exception) {
                    // A handshake or a frame that does not decrypt ends the connection.
                    fail(webSocket, "the bridge sent what the app cannot read: ${e.message}")
                }
            }

            // The bridge ends the connection: answer its close, and say why
            // now rather than when the ping next fails.
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (!ended.get() && refused) problem = ConnectionProblem.NotPaired
                end(reason.ifEmpty { "closed by the bridge" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!ended.get()) problem = connectionProblem(t, refused)
                end(t.message ?: "the connection failed")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                end(reason.ifEmpty { "closed" })
            }
        })
    }

    private fun fail(webSocket: WebSocket, why: String) {
        webSocket.close(1002, null)
        end(why)
    }

    /**
     * Sends [message], sealed; nothing before the handshake is done, nor a
     * message larger than one Noise message ([fits]). Whether it went.
     * Sealing and queueing are one step, so messages go in nonce order.
     */
    @Synchronized
    fun send(message: JSONObject): Boolean {
        val s = session ?: return false
        val plain = line(message)
        if (plain.size > MAX_PLAINTEXT) return false
        val sealed = try {
            s.encrypt(plain)
        } catch (e: Exception) {
            return false
        }
        return socket?.send(sealed.toByteString()) ?: false
    }

    /** OkHttp send is enqueue-only. Pace uploads before sealing so no nonce is skipped. */
    fun sendPaced(frame: JSONObject, alive: () -> Unit = {}): Boolean {
        alive()
        if (Thread.currentThread().isInterrupted) { close("File send interrupted"); return false }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (!ended.get() && (socket?.queueSize() ?: return false) > 128_000) {
            alive()
            if (System.nanoTime() > deadline) { close("Sending files timed out"); return false }
            try { Thread.sleep(10) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                close("File send interrupted")
                return false
            }
        }
        return synchronized(this) {
            alive()
            !Thread.currentThread().isInterrupted && !ended.get() && send(frame)
        }
    }

    /** Ends the connection from the app's side, saying [why]. */
    fun close(why: String = "closed") {
        socket?.close(1000, null)
        end(why)
    }

    companion object {
        // To the tailnet only, and straight to it: a proxy would resolve
        // the bridge's name itself, past [TailnetDns], and redirects are
        // disabled so a 3xx upgrade response fails the handshake instead of
        // following another target.
        internal val client = OkHttpClient.Builder()
            .dns(TailnetDns())
            .proxy(java.net.Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()

        /** Builds the HTTP client and its TLS setup, slow the first time: off the main thread, before connecting. */
        fun prepare() {
            client.dispatcher
        }
    }
}

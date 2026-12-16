package io.github.victorbonnet.enclos

import okhttp3.Dns
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class BridgeClientTest {
    @Test
    fun bridge_client_disables_redirects_and_keeps_tailnet_dns_proxy_and_ping_interval() {
        val client = BridgeConnection.client
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertTrue(client.dns is TailnetDns)
        assertEquals(Proxy.NO_PROXY, client.proxy)
        assertEquals(30_000, client.pingIntervalMillis)
    }

    @Test
    fun persisted_off_tailnet_literals_are_refused_before_a_socket_is_opened() {
        for (address in listOf("[::1]", "127.0.0.1", "192.168.1.10", "203.0.113.7")) {
            val stored = Host(
                name = "old-host", url = "https://$address:8443", bridgeKey = ByteArray(32),
                deviceId = "device", noiseKeyWrapped = byteArrayOf(1), keyAlias = "alias", pushKeyWrapped = byteArrayOf(2),
            )
            val (restored, migrated) = decodeHosts(encodeHosts(listOf(stored))) { error("not migrating") }
            assertFalse(migrated)
            assertEquals(stored.url, restored.single().url)
            var reason: String? = null
            BridgeConnection(restored.single().url, restored.single().bridgeKey, { error("no socket") }, { error("unused") }, {}, {}, { reason = it }).open()
            assertEquals(address, OFF_TAILNET, reason)
        }
    }

    @Test
    fun bridge_client_fails_handshake_on_3xx_without_following_redirect() {
        val loopback = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, loopback).use { origin ->
            ServerSocket(0, 1, loopback).use { target ->
                val targetHit = AtomicBoolean(false)
                val targetThread = Thread {
                    try {
                        target.accept().use {
                            targetHit.set(true)
                        }
                    } catch (_: SocketException) {
                        // Expected when target socket closes at the end of the test.
                    }
                }.apply { isDaemon = true; start() }

                val originThread = Thread {
                    origin.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val response =
                            "HTTP/1.1 302 Found\r\n" +
                                "Location: http://127.0.0.1:${target.localPort}/\r\n" +
                                "Content-Length: 0\r\n" +
                                "Connection: close\r\n\r\n"
                        socket.getOutputStream().write(response.toByteArray(Charsets.US_ASCII))
                        socket.getOutputStream().flush()
                    }
                }.apply { isDaemon = true; start() }

                val opened = AtomicBoolean(false)
                val failure = AtomicReference<Pair<Throwable, Int?>?>(null)
                val done = CountDownLatch(1)

                // Derive from the production client so redirect and proxy settings come directly from it;
                // override only DNS so the local loopback test socket is reachable.
                val testClient = BridgeConnection.client.newBuilder()
                    .dns(Dns.SYSTEM)
                    .build()

                val request = Request.Builder()
                    .url("ws://127.0.0.1:${origin.localPort}/")
                    .build()

                testClient.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        opened.set(true)
                        webSocket.close(1000, null)
                        done.countDown()
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        failure.set(t to response?.code)
                        done.countDown()
                    }
                })

                assertTrue("Timed out waiting for WebSocket handshake failure", done.await(5, TimeUnit.SECONDS))
                originThread.join(1_000)
                target.close()
                targetThread.join(1_000)

                assertFalse("3xx response must not open a WebSocket", opened.get())
                val result = failure.get()
                assertNotNull("Expected handshake failure callback", result)
                assertTrue("Expected ProtocolException from upgrade check, got ${result!!.first}", result.first is ProtocolException)
                assertEquals(302, result.second)
                assertFalse("Redirect target must not be contacted", targetHit.get())
            }
        }
    }
}

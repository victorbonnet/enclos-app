package io.github.victorbonnet.enclos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class DecisionRetryFixtureTest {
    private data class Step(
        val expected: String,
        val device: String,
        val data: Map<String, String>,
        val plaintext: String,
    )

    private fun fixture(): JSONObject = JSONObject(
        checkNotNull(javaClass.getResourceAsStream("/push/decision_retry.json"))
            .bufferedReader().use { it.readText() },
    )

    private fun steps(root: JSONObject): List<Step> {
        val pushes = root.getJSONArray("pushes")
        return (0 until pushes.length()).map { i ->
            val row = pushes.getJSONObject(i)
            val jsonData = row.getJSONObject("data")
            val data = jsonData.keys().asSequence().associateWith { key -> jsonData.getString(key) }
            Step(row.getString("app"), row.getString("device"), data, row.getString("opened"))
        }
    }

    private fun host(name: String, keyByte: Byte) = Host(
        name = name,
        url = "https://$name.example.ts.net",
        bridgeKey = byteArrayOf(1),
        deviceId = name,
        noiseKeyWrapped = byteArrayOf(2),
        keyAlias = "synthetic-$name",
        pushKeyWrapped = byteArrayOf(keyByte),
    )

    private val decode: (String) -> ByteArray = { Base64.getUrlDecoder().decode(it) }
    private val unwrap: (ByteArray) -> ByteArray = { wrapped -> ByteArray(32) { wrapped.single() } }
    private val open: (ByteArray, String, Long, ByteArray) -> ByteArray? =
        { key, host, seq, sealed ->
            // This local-only callback validates fixture key/host/seq binding and returns the
            // bridge-recorded opened plaintext; it is not cryptographic decryption.
            val root = fixture()
            val keys = root.getJSONObject("push_keys")
            val known = steps(root).firstOrNull { step ->
                decode(step.data.getValue("preview")).contentEquals(sealed) &&
                    step.data.getValue("host") == host &&
                    step.data.getValue("seq").toLong() == seq &&
                    key.contentEquals(ByteArray(32) { keys.getInt(step.device).toByte() })
            }
            known?.plaintext?.toByteArray()
        }

    @Test
    fun bridge_retry_fixture_runs_through_real_push_decision_with_fixture_opened_previews() {
        val root = fixture()
        val all = steps(root)
        assertEquals(6, all.size)
        assertEquals("undelivered", all[0].expected) // FCM 503 took none of it.
        assertEquals("shown", all[1].expected)
        assertEquals("shown", all[2].expected)
        assertEquals("dropped", all[3].expected)
        assertEquals("unopened", all[4].expected)
        assertEquals("undelivered", all[5].expected)

        val pairedApp = root.getString("app")
        val hostName = root.getString("host")
        val keys = root.getJSONObject("push_keys")
        val hosts = listOf(host(hostName, keys.getInt(pairedApp).toByte()))
        val lastShown = mutableMapOf<String, Long>()
        val outcomes = mutableListOf<String>()

        // The failed attempt and second 503 have no client delivery; run delivered pushes in bridge order.
        for (step in all.filter { it.expected != "undelivered" }) {
            val decision = Push.decide(
                step.data,
                hosts,
                decode,
                unwrap,
                open,
                { host, conversation -> lastShown[Push.shownKey(host, conversation)] },
            )
            val observed = when (decision) {
                is PushDecision.Show -> {
                    val preview = decision.preview
                    lastShown[Push.shownKey(preview.host, preview.conversation)] = preview.seq
                    assertEquals(step.plaintext, String(open(unwrap(hosts.single().pushKeyWrapped), hostName,
                        step.data.getValue("seq").toLong(), decode(step.data.getValue("preview")))!!))
                    "shown"
                }
                is PushDecision.Drop -> when {
                    decision.why == null -> "dropped"
                    decision.why == "a push no paired host opens" -> "unopened"
                    decision.why.startsWith("a push the app cannot read (version ") -> "unreadable"
                    else -> error("unexpected drop reason: ${decision.why}")
                }
            }
            outcomes += observed
            assertEquals(step.expected, observed)
        }
        assertEquals(listOf("shown", "shown", "dropped", "unopened"), outcomes)

        // The d-2 item must be unreadable by the app paired as d-1; the fixture also records
        // bridge-side current-question and unpaired-recipient suppression controls.
        val otherDevice = all[4]
        assertEquals("d-2", otherDevice.device)
        assertEquals(
            listOf(
                "the second question again: it was settled before its retry",
                "a question for a device no longer paired",
            ),
            (0 until root.getJSONArray("not_pushed").length()).map { root.getJSONArray("not_pushed").getString(it) },
        )
        val d2 = host("d-2", keys.getInt("d-2").toByte())
        val recipientDecision = Push.decide(
            otherDevice.data, listOf(d2), decode, unwrap, open, { _, _ -> null },
        )
        assertTrue(recipientDecision is PushDecision.Show)
    }
}

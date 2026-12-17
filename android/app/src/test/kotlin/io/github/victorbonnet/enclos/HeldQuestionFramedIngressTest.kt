package io.github.victorbonnet.enclos

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import kotlin.random.Random

/**
 * A held question with images, received as the bridge's frames on a connection the production
 * [AppModel] opened itself ([AppModel.connect], its socket and session replaced by [FakeBridge]):
 * each frame goes through [BridgeConnection.receivePlain] (the inbound parse and dispatch that
 * follow decryption), the connection's own `onMessage`, and AppModel's dispatch, with no direct
 * call into AppModel's receiver and no seeded card or file state. The Needs you sheet then shows
 * the held-question gallery: one image arrives in several `attachment.data` parts and is usable,
 * the other is refused with an `error` naming its `attachment.get` and shows as unavailable while
 * the choices still answer. Frames follow enclos `docs/protocol.md` (held ask files, Errors): IDs
 * carry the bridge's `held-` prefix, parts are at most 45,000 bytes of unpadded base64url, and the
 * refusal is the bridge's `not_allowed` with its own message.
 *
 * Synthetic app-side coverage only: no producer upload, real bridge, Noise decryption, push,
 * phone, emulator or TalkBack is involved, and bytes are decoded with the JVM's base64url decoder
 * in place of the core library's.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class HeldQuestionFramedIngressTest {
    @get:Rule val compose = createComposeRule()

    private val host = "studio"
    private val agent = "studio/lead"
    private val task = "t_review"
    private val conversation = "home.studio.lead"
    private val overview = "held-3f6c1d2e-8b4a-4c1e-9a57-0d2b6e4f9a10"
    private val detail = "held-9b2e7c41-5d3f-4a8e-b6c2-71e0f4a93d58"
    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var model: AppModel
    private lateinit var bridge: FakeBridge

    @Before fun start() {
        File(app.cacheDir, "attachments").deleteRecursively()
        model = fixtureModel()
        model.decodeAttachmentBytes = Base64.getUrlDecoder()::decode
        model.paired.add(fixtureHost(host))
        model.connect(fixtureHost(host)) { bridge = FakeBridge(it) }
    }

    @After fun end() {
        model.endFixture()
        File(app.cacheDir, "attachments").deleteRecursively()
    }

    /** [type] as the bridge sends it, through the connection's inbound path, then the main thread. */
    private fun deliver(type: String, vararg fields: Pair<String, Any?>) {
        assertNull("the connection goes on", bridge.connection.receivePlain(message(type, *fields).toString()))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun receiveQuestion(images: List<Pair<String, ByteArray>>) {
        deliver("authenticated", "person" to "fixture-person",
            "capabilities" to JSONArray(listOf(HELD_TASK_ANSWER, "open_items", HELD_TASK_ATTACHMENTS)))
        val attachments = JSONArray()
        for ((id, bytes) in images) {
            attachments.put(JSONObject().put("id", id).put("name", name(id)).put("mime", "image/png").put("size", bytes.size))
        }
        val card = JSONObject("""
            {
              "title": "Review update",
              "reason": "Waiting for a decision",
              "since": 1763000000,
              "resume": "",
              "resumable": false,
              "state": "held",
              "revision": 1,
              "ask": {
                "decision": "Approve the layout?",
                "blocked": "The release needs a decision.",
                "choices": ["Approve", "Request changes"],
                "recommended": 0
              }
            }
        """.trimIndent()).put("agent", agent).put("conversation", conversation).put("task", task)
        card.getJSONObject("ask").put("attachments", attachments)
        deliver("held_task", "held_task" to card)
        val row = OpenItem(host, task, "held_task", agent, conversation, "Review update", 1763000000,
            expired = false, version = "held:1")
        deliver("open_items", "revision" to 1, "reset" to true, "complete" to true, "items" to JSONArray().put(row.json()))
        deliver("synced")
        model.flushSaving()
        val ask = checkNotNull(model.heldTasks.cards[HeldTaskKey(host, agent, task)]?.ask) { "the framed card was not kept" }
        assertEquals(images.map { it.first }, ask.attachments.map { it.id })
        // What a tap on the Needs you row opens.
        model.focusedRequest = model.attentionItems().single()
        compose.setContent {
            EnclosTheme(dark = false) {
                Box(Modifier.fillMaxSize()) {
                    NeedsYouSheet(model, openChat = {}, openApproval = {})
                }
            }
        }
        compose.onNodeWithText("Approve the layout?").assertExists()
    }

    private fun name(id: String) = if (id == overview) "overview.png" else "detail.png"

    /** A PNG larger than one part: opaque noise does not compress below 45,000 bytes. */
    private fun largePng(): ByteArray {
        val width = 160
        val height = 120
        val random = Random(240)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.setPixels(IntArray(width * height) { 0xFF000000.toInt() or random.nextInt(0x1000000) }, 0, width, 0, 0, width, height)
            val output = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            output.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun requests(id: String) = bridge.ofType("attachment.get").filter { it.getString("attachment") == id }

    /** The [count]th `attachment.get` for [id] the app sent over the connection. */
    private fun request(id: String, count: Int): JSONObject {
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            requests(id).size >= count
        }
        assertEquals("one request per part", count, requests(id).size)
        return requests(id)[count - 1]
    }

    /** Answers each `attachment.get` for [id] with the bridge's next part; how many parts went. */
    private fun serve(id: String, bytes: ByteArray): Int {
        var parts = 0
        var offset = 0
        while (offset < bytes.size) {
            val asked = request(id, parts + 1)
            assertEquals(offset.toLong(), asked.getLong("offset"))
            val end = minOf(offset + PART, bytes.size)
            val data = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.copyOfRange(offset, end))
            assertTrue("a part is at most 60,000 characters", data.length <= 60_000)
            deliver("attachment.data", "attachment" to id, "offset" to offset.toLong(), "size" to bytes.size.toLong(), "data" to data)
            parts++
            offset = end
        }
        val key = AttachmentKey(host, id)
        settle { model.files[key] is FileState.Ready || model.files[key] is FileState.Failed }
        assertArrayEquals(bytes, (model.files[key] as FileState.Ready).file.readBytes())
        return parts
    }

    @Test fun framed_question_shows_a_parted_image_and_a_refused_one_as_unavailable() {
        val first = largePng()
        assertTrue("the image needs more than one part", first.size > PART)
        receiveQuestion(listOf(overview to first, detail to largePng()))

        assertTrue("several parts", serve(overview, first) >= 2)
        val image = hasContentDescription("overview.png")
        compose.waitUntil(5_000) { compose.onAllNodes(image).fetchSemanticsNodes().isNotEmpty() }
        val shown = compose.onNode(image).performScrollTo().assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("Image 1 of 2").assertIsDisplayed()
        shown.performClick()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        compose.onNode(image).assertIsDisplayed()

        shown.performTouchInput { swipeLeft() }
        compose.onNodeWithText("Image 2 of 2").assertIsDisplayed()
        val asked = request(detail, 1)
        assertEquals(0L, asked.getLong("offset"))
        val refusal = "the attachment's file is gone"
        deliver("error", "of" to asked.getString("id"), "code" to "not_allowed", "message" to refusal)
        assertEquals(FileState.Failed(refusal), model.files[AttachmentKey(host, detail)])
        compose.onNodeWithText("Attachment unavailable").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Image 2 of 2").assertIsDisplayed()
        compose.onNodeWithContentDescription("detail.png").assertDoesNotExist()
        compose.onNodeWithContentDescription("Retry detail.png").assertIsEnabled()
        assertNull("an error about an asked file is not the bridge's own word", model.said[host])

        // Attachment availability does not change the answer rules (docs/spec.md, Question attachments).
        compose.onNodeWithText("Approve").performScrollTo().assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Request changes").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        val answer = bridge.ofType("held_task.answer").single()
        assertEquals(task, answer.getString("task"))
        assertEquals(agent, answer.getString("agent"))
        assertEquals(1L, answer.getLong("revision"))
        assertEquals("choice", answer.getJSONObject("answer").getString("kind"))
        assertEquals(1, answer.getJSONObject("answer").getInt("index"))
        compose.runOnIdle { assertEquals("not asked again unprompted", 1, requests(detail).size) }
    }

    private companion object {
        /** The most bytes one `attachment.data` carries (enclos docs/protocol.md). */
        const val PART = 45_000
    }
}

package io.github.victorbonnet.enclos

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class HeldQuestionIngressTest {
    @get:Rule val compose = createComposeRule()

    private val host = "studio"
    private val agent = "studio/lead"
    private val task = "t_review"
    private val conversation = "home.studio.lead"
    private val bridge = FakeBridge()
    private lateinit var model: AppModel

    @After fun close() {
        if (::model.isInitialized) model.endFixture()
    }

    private fun showQuestion(vararg images: Pair<String, ByteArray>) {
        model = fixtureModel()
        model.decodeAttachmentBytes = Base64.getUrlDecoder()::decode
        model.paired.add(fixtureHost(host))
        bridge.attach(model, host, files = false)
        val capabilities = JSONArray(listOf(HELD_TASK_ANSWER, "open_items", HELD_TASK_ATTACHMENTS))
        model.receive(host, message("authenticated", "person" to "fixture-person", "capabilities" to capabilities))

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
        val attachments = JSONArray()
        for ((id, bytes) in images) {
            attachments.put(JSONObject().put("id", id).put("mime", "image/png")
                .put("name", "${id.removePrefix("held-")}.png").put("size", bytes.size))
        }
        card.getJSONObject("ask").put("attachments", attachments)
        model.receive(host, message("held_task", "held_task" to card))
        val row = OpenItem(host, task, "held_task", agent, conversation, "Review update", 1763000000,
            expired = false, version = "held:1")
        model.receive(host, message("open_items", "revision" to 1, "reset" to true,
            "complete" to true, "items" to JSONArray().put(row.json())))
        model.receive(host, message("synced"))
        model.flushSaving()
        val ask = checkNotNull(model.heldTasks.cards[HeldTaskKey(host, agent, task)]?.ask)
        assertEquals(images.map { it.first }, ask.attachments.map { it.id })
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

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(color)
            val output = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            output.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun requestFor(id: String): JSONObject {
        val requests = { bridge.ofType("attachment.get").filter { it.getString("attachment") == id } }
        compose.waitUntil(5_000) { requests().isNotEmpty() }
        return requests().single().also { assertEquals(0L, it.getLong("offset")) }
    }

    private fun receiveImage(id: String, bytes: ByteArray): SemanticsNodeInteraction {
        val request = requestFor(id)
        model.receive(host, message("attachment.data", "attachment" to request.getString("attachment"),
            "offset" to request.getLong("offset"), "size" to bytes.size,
            "data" to Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)))
        val key = AttachmentKey(host, id)
        settle { model.files[key] is FileState.Ready }
        assertArrayEquals(bytes, (model.files[key] as FileState.Ready).file.readBytes())
        val image = hasContentDescription("${id.removePrefix("held-")}.png")
        compose.waitUntil(5_000) { compose.onAllNodes(image).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(image).performScrollTo().assertIsDisplayed().assertHasClickAction()
    }

    @Test fun received_question_keeps_image_order_through_a_failed_fetch() {
        val first = png(Color.RED)
        val last = png(Color.BLUE)
        showQuestion("held-overview" to first, "held-detail" to first, "held-final" to last)

        val overview = receiveImage("held-overview", first)
        compose.onNodeWithText("Image 1 of 3").assertIsDisplayed()
        overview.performTouchInput { swipeLeft() }
        compose.onNodeWithText("Image 2 of 3").assertIsDisplayed()

        val failure = "Attachment not found"
        model.receive(host, message("error", "of" to requestFor("held-detail").getString("id"),
            "code" to "not_found", "message" to failure))
        assertEquals(FileState.Failed(failure), model.files[AttachmentKey(host, "held-detail")])
        compose.onNodeWithText("Attachment unavailable").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Image 2 of 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("Retry detail.png").assertIsEnabled()
        compose.onNodeWithText("Attachment unavailable").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Image 3 of 3").assertIsDisplayed()

        val finalImage = receiveImage("held-final", last)
        compose.onNodeWithText("Image 3 of 3").assertIsDisplayed()
        finalImage.performClick()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("final.png").assertIsDisplayed()
        compose.onNodeWithText("Approve").performScrollTo().assertIsDisplayed().assertIsEnabled()
        assertRequestChangesCanBeSent()
        compose.runOnIdle {
            assertEquals(listOf("held-overview", "held-detail", "held-final"),
                bridge.ofType("attachment.get").map { it.getString("attachment") })
        }
    }

    @Test fun received_question_without_attachments_can_send_an_ordinary_choice() {
        showQuestion()
        compose.onNodeWithText("Image ", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Attachment unavailable").assertDoesNotExist()
        compose.onNodeWithText("Approve").performScrollTo().assertIsDisplayed().assertIsEnabled()
        assertRequestChangesCanBeSent()
        assertTrue(bridge.ofType("attachment.get").isEmpty())
    }

    private fun assertRequestChangesCanBeSent() {
        compose.onNodeWithText("Request changes").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        val answer = bridge.ofType("held_task.answer").single()
        assertEquals(task, answer.getString("task"))
        assertEquals(agent, answer.getString("agent"))
        assertEquals(1L, answer.getLong("revision"))
        assertEquals("choice", answer.getJSONObject("answer").getString("kind"))
        assertEquals(1, answer.getJSONObject("answer").getInt("index"))
    }
}

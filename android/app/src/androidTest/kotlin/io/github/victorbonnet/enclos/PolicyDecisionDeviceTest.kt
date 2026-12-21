package io.github.victorbonnet.enclos

import android.app.Activity
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.victorbonnet.enclos.core.DeviceSession
import io.github.victorbonnet.enclos.core.NoHandle
import io.github.victorbonnet.enclos.ui.EnclosTheme
import okhttp3.WebSocket
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Real screen, Confirm, model and serialization. Synthetic link state, prompt and in-memory socket only. */
@RunWith(AndroidJUnit4::class)
class PolicyDecisionDeviceTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: Activity
    private lateinit var model: AppModel
    private lateinit var request: PolicyRequest
    private val approve get() = if (request.restart) "Approve & restart" else "Approve"
    private val prompts = mutableListOf<String>()
    private var answer: ((Boolean, String?) -> Unit)? = null
    private val frames = mutableListOf<JSONObject>()

    // Same transport boundary as the JVM FakeBridge. Never open a connection or construct a native session.
    private fun attach(model: AppModel) {
        val connection = BridgeConnection("https://example.invalid", ByteArray(32),
            { error("unexpected key request") }, { error("unexpected handshake") }, {}, {}, {})
        val socket = object : WebSocket {
            override fun request() = error("unexpected request")
            override fun queueSize() = 0L
            override fun send(text: String) = error("unexpected text frame")
            override fun send(bytes: ByteString): Boolean {
                frames += JSONObject(bytes.utf8())
                return true
            }
            override fun close(code: Int, reason: String?) = true
            override fun cancel() {}
        }
        val session = object : DeviceSession(NoHandle) {
            override fun encrypt(plaintext: ByteArray) = plaintext
        }
        fun install(name: String, value: Any) =
            BridgeConnection::class.java.getDeclaredField(name).apply { isAccessible = true }.set(connection, value)
        install("socket", socket)
        install("session", session)
        model.privateField<MutableMap<String, BridgeConnection>>("connections")[request.host] = connection
        model.links[request.host] = HostLink.Connected("fixture")
        model.approvalsFresh[request.host] = true
        model.approvals[request.key] = request
    }

    private fun scenario(font: Float = 1f, restart: Boolean = false, exercise: () -> Unit) {
        request = probeRequest(long = !restart, state = "pending").copy(
            agent = if (restart) "lab/worker" else "", conversation = null, restart = restart, revision = "reviewed-1")
        val prompt = PolicyPrompt(true) { title, done ->
            check(answer == null)
            prompts += title
            answer = done
        }
        AgentsWorkingCountSimulatedModelTest().withIsolatedScreen(::attach, { app ->
            val activity = LocalActivity.current as ComponentActivity
            val context = remember(activity) { PolicyTestContext(activity, prompt) }
            CompositionLocalProvider(LocalContext provides context, LocalDensity provides Density(LocalDensity.current.density, font)) {
                EnclosTheme(dark = false) {
                    BoxWithConstraints(Modifier.fillMaxWidth().height(if (restart) 479.dp else 800.dp)) {
                        if (restart) assertTrue("Expected compact height, got $maxHeight", maxHeight < 480.dp)
                        PolicyRequestScreen(app, request.key, back = {}, openChat = {}, insets = WindowInsets(bottom = 48.dp))
                    }
                }
            }
        }) { host, app ->
            activity = host
            model = app
            awaitText("Pending · connected and freshly synced")
            inspect {
                assertTrue(hasText(if (restart) "Restart consequence" else "Agent unknown · lab sandbox · test-host"))
                assertTrue(range().maxValue() > 0f)
                assertFalse(enabled(approve))
                assertTrue(enabled("Deny"))
            }
            exercise()
        }
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        runner.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) +
            if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    // Exclude the layout's unplaced measuring copy. Read every observation on the UI thread.
    private fun SemanticsNode.placed(): List<SemanticsNode> = listOf(this) + children.filter { it.layoutInfo.isPlaced }.flatMap { it.placed() }
    private fun SemanticsNode.hasText(label: String) = placed().any { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
    }
    private fun SemanticsNode.control(label: String) = placed().single { it.config.contains(SemanticsActions.OnClick) && it.hasText(label) }
    private fun SemanticsNode.enabled(label: String) = !control(label).config.contains(SemanticsProperties.Disabled)
    private fun SemanticsNode.page() = placed().single { it.config.getOrNull(SemanticsProperties.TestTag) == PolicyRequestTags.PAGE }
    private fun SemanticsNode.range() = page().config[SemanticsProperties.VerticalScrollAxisRange]
    private fun <T> inspect(block: SemanticsNode.() -> T) = main {
        roots(activity.window.decorView).single().semanticsOwner.unmergedRootSemanticsNode.block()
    }

    private fun await(stage: String, observed: SemanticsNode.() -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            runner.waitForIdleSync()
            if (inspect(observed)) return
            SystemClock.sleep(16)
        } while (SystemClock.uptimeMillis() < deadline)
        fail("Timed out waiting for $stage")
    }

    private fun awaitText(text: String) = await(text) { hasText(text) }

    private fun scroll(amount: Float) {
        val target = inspect {
            val end = (range().value() + amount).coerceIn(0f, range().maxValue())
            assertTrue(page().config[SemanticsActions.ScrollBy].action!!.invoke(0f, amount))
            end
        }
        await("scroll to $target") { kotlin.math.abs(range().value() - target) <= 1f }
    }

    private fun review() {
        if (inspect { range().value() > 0f }) scroll(-1_000_000f)
        repeat(100) {
            if (inspect { range().value() == range().maxValue() }) {
                await("reviewed $approve") { enabled(approve) }
                return
            }
            scroll(inspect { page().boundsInRoot.height / 3 })
        }
        fail("Did not reach end of request")
    }

    private fun start(label: String) = inspect {
        val button = control(label)
        assertTrue(enabled(label))
        assertTrue(button.boundsInRoot.height > 0)
        val before = prompts.size
        assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
        assertEquals(before + 1, prompts.size)
        assertEquals(if (label == "Deny") "Deny the request" else "Approve the request", prompts.last())
        assertNotNull(answer)
        assertUnsent()
    }

    private fun assertUnsent() {
        assertTrue(frames.isEmpty())
        assertTrue(model.pendingApprovalActions.isEmpty())
    }

    private fun respond(accept: Boolean) = main {
        val callback = checkNotNull(answer)
        answer = null
        callback(accept, if (accept) null else "cancelled")
        Log.i("PolicyDecisionTest", "prompt=${prompts.last()} accepted=$accept frames=$frames")
    }

    private fun send(label: String = approve) {
        start(label)
        respond(true)
        main {
            val frame = frames.single()
            val id = frame.getString("id")
            assertEquals(id, UUID.fromString(id).toString())
            assertEquals(setOf("v", "id", "type", "request", "revision", "approve"), frame.keys().asSequence().toSet())
            assertEquals(1, frame.get("v"))
            assertEquals("approval.decide", frame.get("type"))
            assertEquals(request.id, frame.get("request"))
            assertEquals(request.revision, frame.get("revision"))
            assertEquals(label != "Deny", frame.get("approve"))
            val action = if (label == "Deny") PolicyRequestAction.Deny else PolicyRequestAction.Approve
            assertEquals(mapOf(request.key to PendingPolicyRequestAction(id, action)), model.pendingApprovalActions.toMap())
        }
        awaitText("Saving decision")
    }

    @Test fun proxy_normal() = scenario { review(); send() }
    @Test fun proxy_large() = scenario(font = 1.3f) { review(); send() }
    @Test fun compact_restart() = scenario(restart = true) { review(); send() }

    @Test fun deny_cancel_then_accept() = scenario {
        review()
        start("Deny")
        respond(false)
        awaitText("Nothing was sent. cancelled")
        main { assertUnsent() }
        scroll(1_000_000f)
        send("Deny")
        assertEquals(listOf("Deny the request", "Deny the request"), prompts)
    }

    @Test fun skipped_content() = scenario {
        inspect { assertTrue(range().maxValue() > page().boundsInRoot.height) }
        scroll(1_000_000f)
        inspect {
            assertEquals(range().maxValue(), range().value(), 0f)
            assertTrue(control(approve).boundsInRoot.height > 0)
            assertFalse("after skipping details", enabled(approve))
            control(approve).config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
            assertTrue(enabled("Deny"))
            assertTrue(prompts.isEmpty())
            assertUnsent()
        }
    }

    @Test fun changed_consent() = scenario {
        review()
        main {
            request = request.copy(reason = "Changed consent reason", revision = "reviewed-2")
            model.approvals[request.key] = request
        }
        awaitText("Changed consent reason")
        inspect {
            assertEquals(0f, range().value(), 0f)
            assertFalse("after changed consent", enabled(approve))
            assertTrue(prompts.isEmpty())
            assertUnsent()
        }
        review()
        send()
    }

    @Test fun offline_reconnect_requires_fresh_review() = scenario {
        review()
        start(approve)
        main { model.links[request.host] = HostLink.Ended("fixture offline") }
        awaitText("Offline · cached details may be stale")
        scroll(-1_000_000f)
        scroll(1_000_000f)
        respond(true) // The model must recheck the link even with a socket and fresh flag still present.
        inspect {
            assertFalse(hasText(approve) || hasText("Deny"))
            assertUnsent()
        }
        main {
            model.approvalsFresh[request.host] = false
            model.links[request.host] = HostLink.Connected("fixture")
        }
        awaitText("Waiting for a fresh sync · cached details may be stale")
        inspect {
            assertFalse(hasText(approve) || hasText("Deny"))
            assertUnsent()
        }
        main { model.approvalsFresh[request.host] = true }
        awaitText("Pending · connected and freshly synced")
        inspect {
            assertFalse("after reconnect", enabled(approve))
            assertUnsent()
        }
        review()
        send()
    }
}

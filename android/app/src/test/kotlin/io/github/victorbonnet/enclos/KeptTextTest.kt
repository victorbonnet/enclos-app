package io.github.victorbonnet.enclos

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Unsent text across the app's end (docs/adr/0021), through [AppModel], its private preferences and
 * its SQLite cache on Robolectric: a second model stands for the app started again. A real process
 * death is not exercised here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class KeptTextTest {
    private val host = "mac"
    private val chat = Conversation(host, "lab/main", "c-1")
    private val home = Conversation(host, "lab/main", "home.lab.main", home = true)
    private val question = QuestionInfo(host, "q-1", "Choose", listOf("One", "Two"), false, chat.id, chat.agent, QuestionState.Pending, 0)
    private val card = HeldTask(
        host = host, agent = "lab/main", conversation = home.id, task = "t_1", title = "Write the report",
        reason = "Gave up", since = 1_763_000_000, resume = "", stateWire = "held", revision = 3,
    )

    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()
    private fun entries() = context.getSharedPreferences("unsent-text", Context.MODE_PRIVATE).all.keys

    private fun start(): AppModel {
        // Paired before the model reads its hosts.
        context.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit().putString("hosts", encodeHosts(listOf(fixtureHost(host)))).commit()
        return fixtureModel()
    }

    /** Runs [use] on a model whose cache holds the two conversations. */
    private fun first(use: (AppModel) -> Unit) {
        val model = start()
        try {
            listOf(chat, home).forEach { c -> model.conversations.add(c); model.field<Store>("store").conversation(c) }
            use(model)
            model.flushSaving()
        } finally { model.endFixture() }
    }

    private fun again(use: (AppModel) -> Unit) {
        val model = start()
        try { use(model); model.flushSaving() } finally { model.endFixture() }
    }

    @Test fun a_draft_comes_back_in_its_conversation_and_goes_once_sent_and_confirmed() {
        first { it.outgoing.write(chat.id, "half a thou") }
        again { model ->
            assertEquals("half a thou", model.unsent[chat.id])
            assertNull(model.outgoing.notSent[chat.id])
            model.outgoing.send(chat.id, host, "half a thou") { "m1" }
            model.flushSaving()
            assertEquals("still kept until it is confirmed", 1, entries().size)
            model.outgoing.shown(chat.id, "half a thou", host)
            model.flushSaving()
            assertTrue(entries().isEmpty())
        }
        again { assertNull(it.unsent[chat.id]) }
    }

    @Test fun leaving_before_first_echo_keeps_the_send() = firstEcho(AppModel::left)

    @Test fun disposing_new_chat_before_first_echo_keeps_the_send() = firstEcho(AppModel::dropDraft)

    private fun firstEcho(leave: (AppModel, String) -> Unit) {
        val agent = Agent(host, chat.agent, "hermes", emptyList())
        var id = ""
        var pending = ""
        first { model ->
            val empty = model.newConversation(agent)
            leave(model, empty)
            assertFalse(model.conversations.any { it.id == empty })
            FakeBridge().attach(model, host)
            id = model.newConversation(agent)
            val draft = model.conversations.single { it.id == id }
            model.outgoing.write(id, "first")
            assertNull(model.send(draft, "first"))
            leave(model, id)
            assertTrue(model.outgoing.waiting(id))
            assertTrue(model.listed(draft))
            model.outgoing.ended(host, "disconnected")
            leave(model, id)
            assertEquals("first", model.unsent[id])
            assertTrue(model.conversations.contains(draft))
            pending = model.newConversation(agent)
            assertNull(model.send(model.conversations.single { it.id == pending }, "second"))
            leave(model, pending)
        }
        again { model ->
            val bridge = FakeBridge()
            bridge.attach(model, host)
            assertEquals("second", model.unsent[pending])
            assertTrue(model.outgoing.notSent[pending].orEmpty().contains("app closed"))
            model.outgoing.shown(pending, "second", host)
            assertNull(model.outgoing.kept(pending))
            assertEquals("first", model.unsent[id])
            assertEquals(MAY_NOT_HAVE_ARRIVED, model.outgoing.notSent[id])
            assertTrue(model.listed(model.conversations.single { it.id == id }))
            model.outgoing.shown(id, "first", host)
            assertNull(model.outgoing.kept(id))
            assertTrue(bridge.ofType("message.send").isEmpty())
            assertTrue(bridge.ofType("conversation.new").isEmpty())
        }
        assertTrue(entries().isEmpty())
    }

    @Test fun sending_an_unchanged_question_makes_it_the_persons_text() {
        first { model ->
            val out = model.outgoing
            out.prefill(chat.id, "Why?")
            assertNull(out.kept(chat.id))
            model.left(chat.id)
            assertNull(model.unsent[chat.id])

            out.prefill(chat.id, "Why?")
            FakeBridge().attach(model, host)
            assertNull(model.send(chat, "Why?"))
            out.ended(host, "disconnected")
            model.left(chat.id)
            assertEquals("Why?", out.kept(chat.id)?.text)
            assertEquals(MAY_NOT_HAVE_ARRIVED, out.notSent[chat.id])
        }
        again { model ->
            val bridge = FakeBridge()
            bridge.attach(model, host)
            assertEquals("Why?", model.unsent[chat.id])
            assertEquals(MAY_NOT_HAVE_ARRIVED, model.outgoing.notSent[chat.id])
            model.outgoing.shown(chat.id, "Why?", host)
            assertNull(model.unsent[chat.id])
            assertNull(model.outgoing.notSent[chat.id])
            assertTrue(bridge.ofType("message.send").isEmpty())
        }
        assertTrue(entries().isEmpty())
    }

    @Test fun queued_marker_commits_before_transport() = queuedSend(true)

    @Test fun failed_marker_commit_prevents_transport() = queuedSend(false)

    private fun observedPreferences(prefs: SharedPreferences, succeed: Boolean, committed: AtomicReference<Boolean?>) =
        object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val editor = prefs.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putString(key: String?, value: String?) = apply { editor.putString(key, value) }
                    override fun commit(): Boolean {
                        // Even a failed disk write can change the preferences visible in memory.
                        if (!succeed) editor.apply()
                        return (succeed && editor.commit()).also { committed.set(it) }
                    }
                }
            }
        }

    @Test fun question_marker_precedes_transport() = queuedAnswer(held = false)
    @Test fun held_marker_precedes_transport() = queuedAnswer(held = true)
    @Test fun question_commit_failure_keeps_text_without_sending() = queuedAnswer(held = false, commit = false)
    @Test fun held_commit_failure_keeps_text_without_sending() = queuedAnswer(held = true, commit = false)
    @Test fun question_transport_refusal_restores_draft() = queuedAnswer(held = false, refuse = true)
    @Test fun held_transport_refusal_restores_draft() = queuedAnswer(held = true, refuse = true)

    private fun queuedAnswer(held: Boolean, commit: Boolean = true, refuse: Boolean = false) {
        val type = if (held) "held_task.answer" else "question.answer"
        val text = "  Wait for Monday  "
        val selection = QuestionSelection().chooseOther().copy(text = text)
        val accepted = commit && !refuse
        first { model ->
            val prefs = context.getSharedPreferences("unsent-text", Context.MODE_PRIVATE)
            val committed = AtomicReference<Boolean?>()
            val saving = model.field<ExecutorService>("saving")
            val queued = CountDownLatch(1)
            val release = CountDownLatch(1)
            val store = KeptText(observedPreferences(prefs, commit, committed)) { write ->
                saving.execute(write)
                queued.countDown()
            }
            var committedAtSend: Boolean? = null
            var atSend: KeptText.Loaded? = null
            val bridge = FakeBridge { frame ->
                if (frame.getString("type") == type) {
                    committedAtSend = committed.get()
                    val fresh = KeptText(prefs) { error("unexpected write") }
                    atSend = fresh.loaded(fresh.read())
                }
            }
            if (refuse) bridge.rejectType = type
            bridge.attach(model, host)
            if (held) {
                model.heldTasks.authenticated(host, answers = true)
                model.heldTasks.merge(card)
                model.heldTasks.synced(host)
                model.flushSaving()
                model.heldTasks.edit(card, text)
            } else {
                model.questions.authenticated(host)
                model.questions.merge(question)
                model.questions.synced(host)
                model.questions.edit(question, selection)
            }
            model.flushSaving()
            val draft = store.loaded(store.read())
            if (held) assertFalse(draft.held.single().single().tried) else assertFalse(draft.answers.single().tried)
            AppModel::class.java.getDeclaredField("keptText").apply { isAccessible = true }.set(model, store)
            saving.execute { release.await() }
            val beforeRelease = FutureTask {
                try {
                    assertTrue(queued.await(5, TimeUnit.SECONDS))
                    bridge.ofType(type).size
                } finally {
                    release.countDown()
                }
            }
            Thread(beforeRelease, "answer marker observer").start()
            val id = if (held) model.heldTasks.answer(card, HeldTaskAnswer.Text(text))
                else model.questions.submit(question, selection.answer(question)!!)
            assertEquals("transport before writer release", 0, beforeRelease.get(6, TimeUnit.SECONDS))
            assertEquals(commit, committed.get())
            if (accepted) assertEquals(true, committedAtSend)
            assertEquals(accepted, id != null)
            assertEquals(if (accepted) 1 else 0, bridge.ofType(type).size)
            if (held) {
                assertEquals(accepted, card.key in model.heldTasks.pending)
                assertEquals(text, model.heldTasks.draftFor(card))
                if (accepted) assertEquals(KeptHeldText(text, card, true), atSend!!.held.single().single())
            } else {
                assertEquals(accepted, question.key in model.questions.pending)
                assertEquals(selection, model.questions.draftFor(question))
                if (accepted) assertEquals(KeptAnswer(question.key, chat.id, selection, true), atSend!!.answers.single())
            }
        }
        again { model ->
            val bridge = FakeBridge()
            bridge.attach(model, host)
            if (held) {
                assertEquals(text, model.heldTasks.earlier(card)!!.text)
                assertEquals(accepted, model.heldTasks.earlier(card)!!.mayNotHaveArrived)
                model.heldTasks.authenticated(host, answers = true)
                assertNull(model.heldTasks.answer(card, HeldTaskAnswer.Text(text)))
                model.heldTasks.merge(card)
                model.heldTasks.synced(host)
                model.flushSaving()
                assertTrue(model.heldTasks.useEarlier(card))
            } else {
                assertEquals(selection, model.questions.draftFor(question))
                assertEquals(accepted, model.questions.mayNotHaveArrived(question))
                model.questions.authenticated(host)
                assertNull(model.questions.submit(question, selection.answer(question)!!))
                model.questions.merge(question)
                model.questions.synced(host)
                assertNull(model.questions.unavailable(question))
            }
            assertTrue(bridge.ofType(type).isEmpty())
        }
    }

    private fun queuedSend(succeed: Boolean) {
        first { model ->
            val prefs = context.getSharedPreferences("unsent-text", Context.MODE_PRIVATE)
            val committed = AtomicReference<Boolean?>()
            val observed = observedPreferences(prefs, succeed, committed)
            // Hold the real saving executor until the send has queued its write behind the draft.
            val saving = model.field<ExecutorService>("saving")
            val queued = CountDownLatch(1)
            val release = CountDownLatch(1)
            saving.execute { release.await() }
            var writes = 0
            val store = KeptText(observed) { write ->
                saving.execute(write)
                if (++writes == 2) queued.countDown()
            }
            AppModel::class.java.getDeclaredField("keptText").apply { isAccessible = true }.set(model, store)
            var committedAtSend: Boolean? = null
            var markerAtSend: KeptOutgoing? = null
            val bridge = FakeBridge { frame ->
                if (frame.getString("type") == "message.send") {
                    // Let FakeBridge record even a premature send so the observer can count it.
                    committedAtSend = committed.get()
                    val fresh = KeptText(prefs) { error("unexpected write") }
                    markerAtSend = fresh.loaded(fresh.read()).chats.singleOrNull()?.outgoing
                }
            }
            val sendsBeforeRelease = FutureTask {
                try {
                    assertTrue("marker write queued", queued.await(5, TimeUnit.SECONDS))
                    bridge.ofType("message.send").size
                } finally {
                    release.countDown()
                }
            }
            Thread(sendsBeforeRelease, "marker observer").start()
            val error = try {
                bridge.attach(model, host)
                model.outgoing.write(chat.id, "ship it")
                assertTrue(entries().isEmpty())
                model.send(chat, "ship it")
            } finally {
                assertEquals("sends before releasing writer", 0, sendsBeforeRelease.get(6, TimeUnit.SECONDS))
            }
            if (succeed) {
                assertEquals("marker committed before transport", true, committedAtSend)
                assertEquals(KeptOutgoing("", sends = listOf(KeptSend("ship it"))), markerAtSend)
            }
            assertEquals("commit result", succeed, committed.get())
            assertEquals(if (succeed) 1 else 0, bridge.ofType("message.send").size)
            assertEquals(succeed, error == null)
            assertEquals(succeed, model.outgoing.waiting(chat.id))
            if (!succeed) assertEquals("ship it", model.unsent[chat.id])
        }
        again { model ->
            val bridge = FakeBridge()
            bridge.attach(model, host)
            assertEquals("ship it", model.unsent[chat.id])
            assertEquals(
                if (succeed) "This may not have arrived: the app closed before the host confirmed it. Check the conversation before sending it again."
                else null,
                model.outgoing.notSent[chat.id],
            )
            assertTrue(bridge.ofType("message.send").isEmpty())
        }
    }

    @Test fun rejected_transport_leaves_an_ordinary_draft_after_reload() {
        first { model ->
            val bridge = FakeBridge().apply { rejectType = "message.send" }
            bridge.attach(model, host)
            model.outgoing.write(chat.id, "still here")
            assertTrue(model.send(chat, "still here") != null)
            assertFalse(model.outgoing.waiting(chat.id))
            assertEquals("still here", model.unsent[chat.id])
        }
        again { model ->
            assertEquals("still here", model.unsent[chat.id])
            assertNull(model.outgoing.notSent[chat.id])
        }
    }

    @Test fun disconnect_restores_uncertain_text_once_and_reload_never_sends_it() {
        first { model ->
            val bridge = FakeBridge()
            bridge.attach(model, host)
            model.outgoing.write(chat.id, "check this")
            assertNull(model.send(chat, "check this"))
            model.outgoing.ended(host, "the connection ended")
            assertEquals("check this", model.unsent[chat.id])
            assertEquals(MAY_NOT_HAVE_ARRIVED, notSentNotice(model.outgoing.notSent[chat.id]!!))
            assertEquals(1, bridge.ofType("message.send").size)
        }
        again { model ->
            val bridge = FakeBridge()
            bridge.attach(model, host)
            assertEquals("check this", model.unsent[chat.id])
            assertEquals(MAY_NOT_HAVE_ARRIVED, model.outgoing.notSent[chat.id])
            model.outgoing.shown(chat.id, "check this", host)
            assertNull(model.unsent[chat.id])
            assertNull(model.outgoing.notSent[chat.id])
            assertTrue(bridge.ofType("message.send").isEmpty())
        }
    }

    /**
     * The liveness check finds the host silent and opens its connection again: that replaces the
     * connection without its own end being told, and what went over it is as uncertain. The new
     * attempt goes to an off-tailnet literal, so it ends with no socket opened.
     */
    @Test fun a_host_found_dead_restores_uncertain_text_and_never_sends_it_again() {
        first { model ->
            val bridge = FakeBridge()
            bridge.attach(model, host)
            model.paired.clear()
            model.paired.add(Host(host, "https://192.0.2.1", ByteArray(32), "device", byteArrayOf(), "fixture", byteArrayOf()))
            model.outgoing.write(chat.id, "check this")
            assertNull(model.send(chat, "check this"))
            model.foreground()
            assertEquals("asked whether it answers", 1, bridge.ofType("agents").size)
            assertTrue("still waited for", model.outgoing.waiting(chat.id))

            shadowOf(Looper.getMainLooper()).idleFor(ALIVE_WITHIN, TimeUnit.MILLISECONDS)

            assertEquals("the silent connection is replaced", 1, bridge.closes.get())
            assertFalse(model.outgoing.waiting(chat.id))
            assertEquals("check this", model.unsent[chat.id])
            assertEquals(MAY_NOT_HAVE_ARRIVED, model.outgoing.notSent[chat.id])
            assertEquals(1, bridge.ofType("message.send").size)
        }
        again { model ->
            val bridge = FakeBridge()
            bridge.attach(model, host)
            assertEquals("check this", model.unsent[chat.id])
            assertEquals(MAY_NOT_HAVE_ARRIVED, model.outgoing.notSent[chat.id])
            assertTrue(bridge.ofType("message.send").isEmpty())
        }
    }

    @Test fun a_message_not_confirmed_comes_back_marked_and_is_not_sent_again() {
        val bridge = FakeBridge()
        first { model ->
            bridge.attach(model, host)
            assertNull(model.send(chat, "ship it"))
            assertEquals(1, bridge.ofType("message.send").size)
        }
        val next = FakeBridge()
        again { model ->
            next.attach(model, host)
            assertEquals("ship it", model.unsent[chat.id])
            assertEquals(
                "This may not have arrived: the app closed before the host confirmed it. Check the conversation before sending it again.",
                model.outgoing.notSent[chat.id],
            )
            assertTrue("nothing goes on its own", next.ofType("message.send").isEmpty())
        }
    }

    @Test fun a_conversation_never_started_comes_back_as_a_draft_and_goes_when_emptied() {
        var id = ""
        first { model ->
            id = model.newConversation(Agent(host, "lab/main", "hermes", emptyList()))
            model.outgoing.write(id, "a first idea")
        }
        again { model ->
            val restored = model.conversations.single { it.id == id }
            assertEquals("a first idea", model.unsent[id])
            assertTrue("listed, so it can be found", model.listed(restored))
            model.left(id)
            assertTrue(model.conversations.contains(restored))
            model.outgoing.write(id, "")
            model.left(id)
            assertFalse(model.conversations.any { it.id == id })
            model.flushSaving()
            assertTrue(entries().isEmpty())
        }
    }

    @Test fun answers_come_back_for_a_pending_question_and_a_held_task_and_send_nothing() {
        val picked = QuestionSelection().chooseOther().copy(text = "Neither")
        first { model ->
            model.questions.merge(question)
            model.questions.edit(question, picked)
            model.heldTasks.merge(card)
            model.flushSaving()
            model.heldTasks.edit(card, "Wait for Monday")
        }
        again { model ->
            assertEquals(picked, model.questions.draftFor(question))
            assertFalse(model.questions.mayNotHaveArrived(question))
            assertEquals("", model.heldTasks.draftFor(card))
            assertEquals(HeldTaskEarlier("Wait for Monday", HeldTaskEarlierReason.ConnectionChanged), model.heldTasks.earlier(card))
            model.questions.merge(question.copy(state = QuestionState.Expired, revision = 1))
            model.heldTasks.discardEarlier(card)
            model.flushSaving()
            assertTrue(entries().isEmpty())
        }
    }

    @Test fun answers_sent_and_not_confirmed_come_back_marked() {
        val bridge = FakeBridge()
        val picked = QuestionSelection().choose(1, multiple = false)
        first { model ->
            bridge.attach(model, host)
            model.questions.authenticated(host)
            model.questions.merge(question)
            model.questions.synced(host)
            model.questions.edit(question, picked)
            assertTrue(model.questions.submit(question, picked.answer(question)!!) != null)
            model.heldTasks.authenticated(host, answers = true)
            model.heldTasks.merge(card)
            model.heldTasks.synced(host)
            model.flushSaving()
            model.heldTasks.edit(card, "Ship it")
            assertTrue(model.heldTasks.answer(card, HeldTaskAnswer.Text("Ship it")) != null)
        }
        again { model ->
            assertEquals(picked, model.questions.draftFor(question))
            assertTrue(model.questions.mayNotHaveArrived(question))
            assertTrue(model.heldTasks.earlier(card)!!.mayNotHaveArrived)
            model.questions.edit(question, QuestionSelection().choose(0, multiple = false))
            assertFalse("a new choice was never sent", model.questions.mayNotHaveArrived(question))
        }
    }

    @Test fun new_chat_and_group_drafts_go_with_the_host_or_cache() {
        val agent = Agent(host, chat.agent, "hermes", emptyList())
        val members = listOf(agent, agent.copy(name = "lab/b"))
        for (clear in listOf(false, true)) {
            again { model ->
                FakeBridge().attach(model, host)
                model.outgoing.write(model.startDraft(agent), "private draft")
                model.writeGroupDraft(members, "team")
                val id = model.groupDraft(members)!!
                assertNull(model.sendGroup(id, "", "team"))
                model.flushSaving()
                assertEquals(2, entries().size)
                if (clear) model.clearCache()
                else AppModel::class.java.getDeclaredMethod("forget", String::class.java)
                    .apply { isAccessible = true }.invoke(model, host)
                model.flushSaving()
                assertNull(model.newChatDraft(agent))
                assertNull(model.groupDraft(members))
                assertNull(model.outgoing.kept(id))
                assertTrue(entries().isEmpty())
            }
        }
    }

    @Test fun text_goes_with_its_conversation_its_host_and_the_cache() {
        val drops = listOf<(AppModel) -> Unit>(
            { m -> AppModel::class.java.getDeclaredMethod("removeConversation", ConversationKey::class.java).apply { isAccessible = true }.invoke(m, ConversationKey(host, chat.id)) },
            { m -> AppModel::class.java.getDeclaredMethod("forget", String::class.java).apply { isAccessible = true }.invoke(m, host) },
            { m -> m.clearCache() },
        )
        drops.forEach { drop ->
            first { model ->
                model.questions.merge(question)
                model.questions.edit(question, QuestionSelection().choose(0, multiple = false))
                model.outgoing.write(chat.id, "private")
                model.flushSaving()
                assertEquals(2, entries().size)
                drop(model)
                model.flushSaving()
                assertTrue(entries().isEmpty())
            }
            // The next round starts with no record of the deletion.
            context.deleteDatabase("conversations.db")
        }
    }

    @Test fun text_with_no_place_any_more_and_an_unreadable_entry_are_dropped() {
        context.getSharedPreferences("unsent-text", Context.MODE_PRIVATE).edit()
            .putString("chat/mac/gone", JSONObject().put("host", host).put("conversation", "gone").put("agent", "lab/main").put("draft", false)
                .put("text", "x").put("sends", org.json.JSONArray()).toString())
            .putString("question/mac/q-9", "{").commit()
        again { model ->
            assertNull(model.unsent["gone"])
            assertFalse(model.conversations.any { it.id == "gone" })
            model.flushSaving()
            assertTrue(entries().isEmpty())
        }
    }
}

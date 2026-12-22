package io.github.victorbonnet.enclos

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
            assertEquals(MAY_NOT_HAVE_ARRIVED, model.outgoing.notSent[chat.id])
            assertTrue("nothing goes on its own", next.ofType("message.send").isEmpty())
        }
    }

    @Test fun a_conversation_never_started_comes_back_as_a_draft_and_goes_when_left() {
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

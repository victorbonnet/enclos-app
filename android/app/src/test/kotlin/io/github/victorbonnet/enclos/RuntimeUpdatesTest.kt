package io.github.victorbonnet.enclos

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RuntimeUpdatesTest {
    private class Fixture(val receipts: UpdateReceipts = UpdateReceipts.InMemory()) {
        var connected = true
        var sending = true
        val sent = mutableListOf<JSONObject>()
        val updates = RuntimeUpdates({ connected }, { _, request -> sent += request; sending }, receipts)
        val state get() = updates.states["mac/home"]
        /** As the app reads a bridge's message: one of a type it does not know never reaches [updates]. */
        fun received(host: String, m: JSONObject): Boolean {
            val read = inbound(JSONObject(m.toString()).put("v", PROTOCOL_VERSION).toString())
            return read is Inbound.Use && updates.received(host, read.message)
        }
        fun ready() = apply { updates.authenticated("mac", setOf("sandboxes", "runtime.update")) }
        fun types() = sent.map { it.getString("type") }
        fun previewed(activity: String = "2"): JSONObject {
            assertTrue(updates.preview("mac/home"))
            val asked = sent.last()
            assertEquals("home", asked.getString("sandbox"))
            return JSONObject(
                """{"type":"runtime.update.previewed","of":"${asked.getString("id")}","sandbox":"home","preview":"p-1","runtime":"hermes",
                "runtime_version":"0.23.1","runtime_release":{"version":"0.23.2","checked":true},"activity":$activity,"policy_missing":["github.com"]}""",
            )
        }
        fun confirmed(): String {
            assertTrue(received("mac", previewed()))
            assertTrue(updates.confirm("mac/home"))
            return sent.last().getString("id")
        }
        fun told(operation: String, rest: String, of: String = operation, host: String = "mac", sandbox: String = "home") =
            received(host, JSONObject("""{"type":"runtime.update.state","of":"$of","operation":"$operation","sandbox":"$sandbox",$rest}"""))
    }

    @Test fun nothing_starts_before_the_person_confirms_what_the_host_previewed() {
        val f = Fixture().ready()
        assertFalse(f.updates.confirm("mac/home"))
        val answer = f.previewed()
        assertTrue(f.state is RuntimeUpdate.Reading)
        assertFalse("one at a time", f.updates.preview("mac/home"))
        assertFalse(f.updates.confirm("mac/home"))
        f.received("mac", answer)
        val shown = (f.state as RuntimeUpdate.Confirm).preview
        assertEquals(UpdatePreview("p-1", "hermes", "0.23.1", "0.23.2", 2, listOf("github.com")), shown)
        assertEquals(listOf("runtime.update.preview"), f.types())
        f.updates.dismiss("mac/home")
        assertNull(f.state)
        assertFalse(f.updates.confirm("mac/home"))
        assertEquals(listOf("runtime.update.preview"), f.types())
    }

    @Test fun activity_the_host_cannot_tell_is_unknown_and_never_zero() {
        for ((sent, shown) in listOf("null" to null, "\"2\"" to null, "-1" to null, "0" to 0)) {
            val f = Fixture().ready()
            f.received("mac", f.previewed(sent))
            assertEquals(sent, shown, (f.state as RuntimeUpdate.Confirm).preview.activity)
        }
    }

    @Test fun a_confirmation_is_sent_once_and_followed_to_its_end() {
        val f = Fixture().ready()
        val operation = f.confirmed()
        assertEquals("p-1", f.sent.last().getString("preview"))
        assertEquals(RuntimeUpdate.Submitting(operation), f.state)
        assertEquals(mapOf("mac/home" to operation), f.receipts.all())
        assertFalse("a second tap", f.updates.confirm("mac/home"))
        f.updates.dismiss("mac/home")
        assertEquals("not put away on its way", RuntimeUpdate.Submitting(operation), f.state)
        f.told(operation, """"state":"running"""")
        assertEquals(RuntimeUpdate.Running(operation), f.state)
        // Another update's, sandbox's or host's answer says nothing of this one.
        f.told("other", """"state":"finished"""")
        f.told(operation, """"state":"finished"""", sandbox = "lab")
        f.told(operation, """"state":"finished"""", host = "pi")
        assertEquals(RuntimeUpdate.Running(operation), f.state)
        f.told(operation, """"state":"finished","version_after":"0.23.2","services":"running","audit_recorded":true""")
        val finished = RuntimeUpdate.Finished("0.23.2", UpdatedServices.Running, true)
        assertEquals(finished, f.state)
        // A late word of the same update, and a new connection, leave the result as it is.
        f.told(operation, """"state":"running"""")
        f.updates.ended("mac"); f.ready()
        assertEquals(finished, f.state)
        assertEquals(listOf("runtime.update.preview", "runtime.update"), f.types())
        f.updates.dismiss("mac/home")
        assertNull(f.state)
        assertTrue(f.receipts.all().isEmpty())
    }

    @Test fun a_result_not_read_is_asked_for_again_by_a_restarted_app() {
        val before = Fixture().ready()
        val operation = before.confirmed()
        before.told(operation, """"state":"cancelled","services":"none"""")
        val after = Fixture(before.receipts).ready()
        after.told(operation, """"state":"cancelled","services":"none"""", of = after.sent.last().getString("id"))
        assertEquals(RuntimeUpdate.Cancelled(UpdatedServices.None), after.state)
    }

    @Test fun an_earlier_outcome_not_known_comes_back_after_a_review_that_came_to_nothing() {
        val f = Fixture().ready()
        val operation = f.confirmed()
        f.told(operation, """"state":"unknown"""")
        val unknown = RuntimeUpdate.Unknown(operation, asked = true)
        f.received("mac", f.previewed())
        f.updates.dismiss("mac/home")
        assertEquals("cancelled in the dialog", unknown, f.state)
        f.previewed()
        f.received("mac", JSONObject("""{"type":"error","of":"${f.sent.last().getString("id")}","code":"operation_failed","message":"An update did not end."}"""))
        f.updates.dismiss("mac/home")
        assertEquals("refused by the host", unknown, f.state)
        f.received("mac", f.previewed()); f.updates.ended("mac")
        assertEquals("the connection ended", unknown, f.state)
        f.updates.dismiss("mac/home")
        assertNull(f.state)
        assertTrue(f.receipts.all().isEmpty())
    }

    @Test fun a_host_that_no_longer_updates_runtimes_leaves_a_way_on() {
        val before = Fixture().ready()
        val operation = before.confirmed()
        val f = Fixture(before.receipts)
        f.updates.authenticated("mac", setOf("sandboxes"))
        assertTrue(f.sent.isEmpty())
        assertEquals(RuntimeUpdate.Unknown(operation, asked = true), f.state)
        f.updates.dismiss("mac/home")
        assertNull(f.state)
    }

    @Test fun a_preview_not_waited_for_is_put_away_with_its_late_answer() {
        val f = Fixture().ready()
        val late = f.previewed()
        f.updates.dismiss("mac/home")
        assertNull(f.state)
        f.received("mac", late)
        assertNull(f.state)
        assertTrue(f.received("mac", JSONObject("""{"type":"error","of":"${late.getString("of")}","code":"operation_failed","message":"x"}""")))
        assertNull(f.state)
    }

    @Test fun a_lost_connection_asks_what_became_of_it_and_never_confirms_again() {
        val f = Fixture().ready()
        val operation = f.confirmed()
        f.updates.ended("mac")
        assertEquals(RuntimeUpdate.Unknown(operation, asked = false), f.state)
        assertFalse(f.updates.preview("mac/home"))
        f.ready()
        val ask = f.sent.last()
        assertEquals("runtime.update.status", ask.getString("type"))
        assertEquals(operation, ask.getString("operation"))
        f.told(operation, """"state":"running"""", of = ask.getString("id"))
        assertEquals(RuntimeUpdate.Running(operation), f.state)
        assertEquals(1, f.types().count { it == "runtime.update" })
    }

    @Test fun a_restarted_app_still_knows_of_the_update() {
        val before = Fixture().ready()
        val operation = before.confirmed()
        val after = Fixture(before.receipts)
        assertEquals(RuntimeUpdate.Unknown(operation, asked = false), after.state)
        after.ready()
        assertEquals(listOf("runtime.update.status"), after.types())
        after.told(operation, """"state":"failed","reason":"updater_failed","services":"unknown"""", of = after.sent.last().getString("id"))
        assertEquals(RuntimeUpdate.Failed(UpdateFailure.UpdaterFailed, UpdatedServices.Unknown), after.state)
    }

    @Test fun a_host_that_cannot_say_leaves_it_unknown_with_a_new_review() {
        val f = Fixture().ready()
        val operation = f.confirmed()
        f.told(operation, """"state":"something_new"""")
        assertEquals(RuntimeUpdate.Unknown(operation, asked = true), f.state)
        assertEquals("kept until the person moves on", mapOf("mac/home" to operation), f.receipts.all())
        assertTrue(f.updates.preview("mac/home"))
    }

    @Test fun a_status_the_host_refuses_leaves_it_unknown_and_lets_the_person_move_on() {
        val f = Fixture().ready()
        val operation = f.confirmed()
        f.updates.ended("mac"); f.ready()
        assertTrue(f.received("mac", JSONObject("""{"type":"error","of":"${f.sent.last().getString("id")}","code":"internal","message":"Try again later."}""")))
        assertEquals(RuntimeUpdate.Unknown(operation, asked = true), f.state)
    }

    @Test fun the_host_command_offered_is_the_one_that_says_more() {
        assertEquals("enclos app log", hostCommand(RuntimeUpdate.Failed(UpdateFailure.NotCompleted, UpdatedServices.Unknown), "home"))
        assertEquals("enclos logs home", hostCommand(RuntimeUpdate.Failed(UpdateFailure.UpdaterFailed, UpdatedServices.Running), "home"))
        assertNull(hostCommand(RuntimeUpdate.Finished("1", UpdatedServices.Running, true), "home"))
    }

    @Test fun each_refusal_says_that_nothing_started() {
        for ((reason, state) in listOf(
            "preview_changed" to RuntimeUpdate.PreviewChanged,
            "preview_expired" to RuntimeUpdate.PreviewChanged,
            "not_started" to RuntimeUpdate.NotStarted(null),
            "new_reason" to RuntimeUpdate.NotStarted("The host gave a reason this app does not know."),
        )) {
            val f = Fixture().ready()
            f.told(f.confirmed(), """"state":"refused","reason":"$reason"""")
            assertEquals(state, f.state)
        }
        val f = Fixture().ready()
        val operation = f.confirmed()
        assertTrue(f.received("mac", JSONObject("""{"type":"error","of":"$operation","code":"busy","message":"busy now"}""")))
        assertEquals(RuntimeUpdate.NotStarted("busy now"), f.state)
        assertTrue(f.receipts.all().isEmpty())
    }

    @Test fun a_host_without_the_capability_is_asked_nothing() {
        val f = Fixture()
        assertNull(f.updates.supported("mac"))
        f.updates.authenticated("mac", setOf("sandboxes"))
        assertEquals(false, f.updates.supported("mac"))
        assertFalse(f.updates.preview("mac/home"))
        assertTrue(f.sent.isEmpty())
        f.connected = false
        assertNull(f.updates.supported("mac"))
    }

    @Test fun another_requests_error_is_left_to_its_handler() {
        val f = Fixture().ready()
        f.previewed()
        assertFalse(f.received("mac", JSONObject("""{"type":"error","of":"another","code":"internal","message":"x"}""")))
        val asked = f.sent.last().getString("id")
        assertTrue(f.received("mac", JSONObject("""{"type":"error","of":"$asked","code":"operation_failed","message":"A policy change waits."}""")))
        assertEquals(RuntimeUpdate.NoPreview("A policy change waits."), f.state)
    }

    @Test fun a_removed_host_takes_its_updates_with_it() {
        val f = Fixture().ready()
        f.confirmed()
        f.updates.forget("mac")
        assertNull(f.state)
        assertTrue(f.receipts.all().isEmpty())
    }

    @Test fun finished_audit_recorded_distinguishes_true_false_and_unknown() {
        val cases = listOf(
            "missing" to ("" to null),
            "null" to (""","audit_recorded":null""" to null),
            "string true" to (""","audit_recorded":"true"""" to null),
            "string false" to (""","audit_recorded":"false"""" to null),
            "number 1" to (""","audit_recorded":1""" to null),
            "number 0" to (""","audit_recorded":0""" to null),
            "object" to (""","audit_recorded":{}""" to null),
            "array" to (""","audit_recorded":[]""" to null),
            "false" to (""","audit_recorded":false""" to false),
            "true" to (""","audit_recorded":true""" to true),
        )
        for ((label, spec) in cases) {
            val (extra, expected) = spec
            val f = Fixture().ready()
            val operation = f.confirmed()
            f.told(operation, """"state":"finished","version_after":"0.23.2","services":"running"$extra""")
            val finished = f.state as RuntimeUpdate.Finished
            assertEquals(label, expected, finished.recorded)
            val body = updateCard(finished)!!.body
            when (expected) {
                true -> assertFalse(label, body.contains("audit log"))
                false -> assertTrue(label, body.contains("The host could not record the update's end in its audit log."))
                null -> assertTrue(label, body.contains("The host did not confirm whether the update's end was recorded in its audit log."))
            }
        }
    }

    private class ControlledReceipts(var allowKeep: Boolean = true) : UpdateReceipts {
        private val kept = mutableMapOf<String, String>()
        override fun all() = kept.toMap()
        override fun keep(address: String, operation: String): Boolean {
            return saveUpdateReceipt(operation, kept[address]) { value ->
                // SharedPreferences mutates its in-memory map before commit() reports disk failure.
                if (value == null) kept.remove(address) else kept[address] = value
                allowKeep
            }
        }
        override fun drop(address: String) { kept.remove(address) }
    }

    @Test fun failed_receipt_commit_restores_the_prior_in_memory_value() {
        val memory = mutableMapOf("mac/home" to "earlier-operation")
        val saved = saveUpdateReceipt("unsent-operation", memory["mac/home"]) { value ->
            if (value == null) memory.remove("mac/home") else memory["mac/home"] = value
            value == "earlier-operation"
        }

        assertFalse(saved)
        assertEquals(mapOf("mac/home" to "earlier-operation"), memory)
    }

    @Test fun receipt_save_failure_blocks_send_retains_confirm_and_allows_retry() {
        val receipts = ControlledReceipts(allowKeep = false)
        val f = Fixture(receipts).ready()
        assertTrue(f.received("mac", f.previewed()))
        val preview = (f.state as RuntimeUpdate.Confirm).preview

        assertFalse(f.updates.confirm("mac/home"))
        assertEquals(listOf("runtime.update.preview"), f.types())
        assertTrue(receipts.all().isEmpty())
        val retained = f.state as RuntimeUpdate.Confirm
        assertEquals(preview, retained.preview)
        assertNotNull(retained.error)
        assertTrue(retained.error!!.isNotBlank())

        // A restarted app sees no unsent receipt and asks nothing.
        val restartedAfterFail = Fixture(receipts).ready()
        assertNull(restartedAfterFail.state)
        assertTrue(restartedAfterFail.sent.isEmpty())

        // Once durable persistence succeeds, retrying from the retained confirmation sends once.
        receipts.allowKeep = true
        assertTrue(f.updates.confirm("mac/home"))
        val operation = f.sent.last().getString("id")
        assertEquals(listOf("runtime.update.preview", "runtime.update"), f.types())
        assertEquals("p-1", f.sent.last().getString("preview"))
        assertEquals(mapOf("mac/home" to operation), receipts.all())
        assertEquals(RuntimeUpdate.Submitting(operation), f.state)

        // A restarted app after durable save checks status and never resends runtime.update.
        val restartedAfterSave = Fixture(receipts)
        assertEquals(RuntimeUpdate.Unknown(operation, asked = false), restartedAfterSave.state)
        restartedAfterSave.ready()
        assertEquals(listOf("runtime.update.status"), restartedAfterSave.types())
        assertEquals(operation, restartedAfterSave.sent.last().getString("operation"))
    }

    @Test fun receipt_save_failure_preserves_earlier_receipt_when_dismissed() {
        val receipts = ControlledReceipts(allowKeep = true)
        val f = Fixture(receipts).ready()
        val earlier = f.confirmed()
        f.told(earlier, """"state":"unknown"""")
        assertEquals(RuntimeUpdate.Unknown(earlier, asked = true), f.state)

        assertTrue(f.received("mac", f.previewed()))
        receipts.allowKeep = false
        assertFalse(f.updates.confirm("mac/home"))
        assertEquals(1, f.types().count { it == "runtime.update" })
        assertEquals(mapOf("mac/home" to earlier), receipts.all())
        assertTrue((f.state as RuntimeUpdate.Confirm).error != null)

        f.updates.dismiss("mac/home")
        assertEquals(RuntimeUpdate.Unknown(earlier, asked = true), f.state)
        assertEquals("runtime.update.status", f.sent.last().getString("type"))
        assertEquals(earlier, f.sent.last().getString("operation"))
    }
}

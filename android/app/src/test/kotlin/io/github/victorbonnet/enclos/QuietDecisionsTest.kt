package io.github.victorbonnet.enclos

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Quiet held decisions and reported feature progress (#392, enclos ADRs 0080 and 0081).
 * The app reads the host's negotiated fields and never fills one in. Criteria from
 * `~/org/reports/t_edf648dc/criterion-test-matrix.md` are named on each test.
 */
class QuietDecisionsTest {
    private val host = "mac"
    private val agent = "lab/main"

    private fun heldRow(id: String = "t_1") = JSONObject()
        .put("id", id).put("kind", "held_task").put("agent", agent).put("conversation", "home.lab.main")
        .put("summary", "Cap the backoff?").put("since", 100).put("expired", false).put("version", "held:3")

    private fun snapshotRow(waitsOn: Any? = "person", availability: Any? = "current", episode: Any? = JSONObject().put("id", "ep-1").put("started_at", 90)) =
        heldRow().put("availability", availability).put("observed_at", 120)
            .apply { if (waitsOn != null) put("waits_on", waitsOn) }
            .apply { if (episode != null) put("episode", episode) }

    private val card = HeldTask(
        host = host, agent = agent, conversation = "home.lab.main", task = "t_1", title = "Reconnect backoff cap",
        reason = "Waiting for a choice", since = 100, resume = "Runs it again.", stateWire = "held", revision = 3,
    )

    private fun status(availability: String = "current", forms: List<String> = emptyList(), resume: Boolean? = null) =
        message("held_tasks.status", "agent" to agent, "availability" to availability, "episodes" to true, "reminders" to true,
            "answer_forms" to JSONArray(forms)).apply { resume?.let { put("resume", it) } }

    // A3: omitted or garbled ownership from a snapshot source is uncertain, never the person.
    @Test fun a_snapshot_rows_missing_or_garbled_owner_is_unknown_while_a_legacy_rows_reads_as_before() {
        for (garbled in listOf(null, "PERSON", 3, true, JSONObject(), "unknown")) {
            val item = OpenItem.from(host, snapshotRow(waitsOn = garbled))
            assertEquals("waits_on $garbled", WaitsOn.Unknown, item.waitsOn)
            assertTrue(item.ownershipUnknown)
            assertFalse(item.waitsOnTeam)
        }
        assertEquals(WaitsOn.Person, OpenItem.from(host, snapshotRow(waitsOn = "person")).waitsOn)
        assertEquals(WaitsOn.Team, OpenItem.from(host, snapshotRow(waitsOn = "team")).waitsOn)
        // An older bridge: no availability, so the protocol's older default (the person) still holds.
        val legacyUnknown = OpenItem.from(host, heldRow().put("waits_on", "unknown"))
        assertEquals(WaitsOn.Person, legacyUnknown.waitsOn)
        assertEquals("Waiting on you" to true, requestTag(legacyUnknown))
        val legacy = OpenItem.from(host, heldRow())
        assertNull(legacy.availability)
        assertEquals(WaitsOn.Person, legacy.waitsOn)
    }

    // E1: unknown values from a newer host read as unknown; a bad episode is unverified, not a refused row.
    @Test fun unrecognized_availability_and_a_bad_episode_never_refuse_the_row() {
        val future = OpenItem.from(host, snapshotRow(availability = "future"))
        assertEquals("unknown", future.availability)
        val numeric = OpenItem.from(host, snapshotRow(availability = 7))
        assertEquals("unknown", numeric.availability)
        for (bad in listOf(JSONObject().put("id", "ep").put("started_at", "yesterday"), JSONObject().put("started_at", 9), "ep", JSONObject().put("id", "e‮p").put("started_at", 9))) {
            val item = OpenItem.from(host, snapshotRow(episode = bad))
            assertNull("episode $bad", item.episode)
            assertEquals("t_1", item.id)
        }
        // Snapshot fields ride only on held decisions.
        val question = OpenItem.from(host, JSONObject().put("id", "q").put("kind", "question").put("agent", agent).put("conversation", "c")
            .put("summary", "s").put("since", 1).put("expired", false).put("availability", "current"))
        assertNull(question.availability)
    }

    @Test fun snapshot_fields_survive_the_cache() {
        val item = OpenItem.from(host, snapshotRow())
        assertEquals("current", item.availability)
        assertEquals(120L, item.observedAt)
        assertEquals(HoldEpisode("ep-1", 90), item.episode)
        assertEquals(item, OpenItem.from(host, item.json()))
        val unknown = OpenItem.from(host, snapshotRow(waitsOn = null))
        assertEquals(unknown, OpenItem.from(host, unknown.json()))
        assertEquals("unknown", unknown.json().getString("waits_on"))
    }

    // A2/A3: team waits leave Needs you; unknown ones stay, with the person's other requests untouched.
    @Test fun team_waits_leave_needs_you_and_unknown_ones_stay() {
        val person = OpenItem.from(host, snapshotRow().put("id", "p"))
        val team = OpenItem.from(host, snapshotRow(waitsOn = "team").put("id", "t"))
        val unknown = OpenItem.from(host, snapshotRow(waitsOn = null).put("id", "u"))
        val question = OpenItem(host, "q", "question", agent, "c", "Allow?", 1, false)
        val approval = OpenItem(host, "a", "runtime_approval", agent, "c", "Run git fetch?", 1, false)
        val shown = withoutTeamWaits(listOf(person, team, unknown, question, approval))
        assertEquals(listOf("p", "u", "q", "a"), shown.map { it.id })
        assertEquals("Ownership not reported" to false, requestTag(unknown))
        assertEquals("Waiting on you" to true, requestTag(person))
        assertEquals("Question" to false, requestTag(question))
        assertEquals("Runtime approval" to true, requestTag(approval))
    }

    @Test fun snapshot_actions_require_current_person_ownership_for_the_same_card_revision() {
        val ok = HoldStatus("current")
        val person = OpenItem.from(host, snapshotRow())
        assertTrue(quietGate(card, person, ok, indexFresh = true).answer)
        assertFalse(quietGate(card, person, ok, indexFresh = true).resume)
        assertTrue(quietGate(card, person, ok.copy(resume = true), indexFresh = true).resume)
        assertTrue(quietGate(card, person.copy(episode = null), ok, indexFresh = true).answer)

        val resumable = ok.copy(resume = true)
        val cases = mapOf(
            "unknown owner" to quietGate(card, OpenItem.from(host, snapshotRow(waitsOn = null)), resumable, indexFresh = true),
            "team owner" to quietGate(card, OpenItem.from(host, snapshotRow(waitsOn = "team")), resumable, indexFresh = true),
            "stale item" to quietGate(card, person.copy(availability = "stale"), resumable, indexFresh = true),
            "stale status" to quietGate(card, person, resumable.copy(availability = "stale"), indexFresh = true),
            "unsupported status" to quietGate(card, person, resumable.copy(availability = "unsupported"), indexFresh = true),
            "no status yet" to quietGate(card, person, null, indexFresh = true),
            "cached index" to quietGate(card, person, resumable, indexFresh = false),
            "mismatched revision" to quietGate(card.copy(revision = 4), person, resumable, indexFresh = true),
            "no row" to quietGate(card, null, resumable, indexFresh = true),
        )
        cases.forEach { (case, gate) ->
            assertFalse(case, gate.answer)
            assertFalse(case, gate.resume)
            assertNotNull(case, gate.why)
        }
        assertEquals("mac did not report who this hold is waiting on.", cases.getValue("unknown owner").why)
    }

    @Test fun only_checkable_snapshots_offer_refresh() {
        val q = Quiet()
        val person = OpenItem.from(host, snapshotRow())
        val current = HoldStatus("current")
        val key = AgentKey(host, agent)
        q.client.statuses[key] = current
        assertFalse(q.client.gate(card, person.copy(availability = "unsupported"), false)!!.refreshSuggested)
        assertFalse(q.client.gate(card, person.copy(availability = "unknown"), true)!!.refreshSuggested)
        assertFalse(q.client.gate(card, OpenItem.from(host, snapshotRow(waitsOn = "team")), false)!!.refreshSuggested)
        val unowned = OpenItem.from(host, snapshotRow(waitsOn = "unknown"))
        assertTrue(q.client.gate(card, unowned, true)!!.refreshSuggested)
        assertTrue(q.client.gateForRowWithoutCard(unowned, indexFresh = true)!!.refreshSuggested)
        assertFalse(q.client.gate(card, null, false)!!.refreshSuggested)
        assertNull(q.client.gate(card, person.copy(availability = null), false))
        assertFalse(q.client.gate(card, person, true)!!.refreshSuggested)
        q.client.statuses[key] = HoldStatus("unsupported")
        assertFalse(q.client.gate(card, person, false)!!.refreshSuggested)
        q.connected = false
        assertFalse(q.client.gate(card, unowned, false)!!.refreshSuggested)
        assertFalse(q.client.gateForRowWithoutCard(unowned, indexFresh = true)!!.refreshSuggested)
        assertTrue(q.client.gate(card, OpenItem.from(host, snapshotRow(waitsOn = "team")), false)!!.why!!.contains("team hold"))
    }

    @Test fun unknown_availability_on_a_stale_index_offers_recovery_without_granting_actions() {
        val unknown = OpenItem.from(host, snapshotRow(availability = "unknown"))
        val gate = quietGate(card, unknown, HoldStatus("current", resume = true), indexFresh = false)
        assertFalse(gate.answer)
        assertFalse(gate.resume)
        assertTrue(gate.refreshSuggested)
    }

    @Test fun failed_status_checks_pause_actions_and_can_be_retried() {
        val person = OpenItem.from(host, snapshotRow())
        var sent: JSONObject? = null
        var sendOk = true
        val client = QuietDecisions(send = { _, m -> sent = m; sendOk }, connected = { true }, supported = { true })
        fun gate() = client.gate(card, person, indexFresh = true)!!
        fun reply(m: JSONObject) = client.received(host, m.put("of", sent!!.getString("id")))

        assertTrue(client.refresh(host, agent))
        assertEquals("Checking this hold with mac…", gate().why)
        assertTrue(reply(status(resume = true)))
        assertTrue(gate().answer)
        sendOk = false
        assertFalse(client.refresh(host, agent))
        assertEquals("Could not check this hold with mac.", gate().why)
        assertTrue(gate().refreshSuggested)
        assertFalse(gate().answer)
        assertFalse(gate().resume)

        sendOk = true
        for (badReply in listOf(status().apply { remove("availability") }, status().put("agent", "another"),
            message("error", "code" to "not_found"))) {
            assertTrue(client.refresh(host, agent))
            assertEquals("Checking this hold with mac…", gate().why)
            assertTrue(reply(badReply))
            assertEquals("Could not check this hold with mac.", gate().why)
            assertFalse(gate().answer)
            assertTrue(gate().refreshSuggested)
        }
        assertTrue(client.refresh(host, agent))
        assertTrue(reply(status()))
        assertTrue(gate().answer)
        assertFalse(gate().refreshSuggested)
    }

    @Test fun failed_index_send_and_status_timeout_leave_a_retryable_check() {
        val person = OpenItem.from(host, snapshotRow())
        val sent = mutableListOf<JSONObject>()
        val timers = mutableListOf<() -> Unit>()
        val client = QuietDecisions(
            send = { _, m -> sent += m; true }, connected = { true }, supported = { true },
            later = { _, action -> timers += action },
        )
        fun gate() = client.gate(card, person, indexFresh = true)!!

        assertFalse(client.refresh(host, agent) { false })
        assertTrue(sent.isEmpty())
        assertEquals("Could not check this hold with mac.", gate().why)
        assertTrue(client.refresh(host, agent))
        val old = status().put("of", sent.single().getString("id"))
        timers.single()()
        assertFalse(client.received(host, old))
        assertEquals("Could not check this hold with mac.", gate().why)
        assertTrue(gate().refreshSuggested)
        assertTrue(client.refresh(host, agent))
        timers.first()()
        assertEquals("Checking this hold with mac…", gate().why)
        assertTrue(client.received(host, status().put("of", sent.last().getString("id"))))
        assertTrue(gate().answer)
    }

    private class Quiet(var supported: Boolean = true, var connected: Boolean = true) {
        val sent = mutableListOf<JSONObject>()
        val client = QuietDecisions(send = { _, m -> sent += m; true }, connected = { connected }, supported = { supported })
    }

    // E1: an older host, or a legacy row, keeps its existing paths; nothing is asked of a host that did not advertise.
    @Test fun legacy_hosts_and_rows_have_no_gate_and_are_never_asked() {
        val q = Quiet(supported = false)
        assertFalse(q.client.refresh(host, agent))
        assertTrue(q.sent.isEmpty())
        assertNull(q.client.gate(card, OpenItem.from(host, snapshotRow()), indexFresh = true))
        q.supported = true
        assertNull("a row without availability is a legacy card", q.client.gate(card, OpenItem.from(host, heldRow()), indexFresh = true))
        assertNotNull("no row, status not known yet: fail closed", q.client.gate(card, null, indexFresh = true))
        q.client.refresh(host, agent)
        q.client.received(host, status(availability = "unsupported").put("of", q.sent.last().getString("id")))
        assertNull("the agent's source is legacy", q.client.gate(card, null, indexFresh = true))
        q.connected = false
        assertFalse(q.client.refresh(host, agent))
    }

    @Test fun a_status_is_read_for_its_own_request_and_agent_only() {
        val q = Quiet()
        assertTrue(q.client.refresh(host, agent))
        assertEquals("held_tasks.status", q.sent.single().getString("type"))
        assertEquals(agent, q.sent.single().getString("agent"))
        assertFalse("one request at a time", q.client.refresh(host, agent))
        val id = q.sent.single().getString("id")
        assertFalse("an unasked reply", q.client.received(host, status().put("of", "other")))
        assertFalse("another host", q.client.received("mini", status().put("of", id)))
        assertTrue(q.client.received(host, status(forms = listOf("text", "future")).put("of", id)))
        val kept = q.client.statuses.getValue(AgentKey(host, agent))
        assertEquals(HoldStatus("current", episodes = true, reminders = true), kept)
        assertFalse(kept.resume)
        // Another agent's reply under this id fills nothing.
        q.client.refresh(host, agent)
        q.client.received(host, status().put("agent", "lab/other").put("of", q.sent.last().getString("id")))
        assertEquals(kept, q.client.statuses.getValue(AgentKey(host, agent)))
        // A refusal leaves nothing enabled.
        q.client.refresh(host, agent)
        q.client.received(host, message("error", "of" to q.sent.last().getString("id"), "code" to "not_found", "message" to "No such agent."))
        assertEquals("unknown", q.client.statuses.getValue(AgentKey(host, agent)).availability)
        // A new connection rechecks.
        q.client.authenticated(host)
        assertTrue(q.client.statuses.isEmpty())
    }

    private fun heldClient(gate: (HeldTask) -> QuietGate?, sent: MutableList<HeldTaskRequest>) = HeldTaskClient(
        send = { sent += it; true }, connected = { true }, accepts = { true }, changed = {}, later = { _, _ -> },
        quiet = gate, resync = { true },
    ).apply { authenticated(host, answers = true); merge(card); synced(host) }

    // A3/C2: an uncertain hold offers no card action; nothing is sent from it.
    @Test fun an_uncertain_or_stale_snapshot_card_sends_nothing() {
        val sent = mutableListOf<HeldTaskRequest>()
        val client = heldClient({ QuietGate(answer = false, resume = false, why = "mac did not report who this hold is waiting on.") }, sent)
        assertFalse(client.offersAnswer(card))
        assertFalse(client.offersResume(card))
        assertNull(client.answer(card, HeldTaskAnswer.Agent))
        assertNull(client.answer(card, HeldTaskAnswer.Text("Cap at 5 minutes")))
        assertNull(client.resume(card))
        assertTrue(sent.isEmpty())
        assertEquals("mac did not report who this hold is waiting on.", client.answerUnavailable(card))
        assertEquals("mac did not report who this hold is waiting on.", client.unavailable(card))
        assertEquals("never 'waiting for you' on a claim the host did not make", "Held", client.status(card))
    }

    @Test fun advertised_forms_neither_restrict_nor_grant_the_conversation_answer_path() {
        val q = Quiet()
        assertTrue(q.client.refresh(host, agent))
        val id = q.sent.single().getString("id")
        assertTrue(q.client.received(host, status(forms = listOf("text", "future")).put("of", id)))
        val row = OpenItem.from(host, snapshotRow())
        val sent = mutableListOf<HeldTaskRequest>()
        val client = heldClient({ q.client.gate(it, row, indexFresh = true) }, sent)
        client.authenticated(host, answers = false)
        client.synced(host)
        assertNull(client.answer(card, HeldTaskAnswer.Text("Cap at 5 minutes")))
        assertTrue(sent.isEmpty())
        client.authenticated(host, answers = true)
        // The new connection's sync sends the card again.
        client.merge(card)
        client.synced(host)
        assertNotNull(client.answer(card, HeldTaskAnswer.Agent))
        assertEquals("agent", sent.single().command().getJSONObject("answer").getString("kind"))
    }

    @Test fun option_a_status_keeps_conversation_answers_and_leaves_snapshot_resume_off() {
        val q = Quiet()
        assertTrue(q.client.refresh(host, agent))
        assertTrue(q.client.received(host, status(resume = false).put("of", q.sent.single().getString("id"))))
        // A missing reminder episode does not remove the independently advertised answer path.
        val row = OpenItem.from(host, snapshotRow(episode = null))
        val sent = mutableListOf<HeldTaskRequest>()
        val client = heldClient({ q.client.gate(it, row, indexFresh = true) }, sent)
        assertTrue(client.canAnswer(card))
        assertNull(client.resume(card))
        assertNotNull(client.answer(card, HeldTaskAnswer.Text("Cap at 5 minutes")))
        val command = sent.single().command()
        assertEquals("held_task.answer", command.getString("type"))
        assertEquals(agent, command.getString("agent"))
        assertEquals(card.task, command.getString("task"))
        assertEquals(card.revision, command.getLong("revision"))
        assertEquals("text", command.getJSONObject("answer").getString("kind"))
        assertEquals("Cap at 5 minutes", command.getJSONObject("answer").getString("text"))
        assertFalse(command.has("episode"))
    }

    @Test fun sync_does_not_turn_an_unconfirmed_answer_into_a_resolved_outcome() {
        val row = OpenItem.from(host, snapshotRow())
        val sent = mutableListOf<HeldTaskRequest>()
        val client = heldClient({ quietGate(it, row, HoldStatus("current"), indexFresh = true) }, sent)
        val id = client.answer(card, HeldTaskAnswer.Agent)!!
        assertTrue(client.failure(host, id, "unconfirmed", "Host details"))
        assertEquals("mac could not confirm the answer outcome. Refreshing…", client.notes[card.key])
        assertFalse(client.canAnswer(card))
        client.merge(card)
        client.synced(host)
        assertEquals("Checked: mac still lists this task as held. The earlier answer outcome is unknown.", client.notes[card.key])
        assertEquals(1, sent.size)
    }

    // E1: a legacy card (no gate) keeps today's answer and Resume.
    @Test fun a_legacy_card_keeps_its_paths() {
        val sent = mutableListOf<HeldTaskRequest>()
        val client = heldClient({ null }, sent)
        assertTrue(client.offersResume(card))
        assertEquals("Held · waiting for you", client.status(card))
        assertNotNull(client.answer(card, HeldTaskAnswer.Agent))
    }

    // E2: the reminder is generic, routes nowhere, and never moves a conversation's push cursor.
    @Test fun a_decision_reminder_is_generic_and_independent_of_the_message_cursor() {
        val plain = JSONObject().put("kind", "held_decision_reminder").put("text", "Secret decision text")
            .put("agent", agent).put("conversation", "home.lab.main").toString().toByteArray()
        val preview = Push.preview(host, 7, plain)!!
        assertTrue(preview.reminder)
        assertEquals(Push.REMINDER_TEXT, preview.text)
        assertEquals("", preview.agent)
        assertEquals("", preview.conversation)
        val decision = Push.decide(
            data = mapOf("v" to "1", "host" to host, "seq" to "7", "preview" to "x"),
            hosts = listOf(fixture()), decode = { byteArrayOf(1) }, unwrap = { it }, open = { _, _, _, _ -> plain },
            lastShown = { _, _ -> 100L },
        )
        assertEquals(PushDecision.Show(preview), decision)
        // A message preview still needs its agent and conversation.
        assertNull(Push.preview(host, 7, JSONObject().put("text", "hi").toString().toByteArray()))
        assertTrue(HELD_TASK_DECISIONS in DEVICE_CAPABILITIES)
    }

    private fun fixture() = Host(host, "https://example.invalid", ByteArray(32), "device", byteArrayOf(), "fixture", byteArrayOf())

    private fun stage(label: String, vararg fields: Pair<String, Any?>) = JSONObject().put("label", label).apply { fields.forEach { (k, v) -> put(k, v) } }

    private fun snapshot(revision: Long, vararg features: JSONObject) =
        JSONObject().put("revision", revision).put("observed_at", 1_000).put("features", JSONArray(features.toList()))

    private fun feature(id: String, vararg stages: JSONObject) = JSONObject().put("id", id).put("label", "Reconnect backoff cap").put("stages", JSONArray(stages.toList()))

    // D1/D3: stages in the reported order, waits and owners as reported, nothing derived.
    @Test fun feature_progress_reads_only_what_is_reported() {
        val read = featureSnapshotOf(snapshot(2, feature("f1",
            stage("Build", "owner" to "Engineer", "status" to "Active", "wait" to "team", "reason" to "Waiting on shared CI"),
            stage("Review", "status" to "Active"),
            stage("Security", "wait" to "weather"),
        )))!!
        val stages = read.features.single().stages
        assertEquals(listOf("Build", "Review", "Security"), stages.map { it.label })
        assertEquals("team", stages[0].wait)
        assertNull("no wait reported", stages[1].wait)
        assertNull("no owner reported, none guessed", stages[1].owner)
        assertEquals("unknown", stages[2].wait)
        assertEquals(StageMark.NotReported, stageMark(stages[2].status))
        assertEquals("Wait not reported", waitLabel("unknown"))
        assertEquals("Waiting on you", waitLabel("person"))
        // Out of bounds: never half shown.
        assertNull(featureSnapshotOf(snapshot(2, *Array(9) { feature("f$it") })))
        assertNull(featureSnapshotOf(snapshot(2, feature("f1"), feature("f1"))))
        assertNull(featureSnapshotOf(snapshot(2, feature("f1", stage(" ​ ")))))
        assertNull(featureSnapshotOf(snapshot(0, feature("f1"))))
    }

    // D2/D3: an older revision never reverses a newer one; unsupported and unknown are told apart.
    @Test fun an_older_feature_report_never_replaces_a_newer_one() {
        val sent = mutableListOf<JSONObject>()
        val client = FeatureProgressClient(send = { _, m -> sent += m; true }, connected = { true }, supported = { it == host })
        assertFalse(client.refresh("mini", agent))
        fun reply(availability: String, snapshot: JSONObject?) {
            client.refresh(host, agent)
            client.received(host, message("feature_progress", "of" to sent.last().getString("id"), "agent" to agent, "availability" to availability, "snapshot" to snapshot))
        }
        val key = AgentKey(host, agent)
        reply("current", snapshot(5, feature("f1", stage("Build", "status" to "Done"))))
        reply("current", snapshot(4, feature("f1", stage("Build", "status" to "Active"))))
        assertEquals("Done", client.reports.getValue(key).snapshot!!.features.single().stages.single().status)
        reply("current", snapshot(6))
        assertTrue("a fresh explicit empty report", client.reports.getValue(key).snapshot!!.features.isEmpty())
        reply("unsupported", null)
        assertEquals("unsupported", client.reports.getValue(key).availability)
        assertNull(client.reports.getValue(key).snapshot)
        reply("current", JSONObject().put("revision", 9))
        assertTrue(client.reports.getValue(key).unreadable)
        client.forget(host)
        assertTrue(client.reports.isEmpty())
    }

    // D3 across connections: revisions order one connection only; a restarted bridge's first
    // report replaces what an earlier connection left, and a reply to the old one is dropped.
    @Test fun a_new_connection_reports_fresh_progress_whatever_the_old_revision() {
        val sent = mutableListOf<JSONObject>()
        var online = true
        val client = FeatureProgressClient(send = { _, m -> sent += m; true }, connected = { online }, supported = { it == host })
        val key = AgentKey(host, agent)
        fun ask(): String {
            assertTrue(client.refresh(host, agent))
            return sent.last().getString("id")
        }
        fun answer(id: String, snapshot: JSONObject?, availability: String = "current") =
            client.received(host, message("feature_progress", "of" to id, "agent" to agent, "availability" to availability, "snapshot" to snapshot))
        fun status() = client.reports.getValue(key).snapshot?.features?.single()?.stages?.single()?.status

        answer(ask(), snapshot(7, feature("f1", stage("Build", "status" to "Active"))))
        // Within the connection: an unsupported reply clears the report, not the order.
        answer(ask(), null, availability = "unsupported")
        answer(ask(), snapshot(6, feature("f1", stage("Build", "status" to "Queued"))))
        assertNull("an older revision on the same connection is refused", client.reports.getValue(key).snapshot)
        answer(ask(), snapshot(7, feature("f1", stage("Build", "status" to "Active"))))
        assertEquals("Active", status())

        // A reply to a request of the old connection, after it ended: dropped.
        val old = ask()
        online = false
        client.ended(host)
        assertEquals("last known stays shown while offline", "Active", status())
        online = true
        client.authenticated(host)
        assertFalse(answer(old, snapshot(8, feature("f1", stage("Build", "status" to "Stale")))))
        assertEquals("Active", status())

        // The new connection's revisions start again: its report is the fresh state.
        answer(ask(), snapshot(1, feature("f1", stage("Build", "status" to "Done"))))
        assertEquals("Done", status())
        answer(ask(), snapshot(2, feature("f1", stage("Build", "status" to "Merged"))))
        assertEquals("Merged", status())
        answer(ask(), snapshot(1, feature("f1", stage("Build", "status" to "Done"))))
        assertEquals("and from then on its own order holds", "Merged", status())
    }
}

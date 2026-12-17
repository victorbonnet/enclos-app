package io.github.victorbonnet.enclos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A routine's result (enclos `docs/protocol.md`, A routine's result): reading its routine and the header it gets. */
class RoutineResultsTest {
    private fun fixture(name: String) = JSONObject(javaClass.getResource("/protocol/$name.json")!!.readText())

    /** A `message` of [kind], with [routine] as its `routine` when given (raw JSON). */
    private fun message(kind: String = "notify", routine: String? = null) = JSONObject(
        """{"v":1,"id":"m-9","type":"message","conversation":"home.lab.main","agent":"lab/main","from":"agent",""" +
            """"text":"All clear.","kind":"$kind","time":1765866791,"seq":51""" +
            (routine?.let { ""","routine":$it""" } ?: "") + "}",
    )

    @Test
    fun the_enclos_fixture_reads_as_a_result_of_its_routine() {
        val line = lineIn(fixture("to_device_message_routine"))
        assertEquals("notify", line.kind)
        assertEquals(RoutineRef("86bd7f8a34da", "runtime-daily-check"), line.routine)
        assertEquals("from runtime-daily-check", ownHeader(line.routine))
    }

    @Test
    fun a_routine_is_read_leniently_and_cleaned() {
        assertEquals(RoutineRef("j1", "Morning brief"), lineIn(message(routine = """{"id":"j1","name":" Morning\nbrief "}""")).routine)
        assertEquals(RoutineRef("j1", null), lineIn(message(routine = """{"id":"j1","name":" ​ "}""")).routine)
        for (raw in listOf("null", "\"j1\"", """{"name":"x"}""", """{"id":""}""", """{"id":"a‮b"}""", """{"id":"${"j".repeat(129)}"}""")) {
            val line = lineIn(message(routine = raw))
            assertNull(raw, line.routine)
            assertEquals("All clear.", line.text)
        }
    }

    @Test
    fun only_a_message_the_agent_sent_on_its_own_is_a_routines_result() {
        for (kind in listOf("reply", "status", "message")) {
            assertNull(kind, lineIn(message(kind, """{"id":"j1","name":"x"}""")).routine)
        }
    }

    @Test
    fun the_header_names_the_routine_when_the_runtime_says_which() {
        assertEquals("on its own", ownHeader(null))
        assertEquals("from a routine", ownHeader(RoutineRef("j1", null)))
        assertEquals("from runtime-daily-check", ownHeader(RoutineRef("j1", "runtime-daily-check")))
        // As the phone keeps it: read back the same.
        for (kept in listOf(RoutineRef("j1", "x"), RoutineRef("j1", null))) assertEquals(kept, RoutineRef.from(kept.json()))
        assertEquals(false, RoutineRef("j1", null).json().has("name"))
    }
}

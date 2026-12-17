package io.github.victorbonnet.enclos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreTest {
    @Test
    fun version_2_gets_a_groups_members_and_each_messages_speaker() {
        assertEquals(
            listOf("ALTER TABLE conversations ADD COLUMN members TEXT", "ALTER TABLE messages ADD COLUMN speaker TEXT") + upgrades(3),
            upgrades(2),
        )
    }

    @Test
    fun version_3_gets_a_conversations_archived_state_and_revision() {
        assertEquals(
            listOf(
                "ALTER TABLE conversations ADD COLUMN archived INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE conversations ADD COLUMN revision INTEGER NOT NULL DEFAULT 0",
            ) + upgrades(4),
            upgrades(3),
        )
    }

    @Test
    fun version_4_gets_an_agents_display_name_and_its_revision() {
        assertEquals(
            listOf(
                "ALTER TABLE agents ADD COLUMN display_name TEXT",
                "ALTER TABLE agents ADD COLUMN name_revision INTEGER NOT NULL DEFAULT 0 CHECK(name_revision>=0)",
            ) + upgrades(5),
            upgrades(4),
        )
    }

    @Test
    fun version_5_gets_questions_and_each_messages_link_to_one() {
        val steps = upgrades(5)
        assertEquals("ALTER TABLE messages ADD COLUMN question TEXT", steps.first())
        assertTrue(steps[1].startsWith("CREATE TABLE questions ("))
        assertEquals(2 + upgrades(6).size, steps.size)
    }

    @Test
    fun version_7_gets_held_tasks_and_each_messages_link_to_one() {
        val steps = upgrades(7)
        assertEquals("ALTER TABLE messages ADD COLUMN held_task TEXT", steps.first())
        assertTrue(steps[1].startsWith("CREATE TABLE held_tasks ("))
        // Later versions append their own steps after these.
        assertEquals(steps.drop(2), upgrades(8))
    }

    @Test
    fun version_11_gets_each_messages_task_event() {
        assertEquals(listOf("ALTER TABLE messages ADD COLUMN task_event TEXT") + upgrades(12), upgrades(11))
    }

    @Test
    fun version_12_gets_each_messages_routine_then_its_spoken_mark_and_what_was_heard() {
        val spoken = listOf("ALTER TABLE messages ADD COLUMN spoken INTEGER NOT NULL DEFAULT 0", "ALTER TABLE messages ADD COLUMN heard TEXT")
        assertEquals(listOf("ALTER TABLE messages ADD COLUMN routine TEXT") + spoken + upgrades(14), upgrades(12))
        assertEquals("a voice mode test build's version 13 has no routine", listOf("ALTER TABLE messages ADD COLUMN routine TEXT") + spoken + upgrades(14), upgrades(13))
    }

    @Test
    fun version_14_gets_each_messages_voice_conversation() {
        assertEquals(listOf("ALTER TABLE messages ADD COLUMN voice TEXT", "ALTER TABLE messages ADD COLUMN voice_summary INTEGER NOT NULL DEFAULT 0") + upgrades(15), upgrades(14))
    }

    @Test
    fun version_15_gets_held_task_fences() {
        val steps = upgrades(15)
        assertEquals(1, steps.size)
        assertTrue(steps.single().startsWith("CREATE TABLE held_task_fences ("))
    }

    @Test
    fun version_1_goes_through_each_step_in_order() {
        assertEquals(listOf("ALTER TABLE conversations ADD COLUMN home INTEGER NOT NULL DEFAULT 0") + upgrades(2), upgrades(1))
        assertEquals(emptyList<String>(), upgrades(STORE_VERSION))
    }

    @Test
    fun an_upgrade_only_adds_columns_a_new_database_has_too() {
        val adding = Regex("""ALTER TABLE (\w+) ADD COLUMN (.+)""")
        for (statement in upgrades(1)) {
            // A table added whole: a new database creates the same.
            if (statement.startsWith("CREATE TABLE ")) {
                assertTrue("a new database lacks: $statement", statement in CREATE || statement == "CREATE TABLE open_item_hosts (host TEXT PRIMARY KEY)")
                continue
            }
            if (statement == "INSERT OR IGNORE INTO open_item_hosts(host) SELECT DISTINCT host FROM open_items") continue
            val (table, column) = adding.matchEntire(statement)?.destructured ?: error("not an addition: $statement")
            val created = CREATE.first { it.startsWith("CREATE TABLE $table (") }
            assertTrue("$table lacks $column", created.contains(column))
        }
    }
}

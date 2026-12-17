package io.github.victorbonnet.enclos

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class LegacyGoalCleanupTest {
    @Test fun startupDeletesOnlyLegacyGoalPreferencesEvenWithoutAHost() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val goalFile = File(app.dataDir, "shared_prefs/agent-goals.xml")
        val conversation = Conversation("mac", "lab/coder", "home")
        val question = QuestionInfo(
            "mac", "q-1", "Choose", listOf("One", "Two"), false,
            conversation.id, conversation.agent, QuestionState.Pending, 0,
        )
        val result = Line(
            1, conversation.agent, "Scheduled report", "notify", 1,
            routine = RoutineRef("r-1", "Goal review"),
        )
        val task = AgentTask(
            "mac", "t-1", "Ordinary task", conversation.agent, null,
            conversation.id, TaskState.Running, 1, null,
        )
        val taskPrefs = app.getSharedPreferences("tasks", Context.MODE_PRIVATE)
        val unrelated = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val cachedTask = task.json().toString()
        assertTrue(taskPrefs.edit().putString("mac/lab/t-1", cachedTask).commit())
        assertTrue(unrelated.edit().putString("fixture", "keep").commit())
        val store = Store(app)
        try {
            store.conversation(conversation)
            store.message(conversation.host, conversation.id, result)
            store.question(question)
        } finally {
            store.close()
        }

        // Two launches with legacy data (including a re-created file), then a clean launch.
        repeat(3) { launch ->
            if (launch < 2) {
                val legacy = app.getSharedPreferences("agent-goals", Context.MODE_PRIVATE)
                assertTrue(legacy.edit().putString("mac/lab/coder", "legacy goal").commit())
                assertTrue(goalFile.isFile)
            }
            val model = fixtureModel()
            try {
                assertTrue(model.ready)
                assertTrue(model.paired.isEmpty())
                assertFalse(model.connected(conversation.host))
                assertFalse("legacy preference file survives launch ${launch + 1}", goalFile.exists())
                assertEquals(mapOf("mac/lab/t-1" to cachedTask), taskPrefs.all)
                assertEquals(mapOf("fixture" to "keep"), unrelated.all)
                assertEquals(listOf(conversation), model.conversations.toList())
                assertEquals(listOf(result), model.lines[conversation.id])
                assertEquals(listOf(question), model.field<Store>("store").recent().questions)
                assertTrue(model.routines.pending.isEmpty())
            } finally {
                model.endFixture()
            }
        }
    }
}

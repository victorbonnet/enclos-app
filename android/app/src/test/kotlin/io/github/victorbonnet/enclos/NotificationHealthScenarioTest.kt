package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Component-only checks of the notification health pieces, on synthetic inputs: the pure
 * [notificationProblem], a [NotificationHealth] built from fake host and read lambdas, and the
 * [NotificationNotice] composable. Nothing here reads the phone's notification settings,
 * Firebase, a pairing or an Activity: what the phone actually reports, and what the notice's own
 * action (the private `fix`, which starts the system's settings or asks Firebase for a token)
 * does, are outside this class, and its action is never clicked here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class NotificationHealthScenarioTest {
    @get:Rule val compose = createComposeRule()

    private val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test fun every_input_combination_gives_the_first_problem_in_precedence_order() {
        val silencedHosts = listOf("mac", "pi")
        for (configured in listOf(true, false)) for (allowed in listOf(true, false)) for (silenced in listOf(true, false)) for (tokenMissed in listOf(true, false)) {
            val expected: NotificationProblem? = when {
                !configured -> NotificationProblem.NoPush
                !allowed -> NotificationProblem.Off
                silenced -> NotificationProblem.NeedsYouOff(silencedHosts)
                tokenMissed -> NotificationProblem.NoToken
                else -> null
            }
            assertEquals(
                "configured=$configured allowed=$allowed silenced=$silenced tokenMissed=$tokenMissed",
                expected,
                notificationProblem(configured, allowed, if (silenced) silencedHosts else emptyList(), tokenMissed),
            )
        }
    }

    @Test fun paired_inputs_pin_each_step_of_the_precedence() {
        // NoPush dominates every other fault.
        assertEquals(NotificationProblem.NoPush, notificationProblem(configured = false, allowed = false, silenced = listOf("mac"), tokenMissed = true))
        assertEquals(NotificationProblem.NoPush, notificationProblem(configured = false, allowed = true, silenced = emptyList(), tokenMissed = false))
        // Off over a silenced channel and a missing token; and alone.
        assertEquals(NotificationProblem.Off, notificationProblem(configured = true, allowed = false, silenced = listOf("mac"), tokenMissed = true))
        assertEquals(NotificationProblem.Off, notificationProblem(configured = true, allowed = false, silenced = emptyList(), tokenMissed = false))
        // A silenced channel over a missing token; and alone, carrying exactly the silenced hosts.
        assertEquals(NotificationProblem.NeedsYouOff(listOf("mac")), notificationProblem(configured = true, allowed = true, silenced = listOf("mac"), tokenMissed = true))
        assertEquals(NotificationProblem.NeedsYouOff(listOf("mac", "pi")), notificationProblem(configured = true, allowed = true, silenced = listOf("mac", "pi"), tokenMissed = false))
        // A missing token only when all else is well.
        assertEquals(NotificationProblem.NoToken, notificationProblem(configured = true, allowed = true, silenced = emptyList(), tokenMissed = true))
        // All well: no problem.
        assertNull(notificationProblem(configured = true, allowed = true, silenced = emptyList(), tokenMissed = false))
    }

    @Test fun each_problem_has_its_exact_words_and_action() {
        with(NotificationProblem.NoPush) {
            assertEquals("This build gets no notifications", title)
            assertEquals("It was made without push settings. Open Enclos to see what needs you.", text)
            assertNull(action)
        }
        with(NotificationProblem.Off) {
            assertEquals("Notifications are off", title)
            assertEquals("Enclos cannot tell you when an agent needs you.", text)
            assertEquals("Open settings", action)
        }
        with(NotificationProblem.NeedsYouOff(listOf("mac", "pi"))) {
            assertEquals("Needs you notifications are off", title)
            assertEquals("Enclos cannot tell you when a decision waits on mac, pi.", text)
            assertEquals("Open settings", action)
        }
        with(NotificationProblem.NoToken) {
            assertEquals("This phone is not registered for notifications", title)
            assertEquals(
                "Google's push service did not answer, so hosts cannot reach this phone while Enclos is closed. Check the network and Google Play services.",
                text,
            )
            assertEquals("Try again", action)
        }
    }

    @Test fun health_reads_only_with_paired_hosts_and_keeps_a_dismissed_notice_hidden_until_the_problem_changes() {
        var hosts = emptyList<String>()
        var answer: NotificationProblem? = NotificationProblem.Off
        val reads = mutableListOf<List<String>>()
        val health = NotificationHealth({ hosts }) { paired -> reads += paired; answer }

        assertNull("nothing before the first read", health.problem)
        assertNull(health.notice)
        assertTrue(reads.isEmpty())

        health.refresh()
        assertNull("no paired host: no problem", health.problem)
        assertNull(health.notice)
        assertTrue("no paired host: the phone is not read", reads.isEmpty())

        hosts = listOf("mac")
        health.refresh()
        assertEquals(listOf(listOf("mac")), reads)
        assertEquals(NotificationProblem.Off, health.problem)
        assertEquals(NotificationProblem.Off, health.notice)

        health.dismiss()
        assertNull("dismissed: the notice goes", health.notice)
        assertEquals("dismissed: the problem stays", NotificationProblem.Off, health.problem)

        health.refresh()
        assertEquals(2, reads.size)
        assertNull("the same problem read again stays hidden", health.notice)
        assertEquals(NotificationProblem.Off, health.problem)

        answer = NotificationProblem.NeedsYouOff(listOf("mac"))
        health.refresh()
        assertEquals("another problem shows again", NotificationProblem.NeedsYouOff(listOf("mac")), health.notice)

        health.dismiss()
        answer = NotificationProblem.NeedsYouOff(listOf("mac"))
        health.refresh()
        assertNull("an equal NeedsYouOff is the same problem", health.notice)

        answer = NotificationProblem.NeedsYouOff(listOf("mac", "pi"))
        health.refresh()
        assertEquals("other silenced hosts are another problem", NotificationProblem.NeedsYouOff(listOf("mac", "pi")), health.notice)

        answer = null
        health.refresh()
        assertNull(health.problem)
        assertNull(health.notice)
    }

    @Test fun each_visible_notice_shows_its_title_body_action_and_a_working_dismiss() {
        val problems = listOf(
            NotificationProblem.NoPush,
            NotificationProblem.Off,
            NotificationProblem.NeedsYouOff(listOf("mac", "pi")),
            NotificationProblem.NoToken,
        )
        val shown = mutableStateOf(problems.first())
        val dismissed = mutableListOf<NotificationProblem>()
        compose.setContent { EnclosTheme(dark = false) { NotificationNotice(shown.value) { dismissed += shown.value } } }

        for (problem in problems) {
            compose.runOnIdle { shown.value = problem }
            // Title and body are read as one label.
            compose.onNode(hasText(problem.title) and hasText(problem.text)).assertExists()
            val action = problem.action
            if (action == null) {
                for (word in listOf("Open settings", "Try again")) compose.onNodeWithText(word).assertDoesNotExist()
            } else {
                compose.onNodeWithText(action).assertExists().assertHasClickAction().assert(button)
            }
            compose.onNodeWithText("Reconnect").assertDoesNotExist()
            compose.onNodeWithText("Dismiss").assertHasClickAction().assert(button).performClick()
            compose.runOnIdle { assertEquals(problem, dismissed.last()) }
        }
        compose.runOnIdle { assertEquals(problems, dismissed) }
    }

    @Test fun the_notice_driven_by_health_goes_on_dismiss_stays_gone_on_refresh_and_returns_for_another_problem() {
        var answer: NotificationProblem? = NotificationProblem.Off
        val health = NotificationHealth({ listOf("mac") }) { answer }
        health.refresh()
        compose.setContent { EnclosTheme(dark = false) { health.notice?.let { NotificationNotice(it, health::dismiss) } } }

        compose.onNode(hasText("Notifications are off") and hasText("Enclos cannot tell you when an agent needs you.")).assertExists()
        compose.onNodeWithText("Dismiss").performClick()
        compose.onNodeWithText("Notifications are off").assertDoesNotExist()
        compose.onNodeWithText("Dismiss").assertDoesNotExist()
        compose.runOnIdle { assertEquals(NotificationProblem.Off, health.problem) }

        compose.runOnIdle { health.refresh() }
        compose.onNodeWithText("Notifications are off").assertDoesNotExist()

        compose.runOnIdle {
            answer = NotificationProblem.NoToken
            health.refresh()
        }
        compose.onNode(hasText(NotificationProblem.NoToken.title) and hasText(NotificationProblem.NoToken.text)).assertExists()
        compose.onNodeWithText("Try again").assertExists()

        // All well: no notice at all, so no action, no dismiss and no reconnect.
        compose.runOnIdle {
            answer = null
            health.refresh()
        }
        compose.onNodeWithText(NotificationProblem.NoToken.title).assertDoesNotExist()
        compose.onNodeWithText("Dismiss").assertDoesNotExist()
        compose.onNodeWithText("Reconnect").assertDoesNotExist()
    }
}

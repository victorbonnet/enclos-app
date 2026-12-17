package io.github.victorbonnet.enclos

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Calling an agent from its conversation, through the app's real screens: the call's view, leaving it on, and ending it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class CallScreensTest {
    @get:Rule val compose = createComposeRule()
    private val model = fixtureModel()
    private val phone = FakeVoicePhone()
    private lateinit var back: OnBackPressedDispatcher

    @After fun end() {
        model.voice.stop()
        model.outgoing.clear()
        model.endFixture()
    }

    private fun call() {
        val agent = Agent("fixture-host", "box/agent", "hermes", listOf("voice"), displayName = "Ada")
        FakeBridge().attach(model, agent.host)
        model.paired.add(fixtureHost(agent.host))
        model.agents.add(agent)
        model.voice.phone = phone
        val id = model.newConversation(agent)
        val c = model.conversations.single { it.id == id }
        model.openedConversation.value = ConversationKey(c.host, c.id)
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            EnclosTheme(dark = false) { Screens(model) { _, _ -> } }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Call").assertIsDisplayed()
        compose.runOnIdle { assertNull(model.voice.start(c)) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Minimise the call").assertIsDisplayed()
        compose.onNodeWithText("Calling…").assertIsDisplayed()
    }

    @Test fun a_call_left_stays_on_under_a_bar_that_leads_back_to_it() {
        call()
        compose.onNodeWithContentDescription("Minimise the call").performClick()
        compose.waitForIdle()
        assertTrue("the microphone stays open", model.voice.active != null && phone.listening)
        compose.onNodeWithContentDescription("Call").assertDoesNotExist()
        compose.onNodeWithText("On a call with Ada").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Minimise the call").assertIsDisplayed()
        compose.onNodeWithText("On a call with Ada").assertDoesNotExist()
        // Back leaves it on too, and the bar follows to the first screen.
        repeat(2) {
            compose.runOnIdle { back.onBackPressed() }
            compose.waitForIdle()
        }
        compose.onNodeWithText("On a call with Ada").assertIsDisplayed()
        compose.onNodeWithContentDescription("End the call").performClick()
        compose.waitForIdle()
        assertNull(model.voice.active)
        assertFalse(phone.listening)
        compose.onNodeWithText("On a call with Ada").assertDoesNotExist()
    }

    @Test fun ending_the_call_goes_back_to_its_conversation() {
        call()
        compose.onNodeWithText("End").performClick()
        compose.waitForIdle()
        assertNull(model.voice.active)
        compose.onNodeWithContentDescription("Call").assertIsDisplayed()
    }
}

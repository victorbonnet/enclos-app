package io.github.victorbonnet.enclos

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.LocalAgentPictures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h720dp")
class DotAvatarsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun choices_survive_restart_and_forgetting_one_host_leaves_the_other_alone() {
        val prefs = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("dots-test", 0)
        val a = PhotoKey("host", "lab/worker")
        val b = PhotoKey("host/lab", "worker")
        val dots = DotChoices(prefs)
        dots.select(a, DotPattern.Bloom)
        dots.select(b, DotPattern.Wave)
        val restored = DotChoices(prefs)
        assertEquals(DotPattern.Bloom, restored.saved[a])
        restored.forget(a.host)
        assertEquals(mapOf(b to DotPattern.Wave), DotChoices(prefs).saved.toMap())
        assertEquals(DotPattern.defaultFor(a), DotPattern.defaultFor(a.copy()))
    }

    @Test fun preview_cancel_save_and_restore_leave_the_shared_bitmap_untouched() {
        val model = fixtureModel()
        val agent = Agent("host", "lab/worker", "hermes", emptyList(), avatarRevision = 1, avatarVersion = "shared")
        val key = agent.photoKey
        val images = model.agentImages
        val original = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            model.agents.add(agent)
            images.listed(agent.host, listOf(agent))
            images.pictures[key] = original
            compose.setContent {
                CompositionLocalProvider(LocalAgentPictures provides images.pictures, LocalDotChoices provides images.dots.saved) {
                    EnclosTheme(dark = false) { EditableAgentPhoto(model, agent, false) }
                }
            }
            val avatar = compose.onNodeWithContentDescription("worker's avatar")
            val wave = compose.onNodeWithContentDescription("Teal wave")
            avatar.performClick()
            wave.performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithText("Cancel").performClick()
            compose.runOnIdle { assertNull(images.dots.saved[key]) }
            avatar.performClick()
            wave.performScrollTo().performClick()
            compose.onNodeWithText("Save").performClick()
            compose.runOnIdle {
                assertEquals(DotPattern.Wave, images.dots.saved[key])
                assertSame(original, images.pictures[key])
            }
            avatar.performClick()
            compose.onNodeWithText("Use shared photo").performScrollTo().performClick()
            compose.onNodeWithText("Save").performClick()
            compose.runOnIdle {
                assertNull(images.dots.saved[key])
                assertSame(original, images.pictures[key])
            }
        } finally {
            model.endFixture()
        }
    }
}

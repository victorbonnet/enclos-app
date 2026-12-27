package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.victorbonnet.enclos.HostUpdateScreen
import io.github.victorbonnet.enclos.HostUpdateState
import io.github.victorbonnet.enclos.InstalledBuild
import io.github.victorbonnet.enclos.ProxyRecovery
import io.github.victorbonnet.enclos.RestoredService
import io.github.victorbonnet.enclos.RestoredUpdate
import io.github.victorbonnet.enclos.RuntimeRecovery
import io.github.victorbonnet.enclos.UpdateTrack
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws the host update screen's restored state from synthetic values, the
 * same as the approved images', so the two can be compared: the screen is the
 * app's own.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class HostUpdateScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun restoredLightLarge() = compose.drawTall("host-update-restored", "light-w412", "w412dp-h1800dp-xxhdpi", dark = false)
    @Test fun restoredDarkLarge() = compose.drawTall("host-update-restored", "dark-w412", "w412dp-h1800dp-xxhdpi", dark = true)
    @Test fun restoredLightNarrowLargeFont() =
        compose.drawTall("host-update-restored", "light-w320-font-1.3", "w320dp-h1800dp-xxhdpi", dark = false, fontScale = 1.3f)
}

private val restored = HostUpdateState.Restored(
    host = "laptop · personal host",
    update = RestoredUpdate(
        InstalledBuild(UpdateTrack.Release, "1.4.2", 142),
        listOf(
            RestoredService("research", ProxyRecovery.RunningAgain, RuntimeRecovery.Unverified),
            RestoredService("ops", ProxyRecovery.RemainsStopped, RuntimeRecovery.Unverified),
        ),
    ),
)

/**
 * Draws the screen in a window taller than a phone, since it does not fit one,
 * to `<folder>/<screen>/<screen>-<name>.png`; skips itself when the tests run
 * for what they check, so a normal test run writes no image.
 */
private fun ComposeContentTestRule.drawTall(screen: String, name: String, qualifiers: String, dark: Boolean, fontScale: Float = 1f) {
    val folder = screenshotFolder() ?: return assumeTrue("run through `just screenshots`", false)
    RuntimeEnvironment.setQualifiers("+$qualifiers")
    RuntimeEnvironment.setFontScale(fontScale)
    setContent { EnclosTheme(dark = dark) { HostUpdateScreen(restored, back = {}, dismiss = {}) } }
    waitForIdle()
    val file = File(folder, "$screen/$screen-$name.png")
    file.parentFile!!.mkdirs()
    onRoot().captureRoboImage(file.path)
}

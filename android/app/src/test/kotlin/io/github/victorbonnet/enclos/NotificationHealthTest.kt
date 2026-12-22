package io.github.victorbonnet.enclos

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class NotificationHealthTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun each_reason_is_told_apart_and_all_well_says_nothing() {
        assertNull(notificationProblem(configured = true, allowed = true, silenced = emptyList(), tokenMissed = false))
        assertEquals(NotificationProblem.NoPush, notificationProblem(configured = false, allowed = false, silenced = listOf("mac"), tokenMissed = true))
        assertEquals(NotificationProblem.Off, notificationProblem(configured = true, allowed = false, silenced = listOf("mac"), tokenMissed = true))
        assertEquals(NotificationProblem.NeedsYouOff(listOf("mac")), notificationProblem(configured = true, allowed = true, silenced = listOf("mac"), tokenMissed = true))
        assertEquals(NotificationProblem.NoToken, notificationProblem(configured = true, allowed = true, silenced = emptyList(), tokenMissed = true))
    }

    @Test fun a_dismissed_notice_stays_away_until_another_problem_and_the_status_stays() {
        var now: NotificationProblem? = NotificationProblem.Off
        var hosts = emptyList<String>()
        val health = NotificationHealth({ hosts }) { now }
        health.refresh()
        assertNull("no host, nothing to be told of", health.problem)
        hosts = listOf("mac")
        health.refresh()
        assertEquals(NotificationProblem.Off, health.notice)
        health.dismiss()
        health.refresh()
        assertNull(health.notice)
        assertEquals(NotificationProblem.Off, health.problem)
        now = NotificationProblem.NoToken
        health.refresh()
        assertEquals(NotificationProblem.NoToken, health.notice)
    }

    @Test fun each_problem_opens_the_page_that_fixes_it() {
        val off = notificationSettings(app, NotificationProblem.Off)!!
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, off.action)
        assertEquals(app.packageName, off.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        val channel = notificationSettings(app, NotificationProblem.NeedsYouOff(listOf("mac")))!!
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, channel.action)
        assertEquals(Push.reminderChannel("mac"), channel.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertNull(notificationSettings(app, NotificationProblem.NoPush))
        assertNull(notificationSettings(app, NotificationProblem.NoToken))
    }

    @Test fun the_phones_own_state_is_read() {
        // A JVM test's build has no Firebase settings unless its environment gives them.
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(Push.reminderChannel("mac"), "Needs you", NotificationManager.IMPORTANCE_NONE))
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val health = NotificationHealth.of(app) { listOf("mac") }
        health.refresh()
        assertEquals(if (PushSetup.configured) NotificationProblem.NeedsYouOff(listOf("mac")) else NotificationProblem.NoPush, health.problem)
    }

    @Test fun the_inbox_notice_opens_settings_and_can_be_dismissed() {
        val health = NotificationHealth({ listOf("mac") }) { NotificationProblem.Off }
        health.refresh()
        compose.setContent { EnclosTheme(dark = false) { health.notice?.let { NotificationNotice(it, health::dismiss) } } }
        compose.onNodeWithText("Open settings").performClick()
        compose.runOnIdle { assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(app).nextStartedActivity.action) }
        compose.onNodeWithText("Dismiss").performClick()
        compose.onNodeWithText("Notifications are off").assertDoesNotExist()
    }

    @Test fun settings_keep_the_status_and_its_shortcut() {
        val health = NotificationHealth({ listOf("mac") }) { NotificationProblem.Off }
        health.refresh()
        health.dismiss()
        compose.setContent { EnclosTheme(dark = false) { NotificationSetting(health, paired = true) } }
        compose.onNodeWithText("Notifications are off", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Open settings").assertIsDisplayed()
    }
}

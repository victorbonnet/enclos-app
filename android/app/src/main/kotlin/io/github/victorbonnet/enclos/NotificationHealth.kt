package io.github.victorbonnet.enclos

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.Glyph
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.TextLink
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette

/** Why this phone would not show that an agent needs the person, while the app is closed. */
internal sealed interface NotificationProblem {
    val title: String
    val text: String

    /** What its action says, when something can be done about it on this phone. */
    val action: String?

    /** This build was given no Firebase settings (docs/adr/0010): no push can reach it. */
    data object NoPush : NotificationProblem {
        override val title = "This build gets no notifications"
        override val text = "It was made without push settings. Open Enclos to see what needs you."
        override val action = null
    }

    /** The person refused them, or turned them off for the app. */
    data object Off : NotificationProblem {
        override val title = "Notifications are off"
        override val text = "Enclos cannot tell you when an agent needs you."
        override val action = "Open settings"
    }

    /** The "Needs you" channels of [hosts] are silenced. An agent's own channel is the person's to silence, and no problem. */
    data class NeedsYouOff(val hosts: List<String>) : NotificationProblem {
        override val title = "Needs you notifications are off"
        override val text = "Enclos cannot tell you when a decision waits on ${hosts.joinToString()}."
        override val action = "Open settings"
    }

    /** Firebase gave no token, so the hosts have nowhere to push to. */
    data object NoToken : NotificationProblem {
        override val title = "This phone is not registered for notifications"
        override val text = "Google's push service did not answer, so hosts cannot reach this phone while Enclos is closed. Check the network and Google Play services."
        override val action = "Try again"
    }
}

/** The first thing to put right, from what no setting on the phone can change to what may pass by itself. */
internal fun notificationProblem(configured: Boolean, allowed: Boolean, silenced: List<String>, tokenMissed: Boolean): NotificationProblem? = when {
    !configured -> NotificationProblem.NoPush
    !allowed -> NotificationProblem.Off
    silenced.isNotEmpty() -> NotificationProblem.NeedsYouOff(silenced)
    tokenMissed -> NotificationProblem.NoToken
    else -> null
}

/** Whether notifications can reach the person, read again whenever the app comes back to the screen. */
internal class NotificationHealth(
    private val hosts: () -> List<String>,
    private val read: (List<String>) -> NotificationProblem?,
) {
    /** Null too until first read. */
    var problem by mutableStateOf<NotificationProblem?>(null)
        private set
    private var dismissed by mutableStateOf<NotificationProblem?>(null)

    /** What the Inbox shows: until the app starts again, not the one the person dismissed. */
    val notice: NotificationProblem? get() = problem.takeIf { it != dismissed }

    fun refresh() {
        problem = hosts().takeIf { it.isNotEmpty() }?.let(read)
    }

    fun dismiss() {
        dismissed = problem
    }

    companion object {
        fun of(context: Context, hosts: () -> List<String>) = NotificationHealth(hosts) { paired ->
            val manager = context.getSystemService(NotificationManager::class.java)
            notificationProblem(
                configured = PushSetup.configured,
                allowed = Notifier.allowed(context) && manager?.areNotificationsEnabled() != false,
                // A channel not made yet is not silenced.
                silenced = paired.filter {
                    manager?.getNotificationChannel(Push.reminderChannel(it))?.importance == NotificationManager.IMPORTANCE_NONE
                },
                tokenMissed = PushTokens.missed && PushTokens.current(context) == null,
            )
        }
    }
}

/** The system's page for [problem]: the app's notifications, or the silenced channel. */
internal fun notificationSettings(context: Context, problem: NotificationProblem): Intent? = when (problem) {
    NotificationProblem.Off -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    is NotificationProblem.NeedsYouOff -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, Push.reminderChannel(problem.hosts.first()))
    NotificationProblem.NoPush, NotificationProblem.NoToken -> null
}

/** Does what [problem]'s action says. Back from the system's settings, the app reads its state again. */
private fun fix(context: Context, problem: NotificationProblem) {
    val page = notificationSettings(context, problem) ?: return PushSetup.askToken(context)
    try {
        context.startActivity(page)
    } catch (_: ActivityNotFoundException) {
        // A phone without that page: the app's own, from which its notifications are reached.
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }
}

/** The Inbox's notice, until the problem is gone or, for this run of the app, dismissed. */
@Composable
internal fun NotificationNotice(problem: NotificationProblem, dismiss: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Glyph(Glyphs.alert, palette.text, Modifier.padding(top = 2.dp), size = 16.dp)
        Column(Modifier.weight(1f)) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(problem.title, style = Type.label, color = palette.text)
                Text(problem.text, style = Type.small, color = palette.textMuted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                problem.action?.let { TextLink(it) { fix(context, problem) } }
                TextLink("Dismiss", dismiss)
            }
        }
    }
}

/** The status of notifications in Settings: always there, dismissed in the Inbox or not. */
@Composable
internal fun NotificationSetting(health: NotificationHealth, paired: Boolean) {
    val context = LocalContext.current
    val problem = health.problem
    SettingRow {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(problem?.title ?: if (paired) "On" else "No host paired", style = Type.name, color = palette.text)
            Text(
                problem?.text ?: if (paired) {
                    "A host given its push key (enclos app push key) tells this phone when an agent needs you while Enclos is closed."
                } else {
                    "Notifications come from the hosts this phone is paired with."
                },
                style = Type.small,
                color = palette.textMuted,
            )
        }
        if (problem != null) problem.action?.let { TextLink(it) { fix(context, problem) } }
    }
}

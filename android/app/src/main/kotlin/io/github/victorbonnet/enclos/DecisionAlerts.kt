package io.github.victorbonnet.enclos

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import org.json.JSONObject

/**
 * Which pushes ask the person for a decision, and what identifies their notifications: apart from
 * the messages of the same conversation, so neither replaces, mutes nor outdates the other.
 */
internal object DecisionAlerts {
    /** What every bridge begins such a preview with. */
    private const val PREFIX = "Needs you:"

    /** What a bridge puts before [PREFIX] when the decision has files this phone would not show. */
    private const val FILES_WARNING = "Files cannot be shown with this question."

    /** The sealed preview's `kind`s that are decisions: the kinds of `open_items`, and one word for them all. */
    private val KINDS = setOf<Any?>("needs_you", "question", "runtime_approval", "held_task", "policy_request")

    /** Those that never are, whatever their text begins with. */
    private val MESSAGES = setOf<Any?>("message", "reply", "notify", "routine_result", "routine_success")

    const val POLICY_REQUEST = "policy_request"

    /**
     * Whether a preview asks for a decision: its host says so ([kind]), or, from a host that sends
     * no `kind` the app knows, its [text] begins as every bridge writes one. An agent can begin a
     * message with these words too: that only puts its message on the channel its real questions
     * already use, under its own name. It opens the conversation, and nothing is decided from it.
     */
    fun isDecision(kind: Any?, text: String): Boolean = when (kind) {
        in KINDS -> true
        in MESSAGES -> false
        else -> text.removePrefix(FILES_WARNING).trimStart().startsWith(PREFIX)
    }

    /**
     * The decision [json] holds, or null when it is none (or lacks what it needs). A policy request
     * is answered from Needs you, so its conversation, which it may not have, is left out; its
     * agent may be missing too. Any other decision names both. [name] reads one, or null when it
     * is not fit to show.
     */
    fun preview(host: String, seq: Long, json: JSONObject, name: (String) -> String?): PushPreview? {
        val text = json.optString("text")
        val kind = json.opt("kind")
        if (!isDecision(kind, text)) return null
        if (kind == POLICY_REQUEST) return PushPreview(host, name("agent").orEmpty(), "", text, seq, decision = true)
        return PushPreview(host, name("agent") ?: return null, name("conversation") ?: return null, text, seq, decision = true)
    }

    /** Where the `seq` of the last decision shown in a conversation is kept: a later message does not outdate it. */
    fun shownKey(host: String, conversation: String) = shownPrefix(host) + conversation

    fun shownPrefix(host: String) = "decided.$host/"

    /** The tag of a host's decisions. A host's name holds no `/`, so it is never the tag of a host's messages. */
    fun tag(host: String) = "$host/needs-you"

    /** A decision's notification under its [tag]: one per conversation, and one for the host's policy requests (no conversation). */
    fun id(conversation: String) = if (conversation.isEmpty()) 0 else Push.notificationId(conversation)

    /** The title and text: with the app lock on, that something needs the person and nothing else. */
    fun words(preview: PushPreview, locked: Boolean): Pair<String, String> {
        if (locked) return Push.REMINDER_TITLE to LOCKED_TEXT
        val text = Push.shown(preview.text, locked = false)
        return preview.agent.ifEmpty { Push.REMINDER_TITLE } to if (text == Push.GENERIC) LOCKED_TEXT else text
    }

    const val LOCKED_TEXT = "Needs you: open Enclos to review it."

    /** The notifications of [host]'s decisions that [items], its whole and current list, still backs. */
    fun waiting(items: Collection<OpenItem>): Set<Int> = items.filter(::asks)
        .mapTo(HashSet()) { id(if (it.kind == POLICY_REQUEST) "" else it.conversation.orEmpty()) }

    /** Whether [item] still waits for the person: not expired, nor the team's. */
    private fun asks(item: OpenItem) = !item.expired && item.waitsOn != WaitsOn.Team

    /** Whether a held decision still waits: what the host's generic reminder is about. */
    fun holds(items: Collection<OpenItem>): Boolean = items.any { it.kind == "held_task" && asks(it) }
}

/** Shows decisions on their host's "Needs you" channel, and takes them away once they are made. */
internal object DecisionNotifier {
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** Shows [preview]; whether it was shown. */
    fun show(context: Context, preview: PushPreview): Boolean {
        val manager = manager(context) ?: return false
        if (!Notifier.allowed(context) || !manager.areNotificationsEnabled()) {
            Log.w("enclos", "decision not shown: notifications are off for the app")
            return false
        }
        val host = preview.host
        val channel = needsYouChannel(manager, host)
        val locked = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("lock", false)
        val (title, text) = DecisionAlerts.words(preview, locked)
        val id = DecisionAlerts.id(preview.conversation)
        val address = Uri.Builder().scheme("enclos-notification").authority(host).appendPath("needs-you")
        val open = Intent(context, MainActivity::class.java).putExtra(Notifier.EXTRA_HOST, host)
        if (preview.conversation.isEmpty()) {
            open.setAction(Notifier.OPEN_NEEDS_YOU).setData(address.appendPath("policy-requests").build())
        } else {
            open.setAction(Notifier.OPEN_CONVERSATION).setData(address.appendPath("in").appendPath(preview.conversation).build())
                .putExtra(Notifier.EXTRA_CONVERSATION, preview.conversation)
        }
        val tap = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val public = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(Push.REMINDER_TITLE)
            .setContentText(DecisionAlerts.LOCKED_TEXT)
            .build()
        val notification = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        manager.notify(DecisionAlerts.tag(host), id, notification)
        return true
    }

    /** [host]'s "Needs you" channel, made if it is not there: a person who silenced it keeps it so. */
    fun needsYouChannel(manager: NotificationManager, host: String): String {
        val channel = Push.reminderChannel(host)
        manager.createNotificationChannel(
            NotificationChannel(channel, "Needs you on $host", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Decisions waiting on you, on $host"
            },
        )
        return channel
    }

    /** [items] is all that waits on [host] now, as it says over the open connection: the notifications of the rest go. */
    fun settled(context: Context, host: String, items: Collection<OpenItem>) {
        val manager = manager(context) ?: return
        val waiting = DecisionAlerts.waiting(items)
        manager.activeNotifications.filter { it.tag == DecisionAlerts.tag(host) && it.id !in waiting }
            .forEach { manager.cancel(it.tag, it.id) }
        if (!DecisionAlerts.holds(items)) manager.cancel(host, Push.REMINDER_ID)
    }

    /** The person opened [conversation]: its decisions are before them. */
    fun opened(context: Context, host: String, conversation: String) {
        manager(context)?.cancel(DecisionAlerts.tag(host), DecisionAlerts.id(conversation))
    }
}

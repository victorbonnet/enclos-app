package io.github.victorbonnet.enclos

internal enum class DecisionLocation { NeedsYou, Waiting, Gone }

/** A newer or unversioned index entry wins over a cached answer. */
internal fun decisionLocation(card: HeldTask?, row: OpenItem?): DecisionLocation {
    if (row?.waitsOnTeam == true || row?.expired == true) return DecisionLocation.Gone
    if (card?.state == HeldTaskState.Answered) {
        if (row == null) return DecisionLocation.Waiting
        val revision = row.version.removePrefix("held:").toLongOrNull()
        if (revision != null && revision <= card.revision) return DecisionLocation.Waiting
    }
    return if (row == null) DecisionLocation.Gone else DecisionLocation.NeedsYou
}

internal fun waitingOnAgents(cards: Collection<HeldTask>, index: Map<String, OpenItem>): List<HeldTask> =
    cards.filter { decisionLocation(it, index[heldItemKey(it)]) == DecisionLocation.Waiting }
        .sortedWith(compareBy({ it.since }, { it.host }, { it.agent }, { it.task }))

internal const val FOLLOW_UP_PAGE = 10

internal class FollowUpPage(cards: List<HeldTask>, conversations: List<Conversation>, limit: Int) {
    private val homes = conversations.filter { it.home }.map { Triple(it.host, it.agent, it.id) }.toSet()
    private val available = cards.filter { Triple(it.host, it.agent, it.conversation) in homes }
    val total = available.size
    val visible = available.take(limit)
    val more = total > visible.size
}

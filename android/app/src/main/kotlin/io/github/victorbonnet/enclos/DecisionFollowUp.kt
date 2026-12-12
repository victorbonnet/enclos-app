package io.github.victorbonnet.enclos

/** Last-known answers. Never interpret a missing decision as a runtime receipt. */
internal fun waitingOnAgents(cards: Collection<HeldTask>, index: Map<String, OpenItem>): List<HeldTask> =
    cards.filter { card ->
        if (card.state != HeldTaskState.Answered) return@filter false
        val row = index[heldItemKey(card)] ?: return@filter true
        val revision = row.version.removePrefix("held:").toLongOrNull() ?: return@filter false
        revision <= card.revision && !row.waitsOnTeam && !row.expired
    }.sortedWith(compareBy({ it.since }, { it.host }, { it.agent }, { it.task }))

internal const val FOLLOW_UP_PAGE = 10

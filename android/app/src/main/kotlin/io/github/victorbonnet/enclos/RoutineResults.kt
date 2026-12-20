package io.github.victorbonnet.enclos

import org.json.JSONObject

/**
 * The routine a message is the result of (enclos `docs/protocol.md`, A
 * routine's result): the runtime's [id] for it, and its [name] when the
 * result was sent. Both come from the sandbox: shown as plain text, on one
 * line.
 */
data class RoutineRef(val id: String, val name: String?, val success: Boolean? = null) {
    /** As the phone keeps it: the wire's fields. */
    fun json(): JSONObject = JSONObject().put("id", id).apply { name?.let { put("name", it) }; success?.let { put("success", it) } }

    companion object {
        /**
         * The routine [value] names, read leniently and cleaned again to the
         * bridge's bounds: none without an id the protocol takes (one without a
         * hidden character); a name on one line, cut to 120 characters, and
         * left out when blank.
         */
        fun from(value: Any?): RoutineRef? {
            val o = value as? JSONObject ?: return null
            val id = protocolId(o.opt("id"))?.takeUnless { it.isBlank() || Visible.hasHidden(it) } ?: return null
            val name = (o.opt("name") as? String)?.let { oneLine(it, AgentTask.MAX_TITLE) }?.ifEmpty { null }
            return RoutineRef(id, name, o.opt("success") as? Boolean)
        }
    }
}

/** The header of a message an agent sent on its own: the routine it is the result of, when the runtime says which. */
internal fun ownHeader(routine: RoutineRef?): String = when {
    routine == null -> "on its own"
    routine.name == null -> "from a routine"
    else -> "from ${routine.name}"
}

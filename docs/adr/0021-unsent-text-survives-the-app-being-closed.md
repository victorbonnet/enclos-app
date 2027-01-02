---
status: proposed
---

# Unsent text survives the app being closed

Android closes an app in the background whenever it needs the memory, often seconds after the person left it. What they had written and not sent (a message, an answer to a question, an answer to a held task) lived in memory only and was lost, and so was any trace of a message handed to the connection and not confirmed yet. The held-task answer was kept off the disk on purpose, so that a typed answer would leave no copy; in practice the person writes it again, or believes it was sent.

Decision (proposed): the app keeps **unsent text** in its private preferences, by host and conversation, question or task, beside the history it already keeps there in plain text, and under the same no-backup rules (ADR 0003). At the next start it comes back where it was written. Text that had been handed to the connection and not confirmed comes back marked as possibly not arrived. **Nothing is ever sent again by the app**: the person reads it and decides. An entry is deleted once the host confirms the send, the person empties or discards it, the question or task is settled (for a task, by the next start), the conversation is deleted, the host is forgotten or paired again, or the cache is cleared.

Files do not change: prepared bytes, and the words sent with them, stay in memory only (ADR 0014).

## Consequences

- A phone read with its storage unlocked shows unsent text as it shows the history. Deleting an entry is not a secure erasure.
- A message that arrived just before the app closed can come back marked although the host has it. When the next sync shows it, it leaves the field again if the person did not change it.

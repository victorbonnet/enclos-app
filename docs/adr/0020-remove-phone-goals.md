---
status: proposed
---

# Remove phone-only goal tracking

Supersedes [ADR 0019](0019-phone-goals.md). Remove the Android goal tracker and
its routine template. Agent pages still show tasks reported by the runtime.
During startup the app asynchronously deletes the legacy goal preferences,
including when no host is paired or connected.

## Runtimes

Existing Hermes and OpenClaw routines remain runtime-owned, including routines
created from the old template. The app manages them through the ordinary
Routines controls where the runtime advertises support.

---
status: proposed
---

# The core reads and writes the protocol's messages

[ADR 0001](0001-one-rust-core-and-a-native-app-per-platform.md) (proposed) gives the app one Rust core over enclos's `enclos-protocol` crate so that "the protocol is written and tested once" and "the two ends cannot drift". It then limits the core to cryptography "and nothing else". The two do not fit together. The core does pairing, the Noise handshake and push previews. Every message of the protocol (its types, fields, bounds and validation rules) is read and written a second time in Kotlin over `org.json`, in 36 files, and an iOS app would write it a third time in Swift from `docs/spec.md` and enclos's `docs/protocol.md`.

What keeps Kotlin and the crate together today is a set of tests: copies of enclos's fixtures that must read in the pinned crate, a copy of the list of message types, and the capabilities the app announces. They catch a type or a capability the app does not know. They do not catch a field read differently, a bound that differs, or a message the fixtures do not cover.

## Decision

The core also decodes and encodes the protocol's messages. A message a bridge sends reaches Kotlin or Swift as a typed record the crate already validated, and a message the app sends is built by the crate from typed values.

- **What moves.** Reading a message's fields, their bounds and the rules `docs/protocol.md` gives for them; building a message to send. The crate's own types (`ToDevice`, `FromDevice` and what they carry) are exported through UniFFI, or through thin records where a crate type does not export as it is.
- **What stays in each app.** Everything ADR 0001 leaves there: the connection, storage, screens, and every decision about what to show or do with a message.
- **How it gets there.** One feature's messages at a time. A message type new to the app goes through the core from the start. A type already read in Kotlin moves when its feature is next changed, or when iOS needs it. Until a type has moved, the drift tests above keep holding it.
- The rule that the core "holds no logic of its own beyond the glue" stands: the decoding is the crate's, and the core exports it.

If accepted, this replaces ADR 0001's "and nothing else".

## Considered options

- **Keep the messages in each app, with more shared fixtures.** No change to the build, and iOS can start from the spec. Every rule is still written once per platform, and a rule with no fixture can differ unnoticed.
- **Generate Kotlin and Swift from the crate's types** (a schema the crate emits, then code generation). The apps keep native parsing with no call across the binding per message. It needs a schema the crate does not have and a generator per language, and the validation rules that are code, not shape, would still be written per platform.
- **Move everything at once.** One large change to an app that works, with nothing learnt from a first feature.

## Consequences

- The app can no longer read a message the pinned crate does not know. Today it can read new JSON without moving the pin; after this, a new protocol feature needs the pin moved first. The pin already has to move for the drift tests.
- The binding grows from a handful of functions to the protocol's types, so the generated Kotlin and Swift, and the review of a pin move, grow with it.
- Each message crosses the binding once more than today. Not measured.
- iOS implements no message parsing of its own.
- To verify with the first feature moved: that UniFFI exports the crate's message types (enums with fields, optional fields, nested records) without a hand-written copy of each, and what it costs in binary size.

//! The enclos app's Rust core, exported to Kotlin (and later Swift) through
//! UniFFI: the glue over `enclos-protocol`'s device leg (pairing, Noise,
//! previews). The app's own code builds and reads the JSON messages; what
//! must be right once for every platform lives here.

use std::sync::Mutex;

use enclos_protocol::noise::{Initiator, Session};
use enclos_protocol::{noise, pairing, preview};

uniffi::setup_scaffolding!();

/// Why the core refused.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    #[error("{reason}")]
    Refused { reason: String },
}

fn refused(e: impl std::fmt::Display) -> CoreError {
    CoreError::Refused {
        reason: e.to_string(),
    }
}

/// The core's version, as Cargo knows it.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_owned()
}

/// What a pairing link holds.
#[derive(uniffi::Record)]
pub struct PairLink {
    pub host: String,
    pub url: String,
    pub key: Vec<u8>,
    pub code: Vec<u8>,
    pub expires: u64,
}

/// Reads an `enclos://pair?…` link, from a QR code or typed.
#[uniffi::export]
pub fn parse_pair_link(link: String) -> Result<PairLink, CoreError> {
    let link = pairing::PairLink::parse(link.trim()).map_err(refused)?;
    Ok(PairLink {
        host: link.host,
        url: link.url,
        key: link.key,
        code: link.code,
        expires: link.expires,
    })
}

/// A static X25519 key pair for the device's Noise sessions.
#[derive(uniffi::Record)]
pub struct NoiseKeyPair {
    pub private_key: Vec<u8>,
    pub public_key: Vec<u8>,
}

#[uniffi::export]
pub fn generate_noise_keypair() -> Result<NoiseKeyPair, CoreError> {
    let keys = noise::generate_keypair().map_err(refused)?;
    // The private key leaves its zeroizing wrapper here: the binding takes
    // plain bytes. This copy, the binding's buffer and the app's array are
    // not wiped; scripts/check-snow-zeroize.py does not claim they are.
    Ok(NoiseKeyPair {
        private_key: keys.private.to_vec(),
        public_key: keys.public,
    })
}

/// The pairing code's proof for this session.
#[uniffi::export]
pub fn pairing_proof(code: Vec<u8>, handshake_hash: Vec<u8>) -> Vec<u8> {
    pairing::proof(&code, &handshake_hash)
}

/// Bytes the device's hardware key signs when asking to pair.
#[uniffi::export]
pub fn pairing_signature_message(handshake_hash: Vec<u8>) -> Vec<u8> {
    pairing::Signed::Pair.message(&handshake_hash)
}

/// Bytes the device's hardware key signs when authenticating a paired connection.
#[uniffi::export]
pub fn auth_signature_message(handshake_hash: Vec<u8>) -> Vec<u8> {
    pairing::Signed::Auth.message(&handshake_hash)
}

/// Bytes as the protocol writes them in JSON (base64url).
#[uniffi::export]
pub fn encode_bytes(bytes: Vec<u8>) -> String {
    pairing::encode(&bytes)
}

#[uniffi::export]
pub fn decode_bytes(text: String) -> Result<Vec<u8>, CoreError> {
    pairing::decode("bytes", &text).map_err(refused)
}

/// Opens a notification preview sealed for this device.
#[uniffi::export]
pub fn open_preview(
    push_key: Vec<u8>,
    host: String,
    seq: i64,
    sealed: Vec<u8>,
) -> Result<Vec<u8>, CoreError> {
    preview::open(
        &push_key,
        &preview::PushFields { host: &host, seq },
        &sealed,
    )
    .map_err(refused)
}

/// The device's side of a Noise handshake with one bridge.
#[derive(uniffi::Object)]
pub struct DeviceHandshake {
    initiator: Mutex<Option<Initiator>>,
}

#[uniffi::export]
impl DeviceHandshake {
    #[uniffi::constructor]
    pub fn new(device_private: Vec<u8>, bridge_public: Vec<u8>) -> Result<Self, CoreError> {
        Ok(DeviceHandshake {
            initiator: Mutex::new(Some(
                Initiator::new(&device_private, &bridge_public).map_err(refused)?,
            )),
        })
    }

    /// The first handshake message.
    pub fn hello(&self) -> Result<Vec<u8>, CoreError> {
        let mut initiator = self.initiator.lock().map_err(refused)?;
        initiator
            .as_mut()
            .ok_or_else(|| refused("the handshake is over"))?
            .hello()
            .map_err(refused)
    }

    /// Reads the bridge's answer, which ends the handshake.
    pub fn finish(&self, answer: Vec<u8>) -> Result<std::sync::Arc<DeviceSession>, CoreError> {
        let initiator = self
            .initiator
            .lock()
            .map_err(refused)?
            .take()
            .ok_or_else(|| refused("the handshake is over"))?;
        let session = initiator.finish(&answer).map_err(refused)?;
        Ok(std::sync::Arc::new(DeviceSession {
            session: Mutex::new(session),
        }))
    }
}

/// An encrypted session with a bridge.
#[derive(uniffi::Object)]
pub struct DeviceSession {
    session: Mutex<Session>,
}

#[uniffi::export]
impl DeviceSession {
    /// What the device signs (`auth`) or proves (`pair.request`).
    pub fn handshake_hash(&self) -> Result<Vec<u8>, CoreError> {
        Ok(self
            .session
            .lock()
            .map_err(refused)?
            .handshake_hash()
            .to_vec())
    }

    pub fn encrypt(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, CoreError> {
        self.session
            .lock()
            .map_err(refused)?
            .encrypt(&plaintext)
            .map_err(refused)
    }

    pub fn decrypt(&self, ciphertext: Vec<u8>) -> Result<Vec<u8>, CoreError> {
        self.session
            .lock()
            .map_err(refused)?
            .decrypt(&ciphertext)
            .map_err(refused)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The app answers `unknown_type` to a type outside its list, which a
    /// JVM test checks against this copy: the copy must hold every type the
    /// pinned protocol sends a device, so moving the pin to a crate with a
    /// new type fails here until the copy and the app's list have it.
    #[test]
    fn the_apps_copy_of_the_bridge_types_holds_the_pinned_crates() {
        let copy: Vec<&str> =
            include_str!("../../android/app/src/test/resources/to-device-types.txt")
                .lines()
                .filter(|l| !l.is_empty() && !l.starts_with('#'))
                .collect();
        for kind in enclos_protocol::device::TO_DEVICE_TYPES {
            assert!(copy.contains(kind), "to-device-types.txt lacks {kind}");
        }
    }

    /// The app reads messages in Kotlin, against its copies of enclos's
    /// fixtures: the copy of the task event fixture must still read in the
    /// pinned crate as a task line (ADR 0071), so the two cannot drift.
    #[test]
    fn the_apps_task_event_fixture_reads_in_the_pinned_crate() {
        use enclos_protocol::device::{ToDevice, decode_to_device};
        let copy = include_str!(
            "../../android/app/src/test/resources/protocol/to_device_message_task_event.json"
        );
        let ToDevice::Message(line) = decode_to_device(copy.trim().as_bytes()).unwrap().body else {
            panic!("the fixture is a message");
        };
        assert_eq!(line.kind, "task_event");
        let event = line.task_event.expect("a task event");
        assert_eq!(
            (event.task.as_str(), event.assignee.as_deref()),
            ("t_a09759c7", Some("lab/reviewer"))
        );
    }

    /// The app reads pause messages in Kotlin against its copies of enclos's
    /// fixtures: each copy must still decode in the pinned crate so the two
    /// cannot drift.
    #[test]
    fn the_apps_pause_fixtures_read_in_the_pinned_crate() {
        use enclos_protocol::device::{FromDevice, ToDevice, decode_from_device, decode_to_device};
        let req =
            include_str!("../../android/app/src/test/resources/protocol/from_device_pause.json");
        let FromDevice::Pause {
            revision,
            sandboxes,
        } = decode_from_device(req.trim().as_bytes()).unwrap().body
        else {
            panic!("the fixture is a pause request");
        };
        assert_eq!(revision, Some(7));
        assert_eq!(sandboxes, Some(vec!["lab".to_owned(), "home".to_owned()]));

        let res = include_str!(
            "../../android/app/src/test/resources/protocol/to_device_pause_result.json"
        );
        let ToDevice::PauseResult {
            of,
            paused,
            partly,
            revision,
            sandboxes,
        } = decode_to_device(res.trim().as_bytes()).unwrap().body
        else {
            panic!("the fixture is a pause.result");
        };
        assert_eq!(
            (of.as_str(), paused, partly, revision),
            ("p-1", false, true, 8)
        );
        assert_eq!(sandboxes.expect("sandboxes").len(), 2);

        let state = include_str!(
            "../../android/app/src/test/resources/protocol/to_device_pause_state.json"
        );
        let ToDevice::PauseState {
            paused,
            partly,
            revision,
            sandboxes,
            ..
        } = decode_to_device(state.trim().as_bytes()).unwrap().body
        else {
            panic!("the fixture is a pause.state");
        };
        assert_eq!((paused, partly, revision), (false, true, 8));
        assert_eq!(sandboxes.len(), 2);
    }

    /// The Kotlin sources of the app, each file's text.
    fn kotlin_sources() -> Vec<String> {
        fn walk(dir: &std::path::Path, into: &mut Vec<String>) {
            for entry in std::fs::read_dir(dir).expect("a source directory") {
                let path = entry.expect("an entry").path();
                if path.is_dir() {
                    walk(&path, into);
                } else if path.extension().is_some_and(|e| e == "kt") {
                    into.push(std::fs::read_to_string(&path).expect("a Kotlin file"));
                }
            }
        }
        let mut sources = Vec::new();
        let main = concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../android/app/src/main/kotlin"
        );
        walk(std::path::Path::new(main), &mut sources);
        sources
    }

    /// The wire names in Kotlin's `DEVICE_CAPABILITIES`, read from the app's
    /// own sources: the list's constants, each resolved to its string.
    /// It reads one shape: `listOf(` of plain names up to the first `)`,
    /// each a `const val NAME = "..."`; another shape fails the test.
    fn announced_capabilities() -> Vec<String> {
        let sources = kotlin_sources();
        let list = sources
            .iter()
            .find_map(|s| {
                s.split_once("val DEVICE_CAPABILITIES = listOf(")
                    .map(|(_, rest)| rest)
            })
            .and_then(|rest| rest.split_once(')'))
            .map(|(names, _)| names)
            .expect("Kotlin declares DEVICE_CAPABILITIES as one listOf(...)");
        list.split(',')
            .map(str::trim)
            .filter(|name| !name.is_empty())
            .map(|name| {
                let declared = format!("const val {name} = \"");
                sources
                    .iter()
                    .find_map(|s| s.split_once(&declared).map(|(_, rest)| rest))
                    .and_then(|rest| rest.split_once('"'))
                    .map(|(value, _)| value.to_owned())
                    .unwrap_or_else(|| panic!("{name} is a const val with a string value"))
            })
            .collect()
    }

    /// Every capability the app names in its `auth` (Kotlin's
    /// `DEVICE_CAPABILITIES`, read from the Kotlin sources, so a name added
    /// there is checked here) is one the pinned crate knows: a name it does
    /// not know would be ignored by the bridge, and the feature left off.
    #[test]
    fn the_capabilities_the_app_announces_are_known_to_the_pinned_crate() {
        use enclos_protocol::device::{FromDevice, decode_from_device};
        use enclos_protocol::plugin::Capability;
        let names = announced_capabilities();
        assert!(!names.is_empty(), "the app announces capabilities");
        let quoted: Vec<String> = names.iter().map(|n| format!("\"{n}\"")).collect();
        let auth = format!(
            r#"{{"v":1,"id":"a-1","type":"auth","device":"d-1","sig":"c2ln","capabilities":[{}]}}"#,
            quoted.join(",")
        );
        let FromDevice::Auth { capabilities, .. } =
            decode_from_device(auth.as_bytes()).unwrap().body
        else {
            panic!("an auth");
        };
        assert_eq!(capabilities.len(), names.len());
        for (name, capability) in names.iter().zip(capabilities) {
            assert_ne!(
                capability,
                Capability::Unknown,
                "the pinned crate does not know the capability {name}"
            );
        }
    }

    /// The app reads a task event's `event` by the names in this copy, which
    /// a JVM test checks against Kotlin's `TaskEventKind`: each must read in
    /// the pinned crate as its kind, every kind once, in the crate's order.
    /// A name the crate does not know reads as `changed` there, so it lands
    /// out of place; a kind the crate adds fails to build here until listed.
    #[test]
    fn the_apps_task_event_kinds_are_the_pinned_crates() {
        use enclos_protocol::device::{ToDevice, decode_to_device};
        use enclos_protocol::task_event::TaskEventKind as K;
        let fixture = include_str!(
            "../../android/app/src/test/resources/protocol/to_device_message_task_event.json"
        )
        .trim();
        let read = |name: &str| {
            let m = fixture.replace(r#""event":"triage""#, &format!(r#""event":"{name}""#));
            let ToDevice::Message(line) = decode_to_device(m.as_bytes()).unwrap().body else {
                panic!("the fixture is a message");
            };
            line.task_event.expect("a task event").event
        };
        let place = |kind: K| match kind {
            K::Blocked => 0,
            K::GaveUp => 1,
            K::Crashed => 2,
            K::TimedOut => 3,
            K::Done => 4,
            K::Review => 5,
            K::ChangesRequested => 6,
            K::Triage => 7,
            K::Changed => 8,
        };
        let copy: Vec<usize> =
            include_str!("../../android/app/src/test/resources/task-event-kinds.txt")
                .lines()
                .filter(|l| !l.is_empty() && !l.starts_with('#'))
                .map(|name| place(read(name)))
                .collect();
        assert_eq!(copy, (0..9).collect::<Vec<_>>());
    }

    #[test]
    fn reports_the_crate_version() {
        assert_eq!(core_version(), env!("CARGO_PKG_VERSION"));
    }

    #[test]
    fn exported_signature_messages_bind_the_session_and_purpose() {
        let hash = vec![7; 32];
        let pair = pairing_signature_message(hash.clone());
        let auth = auth_signature_message(hash.clone());
        assert_eq!(pair, [b"enclos pair v1".as_slice(), &hash].concat());
        assert_eq!(auth, [b"enclos auth v1".as_slice(), &hash].concat());
        assert_ne!(pair, auth);
        assert_ne!(pair, pairing_signature_message(vec![8; 32]));
    }

    #[test]
    fn a_preview_requires_the_host_and_sequence_it_was_sealed_for() {
        let key = vec![4; 32];
        let sealed = preview::seal(
            &key,
            &preview::PushFields {
                host: "ubuntu",
                seq: 7,
            },
            b"preview",
        )
        .unwrap();
        assert_eq!(
            open_preview(key.clone(), "ubuntu".into(), 7, sealed.clone()).unwrap(),
            b"preview"
        );
        assert!(open_preview(key.clone(), "pi".into(), 7, sealed.clone()).is_err());
        assert!(open_preview(key, "ubuntu".into(), 8, sealed).is_err());
    }

    #[test]
    fn a_device_completes_a_handshake_with_a_bridge() {
        let bridge = noise::generate_keypair().unwrap();
        let device = generate_noise_keypair().unwrap();
        let handshake = DeviceHandshake::new(device.private_key, bridge.public.clone()).unwrap();
        let mut responder = noise::Responder::new(&bridge.private).unwrap();
        responder.read_hello(&handshake.hello().unwrap()).unwrap();
        let (answer, mut bridge_session) = responder.answer().unwrap();
        let session = handshake.finish(answer).unwrap();
        assert!(handshake.hello().is_err(), "a handshake is used once");
        // The app's selected path is raw bytes, not the pinned typed HeldTask.
        // An optional field unknown to that pin must reach Kotlin intact.
        for raw in [
            br#"{"type":"held_task","held_task":{"resumable":false}}"#.as_slice(),
            br#"{"type":"held_task.result","held_task":{"resumable":true}}"#.as_slice(),
        ] {
            let encrypted = bridge_session.encrypt(raw).unwrap();
            assert_eq!(session.decrypt(encrypted).unwrap(), raw);
        }
        let sealed = session.encrypt(b"hi".to_vec()).unwrap();
        assert_eq!(bridge_session.decrypt(&sealed).unwrap(), b"hi");
        assert_eq!(
            session.handshake_hash().unwrap(),
            bridge_session.handshake_hash()
        );
    }

    #[test]
    fn a_pairing_link_reads_back() {
        let link = pairing::PairLink {
            host: "mac".into(),
            url: "https://mac.tail1234.ts.net".into(),
            key: vec![7; 32],
            code: vec![9; 16],
            expires: 1_800_000_000,
        }
        .to_link()
        .unwrap();
        let read = parse_pair_link(link).unwrap();
        assert_eq!((read.host.as_str(), read.code.len()), ("mac", 16));
        assert!(parse_pair_link("https://example.com".into()).is_err());
    }

    /// The pinned crate's verified host update previews, read with its own
    /// codec from synthetic wire text (enclos docs/protocol.md, Verified
    /// previews). The app has no transport for them: these tests open no
    /// connection and say nothing of what the app does with a reply.
    mod verified_previews {
        use super::announced_capabilities;
        use enclos_protocol::device::host_update_v1::{self, Confirm, Track};
        use enclos_protocol::device::{
            FromDevice, HOST_UPDATE_VERIFIED_PREVIEW_V1, ToDevice, decode_from_device,
            decode_to_device,
        };
        use enclos_protocol::host_update_verified::{
            Platform, Target, VerifiedPreviewRequest, VerifiedPreviewed,
        };
        use enclos_protocol::plugin::{Capability, ErrorCode};
        use enclos_protocol::{DecodeError, Envelope, MessageId, encode_line};

        const SHA256: &str = "6612aaa38c8211eea884c4b6f40296ce73600597b24a7fbbe81485b87809b721";
        const COMMIT: &str = "ed08350c91d916e9ebc18cb789b76c59b6cff756";
        const CONFIRM: &str = r#","confirm":{"preview":"opaque","expires_in":300}"#;

        fn request(id: &str, target: Target) -> Envelope<FromDevice> {
            Envelope::new(
                MessageId::new(id).unwrap(),
                FromDevice::HostUpdateVerifiedPreview(VerifiedPreviewRequest { target }),
            )
        }

        /// A reply to `req-1`, its fields in the order the crate writes them.
        fn reply(target: &str, track: &str, confirm: &str) -> String {
            let tag = if track == "dev" { "dev-498" } else { "v0.9.0" };
            format!(
                r#"{{"v":1,"id":"reply-1","type":"host.update.verified_previewed","of":"req-1","target":"{target}","track":"{track}","tag":"{tag}","installed":497,"offered":498,"interrupts":{{"bridge":true,"sandboxes":[{{"sandbox":"home","services":3}}]}},"archive":{{"sha256":"{SHA256}","commit":"{COMMIT}","workflow":"{track}","platform":"x86_64-unknown-linux-musl"}}{confirm}}}"#
            )
        }

        fn changed(text: &str, from: &str, to: &str) -> String {
            let changed = text.replacen(from, to, 1);
            assert_ne!(changed, text, "the fixture holds {from}");
            changed
        }

        /// The device's rule for a reply, over the crate's typed fields: it
        /// answers `waiting` only when `of` and `target` are both that
        /// request's. The protocol states the rule and the crate has no
        /// function for it, so a transport must apply it itself. This copy
        /// shows that the decoded fields suffice, not that the app does so.
        fn answer_to(waiting: &Envelope<FromDevice>, reply: &str) -> Option<VerifiedPreviewed> {
            let FromDevice::HostUpdateVerifiedPreview(asked) = &waiting.body else {
                return None;
            };
            match decode_to_device(reply.as_bytes()).ok()?.body {
                ToDevice::HostUpdateVerifiedPreviewed(body)
                    if body.of == waiting.id && body.target == asked.target =>
                {
                    Some(body)
                }
                _ => None,
            }
        }

        /// The one way from a verified preview to an action: its token, moved
        /// into a `host.update.confirm`.
        fn confirmation(answer: Option<VerifiedPreviewed>) -> Option<Envelope<FromDevice>> {
            let preview = answer?.confirm?.preview;
            Some(Envelope::new(
                MessageId::new("op-1").unwrap(),
                FromDevice::HostUpdateConfirm(Confirm { preview }),
            ))
        }

        #[test]
        fn release_and_dev_replies_are_facts_that_confirm_nothing() {
            for (word, target, track) in [
                ("release", Target::Release, Track::Release),
                ("dev", Target::Dev, Track::Dev),
            ] {
                let asked = request("req-1", target);
                let line = format!(
                    r#"{{"v":1,"id":"req-1","type":"host.update.verified_preview","target":"{word}"}}"#
                );
                assert_eq!(encode_line(&asked), format!("{line}\n").as_bytes());
                assert_eq!(decode_from_device(line.as_bytes()).unwrap(), asked);

                let facts = reply(word, word, "");
                let read = decode_to_device(facts.as_bytes()).unwrap();
                assert_eq!(encode_line(&read), format!("{facts}\n").as_bytes());
                let body = answer_to(&asked, &facts).expect("the reply to the request");
                assert_eq!((body.track, body.archive.workflow), (track, track));
                assert_eq!((body.installed, body.offered), (497, 498));
                assert_eq!(body.archive.sha256, SHA256);
                assert_eq!(body.archive.commit, COMMIT);
                assert_eq!(body.archive.platform, Platform::LinuxX86_64);
                assert_eq!(body.confirm, None, "{word}");
                assert_eq!(confirmation(Some(body)), None, "{word}");

                // A token put in such a reply is refused with the reply.
                let armed = reply(word, word, CONFIRM);
                assert!(
                    matches!(
                        decode_to_device(armed.as_bytes()),
                        Err(DecodeError::Bad { id: Some(id), reason })
                            if id == "reply-1" && reason.contains("can be confirmed")
                    ),
                    "{word}"
                );
                assert_eq!(confirmation(answer_to(&asked, &armed)), None, "{word}");
            }
        }

        #[test]
        fn a_followed_reply_confirms_with_its_token_and_nothing_else() {
            let asked = request("req-1", Target::Followed);
            for (word, track) in [("release", Track::Release), ("dev", Track::Dev)] {
                let body = answer_to(&asked, &reply("followed", word, CONFIRM)).unwrap();
                assert_eq!(body.track, track);
                assert_eq!(body.confirm.as_ref().unwrap().expires_in, 300);
                let confirm = confirmation(Some(body)).expect("a confirmation");
                let line = encode_line(&confirm);
                assert_eq!(
                    line,
                    b"{\"v\":1,\"id\":\"op-1\",\"type\":\"host.update.confirm\",\"preview\":\"opaque\"}\n"
                );
                assert_eq!(decode_from_device(&line).unwrap(), confirm);

                // Without its token it is no reply at all, not a facts-only one.
                let bare = reply("followed", word, "");
                assert!(
                    matches!(
                        decode_to_device(bare.as_bytes()),
                        Err(DecodeError::Bad { reason, .. }) if reason.contains("can be confirmed")
                    ),
                    "{word}"
                );
            }
        }

        #[test]
        fn a_host_offers_verified_previews_only_by_the_exact_word() {
            let offered = |capabilities: &str| {
                let text = format!(
                    r#"{{"v":1,"id":"m-1","type":"authenticated","person":"owner@example.com"{capabilities}}}"#
                );
                let ToDevice::Authenticated { capabilities, .. } =
                    decode_to_device(text.as_bytes()).unwrap().body
                else {
                    panic!("an authenticated");
                };
                capabilities
                    .iter()
                    .any(|word| word == HOST_UPDATE_VERIFIED_PREVIEW_V1)
            };
            assert!(offered(
                r#","capabilities":["host.update","host.update.verified_preview.v1"]"#
            ));
            // Earlier hosts, and one of a later version alone.
            for capabilities in [
                "",
                r#","capabilities":[]"#,
                r#","capabilities":["host.update","host.update.track_preview"]"#,
                r#","capabilities":["host.update.verified_preview"]"#,
                r#","capabilities":["host.update.verified_preview.v2"]"#,
            ] {
                assert!(!offered(capabilities), "{capabilities}");
            }
        }

        /// Until the app has a transport that reads the replies, its `auth`
        /// must not ask for them.
        #[test]
        fn the_crate_knows_the_device_word_and_the_app_does_not_announce_it() {
            let named = |word: &str| {
                let auth = format!(
                    r#"{{"v":1,"id":"a-1","type":"auth","device":"d-1","sig":"c2ln","capabilities":["{word}"]}}"#
                );
                let FromDevice::Auth { capabilities, .. } =
                    decode_from_device(auth.as_bytes()).unwrap().body
                else {
                    panic!("an auth");
                };
                capabilities
            };
            assert_eq!(
                named(HOST_UPDATE_VERIFIED_PREVIEW_V1),
                [Capability::HostUpdateVerifiedPreviewV1]
            );
            assert_eq!(
                named("host.update.verified_preview.v2"),
                [Capability::Unknown]
            );
            assert!(
                !announced_capabilities()
                    .iter()
                    .any(|word| word == HOST_UPDATE_VERIFIED_PREVIEW_V1)
            );
        }

        #[test]
        fn what_an_earlier_host_answers_is_no_verified_preview() {
            let asked = request("req-1", Target::Followed);
            let unknown = r#"{"v":1,"id":"reply-1","type":"error","of":"req-1","code":"unknown_type","message":"unknown type"}"#;
            let ToDevice::Error(error) = decode_to_device(unknown.as_bytes()).unwrap().body else {
                panic!("an error");
            };
            assert_eq!(error.of, Some(asked.id.clone()));
            assert_eq!(error.code, ErrorCode::UnknownType);

            // Each reads as its own type. The first holds a version 1 token,
            // which must not pass for one whose archive facts were shown.
            for earlier in [
                r#"{"v":1,"id":"reply-1","type":"host.update.previewed","of":"req-1","preview":"opaque","expires_in":300,"track":"dev","tag":"dev-498","installed":497,"offered":498,"interrupts":{"bridge":true,"sandboxes":[]}}"#,
                r#"{"v":1,"id":"reply-1","type":"host.update.track_previewed","of":"req-1","track":"dev","tag":"dev-498","installed":497,"offered":498,"interrupts":{"bridge":true,"sandboxes":[]}}"#,
                r#"{"v":1,"id":"reply-1","type":"host.update.up_to_date","of":"req-1","track":"dev","installed":498,"newest":"dev-498"}"#,
                r#"{"v":1,"id":"reply-1","type":"host.update.preview_refused","of":"req-1","reason":"unsupported"}"#,
                unknown,
            ] {
                assert!(decode_to_device(earlier.as_bytes()).is_ok(), "{earlier}");
                assert_eq!(answer_to(&asked, earlier), None, "{earlier}");
                assert_eq!(confirmation(answer_to(&asked, earlier)), None, "{earlier}");
            }

            // Version 1's own reader takes neither new message.
            let line = encode_line(&asked);
            assert!(matches!(
                host_update_v1::decode_request(&line),
                Err(DecodeError::UnknownType { id: Some(id), .. }) if id == "req-1"
            ));
            assert!(matches!(
                host_update_v1::decode_response(reply("followed", "dev", CONFIRM).as_bytes()),
                Err(DecodeError::UnknownType { id: Some(id), .. }) if id == "reply-1"
            ));
        }

        /// Each reply decodes: only its `of` and `target` say that it is not
        /// the one waited for.
        #[test]
        fn a_reply_to_another_request_or_target_confirms_nothing() {
            let followed = reply("followed", "dev", CONFIRM);
            let asked = request("req-1", Target::Followed);
            assert!(confirmation(answer_to(&asked, &followed)).is_some());

            for (what, waiting, text) in [
                (
                    "a stale reply, to the request before",
                    request("req-2", Target::Followed),
                    followed.clone(),
                ),
                (
                    "a reply whose own id is the request's",
                    request("reply-1", Target::Followed),
                    followed.clone(),
                ),
                (
                    "a reply to a request never sent",
                    request("req-1", Target::Followed),
                    changed(&followed, r#""of":"req-1""#, r#""of":"REQ-1""#),
                ),
                (
                    "the followed track, for a named one",
                    request("req-1", Target::Dev),
                    followed.clone(),
                ),
                (
                    "a named track, for the followed one",
                    request("req-1", Target::Followed),
                    reply("dev", "dev", ""),
                ),
                (
                    "the other named track",
                    request("req-1", Target::Release),
                    reply("dev", "dev", ""),
                ),
            ] {
                assert!(decode_to_device(text.as_bytes()).is_ok(), "{what}");
                assert_eq!(answer_to(&waiting, &text), None, "{what}");
                assert_eq!(confirmation(answer_to(&waiting, &text)), None, "{what}");
            }
        }

        /// Each starts from a reply that confirms, with one thing changed.
        #[test]
        fn a_malformed_or_contradictory_reply_confirms_nothing() {
            let asked = request("req-1", Target::Followed);
            let followed = reply("followed", "dev", CONFIRM);
            assert!(confirmation(answer_to(&asked, &followed)).is_some());

            let long = format!(r#""preview":"{}""#, "p".repeat(257));
            let short = format!(r#""sha256":"{}""#, &SHA256[1..]);
            let digest = format!(r#""sha256":"{SHA256}""#);
            for (from, to) in [
                // Facts that are not of one build.
                (r#""target":"followed""#, r#""target":"dev""#),
                (r#""target":"followed""#, r#""target":"release""#),
                (r#""track":"dev""#, r#""track":"release""#),
                (r#""workflow":"dev""#, r#""workflow":"release""#),
                (r#""tag":"dev-498""#, r#""tag":"dev-499""#),
                (r#""offered":498"#, r#""offered":497"#),
                // Fields missing, repeated, unknown or of another shape.
                (r#""of":"req-1","#, ""),
                (r#""of":"req-1""#, r#""of":"""#),
                (r#""of":"req-1""#, r#""of":"req-0","of":"req-1""#),
                (
                    r#""target":"followed""#,
                    r#""target":"dev","target":"followed""#,
                ),
                (r#""target":"followed""#, r#""target":null"#),
                (r#""track":"dev""#, r#""track":"dev","notes":"x""#),
                (digest.as_str(), short.as_str()),
                (r#""expires_in":300"#, r#""expires_in":1,"expires_in":300"#),
                (r#""expires_in":300"#, r#""expires_in":-1"#),
                (r#","expires_in":300"#, ""),
                (r#""preview":"opaque""#, r#""preview":" ""#),
                (r#""preview":"opaque""#, long.as_str()),
                (CONFIRM, r#","confirm":null"#),
                (CONFIRM, r#","confirm":["opaque",300]"#),
            ] {
                let text = changed(&followed, from, to);
                assert!(
                    matches!(
                        decode_to_device(text.as_bytes()),
                        Err(DecodeError::Bad { id: Some(id), .. }) if id == "reply-1"
                    ),
                    "{to}"
                );
                assert_eq!(confirmation(answer_to(&asked, &text)), None, "{to}");
            }

            let later = changed(&followed, r#""v":1"#, r#""v":2"#);
            assert!(matches!(
                decode_to_device(later.as_bytes()),
                Err(DecodeError::Version { v: 2, .. })
            ));
            let cut = &followed[..followed.len() - 1];
            assert!(matches!(
                decode_to_device(cut.as_bytes()),
                Err(DecodeError::NotJson(_))
            ));
            for text in [later.as_str(), cut] {
                assert_eq!(confirmation(answer_to(&asked, text)), None);
            }
        }
    }
}

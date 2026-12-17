---
status: proposed
---

# Speech is the runtime's: the app records and plays

Context: voice mode lets a person talk with one agent without looking at or touching the phone ([#140](https://github.com/victorbonnet/enclos-app/issues/140)). Something has to turn speech into text and the agent's reply into speech. The phone can do both with its own recognizer and voices, and then the protocol carries text as it does today. The host's person asked that an agent listen and sound as its runtime is set up to, on every device, and enclos decided the protocol that way ([enclos ADR 0085](https://github.com/victorbonnet/enclos/blob/main/docs/adr/0085-a-spoken-turn-is-heard-and-answered-by-the-agents-runtime.md), proposed).

Decision: the app uses no speech recognition and no speech synthesis of its own. It records the person's turn, decides on the phone where the turn ends (by the sound's energy), and sends the recording as a spoken message with one voice clip; it plays the audio the agent's runtime synthesized, and keeps the text the runtime says it heard with the conversation. Where the runtime cannot synthesize a reply, the app plays a cue and says there is an answer to read; it does not read it aloud with the phone's voice. Where an agent's runtime offers no speech (no `voice` capability), the app offers no voice mode for it.

Reason: one voice and one ear per agent, whatever the device, and a conversation whose spoken turns are the same record everywhere. The app needs no speech engine, model or language setting of its own, and iOS will not have to match Android's. The cost is real: each turn waits for the clip's sending, the transcription, the answer, the synthesis and the audio's fetching, with nothing heard meanwhile but a cue; the person's voice leaves the phone for the host and the runtime's speech service, which the voice view says during the first call; and nothing can be recognized on the phone, so a spoken "stop" ends voice mode only once the runtime has reported it, and a runtime approval cannot be decided by voice at all, since the words would be the sandbox's report of the person's consent.

A voice conversation shows in its chat as one line with the agent's summary, which opens all of it. The first version kept every spoken message among the typed ones, and the host's person found that it buried the chat. It stays one conversation for the agent rather than becoming one of its own, so that what is said and what is typed are known to both; the price is that talking can still interrupt typed work. The summary is the agent's, asked for once it is idle, since the app has no model of its own and the raw first words say little.

## Runtimes

Generic: a spoken turn. The person's voice clip goes to the agent as a spoken message, the agent's runtime says what it heard in it and answers with a spoken reply, and an agent that does this names the capability `voice`. The app, the bridge and the protocol know only that; which speech service hears and speaks is the runtime's.

- Hermes: its own speech-to-text and text-to-speech, through its enclos channel plugin, which announces `voice`. To verify on a live Hermes: the capability announced, a clip transcribed, and a reply that comes as audio first and its text in the message after.
- OpenClaw: its own speech-to-text and text-to-speech, through its enclos channel plugin, which announces `voice`. To verify on a live OpenClaw: the capability announced, a clip transcribed, and a reply whose audio and text come in one message.

A voice conversation and its summary need nothing more of a runtime: the bridge knows which turn an answer replies to, and the summary is an ordinary message. To verify on each live runtime: that every answer names its turn. A bridge that does not name `voice.conversations` leaves spoken messages among the typed ones.

Where it is missing (a runtime, or an agent, that does not announce `voice`): no voice button. Where it goes away while voice mode is on (the agent is listed without `voice`, or the bridge refuses a spoken turn as `unsupported`): voice mode ends and the conversation says why.

## Consequences

- Detecting the end of a turn stays on the phone, the one part of listening that cannot wait for the host.
- Deciding a runtime approval by voice, or ending voice mode by a word heard without the host, would need recognition on the phone: a new decision that supersedes this one in part.
- A live, streamed conversation would change the protocol first (enclos ADR 0085), then this.

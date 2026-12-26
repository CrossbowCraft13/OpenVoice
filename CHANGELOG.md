# Changelog

## [2.2.1] — 2026-12-26

### Added
- After a finished task, OpenVoice asks what else you need and keeps listening, so you don't have to say the wake word again. Say "that's all" or stay quiet to finish. It doesn't do this during calls or while something is playing. You can turn it off under Listening in Settings.

### Fixed
- The conversation ended after every reply that wasn't a question.
- Listening stopped for good when another app was using the microphone. It now tries again.
- "Yes" or "no" to a question from a model on the phone ended the conversation in place of answering it.
- "Open it", "call her" and "play the second one" looked for something with that name. With a cloud model, the agent now works out what you mean.

## [2.2.0] — 2026-12-26

### Added
- One chat that never runs out. It is saved encrypted on your phone and is still there after a restart. When it gets too long for the model, OpenVoice summarizes the older parts and looks up earlier lines that fit your question.
- A choice of voices for spoken replies: ten natural voices that work offline after one 129 MB download, and every offline English voice already on the phone.
- Tones: natural, calm, cheerful, formal and brisk. They change how the voice sounds and how the assistant words its answers.
- A JARVIS dashboard that replaces the chat with one fluid assistant. It moves with the sound of its voice and with yours, and lists each step the agent takes.
- Six themes with gradient backgrounds, and liquid glass that lets them shine through bubbles, buttons and panels.
- Web research by the agent itself, without opening a browser.
- Background apps: with Shizuku on Android 14 or newer, the agent uses apps out of sight and reports back. Elsewhere it brings you back to the app you were in.
- The agent says its main steps out loud, which can be turned off.

### Changed
- "Clear" now deletes the saved chat, so it asks first.
- Follow-up questions to a model on the phone start sooner, because it no longer reads the conversation again from the start.
- With a cloud model, "search the web for…" gets a spoken answer instead of a browser page.
- The agent uses your screen only when nothing quieter works.

## [2.1.0] — 2026-12-26

A test build, not published on its own. Everything in it is part of 2.2.0.

### Added
- OpenVoice keeps itself up to date from its GitHub releases. On Android 12 and newer, updates install by themselves while the phone is not in use, after you allow it once. Older versions ask you to confirm. You can turn this off in Settings.
- Cloud models from OpenRouter (with browser sign-in), Claude, OpenAI, Gemini, Grok, Groq and any OpenAI-compatible server.
- An agent that sees the screen and uses other apps to finish a task, with three settings: off, ask first and full control. A floating bar shows each step and can stop it.
- The agent looks things up in your notes and writes down how it did something, so it is quicker next time.
- Your own wake words, up to five at once, next to or in place of "Hey OpenVoice". Add them in Settings and use "Try it out" to see if your phone hears them.

## [2.0.0] — 2026-12-25

Rewritten from scratch.

### Added
- A working voice loop: wake phrase, speech to text, action and spoken reply. In 1.0.0-beta the background service only showed a notification.
- Speech models inside the APK, so voice works right after installing.
- Commands for apps, timers, alarms, calls, messages, media, volume, flashlight, search, navigation and settings, including several in one sentence.
- Screen control by voice: tap, type, scroll and read.
- Encrypted memory with a screen to see and delete it.
- Optional on-device language models, or your own GGUF file.
- A conversation screen with text input.

### Changed
- Replies use the phone's own offline voice in place of Piper.
- Releases are published from version tags, not on every merge.

### Removed
- Knowledge graph, vector store, OCR, vision, planner and developer console. They were not connected to anything the user could reach.
- 32-bit ARM support.

## [1.0.0-beta] — 2026-07-29

### Added
- In-process Plugin SDK: manifest contract, lifecycle registry, safe dispatch, and example plugin
- Voice pipeline: VAD, wake word (OpenWakeWord), STT (Whisper.cpp), TTS (Piper)
- Local AI Runtime: llama.cpp integration, InferenceEngine, ModelManager, DeviceProfiler
- Accessibility Intelligence: semantic UI tree, search engine, action engine, screen state, workflows
- Multimodal Perception: screenshot pipeline, OCR, vision runtime, ScreenContext fusion
- Memory & Knowledge System: vector store, SQLite-backed knowledge graph, AES-256 encryption
- Autonomous Planner: plan decomposition, cost-based capability selection, execution engine, recovery
- System Integration: explain mode, resource management, reliability manager, privacy dashboard
- Developer Console: live pipeline visualization, timing, diagnostics
- Task Blackboard: shared context for all subsystems
- Capability Router: Native → A11y → OCR → LLM → Vision routing

### Architecture
- 73 Kotlin source files (14,000+ lines)
- 8 test suites (3,700+ test lines)
- 2 C++ JNI bridge files
- Clean Architecture with Hilt DI
- Material 3 Compose UI with neon orange theme
- All processing is local. Zero cloud dependencies.

### Known Limitations
- ONNX/LLM models must be downloaded separately
- Whisper.cpp native library requires NDK compilation
- Vision models require separate multimodal GGUF download
- Accessibility Service must be enabled manually in system settings

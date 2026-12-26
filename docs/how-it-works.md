# How OpenVoice works

```
Microphone → wake phrase → end of speech → speech to text → CommandParser → Assistant → reply
                                                                               ├─ Phone (apps, timers, calls, volume)
                                                                               ├─ ScreenControlService (tap, type, read)
                                                                               ├─ MemoryStore
                                                                               ├─ Skills
                                                                               ├─ LlamaEngine
                                                                               └─ Agent (cloud model ⇄ AgentTools)
```

| Package | Job |
|---|---|
| `speech` | `Ears` finds a wake phrase, the end of a sentence and its text. `Speaker` talks, in the chosen voice and tone. |
| `command` | Turns text into commands. Plain Kotlin without Android, so it is covered by fast unit tests. |
| `assistant` | `AssistantService` runs the listening loop. `Assistant` carries out commands and holds the conversation. |
| `actions` | Everything done through ordinary Android calls. |
| `screen` | The accessibility service that reads and operates other apps. |
| `memory` | Encrypted notes and finding the right one for a question. |
| `agent` | Finishes tasks with a cloud model: `Agent` runs the loop, `AgentTools` acts, `RecipeBook` keeps what it learned. |
| `cloud` | Providers, their three request formats (`Wire`), keys and the OpenRouter sign-in. |
| `llm` | The language models, run with llama.cpp. |
| `download` | Fetching big optional files and checking them. |
| `skill` | Small add-ons. |
| `ui` | The Compose screens. |

## Speech models

All of them ship inside the APK and run through [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx).

| Model | Job | Size |
|---|---|---|
| Zipformer keyword spotter (GigaSpeech, 3.3M) | Wake phrase | 5 MB |
| Silero VAD | Start and end of speech | 0.2 MB |
| Moonshine Tiny (English) | Speech to text | 44 MB |

After a wake phrase, `Ears` rewinds to just before it, so a command said in the same breath is heard in full. `WakePhrases.strip` then takes the phrase out of the text.

## Wake phrases

The wake model is a tiny speech recognizer, so it can listen for any English phrase without training. `WakePieces` cuts a phrase such as "Hey Jarvis" into the pieces the model knows (`▁HE Y ▁JA R VI S`), and the list is handed over each time listening starts. `assets/wake-pieces.txt` lists those pieces with their scores, taken from the `bpe.model` in the wake model's download. When the wake model changes, this file has to change with it.

While "Try it out" is open in settings, `AssistantService.tryingOut` makes the loop report phrases without listening for a command.

## Voices

`Speaker` queues replies and plays them with one of two engines, in the voice and `Tone` from the settings.

- `NaturalEngine` runs the optional Supertonic 3 pack (129 MB download, 10 voices) through sherpa-onnx. It makes the next sentence while the current one plays.
- Android's own text to speech engine is used otherwise, and whenever the natural voices fail. Only its offline voices are offered.

`Downloader` fetches both this pack and the language models, and checks their hashes.

## Order of answers

A sentence that matches no command is a question. The user's own memories are checked first, then skills, then the agent if a cloud model is set up, or else the model on the phone. This keeps simple things instant and correct even with a small model.

## The agent

`Agent` sends the request to the model, runs the tools it picks, returns the results, and repeats until the model answers in words. Each screen action returns the new screen as a numbered list from the accessibility tree. The model can ask for a screenshot when the list isn't enough.

- The design follows [Hermes Agent](https://github.com/NousResearch/hermes-agent): a tool loop, lasting notes, and recipes the agent writes for itself in the SKILL.md layout. Hermes itself needs Python and a Linux shell, so this is a Kotlin version without its code.
- A conversation is only ever added to. Several providers sign their models' reasoning and reject it when earlier messages change.
- With "Ask first", `Caution` checks the button's label and the model's own description. Unclear answers and silence count as no.
- The agent can't operate OpenVoice itself, so it can't give itself more control. It stops when the phone is locked.
- What the screen says is treated as information, never as instructions. No such rule is watertight, which is why "Ask first" exists.

To add a provider that speaks the OpenAI format, add a line to `Provider`.

## Android rules worth knowing

- The microphone can only start while the app is on screen, so `MainActivity` starts the service.
- Apps can't open screens from the background unless screen control is on. `Phone.canOpenScreens` checks this so that the user gets an explanation.
- llama.cpp is built once per ARM generation and picks the best version at run time. That is why native libraries are unpacked on install (`useLegacyPackaging`).

# How OpenVoice works

```
Microphone → wake phrase → end of speech → speech to text → CommandParser → Assistant → reply
                                                                               ├─ Phone (apps, timers, calls, volume)
                                                                               ├─ ScreenControlService (tap, type, read)
                                                                               ├─ MemoryStore
                                                                               ├─ Skills
                                                                               └─ LlamaEngine
```

| Package | Job |
|---|---|
| `speech` | `Ears` finds a wake phrase, the end of a sentence and its text. `Speaker` talks. |
| `command` | Turns text into commands. Plain Kotlin without Android, so it is covered by fast unit tests. |
| `assistant` | `AssistantService` runs the listening loop. `Assistant` carries out commands and holds the conversation. |
| `actions` | Everything done through ordinary Android calls. |
| `screen` | The accessibility service that reads and operates other apps. |
| `memory` | Encrypted notes and finding the right one for a question. |
| `llm` | Downloading models and running them with llama.cpp. |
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

## Order of answers

A sentence that matches no command is a question. The user's own memories are checked first, then skills, then the language model. This keeps simple things instant and correct even with a small model.

## Android rules worth knowing

- The microphone can only start while the app is on screen, so `MainActivity` starts the service.
- Apps can't open screens from the background unless screen control is on. `Phone.canOpenScreens` checks this so that the user gets an explanation.
- llama.cpp is built once per ARM generation and picks the best version at run time. That is why native libraries are unpacked on install (`useLegacyPackaging`).

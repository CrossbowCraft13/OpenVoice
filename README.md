<img width="1518" height="810" alt="image" src="https://github.com/user-attachments/assets/ca8ba3a4-e801-43b4-9969-94163e53405b" />

# OpenVoice

A voice assistant for Android that runs on your phone. It hears "Hey OpenVoice", understands what you say, does it, and answers out loud, all without a server or an account. Connect a cloud model if you want it to handle bigger tasks in your apps.

## What it can do

| Say | What happens |
|---|---|
| "Open Spotify" | Opens the installed app with the closest name |
| "Set a timer for ten minutes", "Wake me up at 7" | Uses your clock app |
| "Text Mom I'm on my way", "Call Sam" | Finds the contact and checks with you first |
| "Turn the volume up", "Next song", "Turn on the flashlight" | Changes it straight away |
| "What's on my screen?", "Tap Sign in", "Scroll down", "Type hello" | Reads and operates the app you are using |
| "Remember that my locker code is 4271", then "What's my locker code?" | Keeps notes, encrypted on the phone |
| "What's 20% of 85?", "Convert 10 miles to kilometers", "Flip a coin" | Answers at once |
| "Open YouTube and turn the volume down" | Does several things in a row |
| "Why is the sky blue?" | Answers with a language model on the phone or in the cloud, if you added one |
| "Find the pizza place Ana sent me and show me the way" | Works through your apps step by step, if you turned on phone control |

**Make it yours:** Settings, then Customize, has a JARVIS dashboard with a fluid assistant in place of the chat, six gradient themes, and transparent liquid glass.

**Keep talking:** after a task, OpenVoice asks what else you need and listens again, so you say the wake word only once. Say "that's all" or stay quiet to finish. It stops listening during calls and while music or a video plays. You can turn this off under Listening in Settings.

You can also type instead of talking, make OpenVoice your phone's assistant app, or start it with a headset button.

## Install

1. Download `OpenVoice-2.2.1.apk` (66 MB) from [Releases](https://github.com/CrossbowCraft13/OpenVoice/releases) and open it. Android asks you to allow installs from your browser.
2. Open OpenVoice and allow the microphone.
3. Say "Hey OpenVoice" or tap the orange button. You can choose your own wake words in Settings.

It needs Android 8 or newer and a 64-bit ARM processor, which almost every phone since 2017 has. If you have the old 1.0.0-beta, uninstall it first.

**Screen control** needs one extra step on Android 13 and newer, because the app doesn't come from Google Play. When Android says the setting is restricted, open the app info page, tap the three dots, choose "Allow restricted settings", and try again.

**General questions** need a language model, which you can download in Settings. Everything else works right after installing.

**Voices and tones** are under Replies in Settings. Use a voice already on your phone, or download ten natural ones, and pick a tone such as calm, cheerful or formal.

**Phone control** lets a cloud model see your screen and use your apps. In Settings, set up a cloud model, turn on screen control, and choose how far it may go:

| Setting | What the agent does |
|---|---|
| Off (the default) | Answers questions and uses simple phone functions, but never your screen |
| Ask first | Uses your apps, and checks with you before sending, buying, deleting and similar steps |
| Full control | Does everything your request needs without asking |

It picks the quietest way that works: its own knowledge, then a web search by the cloud provider, then simple phone functions, and only then your apps. While it works, it says its main steps out loud, and a bar at the top of the screen has a Stop button. You can turn the talking off in Settings.

**Background apps** let the agent use an app without showing it, then tell you what it found. Android doesn't allow this for ordinary apps, so it needs Android 14 or newer and the free [Shizuku](https://shizuku.rikka.app) app, which you start again after each restart of the phone. Without Shizuku, the app opens on your screen, and you get your own app back when the agent is done.

**Cloud models** come from OpenRouter (browser sign-in, includes Claude, GPT and Gemini), Claude, OpenAI, Gemini, Grok, Groq, or any server that speaks the OpenAI format, such as Mistral, DeepSeek or Ollama on your own computer. The service may charge you. Anthropic doesn't allow other apps to sign in with a Claude subscription, so Claude works through OpenRouter or with a Claude Console key.

## Updates

OpenVoice looks for a new version twice a day and downloads it over Wi-Fi. Allow "Install updates" in its settings once, and on Android 12 and newer it then updates by itself while you're not using the phone. Older Android versions ask you to confirm each update. After an update, tap the notification to start listening again, because Android doesn't let apps start the microphone by themselves. You can turn automatic updates off in Settings. Version 2.0.0 can't update itself yet, so install 2.2.1 over it by hand.

## One endless chat

You never have to start a new chat. OpenVoice keeps everything you two said, and gives the model as much of it as it can handle:

- the latest part, word for word
- a summary of what came before
- older lines that fit your question

A cloud model gets far more of the chat than a model on the phone, and can also search all of it. Summaries leave things out, and small models write rougher ones. For something that has to stay exact, say "Remember that…".

## Privacy

- Speech recognition and the wake phrase run on the phone. Audio is never saved.
- Replies are spoken on your phone, by one of its own voices or a downloaded natural voice. OpenVoice skips voices that need the network.
- Memories and your chat are encrypted with a key held by the Android Keystore and left out of backups. "Clear" on the main screen deletes the chat. When you ask OpenVoice to forget something, it also goes from the chat.
- There are no analytics. Without a cloud model, the app goes online only to look for updates on GitHub and to download a language model or voices you pick.
- With a cloud model, your questions and tasks go to the service you chose as text, along with earlier parts of the chat and any notes the agent looks up. With phone control on, it also gets the text and pictures of your screen while it works on a task. Password fields are left out of the text. Audio stays on the phone.
- Your sign-in or key is encrypted with a key held by the Android Keystore.
- When the agent looks something up, your cloud provider runs the search and may charge for it. If it reads one particular page, your phone fetches that page directly.
- Asking for directions, or for a web search without a cloud model, opens your maps app or browser, which do go online.
- While the phone is locked, OpenVoice won't send messages, make calls, read the screen or share memories.

## Limits

- Version 2.2.1 was tested on Android 11 and 15 emulators, not yet on a physical phone. Please [report](https://github.com/CrossbowCraft13/OpenVoice/issues) anything that goes wrong on yours.
- It understands English only.
- Android doesn't let apps switch Wi-Fi, Bluetooth or location, so OpenVoice opens the right settings page.
- After a restart of the phone, open the app once. Android doesn't let apps start the microphone by themselves.
- Language models can be wrong, small ones especially, so check anything important.
- The agent can misunderstand a screen, and text in an app or message could try to mislead it. "Ask first" recognises important steps by their wording and can miss one.
- Web research works with every listed provider except your own server ("Something else").
- Some apps refuse to run in the background or show nothing there. The agent then has to use your screen.
- The agent needs Android 11 or newer to see pictures of the screen. Some apps, such as banking apps, block them.

## For developers

- [Building it](docs/building.md)
- [How it works](docs/how-it-works.md)
- [Adding a skill](docs/skills.md)
- [Contributing](CONTRIBUTING.md)

Licensed under [Apache 2.0](LICENSE). The parts it is built on are listed in [NOTICE](NOTICE).

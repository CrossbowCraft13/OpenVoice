<img width="1518" height="810" alt="image" src="https://github.com/user-attachments/assets/ca8ba3a4-e801-43b4-9969-94163e53405b" />

# OpenVoice

A voice assistant for Android that runs on your phone. It hears "Hey OpenVoice", understands what you say, does it, and answers out loud, all without a server or an account.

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
| "Why is the sky blue?" | Answers with a language model on the phone, if you added one |

You can also type instead of talking, make OpenVoice your phone's assistant app, or start it with a headset button.

## Install

1. Download `OpenVoice-2.0.0.apk` (66 MB) from [Releases](https://github.com/CrossbowCraft13/OpenVoice/releases) and open it. Android asks you to allow installs from your browser.
2. Open OpenVoice and allow the microphone.
3. Say "Hey OpenVoice" or tap the orange button.

It needs Android 8 or newer and a 64-bit ARM processor, which almost every phone since 2017 has. If you have the old 1.0.0-beta, uninstall it first.

**Screen control** needs one extra step on Android 13 and newer, because the app doesn't come from Google Play. When Android says the setting is restricted, open the app info page, tap the three dots, choose "Allow restricted settings", and try again.

**General questions** need a language model, which you can download in Settings. Everything else works right after installing.

## Updates

OpenVoice looks for a new version twice a day and downloads it over Wi-Fi. Allow "Install updates" in its settings once, and on Android 12 and newer it then updates by itself while you're not using the phone. Older Android versions ask you to confirm each update. After an update, tap the notification to start listening again, because Android doesn't let apps start the microphone by themselves. You can turn automatic updates off in Settings. Version 2.0.0 can't update itself yet, so install the version after it by hand.

## Privacy

- Speech recognition and the wake phrase run on the phone. Audio is never saved.
- Replies use a voice installed on your phone. OpenVoice skips voices that need the network.
- Memories are encrypted with a key held by the Android Keystore and left out of backups.
- There are no analytics or accounts. The app goes online only to look for updates on GitHub and to download a language model you pick.
- Asking it to search the web or navigate opens your browser or maps app, which do go online.
- While the phone is locked, OpenVoice won't send messages, make calls, read the screen or share memories.

## Limits

- Version 2.0.0 was tested on Android 11 and 15 emulators, not yet on a physical phone. Please [report](https://github.com/CrossbowCraft13/OpenVoice/issues) anything that goes wrong on yours.
- It understands English only.
- Android doesn't let apps switch Wi-Fi, Bluetooth or location, so OpenVoice opens the right settings page.
- After a restart of the phone, open the app once. Android doesn't let apps start the microphone by themselves.
- The language models are small. They can be wrong, so check anything important.

## For developers

- [Building it](docs/building.md)
- [How it works](docs/how-it-works.md)
- [Adding a skill](docs/skills.md)
- [Contributing](CONTRIBUTING.md)

Licensed under [Apache 2.0](LICENSE). The parts it is built on are listed in [NOTICE](NOTICE).

# Security Policy

## Security Model

OpenVoice is designed with a **zero-trust, privacy-first** security model:

- **Local by default** — Nothing leaves your device unless you connect a cloud model
- **Cloud is a choice** — A connected model receives your requests as text, and your screen only while phone control is on and it is working on a task
- **Encrypted keys** — Sign-ins and API keys are sealed with an Android Keystore key and sent only to the service they belong to
- **Encrypted connections** — Plain HTTP is accepted only for servers on your own network
- **AES-256-GCM encryption** — All stored memories are encrypted at rest
- **Android Keystore** — Encryption keys are hardware-backed and never exported
- **Biometric option** — Sensitive memories can require biometric authentication
- **No hidden connections** — The app looks for updates on GitHub, which you can turn off. Otherwise it contacts only the services you choose
- **Checked updates** — Each update is checked against the SHA-256 hash GitHub lists, and Android only accepts it when it is signed with the same key as the installed app
- **No analytics** — No tracking, no crash reporting, no usage statistics
- **Open source** — Every line of code is visible and auditable

## Threat Model

### Protected Against

| Threat | Mitigation |
|--------|------------|
| Cloud data breach | OpenVoice has no servers. A cloud model you connect has its own privacy terms |
| Telemetry / tracking | None is included. Update checks send only a plain request to GitHub |
| Unauthorized local access | AES-256-GCM encryption via Android Keystore |
| Memory inspection | Encrypted at rest. Key never exported. |
| Network surveillance | HTTPS for everything outside your own network |
| Fake updates | Hash check, and Android's signature check |
| Supply chain attack | Open source, reproducible builds |
| Permission abuse | Each permission has a clear, documented purpose |
| Accessibility misuse | The agent is off by default, works only on your request, shows each step and can be stopped |
| Shizuku misuse | Optional. OpenVoice's helper can only open, launch on, go back on and close its hidden display. It stops with the app |
| Misleading text on screen (prompt injection) | "Ask first" confirms important steps. The agent can't change OpenVoice's own settings. This lowers the risk and does not remove it, above all with full control |

### Not Protected Against (In Scope)

| Limitation | Reason |
|------------|--------|
| Physical device theft | Device-level encryption is Android's responsibility |
| Rooted devices | Root access can read any app's memory |
| Malware on device | Malware with root access can compromise any app |

## Permissions

OpenVoice requires the following permissions:

| Permission | Required | Purpose |
|-----------|----------|---------|
| `RECORD_AUDIO` | Yes | Voice command capture. Processed locally. Never stored or transmitted. |
| `POST_NOTIFICATIONS` | Yes | Foreground service notification for background operation |
| `BIND_ACCESSIBILITY_SERVICE` | No | Screen reading and automation. User-enabled only. |
| `SEND_SMS` | No | Sending text messages on your behalf |
| `CALL_PHONE` | No | Making phone calls. Opens dialer by default. |
| `INTERNET`, `ACCESS_NETWORK_STATE` | No | Looking for updates and downloading language models |
| `REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION` | No | Installing new versions of OpenVoice. Works only after you allow it |
| `READ_CONTACTS` | No | Resolving contact names from phone numbers |

## Data Storage

| Data | Storage | Encryption | Access |
|------|---------|------------|--------|
| Memories | SQLite + Vector index | AES-256-GCM | User-inspectable, deletable |
| Knowledge graph | SQLite | AES-256-GCM | User-inspectable, deletable |
| Preferences | DataStore / SharedPrefs | Not encrypted (no PII) | User-editable |
| Models | App-private files | Not encrypted (public models) | Manageable via UI |
| Audio buffer | In-memory only | Not persisted | Discarded after processing |

## Reporting a Vulnerability

If you discover a security vulnerability in OpenVoice, please:
1. **Do not** open a public GitHub issue
2. Email the maintainers directly
3. Include a detailed description and proof of concept if possible

You can expect:
- Acknowledgment within 48 hours
- A fix timeline within 7 days
- Credit in release notes (if desired)

## Responsible Disclosure

We ask that you:
- Give us reasonable time to fix the issue before public disclosure
- Do not exploit the vulnerability
- Act in good faith to improve the security of open-source AI

Thank you for helping keep OpenVoice and its users safe.

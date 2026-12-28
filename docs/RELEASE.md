# Making a release

There are two versions of PP Suite, built from the same code.

| | Full (`full`) | Google Play (`play`) |
|---|---|---|
| Where people get it | A direct download | Google Play |
| App ID | `com.ppsuite.app` | `com.ppsuite.play`, fixed for good after the first upload |
| Linux and Claude Code | Downloaded at set-up | Packed inside |
| Go, Rust and other extra tools | Added in the app | Not offered. C, C++ and GitHub's tool are packed in |
| Antigravity | Yes | No |
| Updates to Claude Code | A button in Settings | Come with updates of the app |
| Signed with | The test key of the copies already out there | Your own upload key |

The Play version contains no code that downloads programs: that code is in `app/src/full` only.

## Full version

```bash
native/fetch-alpine.sh && native/build-proot.sh && native/build-libtermux.sh
./gradle.sh :core:test :app:assembleFullRelease
native/check-apk.sh app/build/outputs/apk/full/release/app-full-release.apk
```

Build it on the computer that built v0.3.0. Android only updates an app that has the same key, and people who have to
uninstall first lose their projects. The key is `~/.android/debug.keystore`: **back that file up.**

## Google Play version

1. Make an upload key once, and keep it and its passwords somewhere safe:
   `keytool -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000`
2. Put a file called `keystore.properties` next to `settings.gradle.kts`, with `storeFile`, `storePassword`, `keyAlias` and
   `keyPassword`. Git ignores it.
3. Put `docs/PRIVACY.md` on a web page, and set `ppsuite.privacyUrl` and `ppsuite.reportEmail` in `~/.gradle/gradle.properties`.
   Both are public: they show in the app and in the shop.
4. Pack Linux: `native/build-play-image.sh` (needs Docker).
5. `./gradle.sh :app:bundlePlayRelease`. It stops and says what is missing if one of these isn't done.

Before the first upload:

- **Anthropic's agreement.** Claude Code is Anthropic's program. Shipping it inside an app that others download needs their
  written agreement.
- **Try it on a phone.** Set-up with the network off, a chat, a photo, a swarm, a repair, and an update over an older copy.

What the Play Console asks for, and what is true for this app:

- **Foreground service, special use:** "Keeps the user's own running coding session, terminal or build alive while they use
  another app. The user starts it, a notification shows it, and it ends with the work." Google also wants a short video of it.
- **Data safety:** the maker of the app collects nothing. What the user asks Claude goes to Anthropic through Claude Code, with
  the user's own account.
- **AI-generated content:** answers can be reported in the app, under each answer.
- **Testing:** a new personal account needs 12 testers for 14 days in a row before it can publish.

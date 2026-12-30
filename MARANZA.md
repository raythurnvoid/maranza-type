# maranza-type

A copy of [LeanType](https://github.com/LeanBitLab/LeanType) with small changes. It starts at LeanType's stable tag v4.4.6.
It has its own app ID, name and signing key, so it can be installed next to LeanType.

## What is different

- **Dictation without a keyboard switch.** When [Only Whispers](https://github.com/raythurnvoid/only-whispers-mobile)
  is the voice app, the microphone key records in this keyboard. Only Whispers sends the sound to your computer and
  returns the text. This needs Only Whispers 0.5.8 or newer.
  If no computer answers, tap **Retry** to check again without leaving the keyboard.
  Tap **Switch keyboard** to open the Only Whispers voice keyboard for the computer picker or Google speech.
  This button appears only when the signed Only Whispers keyboard is available.
  If Android restarts the text field while you dictate, tap **Insert** to confirm where the words go.
- **Other first settings.** A new install starts with the Whisper Orange colors and the settings in `MaranzaDefaults.kt`.

## Our files

| File | What it does |
|---|---|
| `latin/voice/OnlyWhispersInput.kt` | The whole dictation: states, microphone, text |
| `latin/voice/VoiceMicrophone.kt` | The microphone |
| `latin/voice/MicrophonePermissionActivity.kt` | Asks for the microphone |
| `latin/MaranzaDefaults.kt` | First settings and colors |
| `aidl/com/raythurnvoid/onlywhispers/voice/` | The link to Only Whispers. Copied from its repo (MIT), so change it there first |
| `res/values/maranza.xml` | Our texts |

Changed LeanType files: `app/build.gradle.kts`, `AndroidManifest.xml`, `App.kt`, `LatinIME.kt`, `RichInputMethodManager.kt`, `SuggestionStripView.kt`,
the app name in `donottranslate.xml` and `strings.xml`.

## Build and sign

Build with JDK 21, SDK platform 36 and NDK 28.0.13004108:

```
./gradlew :app:assembleOfflineRelease
```

Then sign with `scripts/sign-maranza.ps1`. Only Whispers accepts only this key. Never lose it: without it the installed
app can't be updated. Do not add the key or a password to this repo.

## GIF plugin

The GIF plugin is a separate Gradle project in `gif-plugin/`. Run `./gradlew :app:assembleRelease` there with the plugin signing key set up.
To update from the repo root, replace `v1.0.9` with the next stable tag in this command.
`git subtree pull --prefix=gif-plugin https://github.com/LeanBitLab/LeanType-Gif-Plugin.git v1.0.9`

## Take a new LeanType version

1. `git fetch upstream --tags`, then merge the new stable tag. Do not merge LeanType's `main`: it can have unfinished work.
2. Keep our app ID and name in `app/build.gradle.kts`, but take LeanType's `versionCode` and `versionName`.
3. Run `./gradlew :app:testOfflineDebugUnitTest --tests '*OnlyWhispersInputTest'`, build, and try one dictation.

Never push a tag to this repo. A pushed `v*` tag builds and publishes a public release.

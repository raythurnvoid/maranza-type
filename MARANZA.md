# maranza-type

A copy of [LeanType](https://github.com/LeanBitLab/LeanType) with small changes. It starts at LeanType's stable tag v4.4.6.
It has its own app ID, name and signing key, so it can be installed next to LeanType.

## What is different

- **Dictation without a keyboard switch.** When [Only Whispers](https://github.com/raythurnvoid/only-whispers-mobile)
  is the voice app, holding Space records in this keyboard. Only Whispers sends the sound to your computer and
  returns the text. This needs Only Whispers 0.5.8 or newer.
  The order is always the same: first your computer, then the speech model on the phone, then Google.
  For Google the Only Whispers keyboard opens by itself, asks once before it sends speech online, and comes back with
  the text. Turn on the Only Whispers keyboard in Android's keyboard settings for this. Google never starts after the
  recording has begun, or when you moved to another field. All of this needs Only Whispers 0.6.4. Older versions can
  show an error instead of going on with Google.
  A recording screen covers the keys and has the same height. **Send** ends the recording and puts the text into the
  field. If you send silence, the keys return and the field stays unchanged. **Cancel** throws the recording away.
  **Edit** opens the computers in Only Whispers, which needs version 0.6.4.
  If none of them can write, the screen says "No computer ready". Tap **Retry** to check again, or **Edit** to see your
  computers. **Switch keyboard** opens the Only Whispers keyboard. It appears when that keyboard is turned on and there is room.
  If Android restarts the text field while you dictate, tap **Insert** to confirm where the words go.
- **Hold Space to dictate.** This is the only way to start a dictation. Space shows a small microphone when it works in
  the current field. On a narrow key the incognito icon and the language go first, and holding Space still works.
  When Only Whispers cannot record, it opens the list of keyboards as before. Change it in Settings > Preferences >
  Additional keys > Hold the space key. With another choice there is no dictation.
- **A bar with four buttons.** Clipboard, GIF, Undo and Settings are at the right edge when there are no suggestions.
  Copied text and recent screenshots sit just left of Clipboard. Tap the item to paste it or the small × to dismiss it.
  While typing, tap the arrow on the right to switch between suggestions and buttons. GIF needs the GIF plugin.
  The top Close and Cancel buttons are also on the right.
  Your saved toolbar keys stay saved. They are used in the split toolbar and in the mode "Toolbar keys only".
  There is no microphone in the bar in any mode, and no pinned keys.
- **Number row.** The numbers sit above the letters. The letter keys do not get smaller. The row is on at first, also
  once after an update. Turn it off in Settings > Preferences > Number row, and it stays off.
- **Add a word.** Stop typing for a second, or tap a word in the text. If no dictionary knows the word, or you removed it
  before, the row shows a plus and the word beside the arrow. Tap the plus to add the word or bring it back. There is no plus in
  password fields, in incognito mode, or where the app asks the keyboard not to learn.
  A word you add that no main dictionary knows also goes to the Dictionary in Only Whispers. This needs Only Whispers 0.6.4.
- **Other first settings.** A new install starts with the Whisper Orange colors and the settings in `MaranzaDefaults.kt`.

## Our files

| File | What it does |
|---|---|
| `latin/voice/OnlyWhispersInput.kt` | The whole dictation: states, microphone, text |
| `latin/voice/DictationScreen.kt`, `res/layout/dictation_screen.xml` | The recording screen |
| `latin/voice/VoiceMicrophone.kt` | The microphone |
| `latin/voice/MicrophonePermissionActivity.kt` | Asks for the microphone |
| `latin/MaranzaDefaults.kt` | First settings and colors. Turns on Space for dictation and the number row once after an update |
| `aidl/com/raythurnvoid/onlywhispers/voice/` | The link to Only Whispers. Copied from its repo (MIT), so change it there first |
| `res/values/maranza.xml` | Our texts |
| `res/font/cinzel.ttf`, `res/drawable/maranza_cornice.xml` | The look of Only Whispers. The font license is in `res/raw/cinzel_license.txt` |

Changed LeanType files: `app/build.gradle.kts`, `AndroidManifest.xml`, `App.kt`, `LatinIME.kt`, `InputView.kt`, `RichInputMethodManager.kt`, `SuggestionStripView.kt`,
`ToolbarUtils.kt`, `ToolbarScreen.kt`, `VoiceSettingsScreen.kt`, `SettingsValues.kt`, `KeyboardSwitcher.kt`, `MainKeyboardView.kt`, `KeyboardAccessibilityNodeProvider.kt`,
`PointerTracker.kt`, `KeyboardActionListenerImpl.kt`, `Constants.kt`, `Defaults.kt`, `PreferencesScreen.kt`, `main_keyboard_frame.xml`,
`DictionaryFacilitator.kt`, `DictionaryFacilitatorImpl.kt`, `DictionaryCollection.kt`, `ResourceUtils.kt`, `PersonalDictionaryScreen.kt`,
`Suggest.kt`, `SuggestedWords.kt`, `SuggestionStripLayoutHelper.kt`, `InputLogic.kt`, `AndroidSpellCheckerSession.kt`, `ClipboardHistoryManager.kt`,
`GifPickerView.kt`, `GifPluginManager.kt`, `GifSettingsScreen.kt`, `Settings.kt`, `AppUpdatesManager.kt`,
`ClipboardHistoryView.kt`, `EmojiPalettesView.kt`, `OcrResultView.kt`, `suggestions_strip.xml`, `strip_container.xml`,
`gif_picker_view.xml`, `style_preview_strip_view.xml`, `screenshot_suggestion.xml`,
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

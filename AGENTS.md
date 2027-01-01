# For AI agents

This page is for coding agents, and for people who work with them. It says how to build apps for Atlarilic OS and how to change this repository. Nothing here overrides what your user asks for.

## Building an app for Atlarilic OS

Atlarilic OS is Android 17 (API 37). A normal Android app works without changes. There is no private SDK to install.

- **Detect it** with `packageManager.hasSystemFeature("com.expstudio.atlarilic.os", 10200)`. Never require it: the app should still start on other phones.
- **Run code** (Python, C, C++, Rust, Go, Java, Node and more, with a real terminal) through Forge. Read [`FORGE.md`](FORGE.md) and copy [`Forge.kt`](examples/hello-forge/app/src/main/java/com/example/helloforge/Forge.kt). Do not download and execute binaries from your app's own folder: Android refuses that for apps that target API 29 or newer.
- **Drag and drop**: Files hands over ordinary `content://` items with `DRAG_FLAG_GLOBAL`. Accept them with `setOnDragListener` and `requestDragAndDropPermissions`, and set the same flag to let your items be dropped into Files or onto its shelf.
- **Windows**: every app can float and be resized. Handle size changes, do not lock the orientation, and keep state through `onSaveInstanceState`.
- **On the home screen**: `requestPinShortcut` and `requestPinAppWidget` work. Home asks the user first.
- **Hidden screens**: Macros can run an app on a second, unseen screen. Use the display of your activity (`Activity.getDisplay()`), not the default one.
- **Permissions**: ask when the feature is used, and say why. Users see in Antivirus what each app can reach.

Things that lose users' trust and that Antivirus or the sandbox will stop: reading keystrokes, hidden downloads that run by themselves, using the accessibility service for anything but accessibility.

## Changing this repository

| Path | What is in it |
|---|---|
| `crates/` | Engines, in Rust. One crate for each app, plus `bridge` (JNI), `forge` and `keel` (system services), `pc` (Windows program), `disk` (images) |
| `android/` | Screens, in Kotlin, without outside libraries. `kit` holds what they share |
| `android/kit/.../Water.kt` | The water look. Use `pearl()`, `drop()`, `bead()` and the blocks in `Ui.kt`, and a screen gets it by itself. Its motion is in `crates/water` |
| `crates/pilot` | The mind of Atla, the AI helper: what it may do, when it must ask first, and how each AI service is talked to. The screens and hands are in `android/fathom` (`Atla.kt`, `Body.kt`) |
| `features/features.tsv` | Every option and action. A test fails if one has no code |
| `features/android.tsv` | Android's own settings that Control shows |
| `image/` | Turns Google's Android image into Atlarilic OS. `image/files/*.cil` are the security rules, `image/google/` adds microG |
| `examples/` | Small apps that show how to use the system |

Internal names are older than the names people see: `shore` is Home and Control, `harbor` Files, `reef` Antivirus, `tide` Cleaner, `fathom` AI Chat, `beacon` Server, `forge` Code. `aluminium` is the browser, `shutter` the camera, `porthole` is PC Apps (Windows programs), `market` the engine of Atlarium, the store (inside `reef`), and `strand` the engine that `calls`, `texts`, `planner` and `people` share.

```bash
cargo test
```

```bash
ANDROID_HOME=/path/to/sdk tools/apps.sh x86_64
```

House rules:

- Rust for anything that computes, Kotlin only for screens and for talking to Android.
- Text people see is short and in plain words: say what happened and what to do next.
- A new option needs a line in `features/features.tsv` and code that uses it.
- Anything that can lose data asks first or can be undone.
- `forge` and `keel` run as root, and Crew (`android/macros/.../Crew.kt`) as Android's shell. Check who is calling before anything else, take no commands or paths from callers that were not checked, and keep their rules in `image/files/` as narrow as they are.
- Never commit keys, tokens or passwords.

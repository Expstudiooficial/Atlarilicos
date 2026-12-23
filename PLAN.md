# Atlarilic OS: the plan

By Exp_Studio. Android 17 underneath, our own system on top, Rust wherever we own the code.

## Base image

Google's official prebuilt Android 17 system image (GSI), downloaded from Google and checksum
verified. We take it apart, remove what we replace, add our parts, and repack it.

| Edition | Base | Who can share the finished image |
|---|---|---|
| **Open** | AOSP, no Google apps | Anyone |
| **Play** | Google's own image with Play Store | Nobody: Google does not allow re-uploading it, so each person runs the builder and it downloads from Google |

## What we build

| Part | What it does | Engine |
|---|---|---|
| **Home** | Home screen, drawer, dock, gestures, themes, floating windows, saved app pairs | Rust + thin Kotlin screen |
| **Files** | Our file explorer: two panes, tabs, search, archives, drag and drop to and from other apps | Rust + thin Kotlin screen |
| **Guard** | Antivirus, install blocking, real-time protection, quarantine | Rust |
| **Cleaner** | Junk, duplicates, leftovers, storage map, undo | Rust |
| **Brain** | Local AI: streaming mode for models bigger than RAM, fast mode for phones with RAM | Rust |
| **Server** | 24/7 web, files, proxy, port forwarding, DNS ad-block, database, dashboard | Rust |
| **atlasd** | The system service that does real-time protection below the apps | Rust |
| **PyCmd** | Preinstalled, newest version from its release feed, checksum verified | n/a |

Android's own app runtime stays, because Play Store and every APK need it.

## How Brain gets past the RAM limit

1. A model is read in small chunks. A chunk is used, dropped, and replaced by the next one.
2. The whole prompt goes through in one pass over the file, not one pass per word.
3. Several words are guessed ahead and checked together in one pass.
4. For mixture-of-experts models, only the experts each word needs are read.
5. Any RAM you allow is used to keep chunks loaded. Allow enough and it is the normal fast mode.

## Order of work

1. Rust engines, each with tests
2. Android apps on top of them
3. The 300+ feature list, with a test that fails if a listed feature has no code behind it
4. Image builder
5. Boot it, screenshot it, fix it
6. Rename the repository

## Limits

- Needs an unlockable bootloader and Android's Treble support. iPhones and locked phones cannot take it.
- The apps also install on ordinary Android phones, without the system-level parts.
- Streaming a huge model saves RAM but is slow. Storage speed is the limit.
- Stock Android kernels ship with `fanotify` off. Blocking a file before it runs needs our kernel
  setting. On stock kernels Guard blocks bad apps at install time and quarantines files after they land.

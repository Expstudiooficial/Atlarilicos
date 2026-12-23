# Atlarilic OS: the plan

By Exp_Studio. Android 17 underneath, our own system on top, Rust wherever we own the code.

## Base image

Google's official prebuilt Android 17 system image (GSI), downloaded from Google and checksum
verified. We take it apart, remove what we replace, add our parts, and repack it.

This is the open source build with no Google apps, so finished images can be shared.

**Play Store.** Google also publishes an image with Play Store inside, but its licence (section 3.8)
forbids modifying it, so we do not build on it. Instead the builder takes a Google apps package that
you supply (`--gapps`), the way LineageOS works. Shipping Play Store preinstalled on phones we
distribute needs a certification agreement between Exp_Studio and Google.

## What we build

| Name | What it is | What it does |
|---|---|---|
| **Shore** | Home | Home screen, drawer, dock, gestures, themes, floating windows, saved app groups, first-time setup |
| **Harbor** | Files | Two panes, tabs, search, archives, drag and drop to and from other apps |
| **Reef** | Antivirus | Scanning, install blocking, quarantine |
| **Tide** | Cleaner | Junk, duplicates, leftovers, storage map, undo |
| **Fathom** | Local AI | Streaming mode for models bigger than RAM, fast mode for phones with RAM |
| **Beacon** | Server | 24/7 web, files, proxy, port forwarding, DNS ad-block, database, dashboard |
| **Helm** | Tweaks | Every customisation switch in one searchable place |
| **Keel** | System service | Real-time protection below the apps |
| **PyCmd** | Console | Preinstalled, newest version from its release feed, checksum verified |

Engines are Rust. Screens are a thin Kotlin layer, because Android only lets apps draw through it.

## The look: Pearl

Solid white surfaces, never see-through. A thin mother-of-pearl edge that shifts as the phone tilts.
Controls press in like soft ceramic and move on springs. No live blur, so it stays readable and runs
well on weak phones. Dark mode is deep-sea ink with the same edge.

Android's own app runtime stays, because Play Store and every APK need it.

## How Fathom gets past the RAM limit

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
  setting. On stock kernels Reef blocks bad apps at install time and quarantines files after they land.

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

| App | Name in the code | What it does |
|---|---|---|
| **Home** and **Control** | Shore, Helm | Home screen, drawer, floating windows, first-time setup; every setting of the phone in one searchable place, system updates, debugging |
| **Files** | Harbor | Explorer like on a computer: tabs, two panes, places, columns, preview, undo, compare and sync, shelf, archives, drag and drop to and from other apps |
| **Aluminium** | Aluminium | Browser on the system's Chromium WebView, with our own blocker in Rust and website widgets |
| **Antivirus** | Reef | Scanning, install blocking, quarantine |
| **Cleaner** | Tide | Junk, duplicates, leftovers, storage map, undo |
| **AI Chat** | Fathom | Streaming mode for models bigger than RAM, fast mode for phones with RAM |
| **Server** | Beacon | 24/7 web, files, proxy, port forwarding, DNS ad-block, database, dashboard |
| **Calls**, **Texts**, **Planner**, **People** | the same, engine Strand | Phone, messages, calendar and contacts on Android's own data. Android's phone app stays inside, unseen, for emergency calls |
| **Camera** | Shutter | Photos and videos. Finds the horizon from the sensors and turns every picture level on the graphics chip |
| **Macros** | Macros, Crew | Records taps and plays them back, also on a hidden screen |
| **Code** | Forge | Builds and runs programs in a sandbox, for the user and for other apps |
| **PyCmd** | | Preinstalled, newest version from its release feed, checksum verified. Like Maker, it can be removed and brought back |
| (no screen) | Keel | Real-time protection below the apps |

Engines are Rust. Screens are a thin Kotlin layer, because Android only lets apps draw through it.

## The look: water

Since 1.5 every surface is a body of pearly, bluish water: a rim that bends light, a glint at the top, light gathering at the bottom. `crates/water` moves it (one strip of 12 columns for each glass, and drops on rubber strings), and two small shaders in `kit/Water.kt` draw it on the graphics chip. Androids before 13 get the same shapes with plain paint. Nothing is drawn while nothing moves. The older look below is still there as a choice.

## The look before: Pearl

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

## Done

1. Rust engines, each with tests
2. Android apps on top of them, and a feature list with a test that fails if a listed feature has no code behind it
3. Image builder, and a Windows program that runs the system on a PC
4. 1.2: updates by themselves, macros, a sandbox for code, one settings app, new names
5. 1.3: a longer first start with an app checklist, Maker for 3D printing (branch [`maker`](https://github.com/Expstudiooficial/Atlarilicos/tree/maker), releases of its own), the phone as a computer, our own browser, a Files app that works like a computer's, and a test on GitHub that uses the whole system like a person (`tests/os.py`)
6. 1.3.1: phone, messages, calendar, contacts and camera apps of our own
7. 1.4: Windows programs on the phone (experimental), with touch buttons you can move and resize
8. 1.4.2: Atlarium, our own store, and Google services through microG
9. 1.5: the water look and more than 30 new options and tools

## Next

**Windows programs, the rest.** 3D graphics, programs that need .NET, and tries on real phones.

**Phone as a computer, the rest.** Shortcuts of our own, several desktops, and tries with real monitors and TVs.

## Limits

- Needs an unlockable bootloader and Android's Treble support. iPhones and locked phones cannot take it.
- The apps also install on ordinary Android phones, without the system-level parts.
- Streaming a huge model saves RAM but is slow. Storage speed is the limit.
- Stock Android kernels cannot hold a program before it starts. Keel blocks files with a security label instead, right after they land.
- An unlocked bootloader means someone who holds the phone can change its system. No software can undo that.

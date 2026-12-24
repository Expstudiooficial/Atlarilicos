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
| **Files** | Harbor | Overview, two panes, tabs, shelf, archives, drag and drop to and from other apps |
| **Antivirus** | Reef | Scanning, install blocking, quarantine |
| **Cleaner** | Tide | Junk, duplicates, leftovers, storage map, undo |
| **AI Chat** | Fathom | Streaming mode for models bigger than RAM, fast mode for phones with RAM |
| **Server** | Beacon | 24/7 web, files, proxy, port forwarding, DNS ad-block, database, dashboard |
| **Macros** | Macros, Crew | Records taps and plays them back, also on a hidden screen |
| **Code** | Forge | Builds and runs programs in a sandbox, for the user and for other apps |
| **PyCmd** | | Preinstalled, newest version from its release feed, checksum verified. The only one that can be removed |
| (no screen) | Keel | Real-time protection below the apps |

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

## Done

1. Rust engines, each with tests
2. Android apps on top of them, and a feature list with a test that fails if a listed feature has no code behind it
3. Image builder, and a Windows program that runs the system on a PC
4. 1.2: updates by themselves, macros, a sandbox for code, one settings app, new names

## In work for 1.3

- **Maker**, a 3D design and printing app for Bambu Lab printers, comes with the phone. The same app is there for Windows. It has the branch [`maker`](https://github.com/Expstudiooficial/Atlarilicos/tree/maker) for itself, and releases of its own.
- **A longer first start**: internet, look, text size, home screen, a checklist of apps that install themselves, websites as apps, screen lock.
- **The whole system is tested on GitHub** after every change: it boots, goes through first start and installs apps for real (`tests/os.py`).

## Next

**Desk: the phone as a computer.** Three levels, picked by what is plugged in:

1. Mouse or keyboard on the phone itself: pointer, shortcuts and window snapping on the normal screen.
2. A TV, by cable or over the air: a computer screen on the TV, driven by a keyboard and mouse or by the phone as touchpad and keyboard.
3. A monitor with keyboard and mouse: taskbar, start menu, windows that snap, several desktops.

**Windows programs (experimental, off until switched on).** Opens `.exe` files in the sandbox, with touch buttons you can move and resize.

## Limits

- Needs an unlockable bootloader and Android's Treble support. iPhones and locked phones cannot take it.
- The apps also install on ordinary Android phones, without the system-level parts.
- Streaming a huge model saves RAM but is slow. Storage speed is the limit.
- Stock Android kernels cannot hold a program before it starts. Keel blocks files with a security label instead, right after they land.
- An unlocked bootloader means someone who holds the phone can change its system. No software can undo that.

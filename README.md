# Atlarilic OS

A phone system built on Android 17, by Exp_Studio. White, calm, and changeable down to the last corner. Your apps still work: anything that installs on Android installs here.

## What is in it

| App | What it does |
|---|---|
| **Home** | Home screen, drawer, side panel, floating windows, groups of apps that open together |
| **Control** | Every setting in one place, with search: Android's, ours, and the hidden ones. Debugging, system updates, and moving to another phone |
| **Aluminium** | Our browser. Blocks ads and trackers, turns any piece of a website into a widget on the home screen, reads pages aloud, and keeps private tabs in a process of their own |
| **Files** | Works like the explorer on a computer: tabs, two folders side by side, an address bar, columns, a preview, right-click and keyboard shortcuts. Compares and syncs folders, and takes back what you did |
| **Calls**, **Texts**, **Planner**, **People** | Phone, messages, calendar and contacts, made by us. They read what Android saved before |
| **Camera** | Photos and videos. Level lock keeps a video level, however you turn the phone |
| **PC Apps** | Experimental, off at first. Opens Windows programs (`.exe`) in a sandbox, with buttons on the screen that you can move and resize |
| **Macros** | Records your taps and plays them back, at any speed, in a loop, even on a hidden screen while you do something else |
| **Code** | Write and run Python, C, C++, Rust, Go, Java, Node and 8 more, on the phone's own processor |
| **Antivirus** | Checks apps before they install and files as they appear, and shows who can use your camera, location and more |
| **Cleaner** | Frees storage. Everything it cleans can be undone |
| **AI Chat** | AI on the phone, no internet needed. Models bigger than memory stream from storage. **Atla** lives here: a helper that looks at the screen and taps, types and scrolls for you |
| **Server** | Turns the phone into a server: websites, file sharing, proxy, ad-blocking DNS, database, webhooks. **AtlaDrop** lives here: files and text to nearby phones and to a computer's browser |
| **Maker** | Design things in 3D and print them on a Bambu Lab printer. Also [for Windows](https://github.com/Expstudiooficial/Atlarilicos/tree/maker). You can remove it |
| **PyCmd** | A console with Python. You can remove it |

### New in 2.0

- **AtlaDrop**: photos, files and text straight to a phone nearby, sealed, with no internet. Four digits on both screens show nobody is in between. *Beam to a computer* works from any browser on your Wi-Fi.
- **Atla** does simple things at once without the AI (timers, lights, Wi-Fi, apps), sums up pages from Aluminium, runs programs you share with it from Code, and can sit on the side key.
- **Macros** find buttons that moved. **Looks** save and open as files. **Antivirus** updates one app at a time and can go back. **Control** checks what each app still needs.
- Not tried on a real phone yet. Tell us what breaks.

### New in 1.6

- **Atla**, our own AI helper. Tell it what you want and it does it in any app, with a Stop button always on the screen. It runs with your own key for Gemini, Claude, ChatGPT, OpenRouter or your own server, or with Gemma 4 on the phone itself, which is private but slow. It asks before anything important.

### New in 1.5

Everything is water: round drops for buttons, switches that stretch and let go, sliders like little rivers, with waves that follow your finger and the way you hold the phone. There is a water panel with brightness, volume, music and real switches over every app, a water wallpaper, and more than 30 new things, from sticky notes to a timer that runs dry. The [release notes](.github/release-notes.md) explain each one.

### New in 1.4

- **PC Apps** opens Windows programs (`.exe`, `.msi`, or a ZIP with a program in it) on the phone. It is an experiment and off until you switch it on: Control, *Windows programs*. Its touch buttons can be moved, resized, added and removed, for each program on its own

### New in 1.3.1

- **Calls, Texts, Planner and People** in place of Android's phone, messages, calendar and contacts apps. Your old data stays.
- **Camera** with a level lock. The bright frame shows what gets recorded, however you turn the phone.

### New in 1.3

- **Aluminium**, a browser of our own in place of Android's bare one. Ad, tracker and cookie question blocker, tabs with groups, two pages side by side, reading view, private tabs, passwords, offline pages, your own scripts, developer tools. Put a frame around any piece of a website and it becomes a widget that loads itself again.
- **Files feels like a computer.** Tabs, a list of places with a folder tree, an address bar you can type in, a command bar, sortable columns, groups, preview, right-click menus and keyboard shortcuts. New tools: undo, compare and sync two folders, sort files into folders, find empty folders, split and join, resize pictures, search words such as `kind:image size:>10mb`.
- **The phone as a computer.** Plug in a monitor or TV and it gets a desktop with windows, a taskbar and a start menu, and the phone becomes its mouse and keyboard. To try it without a monitor: Control, "Phone as a computer". On a PC, the button beside the phone or F11 turns it into a full screen desktop and back. New and little tried, so tell us what breaks.
- **A longer first start** with a checklist: tick the apps you want and they install by themselves. Gmail, YouTube and more go on the home screen as websites.
- **Maker**, for 3D printing.
- **No more restarts on PCs** when an app is closed.

### New in 1.2

- **Updates by themselves.** The system finds new versions, gets them in the background when you say so, and restarts into them when you are ready. From 1.1 to 1.2 you open the new `AtlarilicOS.exe` once by hand.
- **Things keep running.** One switch keeps every app alive in the background. Any app can move to a hidden screen and go on there while you use the phone.
- **Macros**, with ready-made ones such as auto jump, auto clicker and anti-idle. Some games forbid macros and can ban you for them, so check their rules first.
- **Forge**, which lets apps build and run code in a sandbox, with a real terminal and a checker that refuses harmful code and says why.
- **Easy to leave.** Contacts, messages, calls, calendar and your apps go into one ZIP that iPhones, other Androids and computers can read.

## For developers

- [`FORGE.md`](FORGE.md): run code from your app. With a [small example app](examples/hello-forge) and a client file to copy
- [`AGENTS.md`](AGENTS.md): what an AI coding agent needs to know to build for this system or change it
- [`features/features.tsv`](features/features.tsv) and [`features/android.tsv`](features/android.tsv): every option there is. A test checks that each of ours has code

## Try it on a Windows PC

Download `AtlarilicOS.exe` from [Releases](../../releases) and open it. It gets the rest by itself (about 2.5 GB, 16 GB of free space) and starts the phone in a window. Over an older version it only gets the new system, and your apps and files stay. You need 64-bit Windows 10 or 11 with an Intel or AMD processor. If Windows' virtual machine support is off, the program offers to turn it on.

Windows may warn that the program is from an unknown publisher, because it is not signed with a paid certificate.

## Look at it without changing your phone

`Try-Atlarilic-2.0.0.apk` puts Atlarilic's home screen, Atlarium, Files, browser and more on any Android 8 or newer, also inside an app that runs a second Android such as Virtual Master. It has everything inside and every app can be uninstalled again. This is the look and the apps, not the whole system: such apps cannot start another system's image. Code, PC Apps, Macros and the desktop need the real Atlarilic OS.

## Put it on a phone

This **erases the phone** and can go wrong. Only do it on a phone you can afford to reset, and look up how to restore that exact model first.

You need an arm64 phone that shipped with Android 10 or newer, whose maker allows unlocking the bootloader.

1. Unlock the bootloader the way the maker describes.
2. Download and unpack `atlarilic-1.4.1-arm64.img.xz`.
3. Restart the phone into `fastbootd`:
   ```bash
   adb reboot fastboot
   ```
4. Install the system:
   ```bash
   fastboot flash system atlarilic-1.4.1-arm64.img
   ```
5. Clear the old data and start:
   ```bash
   fastboot -w reboot
   ```

If fastboot says there is not enough space, `fastboot delete-logical-partition product_a` (or `product_b`) makes room: Atlarilic does not use it. If the phone restarts over and over, its maker's boot check is still on; flash the phone's own `vbmeta` with `--disable-verity --disable-verification`.

**Updating a phone** works the same way, without the last step: `fastboot reboot` in place of `fastboot -w reboot` keeps your data. A phone cannot replace the system it runs from, so Control downloads and checks the file, and a computer puts it on.

## Going back

Control, "Move to another phone" makes one file with your contacts, messages, calls, calendar and apps. Then:

- **On a PC**, close Atlarilic OS, delete the program and the folder `AtlarilicOS` in `%LOCALAPPDATA%`. Nothing else was changed, apart from Windows' virtual machine support if the program switched it on for you.
- **On a phone**, put the maker's system back with their tool: [flash.android.com](https://flash.android.com) for Google phones, Smart Switch or Odin for Samsung, Mi Flash for Xiaomi. This erases the phone, so make the file first.

## Getting apps, and Google Play

Open **Atlarium** on the home screen. It has more than 5,500 free apps from F-Droid and IzzyOnDroid. Search or pick a kind, tap *Install*, done. Each app is checked against its maker's or its shop's key, and updates come by themselves on Wi-Fi. APK files install too.

Google does not let projects like this one ship its Play Store. If an app is not in Atlarium, one tap looks for it in Google Play through **Aurora Store**, without a Google account. Aurora Store is made by others, and Google sees what you get with it.

Push messages, maps and sign in for apps that need Google work through [microG](https://microg.org), a free rebuild of Google's services that is part of the system. Apps ask Android who signed Google's services, and for microG, and only for it, Android gives the answer they expect ([`Google.java`](image/google/Google.java)). Switch all of it off in Control, *Google services*. Bank apps, paying with the phone and some games want a phone that Google has approved and may refuse to start. If you build the image yourself, `--no-google` leaves microG out and `--gapps` adds a Google package you supply instead.

## Build it

You need Linux, Rust, the Android SDK with an NDK, and the tools named at the top of `image/build.sh`.

```bash
ANDROID_HOME=/path/to/sdk tools/apps.sh arm64-v8a
```

```bash
sudo image/build.sh --abi arm64
```

## What is where

- `crates/` the engines, in Rust, plus `keel` (guards files), `forge` (runs code), `bridge` (connects the engines to the apps), `disk` and `pc` (the Windows program)
- `android/` the screens, in Kotlin, with no outside libraries. Android apps must talk to Android in Kotlin or Java, so this part cannot be Rust
- `image/` turns Google's open-source Android 17 image into Atlarilic OS

## Good to know

- Server speaks plain HTTP. Use it on your own network, or put an HTTPS tunnel in front of it.
- A model bigger than the phone's memory works, but slowly: every word means reading a lot from storage.
- No antivirus catches everything, and the checker in Forge can be fooled too. What protects the phone in the end are the walls between apps and around the sandbox.
- A harmful file is blocked by giving it a security label that no app may open. The kernel enforces that. A program that is already running is not stopped by it.
- An update is checked against the fingerprint published on this page, over an encrypted connection to GitHub. There is no second signature yet.
- When an app opens or saves a file or asks for a folder, Files opens. Android's own picker is still inside for files that other apps keep, such as cloud storage. Like on any Android, no app gets the whole storage or all of Downloads that way.
- An unlocked phone is easier to attack for somebody who holds it in their hands. That is the price of any system the maker did not install.

- PC Apps is an experiment. Small and older Windows programs work best, big new games mostly do not. It was not tried on a real ARM phone yet.
- Aluminium uses the engine of Android's own WebView, which is Chromium. Chrome extensions do not run in it (your own scripts do), nothing is synced between devices, and ads that YouTube puts inside its films can get through.

## Licence

Apache 2.0. The block lists in Aluminium are [EasyList, EasyPrivacy and the EasyList Cookie List](https://easylist.to/pages/licence.html) by the EasyList authors, under their own licence (GPL 3 or CC BY-SA 3). PC Apps installs [Wine](https://www.winehq.org) (LGPL) from Alpine Linux and brings [FEX](https://fex-emu.com) (MIT) for ARM phones. Android is a trademark of Google LLC. This project is not made or approved by Google.

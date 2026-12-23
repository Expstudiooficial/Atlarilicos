# Atlarilic OS

A phone system built on Android 17, by Exp_Studio. White, calm, and changeable down to the last corner. Your apps still work: anything that installs on Android installs here.

| App | What it does |
|---|---|
| **Shore** | Home screen, app drawer, side panel, floating windows, app groups |
| **Helm** | Every option for how the phone looks and behaves, with search |
| **Harbor** | File explorer. Drag files between two panes, or into other open apps |
| **Reef** | Antivirus. Checks apps before they install, scans the phone, shows who can use your camera, location and more |
| **Keel** | The guard under Reef. New files are checked as they appear, and the kernel refuses to open harmful ones |
| **Tide** | Storage cleaner. Everything it cleans can be undone |
| **Fathom** | AI on the phone, no internet needed. Models bigger than memory stream from storage; small ones run at full speed |
| **Beacon** | Turns the phone into a server: websites, file sharing, proxy, ad-blocking DNS, database, webhooks |
| **PyCmd** | Preinstalled, and kept on its newest version |

336 features and options are listed in [`features/features.tsv`](features/features.tsv). A test checks that every one of them has code.

## Try it on a Windows PC

Download `AtlarilicOS.exe` from [Releases](../../releases) and open it. It gets the rest by itself (about 2.5 GB, 16 GB of free space) and starts the phone in a window. You need 64-bit Windows 10 or 11 with an Intel or AMD processor. If Windows' virtual machine support is off, the program offers to turn it on.

Windows may warn that the program is from an unknown publisher, because it is not signed with a paid certificate.

## Put it on a phone

This **erases the phone** and can go wrong. Only do it on a phone you can afford to reset, and look up how to restore that exact model first.

You need an arm64 phone that shipped with Android 10 or newer, whose maker allows unlocking the bootloader.

1. Unlock the bootloader the way the maker describes.
2. Download and unpack `atlarilic-1.0.0-arm64.img.xz`.
3. Restart the phone into `fastbootd`:
   ```bash
   adb reboot fastboot
   ```
4. Install the system:
   ```bash
   fastboot flash system atlarilic-1.0.0-arm64.img
   ```
5. Clear the old data and start:
   ```bash
   fastboot -w reboot
   ```

If fastboot says there is not enough space, `fastboot delete-logical-partition product_a` (or `product_b`) makes room: Atlarilic does not use it. If the phone restarts over and over, its maker's boot check is still on; flash the phone's own `vbmeta` with `--disable-verity --disable-verification`.

## Google Play

Google does not let projects like this one ship its apps, so the download has none. If you want Google Play, build the image with a Google apps package you supply (`--gapps`), or install any other store. APK files install either way.

## Build it

You need Linux, Rust, the Android SDK with an NDK, and the tools named at the top of `image/build.sh`.

```bash
ANDROID_HOME=/path/to/sdk tools/apps.sh arm64-v8a
```

```bash
sudo image/build.sh --abi arm64
```

## What is where

- `crates/` the engines, in Rust: `fathom`, `reef`, `keel`, `tide`, `harbor`, `beacon`, `shore`, plus `bridge` (connects them to the apps), `disk` and `pc` (the Windows program)
- `android/` the screens, in Kotlin, with no outside libraries. Android apps must talk to Android in Kotlin or Java, so this part cannot be Rust
- `image/` turns Google's open-source Android 17 image into Atlarilic OS

## Good to know

- Beacon serves plain HTTP. Use it on your own network, or put an HTTPS tunnel in front of it.
- A model bigger than the phone's memory works, but slowly: every word means reading a lot from storage.
- No antivirus catches everything. Reef's built-in rules are few; a free abuse.ch key adds daily fingerprints of known malware.
- Keel blocks a harmful file by giving it a security label that no app may open. The kernel enforces that through SELinux, which every Android phone has. A program that is already running is not stopped by it.

## Licence

Apache 2.0. Android is a trademark of Google LLC. This project is not made or approved by Google.

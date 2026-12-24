Add support for Atlarilic OS to PyCmd, so that PyCmd runs code through the phone's own engine, Forge, when it is there. On every other phone PyCmd must work exactly as it does today.

Read these two first. They are the full documentation and the only code you need:
- https://github.com/Expstudiooficial/Atlarilicos/blob/main/FORGE.md
- https://github.com/Expstudiooficial/Atlarilicos/blob/main/examples/hello-forge/app/src/main/java/com/example/helloforge/Forge.kt

What to build:

1. Detection. Copy Forge.kt into PyCmd and change only its package line. `Forge.here(context)` says whether Forge is there. Never require it, and add no `uses-feature` for it.

2. Manifest. Add `<uses-permission android:name="com.expstudio.atlarilic.permission.RUN_CODE"/>` and `<queries><provider android:authorities="com.expstudio.atlarilic.forge"/></queries>`. Keep `INTERNET` as it is. Other phones ignore both lines.

3. One place that chooses the engine. Put an interface in front of what PyCmd uses today, with two versions behind it: today's engine, unchanged, and Forge. Use Forge when `Forge.here` is true and the user has not switched it off. Add one setting, "Run code with: Forge / PyCmd", shown only on Atlarilic OS.

4. Running code. Use `forge.run(lang, code, args, files, network, seconds, memoryMb)` for a single script, and `forge.exec(...)` for tools and finished programs in PyCmd's folder in the sandbox. Offer the languages from `forge.state()`: `installed` can run now, the others in `languages` can be installed with `forge.install(...)`. Do not hard-code the list.

5. A real terminal. On Forge, a new console tab is `forge.exec("bash", "-i", terminal = true, columns = c, rows = r)`. Send keys to `input`, call `size(columns, rows)` when the view changes, send byte 3 for Ctrl+C, and call `stop()` when the tab closes. In a terminal, errors come through `output`.

6. Files. The sandbox cannot see PyCmd's files. Copy a project in with `put` before a run and bring changed files back with `list` and `get`. For files over 500 KB use the `put` that takes a ParcelFileDescriptor. Never overwrite a newer file on PyCmd's side without asking.

7. Answers that are not a crash. Handle all three:
   - `Forge.Needs`: call `show(activity)`, and when the user comes back, try the same thing once more. The first run always ends here, because the user has to allow PyCmd.
   - `Forge.Blocked`: show the message and every line in `reasons`. Do not retry and do not rewrite the code to get past the checker.
   - `Forge.Failed`: show the message. It is already in plain words.

8. Long runs. A program ends when PyCmd is closed, so hold PyCmd's foreground service while one runs. An app may have eight programs at once; say so in the app instead of failing. A program that listens on a port is reachable at 127.0.0.1.

Rules:
- Every call to Forge waits for an answer, so never call it on the main thread. Read `output` and `errors` at the same time, or a full pipe stops the program.
- Ask for `network = true` only when the script needs the internet, and tell the user.
- Finished programs must be built for Alpine Linux 3.25 (musl) or be static. Programs built for Android or glibc will not start inside Forge.
- Keep signing PyCmd with the same key. The user's permission belongs to the app and its key.
- Do not download and start programs from PyCmd's own folder on Atlarilic OS. Android refuses that for apps that target API 29 or newer. Forge is the way.
- Never commit keys, tokens or passwords.

Done means:
- On a normal Android phone everything still works, checked with the existing tests.
- On Atlarilic OS 1.2: a Python script, a C program and an interactive terminal run through Forge, Ctrl+C works, resizing works, and a file made by a script shows up in PyCmd.
- Refusing the permission, a blocked script and a missing language each show a clear message.
- If you have no phone with Atlarilic OS to test on, say so plainly and list what is untested. Do not claim it works.
- PyCmd's update feed keeps its address and its format, because the system image downloads PyCmd from it.

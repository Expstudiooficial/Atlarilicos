# Forge: run code from your app

Forge is the part of Atlarilic OS that builds and runs programs. Your app hands it Python, C, Rust or 12 other languages, or a finished program from its own folder, and gets live output back, with a real terminal if it wants one. Programs run on the phone's own processor, not in an emulator.

The fastest way in: copy [`Forge.kt`](examples/hello-forge/app/src/main/java/com/example/helloforge/Forge.kt) from the small example app in [`examples/hello-forge`](examples/hello-forge). It is one file and needs nothing else.

```kotlin
val forge = Forge(context)
val p = forge.run("c", "#include <stdio.h>\nint main(void) { puts(\"Hello\"); }")   // on a background thread
p.input.close()
print(p.output.bufferedReader().readText())
println(p.end().code)
```

## 1. Is this Atlarilic OS?

```kotlin
val pm = context.packageManager
pm.hasSystemFeature("com.expstudio.atlarilic.os")          // any version
pm.hasSystemFeature("com.expstudio.atlarilic.os", 10200)   // 1.2.0 or newer
pm.hasSystemFeature("com.expstudio.atlarilic.forge")       // Forge is there
```

From a shell or native code, three system properties say the same. Every app may read them.

| Property | Value |
|---|---|
| `ro.atlarilic.name` | `Atlarilic OS` |
| `ro.atlarilic.version` | `1.2.0` |
| `ro.atlarilic.forge` | `1`, the version of this interface |

## 2. Set up your app

```xml
<uses-permission android:name="com.expstudio.atlarilic.permission.RUN_CODE"/>
<uses-permission android:name="android.permission.INTERNET"/> <!-- only if programs may go online -->
<queries><provider android:authorities="com.expstudio.atlarilic.forge"/></queries>
```

The first time your app runs something, the user is asked. The answer belongs to your app and its signing key, so keep signing with the same key.

## 3. Run source code

`forge.run(lang, code, …)` builds the code if the language needs that, then runs it.

| `lang` | | `lang` | | `lang` | |
|---|---|---|---|---|---|
| `python` | Python 3 | `js` | JavaScript (Node) | `ruby` | Ruby |
| `c` | C (gcc) | `ts` | TypeScript (Node) | `lua` | Lua 5.4 |
| `cpp` | C++ (g++) | `go` | Go | `perl` | Perl |
| `rust` | Rust | `zig` | Zig | `php` | PHP |
| `java` | Java 21 | `bash` | Shell | `asm` | Assembly |

Extra files go in `files`, by name. Arguments go in `args`.

## 4. Run a program from your own folder

Your app has a folder inside the sandbox. No other app can see it, and it stays until you remove it.

```kotlin
forge.put("tool", bytes, run = true)          // a finished program, marked as runnable
forge.put("src/main.c", source.toByteArray())
val p = forge.exec("gcc", "-O2", "src/main.c", "-o", "main")
val q = forge.exec("./main", "--fast", cwd = "", env = mapOf("MODE" to "test"))
```

- `forge.exec` starts anything in your folder and every installed tool.
- `put`, `get`, `list` and `remove` move files in and out. Use the version of `put` that takes an open file for anything over 500 KB.
- `state().folder` is the full path, such as `/home/b2000110123`.
- Finished programs must fit the system inside the sandbox: Alpine Linux 3.25, for the phone's processor, linked against musl or statically. A program built for Android or for glibc will not start. Building it with Forge always fits.
- `/tmp` belongs to your app alone. It is emptied when your last program ends.
- `exec(…, stream = true)` is for programs that send pictures or sound without end: there is no limit on how much they print. PC Apps shows Windows programs this way.

## 5. A real terminal

```kotlin
val p = forge.exec("bash", "-i", terminal = true, columns = 80, rows = 24)
p.input.write("ls\n".toByteArray()); p.input.flush()
p.size(120, 40)               // when your view changes
p.input.write(3)              // Ctrl+C
p.stop()
```

This is a true PTY, so editors, colours, `htop`, password prompts and Ctrl+C work. In a terminal, errors arrive in `output` too.

## 6. Which compilers are there, and how to get more

```kotlin
val s = forge.state()
s.languages     // everything Forge knows:   [python, c, cpp, rust, …]
s.installed     // what is on this phone:    [python, c, make]
s.detailsJson   // names, download sizes, and the exact build and run commands

try { forge.install("rust", "clang", "make") } catch (e: Forge.Needs) { e.show(activity) }
```

`install` takes the language names above, the tools `wine` `clang` `make` `cmake` `git` `gdb` `curl` `ssh` `vim` `nano` `tmux`, and the name of any other [Alpine package](https://pkgs.alpinelinux.org/packages?branch=v3.25), such as `ffmpeg` or `sqlite`. The user sees what is asked for and how big it is, and decides. Everything is signed by Alpine and checked before it is installed.

`python -m venv`, `cargo add` and `npm install` work inside your folder if your program may go online.

## 7. When Forge does not start your program

A call that did not work says exactly why. `Forge.kt` turns each kind into its own exception.

| Exception | Meaning | What to do |
|---|---|---|
| `Forge.Needs` | The user has to do something first. `what` is `permission`, `review`, `language` or `install` | Call `show(activity)`, then try again |
| `Forge.Blocked` | The safety checker refused. `reasons` is a list such as `It gives a stranger a command line over the network (line 3)` | Show the reasons. The same code gets the same answer |
| `Forge.Failed` | Something else, in plain words, such as `Eight programs of your app are running already` | Show the message |

A program that did start ends with `End`: `code` is its exit code, `stage` says whether that was the `build` or the `run`, and `why` is filled in when a limit ended it, such as `It took too long` or `It used too much memory`.

### What the checker looks for

- **Refused:** code that does what ransomware, keyloggers, password stealers, remote shells, flooders, coin miners, worms, password guessers, fork bombs and system exploits have to do.
- **Shown to the user first:** hidden (encoded) code that runs itself, downloading something and running it, deleting whole folders, sending data to chat webhooks.

One word alone never blocks anything: a rule needs several signs together. If it is wrong about honest code, please open an issue with the code.

The checker reads text, and clever code can fool it. The sandbox is what really protects the phone.

## 8. The sandbox

Every app gets a user of its own. Programs cannot see the phone's files, other apps or other apps' programs, cannot become root, and cannot reach Android's services. They can use as many processor cores as there are.

| Limit | Default | Most |
|---|---|---|
| `seconds` | 60 for `run`, 3600 for `exec` in `Forge.kt` | 90 days |
| `memoryMb` | 512 for `run`, 1024 for `exec` in `Forge.kt` | What the user set in Code, 2048 at first |
| Programs at once | | 8 for each app |
| Internet | off | Needs `network = true`, your app's `INTERNET` permission, and the user's yes |

A program that listens on a port can be reached at `127.0.0.1` from your app.

If your app is closed, its programs end. For something that should go on, hold a foreground service.

## 9. Without Kotlin

`Forge.kt` is a thin layer over `ContentResolver.call` on `content://com.expstudio.atlarilic.forge`, which any language on Android can use. Everything goes in and comes back as a `Bundle`.

| Method | Argument | In | Out |
|---|---|---|---|
| `state` | | | `api` `languages[]` `installed[]` `details` `folder` `free` `allowed` `network` |
| `run` | | `lang` `code` `files` `args[]` + limits | `id` and the pipes `output` `errors` `input` |
| `exec` | | `argv[]` `cwd` `env` + limits | the same |
| `result` | `id` | `wait` (ms) | `running`, or `code` `stage` `why` `ms` |
| `size` | `id` | `columns` `rows` | |
| `stop` | `id` | | |
| `install` | | `what[]` | `need` |
| `put` | path | `data` or `file`, `run` | |
| `get` | path | | `file` |
| `list` | path | | `files` (JSON) |
| `remove` | path | | |
| `wipe` | | | |

Limits: `network` `seconds` `memory` `terminal` `columns` `rows`, and for `exec` also `stream`.
`ask` is a `PendingIntent`. An app that targets Android 15 or newer has to send it with `ActivityOptions.setPendingIntentBackgroundActivityStartMode(MODE_BACKGROUND_ACTIVITY_START_ALLOWED)`, or Android silently opens nothing.

Any answer can instead hold `need` + `message` + `ask`, or `blocked` + `error` + `reasons[]`, or just `error`.

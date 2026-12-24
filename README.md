# Maker

Design something and print it on a Bambu Lab printer, even if you never did that before.

- **Ready in a minute.** 18 ideas such as a name tag, a box, a phone stand or a photo lamp. Answer a few questions, press Print.
- **Or make anything.** Put shapes together, cut holes, bend, copy, sculpt like clay, draw, turn a picture into 3D, open STL, OBJ and 3MF files.
- **Printing is one button.** Maker finds out what needs supports, says how long it takes and what it costs, and warns before something goes wrong.
- **For experts too.** Its own slicer with walls, seams, speeds, temperatures and a view of every layer.
- No account, no ads. Your models and projects stay with you.
- The Windows program keeps itself new. It gets new versions from this repository and from nowhere else.

## Get it

| For | Take |
|---|---|
| Windows 10 and 11 | `Maker-Windows.zip` from the [Maker release](https://github.com/Expstudiooficial/Atlarilicos/releases/tag/maker-v0.1.1). Unpack it and open `Maker.exe` |
| Atlarilic OS | It comes with the phone from version 1.3 on, and is renewed with it |

New to 3D printing? The [guide](GUIDE.md) gets you to your first print in about ten minutes.

## How sure is it?

Printing **through Bambu Studio** is the safe way: Maker only hands over the model. Printing **straight from Maker** (over Wi-Fi, by Bambu Connect or from a memory card) is experimental. A computer checked every movement, and the connection was tested with a stand-in printer, but not yet with a real one. Stay with the printer.

Straight printing works for the A1 mini, A1, P1P, P1S and X1 Carbon with a 0.4 mm nozzle. Through Bambu Studio every Bambu printer works.

## Where it lives

Maker has the branch `maker` of the Atlarilic OS repository for itself. Its workflow releases every new version. Maker may be marked as the latest release only until Atlarilic OS 1.3 is out: phones and PCs look for system updates there, so from then on the newest system has to stand there.

## Build it

```bash
cargo test
```

```bash
./build-ui.sh && cargo build --release -p maker-windows
```

```bash
ANDROID_HOME=/path/to/sdk ./build-android.sh
```

| Path | What is in it |
|---|---|
| `engine/` | Shapes, sculpting, text, files and the slicer, in Rust |
| `ui/` | The screens. The same ones on Windows and Android |
| `printer/` | Talks to the printer: finding it, status, sending, camera |
| `windows/`, `android/` | The programs around it |
| `tests/` | Use the finished programs like a person |

Maker is made by Exp_Studio. It is not made, checked or supported by Bambu Lab. "Bambu Lab" and the printer names belong to their owner and are only used to say what Maker works with.

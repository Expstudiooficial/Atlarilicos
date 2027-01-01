**The whole Atlarilic OS inside an app on your phone.** Your phone stays as it is. This is an experiment, and it is slow: there is no graphics chip and no help from the processor in there. For a quick look take *Try Atlarilic*, for the full speed of the whole system take `AtlarilicOS.exe` on a Windows PC.

### With Vectras VM
1. Download `Atlarilic-1.6.0-Vectras.cvbi` (about 1.3 GB). Have 10 GB free and close your other apps.
2. In Vectras VM choose import, or tap the file and open it with Vectras VM. Every setting is filled in.
3. Save it and press start. Your finger is the finger in there. Then **leave it alone**: the first start takes a long time, and the screen stays black for the first minutes. Later starts take about half as long.

Is the import not there? Make a new one by hand: architecture **ARM64**, take `Atlarilic-1.6.0-ARM64-disk.qcow2` as the hard disk, memory **2560 MB**, network card *virtio-net*, sound *none*, mouse and keyboard *PS/2*, and put this into the QEMU parameters:

```
-M virt,acpi=off,gic-version=3 -cpu max,pauth=off,sve=off,sme=off -smp 4 -device virtio-gpu-pci,xres=640,yres=1280 -device qemu-xhci -device usb-tablet -device usb-kbd
```

Other apps with QEMU for ARM64 and UEFI can start the same disk with the same line. Keep the picture at least 640 wide: the start program of some of them breaks with a narrower one.

### What is different in there
- Internet works through the phone, shown as a cable. No calls, camera, sound, Bluetooth or sensors
- Nothing moves by itself and the water is drawn in a plain way, to save the processor
- Apps that need a graphics chip, such as games, will hardly run
- There is no lock screen, and it is not encrypted as a real phone is. Do not put passwords or bank apps in it

### What is inside
Atlarilic OS as published, on top of Google's public virtual phone (Cuttlefish, build 17364428 from ci.android.com): its Linux kernel 6.18 (GPL 2.0, source at android.googlesource.com/kernel/common, build 16041044) and its drivers. One number in the driver `virtio-gpu` is changed so that colours are right. How the disk is made stands in `image/vm` in this repository.

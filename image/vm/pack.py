#!/usr/bin/env python3
"""pack.py DISK.qcow2 ICON.png VERSION OUT.cvbi: one file that the app Vectras VM opens by itself, with every setting already in it."""
import json, pathlib, sys, zipfile
disk, icon, version, out = sys.argv[1:]; options = (pathlib.Path(__file__).parent / "options").read_text().strip()
# The numbers are places in the app's own lists: 17 is virtio-net, 2 is tcg with several threads, 1 is no extra graphics card.
what = dict(title=f"Atlarilic OS {version}", arch="ARM64", icon="icon.png", drive="atlarilic.qcow2", machine=0, cpu=0, cores=2, threads=0, nvirt=False, memory=2560, battery=False, wifi=False, mouse=0, keyboard=0, hd1="", cdrom="", cdrom1="", fda="", fdb="", sharedFolder=False,
            graphicCard=1, networkCard=17, soundCard=0, bootFrom=0, isShowBootMenu=False, isUseLocalTime=False, isUseUefi=True, isUseDefaultBios=True, accel=2, qemu=options, author="Exp_Studio", desc="The whole Atlarilic OS. The first start takes long: leave it alone until the welcome page is there.", versioncode=1)
with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
    z.writestr("rom-data.json", json.dumps(what, indent=1)); z.write(icon, "icon.png"); z.write(disk, "atlarilic.qcow2")

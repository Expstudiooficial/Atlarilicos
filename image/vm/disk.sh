#!/bin/bash
# disk.sh SYSTEM.img OVERLAY.apk FIRST OUT.qcow2: the whole Atlarilic OS as one disk for any ARM64 virtual machine, such as Vectras VM on a phone.
# Below our system it uses Google's public virtual phone (Cuttlefish): its kernel and its drivers. Nothing of Google's is changed but what stands here.
# Needs root, for mounting. WORK is the folder for big files, DATA the size of the user's space in MB.
set -euo pipefail; GRUB=${GRUB:-/usr/lib/grub/arm64-efi}; here=$(cd "$(dirname "$0")" && pwd); system=$(realpath "$1"); overlay=$(realpath "$2"); first=$(realpath "$3"); out=$(realpath -m "$4"); W=${WORK:-$PWD/vm-work}; mkdir -p "$W"; cd "$W"
B=17364428; F=aosp_cf_arm64_only_phone-img-$B.zip; SUM=97f12c77a91da4f8423e0a236c8cd323f090f1bde89e15fc950fdbce0b42f77b
[ -f vendor.img ] || {
  [ -f "$F" ] || curl -fsSL --retry 4 -o "$F" "https://ci.android.com/builds/submitted/$B/aosp_cf_arm64_only_phone-userdebug/latest/raw/$F"
  echo "$SUM  $F" | sha256sum -c; unzip -qo "$F" super.img boot.img init_boot.img vendor_boot.img; rm "$F"; simg2img super.img super.raw; rm super.img
  python3 -I "$here/unpack.py" "$W"; rm super.raw
}
rm -rf w; mkdir -p w/over/first_stage_ramdisk/system/etc w/odm m
for r in init vendor; do lz4 -dfq $r.rd $r.rd.cpio; done; mkdir -p w/rd; (cd w/rd; cpio -idm --quiet lib/modules/virtio-gpu.ko < ../../vendor.rd.cpio)
cat > w/fstab.atl <<'F'
/dev/block/by-name/system /system ext4 ro,noatime wait,first_stage_mount
/dev/block/by-name/vendor /vendor erofs ro wait,first_stage_mount
/dev/block/by-name/odm /odm erofs ro wait,first_stage_mount
/dev/block/by-name/vendor_dlkm /vendor_dlkm erofs ro wait,first_stage_mount
/dev/block/by-name/odm_dlkm /odm_dlkm erofs ro wait,first_stage_mount
/dev/block/by-name/system_dlkm /system_dlkm erofs ro wait,first_stage_mount
/dev/block/by-name/metadata /metadata ext4 nodev,noatime,nosuid wait,check,formattable,first_stage_mount
/dev/block/by-name/userdata /data ext4 nodev,noatime,nosuid,errors=panic latemount,wait,check,quota,formattable
/dev/block/by-name/misc /misc emmc defaults defaults
/dev/block/zram0 none swap defaults zramsize=50%
F
cp w/fstab.atl w/over/first_stage_ramdisk/system/etc/
# Android draws red first, QEMU's plain screen expects blue first. One number in the screen driver says which one it is.
mkdir -p w/over/lib/modules; python3 -I - <<'F'
b=open('w/rd/lib/modules/virtio-gpu.ko','rb').read(); old,new=bytes.fromhex('004b8a52f30302aa4086a672'),bytes.fromhex('004b8852f30302aa4086a672'); assert b.count(old)==1
open('w/over/lib/modules/virtio-gpu.ko','wb').write(b.replace(old,new))
F
install -m 755 "$first" w/over/vm-first  # Makes the tablet a touchscreen, then starts Android's init.
(cd w/over; find . | cpio -o -H newc --quiet --owner 0:0 > ../over.cpio)
cat > w/bc <<'F'
androidboot.hardware=cutf_cvm
androidboot.force_normal_boot=1
androidboot.slot_suffix=_a
androidboot.boot_devices=4010000000.pcie,3f000000.pcie
androidboot.fstab_suffix=atl
androidboot.verifiedbootstate=orange
androidboot.vbmeta.device_state=unlocked
androidboot.serialno=ATLARILIC
androidboot.ddr_size=3072MB
androidboot.lcd_density=200
androidboot.setupwizard_mode=DISABLED
androidboot.hardware.gralloc=minigbm
androidboot.hardware.hwcomposer=ranchu
androidboot.hardware.hwcomposer.mode=client
androidboot.hardware.hwcomposer.display_finder_mode=drm
androidboot.hardware.egl=angle
androidboot.hardware.vulkan=pastel
androidboot.cpuvulkan.version=4206592
androidboot.opengles.version=196609
androidboot.hypervisor.vm.supported=0
androidboot.hw_timeout_multiplier=50
androidboot.vendor.apex.com.android.hardware.keymint=com.android.hardware.keymint.rust_nonsecure
androidboot.vendor.apex.com.android.hardware.gatekeeper=com.android.hardware.gatekeeper.nonsecure
androidboot.vendor.apex.com.android.hardware.graphics.composer=com.android.hardware.graphics.composer.ranchu
androidboot.vendor.apex.com.google.emulated.camera.provider.hal=com.google.emulated.camera.provider.hal
androidboot.selinux=enforcing
F
python3 -I - <<'F'
import struct,subprocess
r=b''
for f in ('vendor.rd.cpio','init.rd.cpio','w/over.cpio'): r+=open(f,'rb').read(); r+=b'\0'*(-len(r)%512)
open('w/all.cpio','wb').write(r); subprocess.run('lz4 -l -9 -f -q w/all.cpio w/all.rd',shell=True,check=True); r=open('w/all.rd','rb').read(); b=open('w/bc','rb').read()+b'\0'
pad=-(len(r)+len(b))%4; b+=b'\0'*pad
open('w/initrd','wb').write(r+b+struct.pack('<II',len(b),sum(b)&0xffffffff)+b'#BOOTCONFIG\n')
F
# The small partition for changes: our mount table.
mount -t erofs -o loop,ro odm.img m; cp -a --preserve=all m/. w/odm/; umount m; cp w/fstab.atl w/odm/etc/; chmod 644 w/odm/etc/fstab.atl; setfattr -n security.selinux -v u:object_r:vendor_configs_file:s0 w/odm/etc/fstab.atl; rm -f w/odm/etc/selinux/precompiled*
mkfs.erofs -zlz4 w/odm.img w/odm >/dev/null
# Google's virtual phone expects helper programs on the computer for these parts. A phone app has none, so they go.
mkdir -p w/vendor; mount -t erofs -o loop,ro vendor.img m; cp -a --preserve=all m/. w/vendor/; umount m
for a in com.google.cf.light com.google.cf.bt com.google.cf.rild com.google.cf.oemlock com.google.cf.identity com.google.cf.confirmationui com.android.hardware.uwb com.android.hardware.nfc com.android.hardware.threadnetwork com.android.hardware.gnss com.android.hardware.weaver.cf com.google.cf.ir; do rm "w/vendor/apex/$a.apex"; done
rm w/vendor/etc/init/{android.hardware.sensors-service-multihal,seriallogging,face-default,fingerprint-default}.rc w/vendor/etc/vintf/manifest/{android.hardware.sensors-multihal,face-default,fingerprint-default}.xml
find w/vendor/etc/permissions -name '*sensor*' -o -name '*fingerprint*' -o -name '*face*' -o -name '*nfc*' -o -name '*uwb*' -o -name '*biometrics*' -o -name '*telephony*' -o -name '*gps*' | xargs -r rm -v
rm w/vendor/etc/permissions/android.hardware.bluetooth_le.channel_sounding.xml; sed -i '/hardware.bluetooth\|sensor.compass\|sensor.accelerometer/d' w/vendor/etc/permissions/handheld_core_hardware.xml
cp "$overlay" w/vendor/overlay/AtlarilicVm.apk; chmod 644 w/vendor/overlay/AtlarilicVm.apk; setfattr -n security.selinux -v u:object_r:vendor_overlay_file:s0 w/vendor/overlay/AtlarilicVm.apk
mkdir -p w/vendor/usr/idc; chmod 755 w/vendor/usr/idc; setfattr -n security.selinux -v u:object_r:vendor_idc_file:s0 w/vendor/usr/idc; cp "$here/tablet.idc" w/vendor/usr/idc/QEMU_QEMU_USB_Tablet.idc; chmod 644 w/vendor/usr/idc/QEMU*; setfattr -n security.selinux -v u:object_r:vendor_idc_file:s0 w/vendor/usr/idc/QEMU*
printf "ro.vendor.disable_rename_eth0=1\n" >> w/vendor/build.prop  # The network card stays an ordinary one.
mkfs.erofs -zlz4hc w/vendor.img w/vendor >/dev/null
echo 'printk.devkmsg=on audit=1 panic=-1 8250.nr_uarts=1 binder.impl=rust cma=0 firmware_class.path=/first_stage_ramdisk/system/etc/firmware/ loop.max_part=7 rdinit=/vm-first init=/init bootconfig console=ttyAMA0' > w/cmd
# The start partition
truncate -s 160M w/esp; mkfs.vfat -F 32 -n ATLARILIC w/esp >/dev/null; mmd -i w/esp ::EFI ::EFI/BOOT
cat > w/grub.cfg <<F
set timeout=3
search --no-floppy --label ATLARILIC --set=root
menuentry "Atlarilic OS" { linux /kernel $(cat w/cmd); initrd /initrd }
F
grub-mkstandalone -d "$GRUB" -O arm64-efi -o w/BOOTAA64.EFI --modules="part_gpt fat search search_label linux normal configfile gzio" "boot/grub/grub.cfg=w/grub.cfg" 
mcopy -i w/esp w/BOOTAA64.EFI ::EFI/BOOT/BOOTAA64.EFI; mcopy -i w/esp kernel ::kernel; mcopy -i w/esp w/initrd ::initrd
truncate -s 64M w/metadata; mkfs.ext4 -q -F w/metadata; truncate -s 1M w/misc w/frp
rm -f disk.raw; python3 -I - disk.raw "$system" <<'F'
import sys,os,subprocess
out=sys.argv[1]; M=1048576
parts=[('esp','w/esp','ef00',0),('misc','w/misc','8300',0),('metadata','w/metadata','8300',0),('frp','w/frp','8300',0),('system',sys.argv[2],'8300',0),('vendor','w/vendor.img','8300',0),('odm','w/odm.img','8300',0),('vendor_dlkm','vendor_dlkm.img','8300',0),('odm_dlkm','odm_dlkm.img','8300',0),('system_dlkm','system_dlkm.img','8300',0),('userdata',None,'8300',int(os.environ.get('DATA','6144')))]
at=1; a=['sgdisk']; puts=[]
for i,(n,f,t,mb) in enumerate(parts,1):
    k=mb or (os.path.getsize(f)+M-1)//M; a+=[f'-n{i}:{at}M:+{k}M',f'-t{i}:{t}',f'-c{i}:{n}']; puts.append((f,at)); at+=k
open(out,'wb').truncate((at+2)*M); subprocess.run(a+[out],check=True,stdout=subprocess.DEVNULL)
for f,o in puts:
    if f: subprocess.run(['dd',f'if={f}',f'of={out}','bs=1M',f'seek={o}','conv=notrunc,sparse','status=none'],check=True)
print('disk',(at+2),'MB')
F
qemu-img convert -O qcow2 disk.raw "$out"; rm disk.raw; ls -la "$out"

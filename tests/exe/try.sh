#!/bin/bash
# Temporary: tries the translator in a plain chroot, with and without parts of the sandbox. Runs as root on the ARM machine.
R=/srv/forge/root; H=$R/home/t; mkdir -p $H $R/proc $R/sys; cp -r android/porthole/src/main/assets/fex $H/; cp hello-*.exe $H/; chown -R 5000:5000 $H; mkdir -m 1777 /tmp/bt; uname -r; getconf PAGESIZE; grep -m1 Features /proc/cpuinfo; grep -m4 "CPU" /proc/cpuinfo
go() { # name, sys yes/no, debug, program
  unshare --mount --propagation private bash -c '
    mount --bind /tmp/bt '$R'/tmp; mount --bind /proc '$R'/proc; for f in null zero urandom random; do mount --bind /dev/$f '$R'/dev/$f; done; [ '$2' = yes ] && mount --bind /sys '$R'/sys
    exec env -i PATH=/usr/bin:/bin:/usr/sbin:/sbin HOME=/home/t WINEPREFIX=/home/t/'$1' WINEDLLPATH=/home/t/fex FEX_SILENTLOG=0 FEX_OUTPUTLOG=stderr WINEDEBUG='$3' chroot --userspec=5000:5000 '$R' sh -c "cd; [ -d $WINEPREFIX ] || { wineboot -i >/dev/null 2>&1; wine reg add \"HKLM\\Software\\Microsoft\\Wow64\\x86\" /ve /d libwow64fex.dll /f; wine reg add \"HKLM\\Software\\Microsoft\\Wow64\\amd64\" /ve /d libarm64ecfex.dll /f; } >/dev/null 2>&1; timeout 10 wine '$4' 2>&1; echo ended \$?"' ; }
for s in yes no; do for a in x86_64 i686; do echo "=== $a sys=$s"; go p$s $s err+all,+seh,+loaddll hello-$a.exe | grep -v "winediag\|MESA" | grep -iE "fex|seh:|ended|err:" | head -${2:-25} | cut -c1-230; done; done
grep -A12 -i 'CentralProcessor..0\]' $H/pyes/system.reg | head -20; echo ---; grep -A12 -i 'CentralProcessor..0\]' $H/pno/system.reg | head -20

#!/bin/bash
# Temporary: tries the translator in a plain chroot, with and without parts of the sandbox. Runs as root on the ARM machine.
R=/srv/forge/root; H=$R/home/t; mkdir -p $H $R/proc $R/sys $R/dev/shm; cp -r android/porthole/src/main/assets/fex hello-*.exe $H/; mkdir -m 1777 /tmp/bt
cat > $H/in.sh <<'I'
cd; if [ ! -f $WINEPREFIX/ok ]; then ( export WINEDEBUG=-all; wineboot -i; wine reg add 'HKLM\Software\Microsoft\Wow64\x86' /ve /d libwow64fex.dll /f; wine reg add 'HKLM\Software\Microsoft\Wow64\amd64' /ve /d libarm64ecfex.dll /f ) >/dev/null 2>&1; touch $WINEPREFIX/ok; fi
timeout 8 wine $1 > out.txt 2>&1; echo "ended $?"; grep -iE "fex|ntdll.dll" out.txt | grep -v "PROCESS_\|winediag" | head -12; echo ...; grep -v "MESA\|winediag\|:ole:\|dispatch_exception  *x\|systray" out.txt | grep "^$(grep -m1 "hello" out.txt | cut -c1-5)\|^[^0-9]" | tail -${2:-22}
I
chown -R 5000:5000 $H; mount --bind /proc $R/proc; for f in null zero urandom random; do mount --bind /dev/$f $R/dev/$f; done; mount --bind /tmp/bt $R/tmp
go() { env -i PATH=/usr/bin:/bin:/usr/sbin:/sbin HOME=/home/t WINEPREFIX=/home/t/p WINEDLLPATH=/home/t/fex FEX_SILENTLOG=0 FEX_OUTPUTLOG=stderr WINEDEBUG=$1 chroot --userspec=5000:5000 $R sh in.sh $2 $3 2>&1 | cut -c1-220; }
sed -i 's/^cd;/cd \/home\/t;/' $H/in.sh; go() { env -i PATH=/usr/bin:/bin:/usr/sbin:/sbin HOME=/home/t WINEPREFIX=/home/t/p WINEDLLPATH=/home/t/fex FEX_SILENTLOG=0 FEX_OUTPUTLOG=stderr WINEDEBUG=$1 chroot --userspec=5000:5000 $R sh /home/t/in.sh $2 $3 2>&1 | cut -c1-220; }
echo "=== bare"; go err+all,+seh,+loaddll hello-x86_64.exe; go err+all,+seh,+loaddll hello-i686.exe
mount --bind /dev/shm $R/dev/shm; echo "=== with /dev/shm"; go err+all,+seh,+loaddll hello-x86_64.exe; go err+all,+seh,+loaddll hello-i686.exe
mount --bind /sys $R/sys; echo "=== with /sys too"; go err+all,+seh,+loaddll hello-x86_64.exe; go err+all,+seh,+loaddll hello-i686.exe
for m in sys dev/shm dev/null dev/zero dev/urandom dev/random proc tmp; do umount -l $R/$m; done

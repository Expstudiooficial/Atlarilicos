#!/bin/bash
# start.sh DISK.qcow2 EFI.fd: starts the disk the way a VM app on a phone does, without help from the processor. Writes serial.log and answers on qmp.sock.
set -eu; [ -f vars.fd ] || truncate -s 64M vars.fd; rm -f qmp.sock serial.log
exec qemu-system-aarch64 -hda "$1" -drive "file=$2,format=raw,readonly=on,if=pflash" -drive file=vars.fd,format=raw,if=pflash \
 -device virtio-net-pci,netdev=n -netdev user,id=n -accel tcg,thread=multi -m "${MEM:-2560}" $(cat "$(dirname "$0")/options") \
 -display none -serial file:serial.log -qmp unix:qmp.sock,server,nowait

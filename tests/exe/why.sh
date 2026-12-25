# For tests/exe.py on ARM: says in many words why a program does not start.
cd "$HOME"; export XDG_RUNTIME_DIR="$HOME/.x" WINEPREFIX="$HOME/win" WINEDLLOVERRIDES="mscoree=;mshtml="
show() { grep -iE "fex|xta|wow64|err:|c000|not found|failed" | grep -v "winediag\|MESA" | sort -u -k2 | tail -${1:-15} | cut -c1-260; }
grep -A3 -i 'microsoft..wow64' win/system.reg; ls -la fex/* win/drive_c/windows/system32/*fex* win/drive_c/windows/syswow64/ntdll.dll; wine --version
for p in "$@"; do
  echo "== $p as it is"; WINEDLLPATH="$HOME/fex" WINEDEBUG=err+all,warn+module,warn+wow timeout 8 wine "$p" 2>&1 | show
done
cp fex/aarch64-windows/*.dll win/drive_c/windows/system32/
for p in "$@"; do
  echo "== $p with the files in system32"; WINEDEBUG=err+all,warn+module timeout 8 wine "$p" 2>&1 | show
  echo "== $p and the path too"; WINEDLLPATH="$HOME/fex" WINEDEBUG=err+all,warn+module timeout 8 wine "$p" 2>&1 | show; echo "end: $?"
done

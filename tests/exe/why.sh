# For tests/exe.py on ARM: says in many words why a program does not start.
cd "$HOME"; export XDG_RUNTIME_DIR="$HOME/.x" WINEPREFIX="$HOME/win" WINEDLLOVERRIDES="mscoree=;mshtml=" WINEDLLPATH="$HOME/fex" FEX_SILENTLOG=0 FEX_OUTPUTLOG=stderr
echo "== chip"; WINEDEBUG=-all wine reg query 'HKLM\Hardware\Description\System\CentralProcessor' /s | head -60
for p in "$@"; do echo "== $p"; WINEDEBUG=err+all,+loaddll timeout 8 wine "$p" > .x/why 2>&1; echo "ended $?"; grep -v "winediag\|MESA\|:ole:" .x/why | grep "^$(grep -m1 hello .x/why | cut -c1-5)\|^[^0-9]" | tail -25 | cut -c1-240; done
T=$(ls apps/*/trap.exe 2>/dev/null); if [ -n "$T" ]; then export WINEDEBUG=-all FEX_SILENTLOG=1; for v in A=1 FEX_HOSTFEATURES=disablesve FEX_X87REDUCEDPRECISION=1 FEX_MULTIBLOCK=0 FEX_TSOENABLED=0; do echo "== trap $v"; env $v timeout 12 wine $T 2>&1 | tail -9; done; fi

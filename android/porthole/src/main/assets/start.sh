# Runs one Windows program in the sandbox. The picture comes out as words of the VNC protocol, touches and keys go in.
# PROGRAM is the file (or a shortcut), SCREEN the size, SOUND=1 turns sound on, BOX=1 only prepares Windows.
cd "$HOME" || exit 1; umask 077; mkdir -p .x apps
exec 3>&1 1>&2
export DISPLAY=:1 XDG_RUNTIME_DIR="$HOME/.x" WINEPREFIX="$HOME/win" WINEDEBUG=-all WINEDLLOVERRIDES="mscoree=;mshtml=;winemenubuilder.exe=d"
export LP_NUM_THREADS=4 PULSE_SERVER="unix:$HOME/.x/pulse" PULSE_RUNTIME_PATH="$HOME/.x" PULSE_STATE_PATH="$HOME/.x"
[ -d fex ] && export WINEDLLPATH="$HOME/fex"
rm -f .x/rfb .x/pulse .x/sound /tmp/.X1-lock
Xvnc :1 -geometry "${SCREEN:-1280x720}" -depth 24 -rfbunixpath "$HOME/.x/rfb" -rfbport -1 -SecurityTypes None -nolisten tcp -AcceptSetDesktopSize=0 -FrameRate=60 -MaxCutText=65536 &
n=0; while [ ! -S .x/rfb ]; do n=$((n+1)); [ $n -gt 100 ] && { echo "The screen did not start"; exit 1; }; sleep 0.1; done
if [ "$SOUND" = 1 ]; then
  mkfifo .x/sound
  pulseaudio -n --daemonize=no --use-pid-file=no --disable-shm=yes --enable-memfd=no --exit-idle-time=-1 --log-level=error -L "module-native-protocol-unix socket=$HOME/.x/pulse auth-anonymous=1" -L "module-pipe-sink file=$HOME/.x/sound format=s16le rate=44100 channels=2 use_system_clock_for_timing=yes" &
fi
(
  if [ ! -f win/ready ]; then
    wineboot -i
    if [ -d fex ]; then
      wine reg add 'HKLM\Software\Microsoft\Wow64\x86' /ve /d libwow64fex.dll /f
      wine reg add 'HKLM\Software\Microsoft\Wow64\amd64' /ve /d libarm64ecfex.dll /f
    fi
    # The phone's files stay out: only the C: drive and the folder with your programs exist.
    rm -f win/dosdevices/z:; ln -sfn "$HOME/apps" win/dosdevices/d:
    wineserver -w; : > win/ready
  fi
  if [ -n "$PROGRAM" ]; then
    d=$(dirname "$PROGRAM"); cd "$d" || exit 1
    case "$PROGRAM" in *.exe|*.EXE) set -- "$(basename "$PROGRAM")" ;; *) set -- start /wait /unix "$PROGRAM" ;; esac
    wine explorer "/desktop=Atlarilic,${SCREEN:-1280x720}" "$@"; wineserver -w
  fi
  : > "$HOME/.x/end"; pkill -x socat
) < /dev/null &
exec socat - "UNIX-CONNECT:$HOME/.x/rfb" >&3

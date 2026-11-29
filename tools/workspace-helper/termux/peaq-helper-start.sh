#!/data/data/com.termux/files/usr/bin/sh
# Starts the persistent PEAQ workspace helper from the phone itself, through this phone's own
# Wireless debugging (localhost only). Called by the PEAQ app via Termux RUN_COMMAND with the
# port the app found by mDNS. Termux's adb key must already be paired with this phone.
# Installed at: $HOME/peaq/peaq-helper-start.sh
PORT="$1"
LOG="$HOME/peaq/helper-start.log"
mkdir -p "$HOME/peaq"
exec >>"$LOG" 2>&1
echo "== $(date '+%F %T') port=$PORT"
case "$PORT" in ''|*[!0-9]*) echo "ERROR invalid port"; exit 2;; esac
TARGET="127.0.0.1:$PORT"
adb start-server >/dev/null 2>&1
if ! adb connect "$TARGET" | grep -q "connected to"; then echo "ERROR adb connect failed"; adb kill-server; exit 3; fi
adb -s "$TARGET" wait-for-device
# The class name is assembled from a variable so this shell's own command line never matches pgrep.
adb -s "$TARGET" shell '
P=peaqbridge; CLASS="tr.curu.$P.WorkspaceHelper"
if pgrep -f "$CLASS" >/dev/null; then echo "ALREADY running"; exit 0; fi
CLASSPATH=/data/local/tmp/codex-peaq-workspace.jar setsid nohup app_process / "$CLASS" persist \
  </dev/null >/data/local/tmp/peaq-helper.log 2>&1 &
sleep 2
if pgrep -f "$CLASS" >/dev/null; then echo "STARTED"; else echo "ERROR helper exited"; fi
tail -n 3 /data/local/tmp/peaq-helper.log'
adb disconnect "$TARGET" >/dev/null 2>&1
adb kill-server >/dev/null 2>&1
echo "== done"

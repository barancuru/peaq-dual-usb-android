#!/bin/bash
# Telefona güvenli kurulum (DeX kipi): akışı durdur → son kare tamamlansın → helper + APK → kontrol ekranı → helper → hazırla.
# Kullanım: tools/deploy-dex.sh <adb-hedefi> [helper.jar] [apk]   Akışı başlatmaz (kullanıcı ya da 'stream' argümanı).
set -euo pipefail
T="${ADB:-$HOME/.local/share/android/platform-tools-37.0.3/adb} -s $1"; JAR=${2:-}; APK=${3:-}
log(){ $T logcat -d -s PEAQWorkspace:I | tail -${1:-6} | cut -c33-; }
tap(){ # metne göre telefon ekranındaki (display 0) düğmeye dokun
  local name="$1"; $T shell uiautomator dump /sdcard/ui.xml >/dev/null
  b=$($T shell cat /sdcard/ui.xml | grep -oE "text=\"$name[^\"]*\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" | grep -oE '[0-9]+' | tail -4 | tr '\n' ' ')
  set -- $b; [ $# -eq 4 ] || { echo "düğme yok: $name"; return 1; }
  $T shell input -d 0 tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 ))
}
$T shell am start -n tr.curu.peaqsender/.WorkspaceControlActivity >/dev/null 2>&1 || true; sleep 1
if $T shell dumpsys activity services tr.curu.peaqsender | grep -q WorkspaceBridgeService; then
  tap "ÇALIŞMA ALANLARINI DURDUR" && timeout 20 bash -c "until $T logcat -d -s PEAQWorkspace:I | tail -8 | grep -q 'Oturum kapandı'; do sleep 1; done" || true
  log 4
fi
$T shell 'for p in $(pidof app_process); do tr "\0" " " </proc/$p/environ 2>/dev/null | grep -q peaq-helper-dex && kill $p; done; chmod 644 /data/local/tmp/peaq-helper-dex.jar 2>/dev/null; true'
[ -n "$JAR" ] && $T push "$JAR" /data/local/tmp/peaq-helper-dex.jar >/dev/null && $T shell chmod 444 /data/local/tmp/peaq-helper-dex.jar
[ -n "$APK" ] && $T install -r "$APK" | tail -1
$T shell dumpsys package tr.curu.peaqsender | grep versionName
$T shell am start -n tr.curu.peaqsender/.WorkspaceControlActivity >/dev/null; sleep 3
$T shell 'P=peaqbridge; CLASSPATH=/data/local/tmp/peaq-helper-dex.jar setsid nohup app_process / "tr.curu.$P.WorkspaceHelper" persist dex </dev/null >/data/local/tmp/peaq-helper.log 2>&1 &'
sleep 3; $T shell tail -1 /data/local/tmp/peaq-helper.log | grep -q READY || tap "OTURUMU YENİDEN HAZIRLA" || true
timeout 30 bash -c "until $T shell grep -q TOPOLOGY /data/local/tmp/peaq-helper.log; do sleep 1; done" || true
$T shell tail -2 /data/local/tmp/peaq-helper.log
if [ "${4:-}" = stream ]; then tap "A: HESAP"; sleep 6; log 3; fi

#!/bin/bash
# Linux derlemesi: work/build-pattern-sender.ps1'in birebir karşılığı (javac → d8 → aapt2 → zipalign → apksigner).
# Fark: anahtar deposu yoksa YENİSİNİ ÜRETMEZ, durur (yeni anahtar = telefondaki uygulamanın üzerine kurulamaz).
# Gizli dosyalar depoda değil: PEAQ_SECRETS klasöründe pattern-signing.jks, signing-pass.txt, assets/video-*.bin.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SRC="$ROOT/tools/pattern-sender"
SDK=${ANDROID_SDK:-$HOME/.local/share/android/sdk}
BT=${BUILD_TOOLS:-$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)}
PJAR=${PLATFORM_JAR:-$SDK/platforms/android-37.0/android.jar}
JBIN=${JAVA_BIN:-$HOME/.local/share/rea/motor/jdk/bin}
SEC=${PEAQ_SECRETS:-$HOME/.local/share/peaq-build}
OUT=${OUT:-$ROOT/build/pattern-sender}
CERT=ac950f8aa7d8b12f0f76f427f6ed0b5f3683a4e9673e37e67b221e79bdf842c6
for f in "$SEC/pattern-signing.jks" "$SEC/signing-pass.txt" "$SEC/assets/video-tables.bin" "$SEC/assets/video-huffman.bin"; do
  [ -f "$f" ] || { echo "EKSİK: $f (yeni anahtar üretilmez)"; exit 1; }
done
echo "a2460869e9c72f2f36b34a2788d10eb02caf8828b6234923ccd074017ce3472d  $SEC/assets/video-tables.bin
75acdf4dd6bc748d4835d6b231939c3cc9f1e4510d565abfd4df6495057dff3f  $SEC/assets/video-huffman.bin" | sha256sum -c --quiet
rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/assets"
cp "$SEC"/assets/video-tables.bin "$SEC"/assets/video-huffman.bin "$OUT/assets/"
cp "$ROOT/tools/gpu/tile_encode.comp" "$OUT/assets/"   # 0.54 GPU kodlayıcı (depoda)
export JAVA_HOME=$(dirname "$JBIN") PATH="$JBIN:$PATH"
(cd "$SRC/libs" && sha256sum -c --quiet SHA256SUMS)   # 0.81 Shizuku istemcisi (dev.rikka.shizuku 13.1.5, MIT)
LIBS=$(ls "$SRC"/libs/*.jar | tr '\n' :)
"$JBIN/javac" -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$PJAR:$LIBS" -d "$OUT/classes" $(find "$SRC/src" -name '*.java')
"$JBIN/jar" cf "$OUT/classes.jar" -C "$OUT/classes" .
"$JBIN/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --min-api 30 --lib "$PJAR" --output "$OUT/dex" "$OUT/classes.jar" "$SRC"/libs/*.jar
RES=()
if [ -d "$SRC/res" ]; then "$BT/aapt2" compile --dir "$SRC/res" -o "$OUT/res.zip"; RES=("$OUT/res.zip"); fi
"$BT/aapt2" link -I "$PJAR" --manifest "$SRC/AndroidManifest.xml" -A "$OUT/assets" -o "$OUT/unsigned.apk" "${RES[@]}"
(cd "$OUT/dex" && "$JBIN/jar" uf "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$JBIN/java" -jar "$BT/lib/apksigner.jar" sign --ks "$SEC/pattern-signing.jks" --ks-pass "file:$SEC/signing-pass.txt" --out "$OUT/pattern-sender.apk" "$OUT/aligned.apk"
"$JBIN/java" -jar "$BT/lib/apksigner.jar" verify --print-certs "$OUT/pattern-sender.apk" > "$OUT/certs.txt" 2>/dev/null
grep -q "certificate SHA-256 digest: $CERT" "$OUT/certs.txt" || { echo "İMZA UYUŞMUYOR: telefondaki sertifika $CERT değil"; exit 1; }
"$BT/aapt2" dump badging "$OUT/pattern-sender.apk" | head -1
sha256sum "$OUT/pattern-sender.apk"

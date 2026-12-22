#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
LIBS_DIR="$ROOT_DIR/libs"
OUT_APK="$ROOT_DIR/FuckAd-v1.4.2.apk"
KEYSTORE="$ROOT_DIR/debug.keystore"

RUNTIME_JARS=(
  "$LIBS_DIR/service-102.0.0.jar"
  "$LIBS_DIR/interface-102.0.0.jar"
)

CP="$LIBS_DIR/android.jar:$LIBS_DIR/api-102.0.0.jar"
for jar in "${RUNTIME_JARS[@]}"; do
  CP="$CP:$jar"
done

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex"

aapt package -f -m \
  -J "$BUILD_DIR/gen" \
  -M "$ROOT_DIR/AndroidManifest.xml" \
  -S "$ROOT_DIR/res" \
  -I "$LIBS_DIR/android.jar" \
  -F "$BUILD_DIR/resources.ap_"

find "$ROOT_DIR/src" "$BUILD_DIR/gen" -name "*.java" > "$BUILD_DIR/sources.txt"

javac --release 11 \
  -encoding UTF-8 \
  -Xlint:-deprecation \
  -cp "$CP" \
  -d "$BUILD_DIR/classes" \
  @"$BUILD_DIR/sources.txt"

jar cf "$BUILD_DIR/module.jar" -C "$BUILD_DIR/classes" .

java -cp "$LIBS_DIR/r8.jar" com.android.tools.r8.D8 \
  --min-api 26 \
  --lib "$LIBS_DIR/android.jar" \
  --classpath "$LIBS_DIR/api-102.0.0.jar" \
  --output "$BUILD_DIR/dex" \
  "$BUILD_DIR/module.jar" \
  "${RUNTIME_JARS[@]}"

cp "$BUILD_DIR/resources.ap_" "$BUILD_DIR/unaligned.apk"
(cd "$BUILD_DIR/dex" && zip -q "$BUILD_DIR/unaligned.apk" classes*.dex)
(cd "$ROOT_DIR/meta" && zip -q -r "$BUILD_DIR/unaligned.apk" META-INF)

zipalign -f 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass android \
    -keypass android \
    -alias androiddebugkey \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=FuckAd,O=Local,C=CN" >/dev/null 2>&1
fi

apksigner sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --ks-key-alias androiddebugkey \
  --out "$OUT_APK" \
  "$BUILD_DIR/aligned.apk"

apksigner verify --verbose "$OUT_APK"
ls -lh "$OUT_APK"

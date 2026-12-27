#!/usr/bin/env bash
# For Run — APK build script (native Java + OpenGL ES 3.0, no Gradle).
#
# Pipeline: stage assets -> aapt2 compile/link (res + assets + R.java) -> javac (Java 8)
#           -> D8 -> add classes.dex -> zipalign -> apksigner -> verify.
# Output:   dist/ForRun.apk  (debug-signed with the local keystore in keystore/)
# Keystore: keystore/forrun.jks (alias "forrun"), generated on first run with keytool.
#           keystore/ and app/assets/ are git-ignored build/local artifacts.
#
# Idempotent: cleans build/apk and app/assets on every run; safe to call repeatedly.
# Asset fallback: assets/character.glb -> assets/character_base.glb -> runtime placeholder;
#                 assets/map.json -> runtime placeholder (no placeholder is written to assets/).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ANDROID_JAR="${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-34/android.jar}"
BUILD_TOOLS="${BUILD_TOOLS:-/usr/lib/android-sdk/build-tools/debian}"
AAPT2="${AAPT2:-$BUILD_TOOLS/aapt2}"
ZIPALIGN="${ZIPALIGN:-$BUILD_TOOLS/zipalign}"
APKSIGNER="${APKSIGNER:-$BUILD_TOOLS/apksigner}"
R8_JAR="${R8_JAR:-/root/tools/r8.jar}"

APP="$ROOT/app"
BUILD="$ROOT/build/apk"
DIST="$ROOT/dist"
APK="$DIST/ForRun.apk"
KEYSTORE_DIR="$ROOT/keystore"
KEYSTORE="$KEYSTORE_DIR/forrun.jks"
KEY_ALIAS="forrun"
# Local debug signing password only (keystore never leaves keystore/, which is git-ignored).
KEY_PASS="${FORRUN_KEY_PASS:-forrun-local-dev}"

PKG="com.forrun.game"
VERSION_CODE=1
VERSION_NAME="0.1.0"
MIN_SDK=26
TARGET_SDK=34

log()  { printf '[build_apk] %s\n' "$*"; }
fail() { printf '[build_apk] ERROR: %s\n' "$*" >&2; exit 1; }

# ---------------------------------------------------------------- tool checks
[ -x "$AAPT2" ]      || fail "aapt2 not found/executable: $AAPT2"
[ -x "$ZIPALIGN" ]   || fail "zipalign not found/executable: $ZIPALIGN"
[ -x "$APKSIGNER" ]  || fail "apksigner not found/executable: $APKSIGNER"
[ -f "$ANDROID_JAR" ] || fail "android.jar not found: $ANDROID_JAR"
[ -f "$R8_JAR" ]     || fail "r8.jar not found: $R8_JAR"
for t in javac java keytool zip unzip; do
  command -v "$t" >/dev/null 2>&1 || fail "required tool not found in PATH: $t"
done
[ -f "$APP/AndroidManifest.xml" ] || fail "missing $APP/AndroidManifest.xml"
[ -d "$APP/res" ] || fail "missing $APP/res"
[ -d "$APP/src" ] || fail "missing $APP/src"

# ---------------------------------------------------------------- clean
log "cleaning build dirs"
rm -rf "$BUILD"
mkdir -p "$BUILD/res" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"
rm -rf "$APP/assets"
mkdir -p "$APP/assets"

# ---------------------------------------------------------------- stage assets
# assets/ in the repo is the source of truth (owned by the asset agents); app/assets is generated.
if [ -f "$ROOT/assets/character.glb" ]; then
  cp "$ROOT/assets/character.glb" "$APP/assets/character.glb"
  log "asset: character.glb (final)"
elif [ -f "$ROOT/assets/character_base.glb" ]; then
  cp "$ROOT/assets/character_base.glb" "$APP/assets/character.glb"
  log "asset: character_base.glb (base fallback -> packaged as character.glb)"
else
  log "asset: no character GLB in assets/ yet -> app uses built-in procedural fallback character"
fi
if [ -f "$ROOT/assets/map.json" ]; then
  cp "$ROOT/assets/map.json" "$APP/assets/map.json"
  log "asset: map.json"
else
  log "asset: no map.json in assets/ yet -> app uses built-in placeholder map"
fi

# ---------------------------------------------------------------- resources + R.java
log "aapt2 compile resources"
"$AAPT2" compile --dir "$APP/res" -o "$BUILD/res.zip"

log "aapt2 link (manifest + resources + assets)"
"$AAPT2" link \
  -o "$BUILD/base-unaligned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  -R "$BUILD/res.zip" \
  --java "$BUILD/gen" \
  -A "$APP/assets" \
  --min-sdk-version "$MIN_SDK" \
  --target-sdk-version "$TARGET_SDK" \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --auto-add-overlay

# ---------------------------------------------------------------- javac
log "javac (Java 8 bytecode, android.jar classpath)"
find "$APP/src" "$BUILD/gen" -name '*.java' | sort > "$BUILD/sources.txt"
[ -s "$BUILD/sources.txt" ] || fail "no Java sources found"
javac --release 8 -Xlint:-options -encoding UTF-8 \
  -classpath "$ANDROID_JAR" \
  -d "$BUILD/classes" \
  @"$BUILD/sources.txt"
[ -f "$BUILD/classes/com/forrun/game/MainActivity.class" ] || fail "MainActivity.class was not produced"

# ---------------------------------------------------------------- D8 -> classes.dex
log "D8 (min-api $MIN_SDK)"
mapfile -t CLASSES < <(find "$BUILD/classes" -name '*.class' | sort)
[ "${#CLASSES[@]}" -gt 0 ] || fail "no compiled classes"
java -cp "$R8_JAR" com.android.tools.r8.D8 \
  --release --min-api "$MIN_SDK" \
  --lib "$ANDROID_JAR" \
  --output "$BUILD/dex" \
  "${CLASSES[@]}"
[ -f "$BUILD/dex/classes.dex" ] || fail "classes.dex was not produced"

# ---------------------------------------------------------------- package + align
log "packaging classes.dex into APK"
cp "$BUILD/base-unaligned.apk" "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && zip -q -j "$BUILD/unsigned.apk" classes.dex)

"$ZIPALIGN" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

# ---------------------------------------------------------------- keystore + sign
if [ ! -f "$KEYSTORE" ]; then
  log "generating local debug keystore $KEYSTORE (alias $KEY_ALIAS)"
  mkdir -p "$KEYSTORE_DIR"
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" -storetype PKCS12 \
    -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KEY_PASS" -keypass "$KEY_PASS" \
    -dname "CN=For Run Dev, OU=Game, O=For Run, L=Local, C=US" >/dev/null 2>&1 \
    || fail "keytool failed to generate keystore"
  chmod 600 "$KEYSTORE"
fi

log "signing -> $APK"
mkdir -p "$DIST"
"$APKSIGNER" sign \
  --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEY_PASS" --key-pass "pass:$KEY_PASS" \
  --v4-signing-enabled false \
  --out "$APK" \
  "$BUILD/aligned.apk"
rm -f "$APK.idsig"

# ---------------------------------------------------------------- verification
log "verifying signature (apksigner verify)"
"$APKSIGNER" verify --verbose "$APK" > "$BUILD/apksigner-verify.txt" \
  || fail "apksigner verify failed"
grep -q "Verified using v2 scheme (APK Signature Scheme v2): true" "$BUILD/apksigner-verify.txt" \
  || fail "expected APK Signature Scheme v2 signature"
grep -q "Verified using v1 scheme (JAR signing):" "$BUILD/apksigner-verify.txt" || true

log "verifying manifest (aapt2 dump badging)"
"$AAPT2" dump badging "$APK" > "$BUILD/badging.txt" || fail "aapt2 dump badging failed"
grep -q "^package: name='$PKG' versionCode='$VERSION_CODE' versionName='$VERSION_NAME'" "$BUILD/badging.txt" \
  || fail "badging: unexpected package/version"
grep -q "^sdkVersion:'$MIN_SDK'" "$BUILD/badging.txt" || fail "badging: minSdk is not $MIN_SDK"
grep -q "^targetSdkVersion:'$TARGET_SDK'" "$BUILD/badging.txt" || fail "badging: targetSdk is not $TARGET_SDK"
grep -q "^launchable-activity: name='$PKG.MainActivity'" "$BUILD/badging.txt" \
  || fail "badging: launchable activity missing"
grep -q "uses-gl-es: '0x30000'" "$BUILD/badging.txt" || fail "badging: GLES 3.0 feature missing"
if grep -q "uses-permission:" "$BUILD/badging.txt"; then
  fail "badging: unexpected permission requested"
fi

log "verifying APK contents"
unzip -lv "$APK" > "$BUILD/unzip-list.txt" || fail "unzip -lv failed"
grep -q "classes.dex" "$BUILD/unzip-list.txt" || fail "classes.dex missing from APK"
grep -q "resources.arsc" "$BUILD/unzip-list.txt" || fail "resources.arsc missing from APK"
grep "resources.arsc" "$BUILD/unzip-list.txt" | grep -q "Stor" \
  || fail "resources.arsc must be stored uncompressed"
if grep -q "lib/" "$BUILD/unzip-list.txt"; then
  fail "unexpected native lib/ entries in APK"
fi
if [ -f "$APP/assets/character.glb" ]; then
  grep -q "assets/character.glb" "$BUILD/unzip-list.txt" || fail "character.glb not packaged"
fi
if [ -f "$APP/assets/map.json" ]; then
  grep -q "assets/map.json" "$BUILD/unzip-list.txt" || fail "map.json not packaged"
fi

APK_SIZE=$(wc -c < "$APK" | tr -d ' ')
log "OK: $APK (${APK_SIZE} bytes)"
log "badging summary:"
grep -E "^(package:|sdkVersion:|targetSdkVersion:|launchable-activity:|uses-feature:|application-label:|native-code:)" "$BUILD/badging.txt" | sed 's/^/  /'
log "APK entries:"
sed 's/^/  /' "$BUILD/unzip-list.txt"

#!/usr/bin/env bash
set -euo pipefail
# Lightweight manual build without Gradle/AndroidX: aapt2 + kotlinc + R8 + apksigner
# Produces both:
#   ../minilyrics-floating.apk  debug build (debuggable=true)
#   ../minilyrics-release.apk   release build (debuggable=false, R8 full
#                               optimization/obfuscation, shrunk resources)
# Both are signed with the existing local key so the release APK installs
# over the debug one. For Play/publishing, re-sign the release build with
# your own release keystore; no release keystore is generated or committed.
cd "$(dirname "$0")"
ANDROID_HOME="${ANDROID_HOME:-$HOME/toolchain/android-sdk}"
KOTLINC_HOME="${KOTLINC_HOME:-$HOME/toolchain/kotlinc}"
BT="$ANDROID_HOME/build-tools/34.0.0"
AJAR="$ANDROID_HOME/platforms/android-34/android.jar"
OUT=build/manual; rm -rf "$OUT"; mkdir -p "$OUT/res"
# Release version baked into the APK. Local builds default to 1.23/24.
# CI tag builds export VERSION_NAME (v1.24 -> 1.24); the versionCode is
# then derived from the name (1.24.0 -> 12400) so a tagged release always
# upgrades over older installs and the in-app updater can compare it.
if [ -n "${VERSION_NAME:-}" ] && [ -z "${VERSION_CODE:-}" ]; then
  IFS=. read -r _maj _min _patch <<< "$VERSION_NAME"
  VERSION_CODE=$(( ${_maj:-1} * 10000 + ${_min:-0} * 100 + ${_patch:-0} ))
fi
VERSION_NAME="${VERSION_NAME:-1.23}"
VERSION_CODE="${VERSION_CODE:-24}"
# CI sets REQUIRE_RELEASE_KEYSTORE=1: a missing signing secret must
# fail the build loudly instead of silently generating a fresh debug
# keystore whose signature matches nothing already installed.
if [ "${REQUIRE_RELEASE_KEYSTORE:-}" = "1" ] && [ -z "${RELEASE_KEYSTORE:-}" ]; then
  echo "ERROR: RELEASE_KEYSTORE is required (REQUIRE_RELEASE_KEYSTORE=1)" >&2
  echo "Set the MINILYRICS_KEYSTORE_BASE64 / MINILYRICS_KEYSTORE_PASSWORD /" >&2
  echo "MINILYRICS_KEY_ALIAS / MINILYRICS_KEY_PASSWORD repository secrets." >&2
  exit 1
fi
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
"$KOTLINC_HOME/bin/kotlinc" app/src/main/java/com/iqbalrifai/minilyrics/*.kt \
  -classpath "$AJAR" -include-runtime -jvm-target 17 -d "$OUT/classes.jar"
R8_JAR="$(find "$ANDROID_HOME/cmdline-tools" -name r8.jar | head -1)"
if [ -n "${RELEASE_KEYSTORE:-}" ] && [ ! -f "$RELEASE_KEYSTORE" ]; then
  echo "ERROR: RELEASE_KEYSTORE file not found: $RELEASE_KEYSTORE" >&2
  exit 1
fi
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

# build_variant <debug|release> <output-apk>
build_variant() {
  local variant="$1" output="$2"
  local dir="$OUT/$variant"
  mkdir -p "$dir/dex"
  local debuggable=true
  local r8_mode=--release
  local aapt_extra=()
  if [ "$variant" = release ]; then
    debuggable=false
    r8_mode=--release
    # Resource shrinking: compact/sparse resource table, no source info.
    aapt_extra=(--enable-sparse-encoding --enable-compact-entries
      --exclude-sources)
  fi
  sed -e 's/<manifest /<manifest package="com.iqbalrifai.minilyrics" /' \
      -e "s/<application /<application android:debuggable=\"$debuggable\" /" \
      app/src/main/AndroidManifest.xml > "$dir/AndroidManifest.xml"
  "$BT/aapt2" link -o "$dir/base.apk" -I "$AJAR" \
    --manifest "$dir/AndroidManifest.xml" \
    -A app/src/main/assets --min-sdk-version 26 --target-sdk-version 34 \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" "${aapt_extra[@]}" "$OUT/res.zip"
  if [ "$variant" = release ]; then
    # Full R8 optimization/obfuscation: only manifest entry points keep
    # their names and framework-facing methods; everything else may be
    # shrunk, optimized, and renamed. No reflection is used in the app.
    cat > "$dir/proguard.pro" << 'PRO'
-keep class com.iqbalrifai.minilyrics.MainActivity { public <init>(); public *; protected *; }
-keep class com.iqbalrifai.minilyrics.FontBrowserActivity { public <init>(); public *; protected *; }
-keep class com.iqbalrifai.minilyrics.AodActivity { public <init>(); public *; protected *; }
-keep class com.iqbalrifai.minilyrics.OverlayService { public <init>(); public *; protected *; }
-keep class com.iqbalrifai.minilyrics.MediaListener { public <init>(); public *; protected *; }
-keep class com.iqbalrifai.minilyrics.LyricsDreamService { public <init>(); public *; protected *; }
-keep class com.iqbalrifai.minilyrics.ShareFileProvider { public <init>(); public *; protected *; }
-keep class com.iqbalrifai.minilyrics.SharePreviewActivity { public <init>(); public *; protected *; }
-allowaccessmodification
-overloadaggressively
-repackageclasses ''
-dontwarn kotlin.**
-dontwarn org.jetbrains.annotations.**
-ignorewarnings
PRO
  else
    cat > "$dir/proguard.pro" << 'PRO'
-keep class com.iqbalrifai.minilyrics.MainActivity { *; }
-keep class com.iqbalrifai.minilyrics.MainActivity$* { *; }
-keep class com.iqbalrifai.minilyrics.OverlayService { *; }
-keep class com.iqbalrifai.minilyrics.OverlayService$* { *; }
-keep class com.iqbalrifai.minilyrics.MediaListener { *; }
-keep class com.iqbalrifai.minilyrics.LyricsDreamService { *; }
-keep class com.iqbalrifai.minilyrics.AodActivity { *; }
-keep class com.iqbalrifai.minilyrics.AodActivity$* { *; }
-keep class com.iqbalrifai.minilyrics.FontBrowserActivity { *; }
-keep class com.iqbalrifai.minilyrics.FontBrowserActivity$* { *; }
-keep class com.iqbalrifai.minilyrics.ShareFileProvider { *; }
-keep class com.iqbalrifai.minilyrics.SharePreviewActivity { *; }
-dontwarn kotlin.**
-dontwarn org.jetbrains.annotations.**
-ignorewarnings
PRO
  fi
  java -cp "$R8_JAR" com.android.tools.r8.R8 "$r8_mode" --min-api 26 \
    --lib "$AJAR" --lib "$KOTLINC_HOME/lib/annotations-13.0.jar" \
    --pg-conf "$dir/proguard.pro" --output "$dir/dex" "$OUT/classes.jar"
  cp "$dir/base.apk" "$dir/unsigned.apk"
  (cd "$dir/dex" && zip -q ../unsigned.apk classes.dex)
  "$BT/zipalign" -f 4 "$dir/unsigned.apk" "$dir/aligned.apk"
  # Signing: debug keystore by default. For a real release (e.g. the APK
  # IzzyOnDroid picks up), sign the release variant with a proper release
  # keystore instead — NEVER commit it; pass it via env vars:
  #   RELEASE_KEYSTORE=/path/to/release.keystore RELEASE_KEYSTORE_PASS=...
  #   RELEASE_KEY_ALIAS=... RELEASE_KEY_PASS=... ./build.sh
  # The keystore must be created once and backed up: lose it and the app
  # can never be updated again under the same signing key.
  local ks=debug.keystore ks_pass=android key_pass=android
  if [ "$variant" = release ] && [ -n "${RELEASE_KEYSTORE:-}" ]; then
    ks="$RELEASE_KEYSTORE"
    ks_pass="${RELEASE_KEYSTORE_PASS:?RELEASE_KEYSTORE_PASS is required with RELEASE_KEYSTORE}"
    key_pass="${RELEASE_KEY_PASS:-$ks_pass}"
    echo "Signing release with release keystore: $ks (alias ${RELEASE_KEY_ALIAS:-androiddebugkey})"
  fi
  "$BT/apksigner" sign --ks "$ks" --ks-pass "pass:$ks_pass" \
    --ks-key-alias "${RELEASE_KEY_ALIAS:-androiddebugkey}" \
    --key-pass "pass:$key_pass" --out "$output" "$dir/aligned.apk"
  "$BT/apksigner" verify --verbose "$output"
  # Every component named in the manifest must survive R8 under its real
  # name, or Android crashes instantiating it (a renamed ContentProvider
  # force-closes the app on open). Fail the build instead of shipping it.
  local dex_strings
  dex_strings="$(unzip -p "$output" classes.dex | strings)"
  local comp
  for comp in $(grep -o 'android:name="[^"]*"' app/src/main/AndroidManifest.xml \
      | cut -d'"' -f2 | grep '^\.' | sort -u); do
    local cls="Lcom/iqbalrifai/minilyrics/${comp#.};"
    if ! grep -qF "$cls" <<< "$dex_strings"; then
      echo "ERROR: manifest component $comp missing from dex ($output)" >&2
      exit 1
    fi
  done
  echo "Manifest components all present in dex: $output"
  ls -lh "$output"; sha256sum "$output"
}

build_variant debug ../minilyrics-floating.apk
build_variant release ../minilyrics-release.apk

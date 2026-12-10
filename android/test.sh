#!/usr/bin/env bash
set -euo pipefail
# Pure-JVM unit test runner (no Gradle required).
cd "$(dirname "$0")"
ANDROID_HOME="${ANDROID_HOME:-$HOME/toolchain/android-sdk}"
KOTLINC_HOME="${KOTLINC_HOME:-$HOME/toolchain/kotlinc}"
AJAR="$ANDROID_HOME/platforms/android-34/android.jar"
OUT="build/test"
rm -rf "$OUT"
mkdir -p "$OUT"

"$KOTLINC_HOME/bin/kotlinc" \
  app/src/main/java/com/iqbalrifai/minilyrics/AodPowerGate.kt \
  app/src/main/java/com/iqbalrifai/minilyrics/Lyrics.kt \
  app/src/main/java/com/iqbalrifai/minilyrics/LyricsParser.kt \
  app/src/test/java/com/iqbalrifai/minilyrics/CoreLogicTest.kt \
  -classpath "$AJAR" -include-runtime -jvm-target 17 -d "$OUT/tests.jar"

java -cp "$OUT/tests.jar:$AJAR" com.iqbalrifai.minilyrics.CoreLogicTestKt

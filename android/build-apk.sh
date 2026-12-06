#!/usr/bin/env bash
set -euo pipefail

project="$(cd "$(dirname "$0")" && pwd)"
tools_path="${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}/build-tools/35.0.0"
platform="$ANDROID_HOME/platforms/android-36/android.jar"
java_bin="${JAVA_HOME:?Set JAVA_HOME to a JDK}/bin"
build="$project/build"
mkdir -p "$build/classes" "$build/dex"
keystore="$build/mileline-debug.jks"
if [[ ! -f "$keystore" ]]; then
  "$java_bin/keytool" -genkeypair -keystore "$keystore" -storetype JKS \
    -alias mileline-debug -storepass android -keypass android -dname 'CN=Mileline Debug' \
    -keyalg RSA -keysize 2048 -validity 10000
fi

"$tools_path/aapt2" compile --dir "$project/res" -o "$build/resources.zip"
"$tools_path/aapt2" link -I "$platform" --manifest "$project/AndroidManifest.xml" \
  -A "$project/../dist" -o "$build/resources.apk" "$build/resources.zip"
"$java_bin/javac" --release 11 -classpath "$platform" -d "$build/classes" \
  "$project/src/com/mileline/tracker/MainActivity.java"
"$java_bin/jar" cf "$build/classes.jar" -C "$build/classes" .
JAVA_HOME="${JAVA_HOME}" "$tools_path/d8" --release --min-api 26 --lib "$platform" \
  --output "$build/dex" "$build/classes.jar"
cp "$build/resources.apk" "$build/unsigned.apk"
(cd "$build/dex" && zip -q "$build/unsigned.apk" classes.dex)
"$tools_path/zipalign" -f 4 "$build/unsigned.apk" "$build/aligned.apk"
"$java_bin/java" -jar "$tools_path/lib/apksigner.jar" sign --ks "$keystore" \
  --ks-key-alias mileline-debug --ks-pass pass:android --key-pass pass:android \
  --v4-signing-enabled false --out "$build/Mileline.apk" "$build/aligned.apk"
"$java_bin/java" -jar "$tools_path/lib/apksigner.jar" verify --verbose "$build/Mileline.apk"

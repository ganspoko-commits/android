#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$JAVA_HOME/bin:$PATH"
sdk="$1"
out="$2/player"
tools="$sdk/build-tools/35.0.0"
lib="$sdk/platforms/android-35/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$out" "$tmp/classes"
"$tools/aapt2" link -I "$lib" --manifest AndroidManifest.xml -o "$tmp/stub.apk"
unzip -p "$tmp/stub.apk" AndroidManifest.xml > "$out/manifest.bin"
javac --release 8 -classpath "$lib" -d "$tmp/classes" Player.java ../app/src/main/java/dev/base/player/Slice.java
"$tools/d8" --min-api 26 --release --lib "$lib" --output "$tmp" "$tmp"/classes/dev/base/player/*.class
cp "$tmp/classes.dex" "$out/code.bin"
sed -n '/^export async function wasm(/,$p' ../app/src/main/assets/bridge.js > "$out/wasm.js"
test -s "$out/wasm.js"
cp ../app/src/main/assets/resources.js "$out/resources.js"

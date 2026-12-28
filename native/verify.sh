#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
printf 123456789 | java -Djava.library.path=native/target/release \
    -cp "app/build/tmp/kotlin-classes/debug:$ANDROID_HOME/platforms/android-35/android.jar" native/Smoke.java
apk=app/build/outputs/apk/debug/app-debug.apk
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify "$apk"
for abi in arm64-v8a x86_64; do
    unzip -p "$apk" "lib/$abi/libbase_core.so" > "native/target/$abi.so"
    readelf --dyn-syms --wide "native/target/$abi.so" > "native/target/$abi.symbols"
    for symbol in Java_dev_base_GpuView_render Java_dev_base_GpuView_releaseGpu base_index base_line Java_dev_base_NativeCore_indexFile Java_dev_base_NativeCore_lineOffset base_copy base_crc32 Java_dev_base_NativeCore_copy Java_dev_base_NativeCore_crc32; do
        grep -w "$symbol" "native/target/$abi.symbols"
    done
    unzip -Z1 "$apk" "lib/$abi/libpython3.12.so"
done

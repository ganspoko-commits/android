#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
ndk=${ANDROID_NDK_HOME:-${ANDROID_HOME:?}/ndk/28.2.13676358}
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$bin/aarch64-linux-android26-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$bin/x86_64-linux-android26-clang"
export CARGO_TARGET_DIR="$PWD/target"
export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
build() {
    cargo build --locked --release --target "$1"
    install -Dm755 "target/$1/release/libbase_core.so" "$2/libbase_core.so"
}
build aarch64-linux-android "$1/arm64-v8a"
build x86_64-linux-android "$1/x86_64"

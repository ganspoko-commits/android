#!/usr/bin/env bash
# Copy the official, self-contained ES modules unchanged, including their Rust WASM.
set -euo pipefail
dest="$(cd "$(dirname "$0")/../app/src/main/assets/graphics" && pwd)"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
fetch() {
    local package="$1-compat"
    curl -fsSL "https://registry.npmjs.org/@dimforge/$package/-/$package-0.19.3.tgz" -o pkg.tgz
    echo "$2  pkg.tgz" | sha256sum -c -
    tar xOf pkg.tgz package/rapier.mjs > "$dest/$1.mjs"
}
fetch rapier2d b24e5d9a01ece7d2ef149aadaf4667d03161d3071e8016bc4a481575cdeb812b
fetch rapier3d 09c411bc02d85a2bcf9b2cb01b55fca2edcb6fad52e1e093ddafd25d66db087c

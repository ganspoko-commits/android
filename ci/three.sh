#!/usr/bin/env bash
# Regenerate the offline ES module. No Node installation needed on Android or in Gradle.
set -eu
dest="$(cd "$(dirname "$0")/../app/src/main/assets/graphics" && pwd)"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
npm install --no-audit --no-fund --ignore-scripts three@0.180.0 esbuild@0.25.10
cat > index.js <<'JS'
export * from 'three';
export { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
export { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
JS
node_modules/.bin/esbuild index.js --format=esm --bundle --target=chrome80 --minify --outfile="$dest/three.js"
cp node_modules/three/LICENSE "$dest/three.LICENSE.txt"

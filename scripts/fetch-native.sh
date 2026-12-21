#!/usr/bin/env bash
# Downloads the sherpa-onnx native libraries (Apache-2.0) for 64-bit Android phones,
# checks them against a pinned SHA-256, and puts them where Gradle packs them into the APK.
# They are not committed: the repo stays small and the libraries always come from the official release.
set -euo pipefail
VER="2.0.4"
SHA="f173fd0253aba5a2258816a72dc2789e34f9a7ac27d29994e347adb9bdfe7305"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v${VER}/sherpa-onnx-v${VER}-android.tar.bz2"
DEST="app/src/main/jniLibs/arm64-v8a"
if [ -f "$DEST/libsherpa-onnx-jni.so" ] && [ -f "$DEST/libonnxruntime.so" ]; then
  echo "native libs already present"; exit 0
fi
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
curl -sSfL --retry 4 -o "$TMP/s.tar.bz2" "$URL"
echo "$SHA  $TMP/s.tar.bz2" | sha256sum -c -
mkdir -p "$DEST"
tar -xjf "$TMP/s.tar.bz2" -C "$TMP" ./jniLibs/arm64-v8a/libsherpa-onnx-jni.so ./jniLibs/arm64-v8a/libonnxruntime.so
cp "$TMP/jniLibs/arm64-v8a/libsherpa-onnx-jni.so" "$TMP/jniLibs/arm64-v8a/libonnxruntime.so" "$DEST/"
echo "native libs ready"

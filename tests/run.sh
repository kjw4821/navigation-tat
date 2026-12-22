#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
src=app/src/main/java/com/tatmobile/viewer
# The Java compiler module is available even on some JRE-only systems.
if command -v javac >/dev/null; then
  javac --release 17 -d "$tmp" "$src/BlockSource.java" "$src/TatParser.java" "$src/Timeline.java" "$src/H264.java" "$src/UsbSafety.java" tests/ParserTest.java
else
  java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -d "$tmp" "$src/BlockSource.java" "$src/TatParser.java" "$src/Timeline.java" "$src/H264.java" "$src/UsbSafety.java" tests/ParserTest.java
fi
java -cp "$tmp" com.tatmobile.viewer.ParserTest

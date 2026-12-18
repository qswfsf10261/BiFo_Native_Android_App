#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -classpath "$out" -d "$out" app/src/main/java/tw/bifo/simulator/FtmsCodec.java tests/TestFtmsCodec.java
java -cp "$out" TestFtmsCodec

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../systemui/src"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
pkg=cc/jaxy/oos/systemui/cover
javac -d "$out" "main/java/$pkg/CoverState.java" "test/java/$pkg/CoverStateTest.java"
java -cp "$out" cc.jaxy.oos.systemui.cover.CoverStateTest

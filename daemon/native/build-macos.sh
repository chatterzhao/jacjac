#!/usr/bin/env bash
# 编译 macOS 屏幕采集原生 shim（ScreenCaptureKit，见 docs/remote-desktop-design.md §6）。
#
# 为什么要这层 shim：CGDisplayCreateImage 自 macOS 15 起被标记为 obsoleted
# （编译器直接拒绝），而 ScreenCaptureKit 是 ObjC API，JVM 侧 JNA 调不了。
#
# 用法：native/build-macos.sh [输出目录]
set -euo pipefail

OUT_DIR="${1:-build/native}"
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/macos/aircontrol_capture.m"
LIB="libaircontrol_capture.dylib"

mkdir -p "$OUT_DIR"

clang -O2 -fobjc-arc -fblocks -dynamiclib \
  -framework Foundation \
  -framework ScreenCaptureKit \
  -framework CoreGraphics \
  -framework CoreVideo \
  "$SRC" -o "$OUT_DIR/$LIB"

echo "[native] 已生成 $OUT_DIR/$LIB"

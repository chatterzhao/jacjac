#!/usr/bin/env bash
# 编译 macOS 屏幕采集原生 shim（ScreenCaptureKit，见 docs/remote-desktop-design.md §6）。
#
# 为什么要这层 shim：CGDisplayCreateImage 自 macOS 15 起被标记为 obsoleted
# （编译器直接拒绝），而 ScreenCaptureKit 是 ObjC API，JVM 侧 JNA 调不了。
#
# 用法：native/build-macos.sh [输出目录] [架构]
#
# [架构] 省略时用本机架构（`uname -m`）。**显式指定可以交叉编译**：
# Apple Silicon 上编 x86_64 实测可行，产物是正确的 Mach-O x86_64，
# minos 也照样是 11.0。发布脚本的本地降级路径靠这一点才能产出 Intel 包 ——
# CI 上 Intel 包是在 macos-13 上**原生**编的，本地没那台机器，只能交叉编。
set -euo pipefail

OUT_DIR="${1:-build/native}"
ARCH="${2:-$(uname -m)}"
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/macos/aircontrol_capture.m"
LIB="libaircontrol_capture.dylib"

mkdir -p "$OUT_DIR"

# -install_name：不加的话 clang 会把**输出路径**（也就是本机构建路径）写进
#   LC_ID_DYLIB，等于把构建者的家目录编进产物里（实测被安全闸抓到）。
#   声明成 @rpath/... 才是可分发产物该有的样子。
# -g0：不带调试信息（同样会泄露源码路径）。
# -mmacosx-version-min：**必须显式指定**。不指定的话 clang 把当前 SDK 的版本
#   写进 LC_BUILD_VERSION 的 minos —— 实测打出来的库声明 `minos 26.0`，
#   于是在 macOS 15/14/13 上**根本加载不了**，而产物名上完全看不出来。
#   取 11.0（Big Sur）：JDK 17 自己要求 10.15+，11 是个稳妥且仍被广泛支持的下限。
# -arch：可交叉编。默认本机架构（见上面 [架构] 的说明）。
clang -O2 -g0 -arch "$ARCH" -mmacosx-version-min=11.0 -fobjc-arc -fblocks -dynamiclib \
  -install_name @rpath/libaircontrol_capture.dylib \
  -framework Foundation \
  -framework ScreenCaptureKit \
  -framework CoreGraphics \
  -framework CoreVideo \
  "$SRC" -o "$OUT_DIR/$LIB"

# ⚠️ **变量必须带花括号**：`$LIB（` 这种「变量紧跟全角字符」会让 shell 把
# 多字节字符的字节当成变量名的一部分，报 `LIB（: unbound variable` 然后带着
# `set -u` 直接死掉（产物其实已经编出来了，所以现象是"库在但脚本失败"）。
# 本项目在 publish-public.sh 和 release.sh 里各踩过一次，这里是第三次。
echo "[native] 已生成 ${OUT_DIR}/${LIB}（${ARCH}）"

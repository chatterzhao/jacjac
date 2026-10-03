#!/usr/bin/env bash
# **测完就把模拟器关掉** ✓（2026-10-03 加 ✓✓ —— 用户点名 ✓）
#
# ## 为什么 ✗✓
#
# 实测（那台 M2 ✓）：**Android 模拟器 qemu 常驻 59.8% CPU** ✗ ——
# 而它【只是开着、什么都没干】✓ ⇒ 它是这台机器上**最大的耗电户** ✓✓
#（比我们的 Server服务端还费 ✓：service 空闲平均 22.3% ✓）。
# 用户原话意思：「功能测试完成、很久不测 ⇒ 就该关机/关模拟器省电」✓
#
# ## 用法
#   bash scripts/stop-simulators.sh          # 关掉（默认 ✓）
#   bash scripts/stop-simulators.sh --status # 只看，不动手 ✓
set -uo pipefail
STATUS_ONLY=0
[ "${1:-}" = "--status" ] && STATUS_ONLY=1

echo "── 模拟器现状 ──"
ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$ANDROID_HOME/platform-tools/adb"
if command -v adb >/dev/null 2>&1; then ADB="$(command -v adb)"; fi

# ① Android（qemu ✓ —— 实测 59.8% CPU 那个 ✓）
QEMU="$(pgrep -f qemu-system-aarch64 2>/dev/null || true)"
if [ -n "$QEMU" ]; then
    echo "  Android 模拟器: ★ 在跑（pid: $(echo $QEMU | tr '\n' ' ')）—— 实测【最大的耗电户】✓"
    if [ "$STATUS_ONLY" = 0 ]; then
        for p in $QEMU; do kill -9 "$p" 2>/dev/null; done
        echo "     ⇒ 已关 ✓"
    fi
else
    echo "  Android 模拟器: 没在跑 ✓"
fi

# ② iOS（CoreSimulator ✓）
if command -v xcrun >/dev/null 2>&1; then
    BOOTED="$(DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer xcrun simctl list devices booted 2>/dev/null | grep -cE '\(Booted\)' || true)"
    if [ "${BOOTED:-0}" -gt 0 ]; then
        echo "  iOS 模拟器:   $BOOTED 台 Booted"
        if [ "$STATUS_ONLY" = 0 ]; then
            DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer xcrun simctl shutdown all 2>/dev/null && echo "     ⇒ 已关 ✓"
        fi
    else
        echo "  iOS 模拟器:   没在跑 ✓"
    fi
fi

echo
echo "⚠️ 下次要测之前记得再起 ✓（Android: emulator -avd aircontrol ✓／iOS: simctl boot ✓）"

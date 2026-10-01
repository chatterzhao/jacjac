#!/usr/bin/env bash
# 把一条连接配置【直接写进 iOS 应用的 UserDefaults】✓
#
# ## 为什么需要它 ✗✓
#
# `simctl erase` 之后应用没有任何连接配置 ⇒ 它停在空态 ⇒
# **控制台那条 UI 测试根本没法跑** ✗（它要连接才进得去控制台 ✓）。
# 而模拟器**没有摄像头** ⇒ 扫码那条路走不通 ✗。
#
# ⇒ 这条脚本绕开界面：**直接往应用的容器里写 plist** ✓（格式与共有层读写的一致 ✓，
#   取自 Android 那份备份 `build/phone-prefs-backup.xml` ✓）。
#
# ## 用法
#   bash scripts/seed-ios-connection.sh <sim-udid> <host> <port> <pin>
#
# ## ⚠️ 已知边界（实测 ✓）
# 1. **只写 history 不会自动连** ✗ —— 自动重连要的是 **token**（成功配对过才有 ✓）
#    ⇒ 光有 history 时，界面会**如实地**显示「连接码已失效，请修改后连接」✓
#      并把按钮换成「填新码」✓（**这是对的** ✓：不该对一条没配过的配置自作主张去连 ✗）。
# 2. **必须在应用没跑的时候写** ✗✓ —— `cfprefsd` 会缓存 ✓；跑着写可能不生效 ✓。
#    ⚠️⚠️ **而"应用没跑"这一条【不够】** ✗✓（2026-09-30 实测 ✓）：
#    我 `simctl terminate` 之后写了 ✓，**磁盘上的 plist 也确实是我写的那份** ✓
#    （读过核对 ✓），可**界面上显示的还是旧那条** ✗ —— 因为 **`cfprefsd` 还缓存着旧值** ✓。
#    ⇒ **解药：`xcrun simctl shutdown <udid>` ＋ `boot <udid>` 重启模拟器** ✓
#      （重启之后界面就显示新值了 ✓ —— 实测 ✓）。
#    ⇒ 所以流程是：**停应用 → 写 → 重启模拟器 → 起应用** ✓，别省中间那一步 ✗。
set -euo pipefail
UDID="$1"; HOST="$2"; PORT="$3"; PIN="$4"
SC="$(xcrun --find simctl 2>/dev/null || echo /usr/bin/xcrun simctl)"
BID="com.aircontrol.client.ios.zhaoyu"
C="$($SC get_app_container "$UDID" "$BID" data)"
mkdir -p "$C/Library/Preferences"
python3 - "$C" "$HOST" "$PORT" "$PIN" <<'PY'
import sys, pathlib, plistlib
c, host, port, pin = pathlib.Path(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4]
hist = f"{host}\t{port}\t{pin}\t{int(__import__('time').time()*1000)}\t\n"
p = c / "Library/Preferences/com.aircontrol.client.ios.zhaoyu.plist"
with open(p, "wb") as f:
    plistlib.dump({"history": hist, "device_id": "iOSTestDevice0001"}, f)
print(f"  ✓ 已写 {p}（history 一行，{p.stat().st_size} 字节）")
PY

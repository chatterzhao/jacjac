#!/usr/bin/env bash
# ⚠️⚠️ **给 iOS 那条"开屏幕"的走查补一个【"做到了"的判据** ✗✓**】**（2026-10-01 加 ✓）。
#
# ## 它解决的是什么 ✗
#
# 那一套 iOS UI 测试的判据**普遍只是"没崩"** ✗✓（`app.state == .runningForeground` ✓）——
# **所以「点空了、什么都没发生」也会报 `passed`** ✗。
#
# **实测过三次** ✓：`testTapMappingProbe` **连着三次 `passed`** ✓，
# **而服务端日志里 `/screen` 出现 0 次** ✗✓ —— **屏幕流压根没被打开** ✓。
#
# ## 为什么不能在测试里判 ✗
#
# **Kuikly 自绘 ⇒ 应用里【读不到任何文字** ✗**】** ✓（`app.buttons.count == 0` ✓ 是已知事实 ✓）。
# ⇒ **"到底做到了没有"【只能从外面看** ✓**】** ——
#   而外面的证据**服务端本来就有** ✓：**它记着 `/screen` 有没有挂上来** ✓。
#
# ## 它做什么 ✓
#
# 1. **起一台干净的 Server服务端** ✓（独立 home ＋ 独立端口 ✓）；
# 2. **配对拿一个真令牌** ✓（走 `/ws` ✓ —— ⚠️ **不是 `/screen`** ✗，那条路配不了 ✓）；
# 3. **把令牌种进模拟器** ✓（`history` ＋ `token:<host>:<port>` ✓，重启模拟器让 `cfprefsd` 忘掉旧值 ✓）；
# 4. **跑那条会点「屏幕」的 UI 测试** ✓；
# 5. **判据** ✓：**服务端日志里出现过 `/screen`** ✓ —— **出现过才算过** ✗。
#
# ## ⚠️⚠️ **那条判据【本仓早就写过** ✗✓**】** —— 我绕了一圈才发现 ✓
#
# **真正会点「屏幕」的是 `testScrollToConnectFormAfterFillNewCode`** ✓
#（**不是 `testTapMappingProbe`** ✗ —— 那一条**故意在"连不上"的状态下试坐标** ✓），
# **而它自己的注释里就写着** ✓：
#
# > **判据是 daemon 的 `/screen attach` 有没有出现** ✓，
# > 出现就说明点对了 ✓，没出现就按 `/tmp/ios-5-controls.png` 修正 ✓。
#
# **⇒ 所以这个脚本【不是新发明** ✓，是把那条**早就写好的判据【跑起来** ✓**】** ——
# **它一直没生效，只是因为【没人跑那条测试** ✗**】**。
#
# ## ⚠️ 用法与代价 ✓
#
#     bash scripts/check-ios-screen-attach.sh
#
# ⚠️ **慢** ✗（起服务端 ~40s ＋ 重启模拟器 ~20s ＋ 跑一条 UI 测试 ~70s ✓）——
# **别接进 `check-all.sh` 的快档** ✗（那会让每次改完都多等两分钟 ✓）。
# **它是"要动屏幕这条线时跑一次"的东西** ✓。
#
# ⚠️ **它【故意不判"画面清不清楚"** ✗**】** —— 那是另一件事 ✓（画质三档 ✓）。
# **它只回答一句** ✓：**屏幕流到底挂上来了没有** ✓。
set -uo pipefail

UDID="${UDID:-DFD97829-F60D-4BF8-ABEA-C7A38E3B30BA}"
PORT="${PORT:-18095}"
HOME_DIR="${HOME_DIR:-/tmp/ac-screencheck}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
export PATH="$JAVA_HOME/bin:$PATH"

# ⚠️⚠️ **清理函数里【一个裸变量都不许有** ✗✓**】**（2026-10-01 踩到 ✓）：
# 它跑在 `trap … EXIT` 里 ✓，而**那时脚本可能在任何一行失败了** ✓ ——
# **如果那个变量恰好没设到** ✗，`set -u` 会让【清理自己再炸一次** ✗**】** ✓，
# **而那个报错会把【真正的失败原因盖掉** ✗✓**】** ——
# **实测**：报的是一句 `PORT: unbound variable` ✓，**而真正的问题在别处** ✓。
# **⇒ 一律写 `${VAR:-默认}`** ✓。
cleanup() {
    pkill -f "${HOME_DIR:-/tmp/ac-screencheck}" 2>/dev/null
    pkill -f "${PORT:-18095}" 2>/dev/null
    pkill -f "simctl spawn" 2>/dev/null
}
trap cleanup EXIT

echo "── ① 起一台干净的 Server服务端（home=$HOME_DIR port=${PORT}）──"
rm -rf "$HOME_DIR"
nohup ./gradlew :daemon:run --args="--home $HOME_DIR --ws-port $PORT" > /tmp/screencheck-daemon.log 2>&1 &
disown 2>/dev/null || true
alive=0
for _ in $(seq 1 30); do
    sleep 4
    if curl -s --max-time 3 "http://127.0.0.1:$PORT/update" >/dev/null 2>&1; then alive=1; break; fi
done
if [ "$alive" != "1" ]; then
    echo "❌ 服务端没起来 ✗ —— 看 /tmp/screencheck-daemon.log"
    exit 1
fi
echo "   ✓ 活着 ✓"

echo "── ② 配对拿令牌（走 /ws ✓ —— 不是 /screen ✗）──"
# ⚠️ **用永久码** ✗✓：临时码 3 分钟就过期 ✓（`connect.txt` 里那条 ✓），
#   而**启动日志里有一条永久的** ✓。
PERM="$(grep -ao '永久连接码：.*' /tmp/screencheck-daemon.log | head -1 | sed 's/.*：//' | tr -d '\r')"
if [ -z "$PERM" ]; then
    echo "❌ 没从启动日志里读到永久连接码 ✗"
    exit 1
fi
rm -f "$HOME_DIR/approve"
( sleep 3; echo y > "$HOME_DIR/approve" ) &
TOKEN="$(python3 - "$PERM" "$PORT" <<'PY'
import json, socket, sys, time, importlib.util, pathlib
spec = importlib.util.spec_from_file_location("ap", "scripts/airpair.py")
ap = importlib.util.module_from_spec(spec); spec.loader.exec_module(ap)
port = int(sys.argv[2])
s, buf = ap.connect("127.0.0.1", port, "/ws")
ap.send_text(s, json.dumps({
    "type": "hello", "pin": sys.argv[1], "clientName": "屏幕走查",
    "protocol": 1, "version": "0.2.4", "deviceId": "iOSTestDevice0001", "token": "",
}, ensure_ascii=False))
deadline = time.time() + 60
while time.time() < deadline:
    s.settimeout(5)
    try:
        op, pl, buf = ap.recv_frame(s, buf)
    except socket.timeout:
        continue
    if op != 1:
        continue
    m = json.loads(pl.decode())
    if m.get("type") == "paired":
        print(m["token"]); break
PY
)"
if [ -z "$TOKEN" ]; then
    echo "❌ 没拿到令牌 ✗ —— 看 $HOME_DIR/service.log"
    exit 1
fi
echo "   ✓ 令牌 ${#TOKEN} 字符 ✓"

echo "── ③ 种进模拟器 ＋ 重启它（cfprefsd 会缓存 ✓，不重启不算 ✗）──"
xcrun simctl terminate "$UDID" com.aircontrol.client.ios.zhaoyu 2>/dev/null
sleep 2
CONTAINER="$(xcrun simctl get_app_container "$UDID" com.aircontrol.client.ios.zhaoyu data)"
python3 - "$CONTAINER" "$TOKEN" "$PORT" <<'PY'
import pathlib, plistlib, sys, time
c, tok, port = pathlib.Path(sys.argv[1]), sys.argv[2], sys.argv[3]
p = c / "Library/Preferences/com.aircontrol.client.ios.zhaoyu.plist"
d = plistlib.load(open(p, "rb")) if p.exists() else {}
d.update({
    "history": f"127.0.0.1\t{port}\t\t{int(time.time()*1000)}\t\n",
    f"token:127.0.0.1:{port}": tok,
    "device_id": "iOSTestDevice0001",
})
d.pop("screen_quality", None)
plistlib.dump(d, open(p, "wb"))
PY
xcrun simctl shutdown "$UDID" >/dev/null 2>&1
sleep 4
xcrun simctl boot "$UDID" >/dev/null 2>&1
sleep 16
echo "   ✓ 种好并重启了 ✓"

echo "── ④ 跑那条会点「屏幕」的 UI 测试 ──"
xcodebuild test -project app/iosApp/iosApp.xcodeproj -scheme iosAppUITests \
    -destination "platform=iOS Simulator,id=$UDID" \
    -only-testing:iosAppUITests/AirControlUITests/testScrollToConnectFormAfterFillNewCode \
    > /tmp/screencheck-test.log 2>&1
TEST_RC=$?
echo "   xcodebuild 退出码 $TEST_RC"

echo "── ⑤ 判据：服务端日志里【出现过 /screen】才算过 ✗✓ ──"
# ⚠️ **`grep -c` 无匹配时【输出 `0`、退出码却是 1** ✗✓**】** ——
# 所以 `$(grep -c … || echo 0)` 会得到 **两行 `0`** ✓（实测 ✓），
# 而 `[ "$HITS" -gt 0 ]` 于是报 **`integer expression expected`** ✓。
# ⇒ **只看输出，不看退出码** ✓（`|| true` 兜住退出码 ✓）。
HITS="$(grep -ac '/screen' "$HOME_DIR/service.log" 2>/dev/null || true)"
HITS="$(printf '%s' "$HITS" | head -1 | tr -dc '0-9')"
HITS="${HITS:-0}"
echo "   /screen 出现 $HITS 次"
if [ "$HITS" -gt 0 ]; then
    echo "✅ 屏幕流真的挂上来了 ✓（这一条是「做到了」✓，不是「没崩」✗）"
    grep -a '/screen' "$HOME_DIR/service.log" | tail -4 | sed 's/^/     /'
    exit 0
fi

echo "❌ 屏幕流【一次都没挂上来】✗ —— 而那套 UI 测试【照样会报 passed】✗✓"
echo "   ⇒ 这一条就是它补上的那个判据 ✓（见本脚本文件头的说明 ✓）"
exit 1

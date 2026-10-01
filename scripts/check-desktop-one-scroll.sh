#!/usr/bin/env bash
# ⚠️⚠️ **把用户第 ① 条变成【可复跑的判据** ✗✓**】**（2026-10-01 加 ✓）。
#
# ## 它判的是什么 ✗
#
# 用户原话 ✓：
# > **「好像是整个页面分了一些区域，滚动，当光标在有些位置无法触发大滚动条」**
#
# **根因**（当时坐实的 ✓）：**页面里套了三个各自滚动的区域** ✗
#（**外层整页** ＋ `cardScroll` ＋ `logScroll` ✓）⇒
# **光标落在内层上时滚轮被内层吃掉** ✗ ⇒ **只有右边缘能滚** ✓。
#
# **⇒ 判据** ✓：**可见的【竖直滚动条只许有一个** ✓**】** ✓ ——
# **那一个就是"整页"那个** ✓。**两个以上 ⇒ 又回到"分区域"** ✗。
#
# ## 为什么值得做成脚本 ✗
#
# **"整页一个滚动"这件事** ✓：
# * **看代码看不出来** ✗（**滚动区是【布局** ✓**的结果，不是某一行代码 ✓**）；
# * **看一张图只能得出"当时是这样"** ✗ —— **而它【很容易被下一次布局改动破坏** ✓****
#   （**加一个 `JScrollPane` 就完事了** ✓，**而没有任何东西会提醒** ✗）。
#
# **⇒ 而 `LayoutDump` 已经把这个数打出来了** ✓（**每个 `ScrollBar` 一行 ＋
#   不可见的会标 `⚠️invisible`** ✓）⇒ **把它们数一数就是判据** ✓。
#
# ## ⚠️ 用法与坑 ✓
#
#     bash scripts/check-desktop-one-scroll.sh
#
# ⚠️ **必须【直接跑 admin 入口** ✗✓**】** ✓：
# **`DesktopAdmin` 起窗口走的是【另起一个进程** ✓**】**，
# **而那个子进程在无 GUI 会话下【连窗口都不建、也不报错** ✗✓**】** ✓
#（**实测三轮** ✓，见 `docs/architecture.md` 里那两节 ✓）。
# **⇒ 所以这里【不经过它** ✓，**直接** `gradlew :daemon:run --args="admin …"` ✓。
#
# ⚠️ **它不需要屏幕解锁** ✓：`LayoutDump` 是**让 Swing 自己 `paint`** ✓，
# **不走 `screencapture`** ✓（**那条路锁屏就黑** ✗）。
set -uo pipefail

PORT="${PORT:-18089}"
HOME_DIR="${HOME_DIR:-/tmp/ac-onescroll}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 2

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"

# ⚠️ **清理函数里不许有裸变量** ✗✓（`trap` 在任何一行失败时都会跑 ✓，
#   而那时变量可能没设 ✓ ⇒ `set -u` 会让**清理自己再炸一次** ✗，把真原因盖掉 ✓）。
cleanup() {
    pkill -f "${HOME_DIR:-/tmp/ac-onescroll}" 2>/dev/null
    pkill -f "args=admin" 2>/dev/null
}
trap cleanup EXIT

rm -rf "$HOME_DIR"
mkdir -p "$HOME_DIR"

echo "── ① 起一个【服务】（窗口要连的那个 ✓）──"
nohup ./gradlew :daemon:run --args="--home $HOME_DIR --ws-port $PORT" > "$HOME_DIR/daemon.log" 2>&1 &
disown 2>/dev/null || true
alive=0
for _ in $(seq 1 30); do
    sleep 4
    if curl -s --max-time 3 "http://127.0.0.1:$PORT/update" >/dev/null 2>&1; then alive=1; break; fi
done
if [ "$alive" != "1" ]; then
    echo "❌ 服务没起来 ✗ —— 看 $HOME_DIR/daemon.log"
    exit 1
fi
echo "   ✓ 活着 ✓"

echo "── ② 直接跑 admin 入口（**不经过 DesktopAdmin 的 spawn** ✗✓）──"
# ⚠️ **它是个前台窗口程序** ✗ ⇒ **得后台起、等它转储完、再收掉** ✓。
AIRCONTROL_DIAG_LAYOUT="$HOME_DIR/layout.png" \
    nohup ./gradlew :daemon:run --args="admin --home $HOME_DIR --ws-port $PORT" --console=plain \
    > "$HOME_DIR/admin-direct.log" 2>&1 &
disown 2>/dev/null || true

# ⚠️ **等的判据是【转储结束那句** ✓**】**，不是"睡够多少秒" ✗。
ok=0
for _ in $(seq 1 30); do
    sleep 3
    if grep -aq "转储结束" "$HOME_DIR/admin-direct.log" 2>/dev/null; then ok=1; break; fi
done
if [ "$ok" != "1" ]; then
    echo "❌ 等不到转储结束 ✗ —— 看 $HOME_DIR/admin-direct.log"
    tail -12 "$HOME_DIR/admin-direct.log" 2>/dev/null | sed 's/^/     /'
    exit 1
fi
echo "   ✓ 转储完了 ✓"

echo "── ③ 判据：可见的【竖直】滚动条只许有一个 ✗✓ ──"
python3 - "$HOME_DIR/admin-direct.log" <<'PY'
import re, sys, pathlib

text = pathlib.Path(sys.argv[1]).read_text(encoding='utf-8', errors='replace')
# 每个 ScrollBar 一行 ✓：`ScrollBar  bounds=x,y WxH  pref=…  min=…`（不可见的带 ⚠️invisible）
rows = re.findall(r'ScrollBar\s+bounds=(\d+),(\d+)\s+(\d+)x(\d+)[^\n]*', text)
if not rows:
    print("❌ 转储里【一条 ScrollBar 都没有】✗ —— 要么没转储，要么布局变了")
    sys.exit(1)

lines = [l for l in text.splitlines() if 'ScrollBar' in l]

# ⚠️⚠️ **必须按坐标去重** ✗✓（2026-10-01 踩到 ✓）：
#   一次 `LayoutDump` 会打【不止一遍】✓ —— **视口一遍 ✓、整页一遍 ✓** ——
#   **同一个滚动条【两条记录、坐标一字不差** ✓**】** ✓。
#   ⇒ 我第一版直接数行数 ✓ ⇒ **报"有 2 个竖直滚动条"** ✗✓ ——
#   **而那两个的 `bounds` 完全相同** ✓（`723,0 15x869` ×2 ✓）；
#   ⇒ **那是"同一个东西被数了两次"** ✗，**不是"页面分区域"** ✓。
#   ⚠️ **而假红的代价很实在** ✗：**它会教人忽略这条判据** ✓。
seen = set()
vis_v, vis_h = [], []
for l, (x, y, w, h) in zip(lines, rows):
    if 'invisible' in l:
        continue
    box = (x, y, w, h)
    if box in seen:
        continue
    seen.add(box)
    if int(h) > int(w):
        vis_v.append(box)
    else:
        vis_h.append(box)

print(f"   转储里 {len(lines)} 条记录 ／ 去重后可见 {len(vis_v) + len(vis_h)} 条"
      f"（竖直 {len(vis_v)} ✓、水平 {len(vis_h)} ✓）")
for x, y, w, h in vis_v:
    print(f"   竖直可见：bounds={x},{y} {w}x{h}")

if len(vis_v) != 1:
    print(f"❌ 可见的【竖直】滚动条有 {len(vis_v)} 个 ✗ —— 判据是【恰好一个】✓")
    print("   ⚠️ 多于一个 ⇒ 页面又【分区域】了 ✗ —— 那正是用户报的那个症状 ✓")
    print("   ⚠️ 一个都没有 ⇒ 页面【滚不动】✗ —— 那是另一个症状 ✓")
    sys.exit(1)
if vis_h:
    print(f"⚠️  另有 {len(vis_h)} 条【可见的水平】滚动条 ✗ —— 竖直对了，但横向多了一条 ✓")

print("✅ 可见的竖直滚动条恰好一个 ⇒ **整页一个滚动** ✓")
PY

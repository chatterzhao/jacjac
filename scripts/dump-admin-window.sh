#!/usr/bin/env bash
# 把【Server服务端窗口】的布局 dump 出来（PNG + 每个组件的 bounds）。
#
# ★ 为什么要有它：`AdminWindow` 那一程走到最后卡在"没有判据"上 ——
#   剩下的活是【UI 区域重组】（把一串线性语句重组成具名区域），那不是搬家，
#   所以"编译过"不够。而管理窗口要起一个 daemon 才看得到。
#   ⇒ 这个脚本用【隔离的 home + 空闲端口】把它单独跑起来，dump 完就清掉，
#      **不碰生产那个 daemon**（`~/.aircontrol`）。
#
# 判据怎么用：重构前后各跑一次，比两张 PNG 和两份 bounds。
#   一样 ⇒ 界面一个字没变；不一样 ⇒ 去看是哪儿变了。
#
# 用法：
#   bash scripts/dump-admin-window.sh [输出目录，默认 /tmp/ac-admin-dump]
set -uo pipefail

OUT="${1:-/tmp/ac-admin-dump}"
mkdir -p "$OUT"
HOME_DIR="$(mktemp -d /tmp/ac-admin-home.XXXXXX)"
PNG="$OUT/window-$(date +%H%M%S).png"

# 找一个空闲端口（别撞生产那个 8081）
PORT=$(( 19000 + RANDOM % 900 ))

# ⚠️ installDist 生成的启动脚本要 JAVA_HOME（实测：不设就报 "Unable to locate a Java Runtime"）
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
[ -d "$JAVA_HOME" ] || { echo "❌ JAVA_HOME 不存在：$JAVA_HOME"; exit 2; }

BIN="daemon/build/install/daemon/bin/daemon"
if [ ! -x "$BIN" ]; then
    echo "❌ 没有 $BIN —— 先跑 ./gradlew :daemon:installDist"
    exit 2
fi

echo "── 隔离 home：$HOME_DIR"
echo "── 端口：${PORT}（生产那个是 8081，不碰）"
echo "── 转储到：$PNG"

AIRCONTROL_DIAG_LAYOUT="$PNG" "$BIN" admin --home "$HOME_DIR" --ws-port "$PORT" \
    > "$OUT/stdout.log" 2>&1 &
PID=$!

# 等 PNG 出现（LayoutDump 在窗口创建后 + refresh 之后各 dump 一次）
for i in $(seq 1 60); do
    [ -s "$PNG" ] && break
    kill -0 "$PID" 2>/dev/null || break
    sleep 0.5
done
sleep 1                      # 让它把 refresh 那次也 dump 完

# ★ 清干净：先礼后兵。**只杀这一棵进程树**（PID 是我们起的那个）
pkill -P "$PID" 2>/dev/null || true
kill "$PID" 2>/dev/null || true
sleep 1
kill -9 "$PID" 2>/dev/null || true
rm -rf "$HOME_DIR"

echo
if [ -s "$PNG" ]; then
    echo "✅ 拿到了：${PNG}（$(wc -c < "$PNG" | tr -d ' ') 字节）"
    echo "── 每个组件的 bounds（LayoutDump 同时打的，'图'和'数'互相印证）："
    grep -aE '^\s*(\[|bounds|pref|min|max)' "$OUT/stdout.log" 2>/dev/null | head -40 | sed 's/^/   /'
    [ -s "$OUT/stdout.log" ] && { echo "── stdout 尾部："; tail -12 "$OUT/stdout.log" | sed 's/^/   /'; }
else
    echo "❌ 没拿到 PNG。stdout 尾部："
    tail -20 "$OUT/stdout.log" 2>/dev/null | sed 's/^/   /'
    exit 1
fi

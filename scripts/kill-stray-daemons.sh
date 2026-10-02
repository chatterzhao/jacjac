#!/usr/bin/env bash
# ⚠️ **把跑飞的 Server服务端收掉** ✓（2026-10-02 加 ✓）
#
# ## 为什么会有这个脚本 ✗✓
#
# 用户 2026-10-02 说了一句「**看看是否有 aircontrol 进程泄露，感觉电脑烫得很**」✓。
# 当时逮到 **2 个** ✓；**同一天我自己又留了 2 个** ✗✓（各 24.8% CPU ✓）——
# **⇒ 说明"下次记得关"是靠不住的** ✗，得有个一条命令能收的东西 ✓。
#
# ## 典型的样子 ✓
#
# ```
#   PID  %CPU  COMMAND
# 75505  24.8  java -Dapple.awt.UI… --ws-port 8080 --session aircontrol --apk …apk
# 76720  24.8  java -Dapple.awt.UI… --home /tmp/shot3 --ws-port 18099
# ```
#
# **特征**：`-Dapple.awt.UI…` 开头的那个 java ✓（**那是 Server服务端的界面进程** ✓），
# 而**它爹多半已经死了** ✗（脚本 `trap cleanup EXIT` 杀掉的是 gradle ✓，
# **java 是 gradle 的子进程 ⇒ 变孤儿 ✓ 继续跑 ✓**）。
#
# ## 用法 ✓
#
# ```bash
# bash scripts/kill-stray-daemons.sh              # 先看一眼，不动手
# bash scripts/kill-stray-daemons.sh --kill       # 真收掉
# ```
#
# ⚠️ **它不会碰** ✗：`gradle` 自己的常驻 daemon ✓（那是正常的 ✓、0% CPU ✓）、
# 用户 tmux 里的会话 ✓、以及**任何不带 aircontrol 字样的 java** ✓。
set -uo pipefail

DO_KILL=0
[ "${1:-}" = "--kill" ] && DO_KILL=1

echo "════════════════════════════════════════════════"
if [ "$DO_KILL" = "1" ]; then
    echo "  收掉跑飞的 Server服务端（--kill ✓）"
else
    echo "  看一眼有没有跑飞的 Server服务端（**不改动** ✓）"
fi
echo "════════════════════════════════════════════════"
echo

# ⚠️ 判据要**同时**满足两条 ✓，免得误杀 ✓：
#   ① 命令里有 `-Dapple.awt.UI`（Server服务端的界面进程 ✓）
#   ② 命令里有 aircontrol / daemon 字样 ✓（**不是随便哪个 Java 界面程序** ✓）
FOUND=0
while read -r pid cpu etime cmd; do
    [ -z "${pid:-}" ] && continue
    case "$cmd" in
        *aircontrol*|*AirControl*|*dev.aircontrol*|*daemon/build/install*|*":daemon:run"*)
            FOUND=$((FOUND + 1))
            echo "  ── pid $pid ──"
            echo "     CPU   $cpu%"
            echo "     已跑  $etime"
            # 端口是最好认的 ✓ 单独拎出来 ✓
            echo "$cmd" | grep -aoE '\-\-ws-port [0-9]+' | head -1 | sed 's/^/     /'
            echo "$cmd" | grep -aoE '\-\-home [^ ]+' | head -1 | sed 's/^/     /'
            echo "$cmd" | grep -aoE '\-\-session [^ ]+' | head -1 | sed 's/^/     /'
            if [ "$DO_KILL" = "1" ]; then
                kill "$pid" 2>/dev/null
                sleep 1
                if ps -p "$pid" >/dev/null 2>&1; then
                    kill -9 "$pid" 2>/dev/null
                    echo "     → SIGKILL（SIGTERM 没走 ✓）"
                else
                    echo "     → 已退出 ✓"
                fi
            fi
            echo
            ;;
    esac
done < <(ps -Ao pid=,%cpu=,etime=,command= 2>/dev/null | grep -a -- "-Dapple.awt.UI")

if [ "$FOUND" = "0" ]; then
    echo "  ✅ 没有跑飞的 Server服务端 ✓"
else
    echo "  ────────────────────────────────────────────"
    if [ "$DO_KILL" = "1" ]; then
        echo "  收掉 $FOUND 个 ✓ —— 再跑一次复查 ✓"
        echo "     bash scripts/kill-stray-daemons.sh"
    else
        echo "  发现 $FOUND 个 ⚠️ —— 要收掉就加 --kill ✓："
        echo "     bash scripts/kill-stray-daemons.sh --kill"
    fi
fi
echo

# ⚠️ 顺手看一眼端口 ✓ —— 卡着的端口比进程更烦 ✓
echo "  ── 这几个端口还占着吗 ✓ ──"
BUSY=0
for p in 8080 18088 18095 18099 18080; do
    who=$(lsof -nP -iTCP:"$p" -sTCP:LISTEN 2>/dev/null | awk 'NR==2 {print $1" (pid "$2")"}')
    if [ -n "$who" ]; then
        echo "     $p  $who"
        BUSY=$((BUSY + 1))
    fi
done
[ "$BUSY" = "0" ] && echo "     ✅ 全空着 ✓"
echo "════════════════════════════════════════════════"

#!/usr/bin/env bash
# **不许有"裸的"对话框** ✗✓（2026-10-03 加 ✓✓ —— 用户点名四次 ✓）
#
# ## 为什么要有这条守卫 ✗
#
# 用户原话（连着说了四次 ✓）：
#
# > 没有合适的时候用 computer use 看屏幕。不知道出了哪些问题。
# > 比如**弹窗需要点击不知道**，或者**不该弹窗就弹窗了**等。
# >
# > 测试弹窗，点同意，拒绝，或者**不点等超时**什么的。特别后者，
# > 测试达到目的要进行正确处理，比如**结束进程，不能就一直挂着**。
# > 比如**新建会话失败弹窗**的测试，达到目的就要合理结束，**不然就卡着了**。
#
# ## 实测到的后果（截图拍过 ✓）
#
# 跑测试时屏幕上真开着一个框 ✓（`shots-raw/now2.png` ✓）：
# ```
# ┌─ 新建会话 ─────────────────────────────┐
# │  ⚠️ 没能建出新会话 ✗                     │
# │  （tmux 不可用，或者 `new-session` 失败了 ✓）│
# │                            [ 确定 ]      │
# └────────────────────────────────────────┘
# ```
# 菜单栏是 `GradleWorkerMain` ✓ ⇒ 测试弹的 ✓。
# 而 `JOptionPane.showMessageDialog` 是**模态**的 ✗ ⇒ **阻塞 EDT** ✗ ⇒
# 那个测试 JVM **永不退出** ✗✓ —— 实测挂了 **30 分 36 秒** ✓，
# 而且**一直占着屏幕上那个框** ✗。
#
# ## 正解：一个闸 ✓（不是一处一处堵 ✗）
#
# `daemon/src/main/kotlin/dev/aircontrol/daemon/desktop/Dialogs.kt` ✓ ——
# 所有弹框都走它 ✓，它在测试模式下只打日志 ✓。
# ⇒ **这条守卫钉的就是**：**别再出现裸的** ✗✓
#（本仓那条：「同一个问题只能有一份判据 ✗；两份实现必然漂 ✓」✓）。
#
# ## 判据
#
# 扫描 `daemon/src/main/kotlin/` 下的 `*.kt` ✓（`Dialogs.kt` 自己除外 ✓），
# 出现 `JOptionPane.showMessageDialog(` 或 `JOptionPane.showConfirmDialog(` ⇒ **红** ✓。
#
# ⚠️ 自证（这条守卫自己也要能被验 ✓）：临时种一个裸的 ⇒ 必须红 ✓；
#    删掉 ⇒ 必须绿 ✓。见 `scripts/test-check-no-raw-dialogs.sh`（如果有 ✓）。
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/daemon/src/main/kotlin"

if [ ! -d "$SRC" ]; then
    echo "❌ 找不到 $SRC —— 这条守卫【没核成】✗（不是'干净'✓）" >&2
    exit 1
fi

# ⚠️ `Dialogs.kt` 自己【要】调那两个 API ✓ —— 它就是那道闸 ✓。
HITS="$(grep -rn --include=*.kt \
    -e 'JOptionPane\.showMessageDialog(' \
    -e 'JOptionPane\.showConfirmDialog(' \
    "$SRC" 2>/dev/null | grep -v '/desktop/Dialogs\.kt:' || true)"

if [ -n "$HITS" ]; then
    echo "❌ 有【裸的】对话框 ✗ —— 它们会弹到用户屏幕上，而且模态会卡住测试 ✓："
    printf '%s\n' "$HITS" | sed 's/^/     /'
    echo
    echo "   ⇒ 正解：改走那道闸 ✓ —— daemon/src/main/kotlin/dev/aircontrol/daemon/desktop/Dialogs.kt"
    echo "     · Dialogs.message(parent, 文案, 标题)   ← 替 JOptionPane.showMessageDialog(...)"
    echo "     · Dialogs.confirm(parent, 文案, 标题)   ← 替 JOptionPane.showConfirmDialog(...)"
    echo "   （测试模式下它只打日志 ✓ ⇒ 不阻塞 EDT ✓ ⇒ worker 收得掉 ✓）"
    exit 1
fi

echo "✅ 没有裸的对话框 ✓（全走 Dialogs 那道闸 ✓）"

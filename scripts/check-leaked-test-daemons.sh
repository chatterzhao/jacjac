#!/usr/bin/env bash
# **跑完测试有没有留下"跑飞的 Server服务端"** ✓（2026-10-03 加 ✓，用户点名两次 ✓）
#
# ## 判据只有一份 ✓✓（这是本笔最重要的决定 ✓）
#
# ⚠️⚠️ 这个脚本**不自己判** ✗ —— 它**直接调用** `scripts/kill-stray-daemons.sh`（**dry-run** ✓）
#   并断言它"**没发现跑飞的**" ✓。
#
# ## 为什么（我在这儿栽了三轮 ✗✓，值得记下来）
#
# 第一版：`grep MainKt`（太宽）⇒ 把 **Gradle 测试 worker** 报成泄露 ✗；
# 第二版：加 `java\.exe` 卡一道 ⇒ 对着一个**故意种的**泄露验，红了 ✓；
# 但对着"跑完全量"的现场 ⇒ **守卫绿、而清理工具随后收掉 3 个** ✗✓ ——
# 两边**判据不同**：守卫认"home 落在测试目录" ✓，工具认"**跑飞的** Server服务端"（更宽 ✓）。
# ⇒ 教训：**同一个问题只能有一份判据** ✗✓ —— 两份实现必然漂 ✓（本仓在别处也栽过同样的形状 ✓）。
#
# ## 为什么 dry-run 就够 ✓
#
# `kill-stray-daemons.sh` **不动手**的时候也会**数**给你看 ✓（"发现 N 个"／"✅ 没有跑飞的" ✓）
# ⇒ 守卫只看那个结论 ✓，**绝不自己杀** ✗（守卫的职责是"报警" ✓，不是"动手" ✓）。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

OUT="$(bash scripts/kill-stray-daemons.sh 2>&1 || true)"
if printf '%s' "$OUT" | grep -q "发现 "; then
    echo "❌ 跑完测试留下了**跑飞的 Server服务端** ✗（它们会一直吃内存和 CPU ✓）：" >&2
    printf '%s\n' "$OUT" | sed 's/^/    /' >&2
    echo "   ⇒ 清理：scripts/kill-stray-daemons.sh --kill ✓" >&2
    echo "   ⇒ 若是测试留下的：那是**测试收尾漏了**（`cleanupMuxSessions` 已挂收尾 ✓，可能没盖全 ✓）" >&2
    exit 1
fi
echo "✅ 没有跑飞的 Server服务端 ✓（判据与 scripts/kill-stray-daemons.sh **同一份** ✓）"
exit 0

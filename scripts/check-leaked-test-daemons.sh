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

# ⚠️⚠️ **判不出来就报红** ✗✓（2026-10-03 修 ✓✓）—— 这是本笔最要紧的一条 ✓。
#
# ## 为什么 ✗（**这条守卫自己出过事** ✓✓）
#
# 2026-10-03 实测 ✓：底下的工具筛进程用的是命令行里的 `-Dapple.awt.UI` ✗ ——
# 而那是【代码里 System.setProperty 设的】✓，**根本不在命令行上** ✗✓ ⇒
# **一道真进程都匹配不到** ✓；唯一命中的是【工具自己那次调用】✗ ⇒
# 变量未绑定 ⇒ 它 stderr 里吐一串 unbound variable ✓、
# **然后照样打印「✅ 没有跑飞的 Server服务端」** ✗✓。
#
# ⇒ 而这一层只认「发现 」这三个字 ✓ ⇒ **它把那次失败当成了干净** ✗✓ ⇒
# **门禁 28/28 全绿，而用户点名两次的那条泄露一个都没拦住** ✓✓。
#
# ⇒ 所以：**工具只要报错、或者没给出结论 ⇒ 一律红** ✗✓。
#   「没核成」和「没问题」必须分开 ✓ —— 本仓那条文化的直接落地 ✓。
if printf '%s' "$OUT" | grep -qaE "unbound variable|command not found|syntax error"; then
    echo "❌ 泄露检测【没跑成】✗ —— 这不是干净 ✓（判据本身坏了 ⇒ 一律当红 ✗）" >&2
    printf '%s\n' "$OUT" | sed 's/^/    /' >&2
    echo "   ⇒ 先修 scripts/kill-stray-daemons.sh 的判据 ✓，别把它当绿灯放过 ✗" >&2
    exit 1
fi
if ! printf '%s' "$OUT" | grep -qaE "没有跑飞的|发现 "; then
    echo "❌ 泄露检测【没给出结论】✗ —— 这不是干净 ✓（把没核成当没问题，是本仓最怕那类 ✗）" >&2
    printf '%s\n' "$OUT" | sed 's/^/    /' >&2
    exit 1
fi
if printf '%s' "$OUT" | grep -q "发现 "; then
    echo "❌ 跑完测试留下了**跑飞的 Server服务端** ✗（它们会一直吃内存和 CPU ✓）：" >&2
    printf '%s\n' "$OUT" | sed 's/^/    /' >&2
    echo "   ⇒ 清理：scripts/kill-stray-daemons.sh --kill ✓" >&2
    echo "   ⇒ 若是测试留下的：那是**测试收尾漏了**（`cleanupMuxSessions` 已挂收尾 ✓，可能没盖全 ✓）" >&2
    exit 1
fi
echo "✅ 没有跑飞的 Server服务端 ✓（判据与 scripts/kill-stray-daemons.sh **同一份** ✓）"
exit 0

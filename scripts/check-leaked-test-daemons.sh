#!/usr/bin/env bash
# **测试起的 AirControl 进程有没有跑完还不收** ✓（2026-10-03 加 ✓，用户点名两次 ✓）
#
# ## 为什么要有它 ✗✓（实测现场 ✓）
#
# 用户原话的意思：「**怎么回事，怎么会重复启动那么多服务端，进程泄露了**」✓。
# 实测（2026-10-03 ✓）：跑一次全量 `:daemon:test`，留下 **3 个 `admin` 窗口** ✗ ——
# 各自的 home 是测试临时目录（`…/daemon/build/test-instance-home` ／
# `…/aircontrol-askfile…` ／ `…/aircontrol-askttl…` ✓）⇒ **测试 JVM 结束了，那些窗口照样活着** ✓✓
# （每个吃 ~190 MB ＋ **483~634 CPU-秒** ✗ —— 这台机器只有 4 个逻辑核 ✓，攒几个就"什么都慢" ✓）。
#
# ## 判据（就一条 ✓）
#
# **凡是"我们的进程 ＋ home 落在测试目录里"的，一个都不许留** ✓✓。
# ⚠️⚠️⚠️ **第一道必须先卡"这一行是 `java.exe`"** ✗✓（2026-10-03 **踩了两次** ✓）：
#    枚举格式是 `pid|ppid|名字|命令行` ✓。不加这道 ⇒ **凡命令行里"引用"了这些字符串的进程都会中招** ✗✓
#    —— 实测：守卫把**它自己那次调用**（node ＋ powershell，命令行里带着 `check-leaked-test-daemons`
#    和 `MainKt (admin|service)` 这些字面量 ✓）当成了"测试起的 AirControl 进程"报了 2 个 ✗✗，
#    而**真正的泄露（两个 `admin` 窗口）它一个都没看见** ✓✓。⇒ 判据是 **`|<java.exe>|`** ✓。
# ⚠️⚠️ **只认 `MainKt admin` / `MainKt service`** ✗✓（2026-10-03 收紧 ✓，实测误报过 ✓）：
#    裸的 `MainKt` **不够** ✗ —— Gradle 的**测试 worker** 命令行里也带这串（classpath/系统属性 ✓），
#    于是它被当成"测试起的窗口"报了 4 个 ✗✓。worker **不是**我们的窗口 ✓，不该算 ✓。
# ⚠️ 只认**我们自己的**（AirControl 的 `MainKt` ✓）＋ **测试目录的 home** ✓ ——
#    **绝不误伤**：用户自己那份服务端（home 是 `~/.aircontrol` ✓）不算 ✓；
#    别人的程序更不算 ✓（本仓那条"认错了会杀错人" ✓）。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

found=()
while IFS= read -r line; do
    [ -n "$line" ] || continue
    found+=("$line")
done < <(
    powershell -NoProfile -NonInteractive -File scripts/list-processes.ps1 2>/dev/null \
      | grep -aE '\|[^|]*java\.exe\|' \
      | grep -aE 'MainKt (admin|service) ' \
      | grep -aE 'test-instance-home|aircontrol-ask|/tmp/|\\Temp\\|%TEMP%' \
      | grep -av 'gradle-worker' || true
)

if [ "${#found[@]}" = 0 ]; then
    echo "✅ 没有"跑完还不收"的测试进程 ✓（我们的进程里，home 落在测试目录的一个都没有 ✓）"
    exit 0
fi
echo "❌ 有 ${#found[@]} 个测试起的 AirControl 进程**没被收掉** ✗（它们会一直吃内存和 CPU ✓）：" >&2
printf '    %s\n' "${found[@]}" >&2
echo "   ⇒ 这是**测试收尾漏了**（不是用户的服务端 ✓）。清理：scripts/kill-stray-daemons.sh --kill ✓" >&2
exit 1

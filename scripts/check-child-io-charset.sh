#!/bin/bash
# 子进程的读/写**必须显式指定字符集** ✓✓（2026-09-25 加，第 16 条守卫）。
#
# 为什么要有它 ✓（真事 ✓）：`process.inputStream.bufferedReader()` **不带字符集**时，
# 走的是 **JVM 的平台默认**（跟着 locale 走 ✗）—— `LC_ALL=C` 下是 US-ASCII ✗，
# 中文 Windows 上是 GBK ✗ —— 于是**中文输出会被写成 `?` / 读成乱码** ✗✓。
# 实测 ✓：一条 E2E 在 `LC_ALL=C` 下稳定红（`expected: <读一下 README> but was: <??? README>` ✓），
# 外面不设 LC_ALL 就绿 ✓ —— 一开始还以为是产品坏了 ✗，其实是**编码没写死** ✓。
#
# 用户提过的"Windows 乱码"就是这一类 ✓ —— 这一条把它钉在**代码层**上防住 ✓：
# 凡是 `bufferedReader()` / `bufferedWriter()` / `InputStreamReader` / `OutputStreamWriter`
# 出现在**读写子进程**的地方，都必须带字符集 ✓（默认一律 UTF-8 ✓）。
set -u
cd "$(dirname "$0")/.."
bad=0
while IFS= read -r f; do
    case "$f" in */build/*) continue ;; esac
    # 只查"明显是子进程 IO"的行 ✓（进程对象的流 ✓）
    hits=$(grep -nE 'process\.(input|output|error)Stream\.(bufferedReader|bufferedWriter)\(\)' "$f" || true)
    if [ -n "$hits" ]; then
        echo "  ❌ $f 里子进程的流没指定字符集（会跟 locale 走 → 中文乱码）："
        echo "$hits" | sed 's/^/       /'
        bad=1
    fi
done < <(find daemon/src client/src app -name '*.kt' -not -path '*/build/*' 2>/dev/null)
if [ "$bad" -ne 0 ]; then
    echo "  改成 bufferedReader(Charsets.UTF_8) / bufferedWriter(Charsets.UTF_8) ✓（见 AgentProcess.kt）。"
    exit 1
fi
echo "  ✅ 子进程的流都显式指定了字符集"

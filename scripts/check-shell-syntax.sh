#!/usr/bin/env bash
#
# 守卫：**每个 shell 脚本都得能解析**（`bash -n`）。
#
# 为什么补这一条（2026-09-23，实测 ✗）：
# 我在解一次合并冲突时，**把冲突标记留在了 `release.sh` 里** ✗ —— 而当时的 10 项守卫
# **全部通过** ✓✓（它们跑的是 app/daemon 测试、协议镜像、扫描器、roadmap 结构…，
# **没有人检查脚本本身的语法** ✗）。也就是说：一个**连解析都过不去**的发布脚本
# 可以一路绿灯 ✗，直到你真的去发版才发现 ✓。
#
# 这条守卫就是补这个空档：`scripts/*.sh` 每一个都过一遍 `bash -n` ✓。
# 有个坑：本机 bash 是 **3.2**（macOS 自带）✗ —— 那正是发布脚本要兼容的版本 ✓，
# 所以用 `bash -n`（系统 bash）而不是 `zsh -n` 之类的 ✓。
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"

fail=0
count=0
for f in scripts/*.sh; do
    count=$((count + 1))
    if ! err="$(bash -n "$f" 2>&1)"; then
        echo "❌ $f 语法不过："
        printf '%s\n' "$err" | sed 's/^/     /'
        fail=1
    fi
done

# 顺带把"合并冲突标记"也扫一遍 —— 它是**最容易被留下来的**那种脏东西 ✗
#（实测：解冲突时留下过一次，而所有测试都照常通过 ✓）。
markers=0
for f in scripts/*.sh; do
    if grep -qE '^(<<<<<<< |=======$|>>>>>>> )' "$f" 2>/dev/null; then
        echo "❌ $f 里还有合并冲突标记（<<<<<<< / ======= / >>>>>>>）"
        markers=1
    fi
done
[ "$markers" = 0 ] || fail=1

if [ "$fail" = 1 ]; then
    echo "❌ 有脚本解析不过或带着冲突标记 —— 别往下走（这种东西发不了版）"
    exit 1
fi
echo "✅ 扫了 ${count} 个 shell 脚本：语法都过、没有冲突标记"

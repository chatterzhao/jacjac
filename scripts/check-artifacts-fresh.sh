#!/usr/bin/env bash
#
# 检查**交付物是不是最新的**：产物在，就必须比它依赖的源码**新**。
#
# ## 为什么要有这个检查 ✗✓（2026-09-30 我自己撞的）
#
# 我先改了**共享层的字符串**（UI 文案里的 markdown 星号 ✓），
# 而 `build/release-jpackage/*.dmg` 和 `build/release-ios/*.xcarchive`
# 是**改之前**打的 ✗ ⇒ **交付的东西和代码对不上** ✓。
#
# 实测证据 ✓：旧 dmg 是 **06:47** ✓，那次改动是 **06:54** ✓ —— 确实是旧的 ✓。
#
# 我当时是"自己想起来"才发现 ✗ —— 而**靠人记得的事迟早会忘** ✓
# ⇒ 按本仓的规矩：**每条规矩都要有守卫** ✓。
#
# ## 判据
#
# 产物 mtime **早于**它所依赖源码的最后一次提交时间 ⇒ ❌。
#
# ⚠️ 比的是**源码目录**（`app/ daemon/ client/ core/ term/` ✓），**不是整个仓库** ✗✓ ——
#    否则改一行 docs 就会让产物"过期" ✓，那这个守卫很快就会被人忽略掉 ✗。
#
# ⚠️ **没有产物就跳过** ✓（干净 clone / CI 上本来就没有 ✓），
#    但**必须把跳过理由打出来** ✓（本仓那条"真机探针都有跳过说明"是同一个道理 ✓）。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

fail=0
checked=0

# 它依赖的源码最后一次改动是什么时候（Unix 秒 ✓）
src_ts="$(git log -1 --format=%ct -- app daemon client core term 2>/dev/null || echo 0)"
if [ "${src_ts:-0}" = "0" ]; then
    echo "  ⏭  跳过：拿不到源码的提交时间（可能不是 git 仓库 ✓）"
    exit 0
fi
src_human="$(date -r "$src_ts" '+%m-%d %H:%M' 2>/dev/null || echo '?')"

shopt -s nullglob
for pattern in "build/release-jpackage/*.dmg" "build/release-ios/*.xcarchive" "build/release/*.dmg"; do
    for f in $pattern; do
        [ -e "$f" ] || continue
        checked=$((checked + 1))
        art_ts="$(stat -f %m "$f" 2>/dev/null || stat -c %Y "$f" 2>/dev/null || echo 0)"
        if [ "${art_ts:-0}" -lt "$src_ts" ]; then
            echo "  ❌ $f 比源码旧 —— 产物过期，请重打"
            echo "       产物：$(date -r "$art_ts" '+%m-%d %H:%M' 2>/dev/null || echo '?')"
            echo "       源码：${src_human}（最后一次改动）"
            echo "       重打：scripts/pack-daemon-jpackage.sh <版本> --type dmg"
            echo "             （iOS）xcodebuild … -configuration Release archive"
            fail=1
        fi
    done
done

if [ "$checked" = "0" ]; then
    echo "  ⏭  跳过：本机没有交付物（干净 clone / CI 上本来就没有 ✓）"
    echo "       判据本身没问题 —— 有产物时它会比 mtime；"
    echo "       要验它，先打一个 dmg 再跑本脚本 ✓"
    exit 0
fi

if [ "$fail" = "0" ]; then
    echo "  ✅ ${checked} 个交付物都不比源码旧（源码最后改动 ${src_human}）"
fi
exit "$fail"

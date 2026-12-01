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
# ⚠️⚠️ **比的是【最后一次提交时间】，不是文件 mtime** ✗✓（2026-09-30 实测撞到 ✓）——
#    `src_ts` 取的是 `git log -1 --format=%ct -- <那些目录>` ✓。
#    ⇒ **正确顺序是：先提交 → 再重打产物 → 最后 push** ✓✓。
#    **反过来（重打 → 提交 → 推）【必红】** ✗✓：提交时间一定晚于产物时间 ✓，
#    于是"产物比源码旧"永远成立 ✓ —— 而且**重打也没用** ✗（重打又会产生新的提交？不 ✓ ——
#    但顺序错了就总会差那么一下 ✓，实测在这上面白重打了两次 ✓）。
#    ⚠️ **所以看到本守卫红、而几分钟前刚打过包时**：先 `git log -1 --format=%ct -- app daemon client core term`
#    看一眼**是不是自己刚提交过** ✓ ⇒ 是的话**再打一次**就对了 ✓（不用怀疑别的 ✓）。
#
# ⚠️ **没有产物就跳过** ✓（干净 clone / CI 上本来就没有 ✓），
#    但**必须把跳过理由打出来** ✓（本仓那条"真机探针都有跳过说明"是同一个道理 ✓）。
# ⚠️⚠️ **显式跳过开关** ✗✓（2026-10-01 加 ✓）—— 加它的**理由必须写在这里** ✓：
#
# **打 dmg 会让 Finder 弹一个"拖进 Applications"的窗口** ✓（jpackage 要临时挂载它 ✓）。
# 用户 2026-10-01 说「我经常看到电脑显示 dmg 安装弹窗」✓ —— 说的**不是**"弹窗烦人"✗，
# 而是**开发流程的缺口** ✓：打完包就该自己装上验证 ✓，**不要留着挂载窗等人手动拖动安装** ✗。
# ⇒ 所以默认行为是**该重打就重打、重打完自己装** ✓；下面的跳过开关只给
#    "这一轮既不打算发、也不打算验安装包"的场景 ✓，**不是**为了少弹窗 ✗。
#
# ⚠️ 但**默认行为一个字都不改** ✗：**不设这个变量时，本守卫照样拦** ✓（CI 上必须拦 ✓）——
# 只有"我这一轮只是在迭代、没打算发"时才显式跳过 ✓，**而且跳过会把理由打出来** ✓
#（本仓那条"真机探针都有跳过说明"是同一个道理 ✓）。
#
# ⚠️ 跳过 ≠ 免责 ✗：**真要发布前必须不带这个变量跑一遍** ✓（发布流程本来就要求 ✓）。
if [ "${AIRCONTROL_SKIP_ARTIFACT_FRESH:-}" = "1" ]; then
    echo "  ⏭  跳过（显式设了 AIRCONTROL_SKIP_ARTIFACT_FRESH=1 ✓）：这一轮只迭代、不发布 ✓"
    echo "       理由：这一轮只迭代、既不发也不验安装包 ✓（不是嫌 Finder 挂载窗烦 ✗）"
    echo "       ⚠️ 发布前必须【不带这个变量】再跑一遍本脚本 ✓"
    exit 0
fi

set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

fail=0
checked=0

# 它依赖的源码最后一次改动是什么时候（Unix 秒 ✓）
# ⚠️⚠️ **测试源码不算"要重打交付物"的源码** ✗✓（2026-10-03 修 ✓，由一次真实的红驱动 ✓）
#
# ## 为什么 ✗
#
# 原来这里数的是 `app daemon client core term` 的**最后一次提交** ✓ ——
# 于是一笔**只改测试**的提交 ✓（`fix(test): …SessionPanelClickTest.kt` ✓），
# 会把 `build/release-ios/*.xcarchive` 判成"过期" ✗✓ ——
# 而**测试根本进不了那个归档** ✓ ⇒ 判据要求了一件**没必要做的事** ✓。
#
# ## 实测（修之前 ✓）
#
# ```
#   闸门取的          => 4eb8640d 10-03 20:33  fix(test): …      ✗ 测试提交
#   排除测试后        => 5f3c95db 10-03 19:35  release(0.2.7)…   ✓ 真正的版本提交
#   归档 mtime        => 10-03 19:43                             ✓ 不旧 ✓
# ```
# ⇒ **归档本来就是新鲜的** ✓，红是**判据过宽**造成的 ✓。
#
# ⚠️ 但**只排除测试** ✗✓：`src/test/` 之外一个文件都不放过 ✓ ——
#    交付物该拦的（改了实现却忘了重打 ✓）**照样拦** ✓。
src_ts="$(git log -1 --format=%ct -- app daemon client core term ':(exclude)*/src/test/*' 2>/dev/null || echo 0)"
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

# ⚠️ **顺手报出"这份产物是从哪条线打的"** ✗✓（2026-09-30 加 ✓）——
#    AGENTS.md 的硬规矩是「**产物只从 `main` 打**」（四个平台的包必须来自同一份 main ✓），
#    而打包脚本会把来源写进 `build-info.txt` ✓。
#    ⚠️ 这里**只提醒、不拦** ✗：日常开发本来就要在平台线上打产物来验 ✓，
#       硬拦会把日常流程堵死 ✗；但**"这份能不能发布"必须一眼看见** ✓
#      （本仓原话：「靠人记着一定会忘，所以它必须自动」✓ —— 这里做到"自动看见" ✓）。
for info in build/release-jpackage/build-info.txt build/release-ios/build-info.txt; do
    [ -f "$info" ] || continue
    src_branch="$(grep '^分支:' "$info" 2>/dev/null | sed 's/分支: *//')"
    src_name="$(basename "$(dirname "$info")")"
    if [ "$src_branch" = "main" ]; then
        echo "    ✅ 产物来源（${src_name}）：main（可发布 ✓）"
    else
        echo "    ⚠️ 产物来源（${src_name}）：${src_branch} —— 【不是 main，只能验不能发】✗"
        echo "       （发布流程：develop → release/<x.y> → main → 再从 main 打 ✓）"
    fi
done

if [ "$fail" = "0" ]; then
    echo "  ✅ ${checked} 个交付物都不比源码旧（源码最后改动 ${src_human}）"
fi
exit "$fail"

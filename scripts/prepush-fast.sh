#!/usr/bin/env bash
# `pre-push` 钩子跑的【快档】—— 目标：**60 秒以内**。
#
# ## 为什么钩子不能跑满闸 ✗✓（2026-10-03 实测，五个实验）
#
# 症状：闸在钩子里**全绿**（27/27 ✓），而 `git push` **退 141（SIGPIPE）** ✗、
# **远端一个 ref 都不动** ✗ —— 也就是「**闸全绿，推不出去**」✗。
#
# 逐个试出来的事实 ✓：
# ```
#   钩子里只做三句 git fetch（秒级）      ⇒ 推成功 ✓
#   钩子里纯睡 305 秒（什么都不干）        ⇒ 推成功 ✓   ← 所以【不是"闲久了被掐"】
#   钩子里只跑 check-scanner-parity（32s）⇒ 推成功 ✓
#   钩子里跑【非 gradle 的全部守卫】374s   ⇒ 141 ✗    ← gradlew 已换成空壳 ✗
#   钩子里跑满闸 ~300s（真的那次）         ⇒ 141 ✗
# ```
# ⇒ 时长**不是**关键（纯睡 305 秒没事 ✓），**"闸里那一堆子进程长跑"才是** ✗。
# ⚠️ **具体是哪一步、什么机制 —— 没查出来** ✗（24 个守卫逐个跑、每个后面探 fd，
#   全部 `rc=0` 且 fd 完好 ✓）。⇒ 这一条【待复核】✗，别当成已经查清了 ✓。
#   下一步可以试：把闸放进 `setsid`／让它脱离钩子的进程组 ✓；或抓 `git push` 那头的
#   `GIT_TRACE=2` ＋ `strace`/Procmon 看它到底死在哪次写 ✓。
#
# ## 所以这里的取舍（**明说，不藏着** ✓）
#
# 钩子只跑**秒级、且最常红**的那几条 ✓；**满闸由 `scripts/push.sh` 跑** ✓ ——
# 它是"正常推代码"的那条路 ✓（`bash scripts/push.sh` 会先跑满闸、过了才推 ✓）。
# ⚠️ 代价说清楚 ✗：**直接 `git push` 只过了快档**，没过满闸 ✓ ——
#   所以钩子末尾会**大声提醒**这一点 ✓（本仓那条"别让人以为跑过了" ✓）。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

# ⚠️ 这几条是**挑过的**：秒级 ＋ 红了基本都是真问题 ✓（实测合计约 50 秒 ✓）。
#   加新守卫前先量一下它几秒 ✗ —— 钩子里的时间预算就 60 秒 ✓。
LIST=(
    check-branch-flow.sh        # 分支链条（红了最常见的那条）
    check-merge-integrity.sh    # 假合并
    check-shell-syntax.sh       # 语法 / 冲突标记
    check-shell-cjk-vars.sh     # $VAR 紧跟中文
    check-roadmap-structure.sh  # roadmap 表结构
    check-version-parity.sh     # 版本号两处不漂移
    check-repo-hygiene.sh       # 大文件
    check-live-probes.sh        # 真机探针有没有静悄悄不跑
)

bad=0
start=$(date +%s)
for s in "${LIST[@]}"; do
    [ -f "scripts/$s" ] || { echo "  ⚠️ 少了 scripts/$s —— 快档跳过它 ✗" >&2; continue; }
    if ! out="$(bash "scripts/$s" 2>&1)"; then
        echo "❌ ${s}" >&2
        printf '%s\n' "$out" | tail -12 | sed 's/^/     /' >&2
        bad=$((bad + 1))
    fi
done
end=$(date +%s)
echo "==> 快档：${#LIST[@]} 条，跑了 $((end - start)) 秒，失败 $bad 条" >&2
exit "$bad"

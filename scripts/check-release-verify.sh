#!/usr/bin/env bash
#
# 守卫：发布核对脚本**必须把三种结局分开**。
#
# ## 这条守卫守的是一个真实事故（2026-09-23，0.1.57 发布）
#
# 上传日志里 GitHub 7 个附件全是 ✅，而脚本最后那步自核打印 `❌ GitHub 附件 0/7`，
# 还加了一句"别当作成功" —— **把一件已经做成的事判成了失败** ✗。
# 根因：那段核对把「**查不到**」（网络抽风 / 刚传完还没同步）和「**确实不够**」
# 当成了同一件事（`gh … || echo 0`）。
#
# 修法是把核对抽成 `scripts/check-release-assets.sh`，并用**退出码**表达三种结局：
#   0 = 齐了   1 = 确实不够（当失败）   2 = **没核成**（既不能当失败、也不能当成功）
#
# 这个守卫打的就是这三条界线 —— 尤其是**第 2 条**：查询坏掉时必须说"没查到"，
# 绝不能说"附件不全"。用假的 `gh` 来制造"查询失败"，完全确定、不碰网络。
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

CHECK=./scripts/check-release-assets.sh
[ -x "$CHECK" ] || { echo "❌ 找不到 $CHECK"; exit 1; }

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fail=0

# ── ① 查询失败 → 必须 exit 2，且**不能说"附件不全"** ───────────────────
mkdir -p "$TMP/bin"
printf '#!/usr/bin/env bash\nexit 1\n' > "$TMP/bin/gh"
chmod +x "$TMP/bin/gh"
out="$(PATH="$TMP/bin:$PATH" "$CHECK" --version 9.9.9 --want 7 --retries 1 --no-gitee 2>&1)"
rc=$?
if [ "$rc" != "2" ]; then
    echo "❌ 查询失败时应当退出 2（= 没核成），实际 $rc"
    echo "$out"
    fail=1
fi
if printf '%s' "$out" | grep -q "没查到"; then
    echo "  ✅ 查询失败时说清了「没查到」"
else
    echo "❌ 查询失败时没说「没查到」（这正是那次假警报的病根）"
    echo "$out"
    fail=1
fi
# 判据用"有没有 ❌"：查询失败时**一行 ❌ 都不该有** ——
# 原来我 greps "附件不全"，结果被自己那句"这不等于附件不全"误伤 ✗
# （守卫的判据本身也会写错，所以判据要选**语义明确**的那个：❌ = 失败）。
if printf '%s' "$out" | grep -q "❌"; then
    echo "❌ 查询失败时出现了失败标记（❌）—— 这就是把做成的事判成失败"
    printf '%s\n' "$out"
    fail=1
fi

# ── ② 确实不够（查得到但数量不足）→ 必须 exit 1 ─────────────────────────
# 用假 gh 返回一个确定的小数字，不去碰真网络。
printf '#!/usr/bin/env bash\necho 2\n' > "$TMP/bin/gh"
chmod +x "$TMP/bin/gh"
out="$(PATH="$TMP/bin:$PATH" "$CHECK" --version 9.9.9 --want 7 --retries 1 --no-gitee 2>&1)"
rc=$?
if [ "$rc" = "1" ] && printf '%s' "$out" | grep -q "不够"; then
    echo "  ✅ 数量不够时退出 1 并说清「查得到，但不够」"
else
    echo "❌ 数量不够时应当是退出 1 + 「不够」，实际 rc=$rc"
    echo "$out"
    fail=1
fi

# ── ③ 够了 → 必须 exit 0 ────────────────────────────────────────────────
printf '#!/usr/bin/env bash\necho 7\n' > "$TMP/bin/gh"
chmod +x "$TMP/bin/gh"
out="$(PATH="$TMP/bin:$PATH" "$CHECK" --version 9.9.9 --want 7 --retries 1 --no-gitee 2>&1)"
rc=$?
if [ "$rc" = "0" ]; then
    echo "  ✅ 数量够了时退出 0"
else
    echo "❌ 数量够了时应当退出 0，实际 $rc"
    echo "$out"
    fail=1
fi

[ "$fail" = "0" ] || exit 1
echo "  ✅ 三种结局（齐了 / 不够 / 没核成）都分得开"

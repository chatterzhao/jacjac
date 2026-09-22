#!/usr/bin/env bash
#
# 装一个 **pre-push 钩子**：推之前先跑一遍守卫，不过就不让推。
#
# ## 为什么需要它（真实事故）
#
# CI 本来负责"每次 push 都跑守卫"。**CI 停摆之后，这条网就没了** ——
# 守卫变成"靠我自己记得跑"。而我立刻就栽了一次：
# 把 `./scripts/check-all.sh | tail -4` 接到管道上 ✗，退出码变成 `tail` 的，
# 于是**在一个守卫没通过的状态下合并了** ✗。
#
# 这件事的教训不是"下次记得看退出码"（我手册里早写了，还是犯），
# 而是**把这件事从"记得"变成"绕不过"** ✓。
#
# ## 装什么
#
# `.git/hooks/pre-push`：跑 [check-all.sh]，非 0 就挡下这次 push。
# 钩子**不进版本库**（git 的设计），所以要么跑一次这个脚本，要么它一直不生效。
#
#     scripts/install-git-hooks.sh
#
# 想跳过（比如推一个明确知道守卫会红的分支）：`git push --no-verify`。
set -euo pipefail
cd "$(dirname "$0")/.." || exit 2

# ⚠️ 用 `git rev-parse --git-path`，不要写死 `.git/hooks` ——
# 在 **worktree** 里 `.git` 是一个**文件**（gitfile），写死会报"不是仓库根目录" ✗。
HOOKS_DIR="$(git rev-parse --git-path hooks 2>/dev/null)"
[ -n "$HOOKS_DIR" ] && [ -d "$HOOKS_DIR" ] || { echo "❌ 找不到 git 的 hooks 目录" >&2; exit 2; }
HOOK="$HOOKS_DIR/pre-push"

cat > "$HOOK" <<'HOOK_BODY'
#!/usr/bin/env bash
# 由 scripts/install-git-hooks.sh 生成 —— 别手改这里，改那个脚本。
#
# ⚠️ **不要把这行写成管道**（`| tail`）—— 那会把退出码换成 tail 的，
# 于是"守卫没过"这件事就**静默消失**了。这正是装这个钩子的原因。
set -uo pipefail
cd "$(git rev-parse --show-toplevel)" || exit 0

echo "==> pre-push：先跑守卫（CI 停摆期间这是唯一一道网）"
if scripts/check-all.sh; then
    exit 0
fi
echo "" >&2
echo "❌ 守卫没过 —— 这次 push 被挡下。" >&2
echo "   要么修好它，要么明确知道自己在做什么时用：git push --no-verify" >&2
exit 1
HOOK_BODY
chmod +x "$HOOK"
echo "✅ 装好了：$HOOK"
echo "   验证：在 main 工作区里种一个会让守卫红的改动，git push 会被挡下。"

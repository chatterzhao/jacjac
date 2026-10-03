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

# ════════════════════════════════════════════════════════════════════
# ⚠️⚠️ **第二条：`pre-commit` —— 「你确定要提在这条线上吗」** ✗✓
# ════════════════════════════════════════════════════════════════════
#
# ## 为什么加它 ✗（**2026-10-01 ✓，而这是它第三次发生** ✗）
#
# **规矩早就写在 `AGENTS.md` 和手册里** ✓：「**提交前先看自己站在哪条线**」✓ ——
# **而我【同一天踩了三次** ✗✓**】** ✓：
#   ① 在 `line/macos-linux` 上提交，然后 `git push develop` 报「Everything up-to-date」✗
#   ② 又提错一次 ✗
#   ③ **我为这件事写过一节手册之后** ✗，**当天又提在了 `line/macos-linux` 上** ✗✓
#
# ⇒ **结论不是"下次记得"** ✗（**手册里早写了，还是犯** ✓）——
#   **而是【把这件事从"记得"变成"绕不过"** ✓**】** ✓（**和 `pre-push` 同一个道理** ✓）。
#
# ## 判据 ✓
#
# **在 `main` ／ `develop` ／ `release/*` 上提【非合并提交】，就停下来问一句** ✓。
# ⚠️ **合并提交（`Merge …`）放行** ✓ —— **那正是这几条线【该收的东西** ✓**】** ✓。
#
# ⚠️ **它【不判断"这个改动对不对"** ✗】** ✓ —— **它只问"你站在对的线上吗"** ✓。
# **要绕过：`AIRCONTROL_ALLOW_DIRECT_COMMIT=1 git commit …`** ✓（**明说，而不是 `--no-verify` ✗**）——
# **因为 `--no-verify` 会【把所有钩子一起绕掉** ✗，**包括 `pre-push` 那道网** ✗。
PRECOMMIT="$HOOKS_DIR/pre-commit"
cat > "$PRECOMMIT" <<'PRECOMMIT_BODY'
#!/usr/bin/env bash
# 由 scripts/install-git-hooks.sh 生成 —— 别手改这里，改那个脚本。
#
# ⚠️ **它只问一件事**：「你确定要直接提在这条线上吗」✓ —— 不判断改动内容 ✓。
set -uo pipefail

[ "${AIRCONTROL_ALLOW_DIRECT_COMMIT:-0}" = "1" ] && exit 0

branch="$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo '')"
# ⚠️⚠️ **只有这两条线不能直接提** ✗✓（2026-10-03 按文档校正 ✓✓）
#
# 判据只有一处权威 ✓：`CONTRIBUTING.md:187-193` 那张表。
# ```
#   main          没人开发         只收 release/*、hotfix/*   ⇒ ❌ 不能直接提
#   develop       没人直接开发     只接受合入                  ⇒ ❌ 不能直接提
#   line/*        这台机器干活的地儿                            ⇒ ✅ 开发就在这儿
#   release/<x.y> 【冻结期只修 bug】                           ⇒ ✅ 能提（只修 bug）
#   feat/* fix/* diag/*                                        ⇒ ✅ 能提
#   hotfix/<主题>  【线上急修】                                 ⇒ ✅ 能提
# ```
# ⚠️ **这里原来还拦着 `release/*`** ✗✓ —— 而文档明写它「**冻结期只修 bug**」✓
#   ⇒ **"修"本来就是允许的** ✗ ⇒ 那条把**正当的活**也拦了 ✓
#   ⇒ 结果只会逼人天天用 `AIRCONTROL_ALLOW_DIRECT_COMMIT=1` ✓ ⇒ **闸就废了** ✗✓
#   （本仓那条「一条永远红的守卫 = 大家学会忽略它」的同族 ✓）。
case "$branch" in
    main|develop) ;;
    *) exit 0 ;;   # 平台线／release／特性线：都是干活的线 ✓
esac

# ⚠️ **合并提交放行** ✓ —— `git merge` 会走这条路 ✓（`MERGE_HEAD` 存在就是合并 ✓）。
[ -f "$(git rev-parse --git-path MERGE_HEAD 2>/dev/null)" ] && exit 0
[ -f "$(git rev-parse --git-path REBASE_HEAD 2>/dev/null)" ] && exit 0

cat >&2 <<MSG

⚠️  你正站在【${branch}】上，而这是一次【直接提交】✗。

    ⚠️ **这两条线【只收别人合进来的】，没人在这儿直接开发** ✗：

      main        ⟵ 只收 release/* 和 hotfix/*  的合入
      develop     ⟵ 只收 line/*（两条平台线）、feat/*、hotfix/* 的合入

    ✅ **能直接提交的是这些**（照着找你现在该待的那条 ✓）：
      line/macos-linux   这台 Mac 长期干活的线        ← 你现在该切到这儿 ✓
      line/windows       那台 Windows 长期干活的线
      release/<x.y>      发版冻结期【只修 bug】
      feat/<主题>        一件事一条线，用完即删
      fix/<主题>         同上
      hotfix/<主题>      线上急修

    ⇒ 先切到干活那条线：
        git checkout line/macos-linux
    ⇒ 如果你【确实知道自己在做什么】（比如改文档 ✓）：
        AIRCONTROL_ALLOW_DIRECT_COMMIT=1 git commit …

    ⚠️ 别用 --no-verify ✗ —— 那会把 pre-push 那道网【一起绕掉】✗。

    📖 完整规矩（哪条线收什么、发版怎么走）：
       CONTRIBUTING.md §3.1 ／ 速查 AGENTS.md §1

MSG
exit 1
PRECOMMIT_BODY
chmod +x "$PRECOMMIT"
echo "✅ 装好了：$PRECOMMIT"

echo "   验证："
echo "     pre-push   —— 在 main 工作区里种一个会让守卫红的改动，git push 会被挡下。"
echo "     pre-commit —— 在 develop 上直接 git commit 会被挡下；"
echo "                   用 AIRCONTROL_ALLOW_DIRECT_COMMIT=1 才放行。"

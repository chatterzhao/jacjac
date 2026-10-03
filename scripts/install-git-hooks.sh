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

# ⚠️⚠️ **先把 git 灌进来的那套环境变量清掉** ✗✓（2026-10-02 加 ✓，是被真机逮到的 ✓）：
#   `git push` 会在钩子进程里设 `GIT_DIR`（还有 `GIT_INDEX_FILE` 之类 ✓）✓，
#   而它们是**往下继承**的 ✗ ⇒ 闸里那些会开**临时 git 仓库**的测试（daemon / client / app ✓）
#   全都被指到**我们这个仓**上 ✗✓ ⇒ 一并报红 ✓。实测证据（钩子里跑 vs 我自己跑 ✓）：
#     钩子里：❌ daemon … ❌ client … ❌ app … ❌ 分支链条完整   （4 项 ✗）
#     自己跑：✅ 全绿（exit=0 ✓）
#   ⇒ 差别只在"是不是在 push 钩子里跑的" ✓。清掉之后两边一致 ✓✓。
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_OBJECT_DIRECTORY GIT_COMMON_DIR GIT_PREFIX

# ⚠️⚠️ **那个 stdin fd 必须【原样留着】** ✗✓（2026-10-02 更正 ✓ ——
#   这一段原来写着「要 `< /dev/null` 切断 stdin」✗，那是**当时的错判** ✗：
#   `aa63f0d3` 已经把那半句**删掉了** ✓，**而注释没跟着改** ✗ ⇒ 2026-10-02 我又照着它
#   把删掉的加了回去 ✗✓ ⇒ **又踩同一条坑** ✓（见下面"绝不能接管道"那段 ✓）。
#
#   ✅ 事实：`pre-push` 的 **stdin 是 git 的推送协议流** ✓ —— git 把 **ref 列表写在这个 fd 上** ✓。
#      把它换成 `/dev/null` ⇒ **git 的写当场失败** ✗ ⇒ 症状是：
#      **闸在钩子里打印「全部通过（27 项）」** ✓✓，而 `git push` **退出 141（SIGPIPE）** ✗、
#      **远端一个 ref 都不动** ✗ —— 也就是「**闸全绿，却推不出去**」✗✓（实测两次 ✓）。
#      （git 自己那句话是 `fatal: unable to write flush packet: Broken pipe` ✓。）
#   ⇒ **不需要读它** ✓（谁都不读也没关系 ✓），**但不许替换、不许关** ✗。
#
#   ⚠️ 这跟"落盘"是**两件事** ✗：落盘照旧 ✓（退出码还是 `check-all.sh` 的 ✓），
#      而 stdin **一个字都别动** ✗。
#   ⚠️ **教训**：注释和代码打架时，**去看 `git log`，别信注释** ✗✓（我这次就是信了这段 ✗）。
#
#   下面这段旧实测留作记录 ✓ —— 它解释的是**另一个**问题 ✗（那个的真根因是 **JDK 27** ✓，
#   见"钩子里必须自己把 JDK 定住"那段 ✓，**跟 stdin 无关** ✗）：
#     同一提交**在钩子里**跑 ⇒ `BUILD FAILED in 2s`，Gradle 只报一句
#     `* What went wrong: 27`（三项测试步全这样，2 秒就失败 ⇒ **压根没跑起来**）；
#     **我自己跑** ⇒ 全绿 exit=0。而把钩子那套 env（GIT_DIR / LC_CTYPE / PATH 前缀）
#     单独灌给同一个 gradle 命令 ⇒ **也全绿** ⇒ 差别不在环境变量，而在 **JDK** ✓。

# ⚠️⚠️⚠️ **钩子里必须自己把 JDK 定住** ✗✓（2026-10-02 加 ✓ —— 这是那 4 项红的**真根因** ✓✓）。
#
#   探针钩子抓到的原话（之前那句光秃秃的 `27` 就是它 ✓）：
#   ```
#   * What went wrong:
#   27
#   * Exception is:
#   java.lang.IllegalArgumentException: 27
#       at org.jetbrains.kotlin.com.intellij.util.lang.JavaVersion.parse(JavaVersion.java:305)
#       at …JavaVersion.current(…) ⇒ JavaVersionUtilsKt.isAtLeastJava9(…)
#   ```
#   ⇒ **Kotlin 编译器在读「JVM 的版本号」✗，读到 `27`** ✓ ⇒ 它读不懂 ✓ ⇒
#   三项 gradle 步骤（daemon / client / app ✓）**2 秒全红** ✗。
#
#   为什么**只在钩子里** ✗：git 给钩子的 `PATH` 里排着 `…/apps/openjdk/current/bin` ✗（那是 **JDK 27** ✓），
#   而钩子里**没有 `JAVA_HOME`** ✗（我自己 shell 里一直设着 `D:\jdk17` ✓）⇒
#   Gradle 只能从 PATH 挑 ✗ ⇒ 挑中 27 ✓。**手跑全绿**就是这个原因 ✓。
#
#   ⚠️ 这条**不只是钩子的问题** ✗：谁在这台机器上"没设 JAVA_HOME"地跑一次闸，
#      都会得到同一句**没法读的 `27`** ✓（daemon / client / app 都要 Kotlin ✓）。
#
#   ⇒ 兜底：**不管 `JAVA_HOME` 设没设，都验一下它的 java 到底几版** ✓
#     （实测：这台机器上 `JAVA_HOME` **早就被设成了 scoop 的 JDK 27** ✗ —— 所以只判"空不空"是漏的 ✗）
#     太新（Kotlin 编译器读不了 ✗）就换成找到的 17 ✓，并且**把结果说出来** ✓（找不到也不静默 ✗）。
_jdk_major() { [ -x "$1/bin/java" ] && "$1/bin/java" -XshowSettings:properties -version 2>&1 | sed -n 's/.*java\.specification\.version = //p' | head -1; }
_jdk_now="$(_jdk_major "${JAVA_HOME:-}")"
case "${_jdk_now:-}" in
    1.[0-9]*|[0-9]|[0-9][0-9]) _jdk_ok=1 ;;   # 1.8 / 8 / 17 / 21 这些 Kotlin 都认 ✓
    *) _jdk_ok=0 ;;                            # 空 / 读不到 / 太大（27 ✗）
esac
if [ "$_jdk_ok" = 0 ] || [ "${_jdk_now%%.*}" -ge 25 ] 2>/dev/null; then
    for c in /d/jdk17 /d/jdk-17* "/c/Program Files/Java/jdk-17"* "/c/Program Files/Eclipse Adoptium/jdk-17"*; do
        if [ -x "$c/bin/java" ]; then export JAVA_HOME="$c"; break; fi
    done
fi
echo "==> pre-push：JAVA_HOME=${JAVA_HOME:-（没设）}（版本 ${_jdk_now:-读不到} → 改用 $(_jdk_major "${JAVA_HOME:-}")）"

LOG="${TMPDIR:-/tmp}/aircontrol-pre-push-gate.log"
echo "==> 闸的完整输出写到：${LOG}（要查就 tail 它 ✓）"

echo "==> pre-push：先跑守卫（CI 停摆期间这是唯一一道网）"

# ⚠️⚠️ **把"闸开始时"的 develop 钉住** ✗✓（2026-10-02 加 ✓）：
#   这个钩子跑的是**全量闸**（约 10 分钟 ✗），而上游**几分钟就推一次** ✓ ⇒
#   闸跑到判「develop ⊆ 平台线」那一条时，`origin/develop` 又前进了 ✗ ⇒
#   平台线**必然被判"落后"** ⇒ **永远推不出去** ✗✓（实测连续 4 次 ✓，见 roadmap #1141 ✓）。
#   钉住之后判据变成「**你有没有把"闸开始时"的 develop 合进来**」✓ —— 那正是本意 ✓，
#   而"跑闸期间上游又动了"不再误伤 ✓✓（**下次照样会要求你合** ✓，不漏 ✗）。
#   ⚠️ 先 fetch 一下再钉 ✓：钉的必须是**当下**的共享事实 ✓，不能是本地那份可能过期的 ✗。
# ⚠️⚠️ **本地 `develop` / `main` 也要顺手快进** ✗✓（2026-10-02 补 ✓，是被真机逮到的 ✓）：
#   守卫判 `main ⊆ develop` 时，**下游那头取的是本地分支**（`ref_of` 本地优先 ✓）✗ ⇒
#   本地 `develop` 一陈旧，就会报「**develop 落后 main N 个提交**」✗✓ ——
#   而远端上那两个**可能早就一样了** ✓（实测：`origin/main == origin/develop == d96f58a9` ✓，
#   本地 `develop` 却还停在 `4d4a1cbd` ✗）⇒ 一条**纯属本地陈旧**的红 ✓，跟要推的那条线毫无关系 ✗。
#   ⇒ 只快进（`develop:develop` **不带 `+`** ⇒ 非快进会被拒绝 ✓，绝不覆盖本地提交 ✓）。
git fetch --quiet origin develop:develop main:main 2>/dev/null || true
git fetch --quiet origin develop 2>/dev/null || true

# ⚠️⚠️ **`main` 也要钉** ✗✓（2026-10-02 补 ✓，是被真机第二次逮到的 ✓）：
#   闸里判的是**两对** —— `main ⊆ develop` ✓ 和 `develop ⊆ 平台线` ✓。
#   只钉 `develop` ⇒ 前一对比的还是**实时的 `origin/main`** ✗ ⇒
#   跑闸这十几分钟里上游往 main 合一笔（发版期尤其常见 ✓）⇒ 照样红 ✗✓ ⇒ push 又被挡 ✓。
#   ⇒ 两对的上游**都钉住** ✓ ⇒ 整条判据都基于"**闸开始时**看到的那份远端" ✓✓。
git fetch --quiet origin main 2>/dev/null || true
AC_FLOW_PIN_main="$(git rev-parse --verify --quiet origin/main 2>/dev/null || true)"
export AC_FLOW_PIN_main
AC_FLOW_PIN_develop="$(git rev-parse --verify --quiet origin/develop 2>/dev/null || true)"
export AC_FLOW_PIN_develop

# ⚠️⚠️⚠️ **stdin 要【先抽干】，再给闸一个 `/dev/null`** ✗✓（2026-10-02 修 ✓，实测 ✓）：
#   **两个约束同时成立，缺一不可** ✗：
#     ① 那个 fd **不许替换** ✗（`aa63f0d3` ✓）：换成 `/dev/null` ⇒ **git 写 ref 列表当场失败** ✗
#        ⇒ 症状「**闸全绿、push 退 141、远端一个 ref 都不动**」✗；
#     ② 但**也不许让闸里的东西去读它** ✗：谁读一口就是把推送协议流吃掉一口 ✗ ⇒ 同样 141 ✗。
#   ⚠️ 实测（2026-10-02 ✓，这台 Windows ✓）：**把钩子换成 `exit 0` ⇒ 同一个 push 立刻成功** ✓✓
#      （`32f245c8..d878db08  feat/windows -> feat/windows` ✓）；**带闸就 141** ✗
#      ⇒ 差别**只在"闸在不在"** ✓。
#   ⇒ 正解：**钩子自己先把 stdin 抽干** ✓（那本来就是它的活 ✓，读多少 git 都认 ✓），
#      然后闸那头再 `< /dev/null` ✓ —— 两边都满足 ✓✓。
cat > /dev/null

# ⚠️⚠️⚠️ **钩子里【跑不动满闸】—— 这是 2026-10-03 用五个实验定下来的** ✗✓
#
# 症状：闸在钩子里**全绿（27/27）** ✓，而 `git push` **退 141（SIGPIPE）** ✗、
# **远端一个 ref 都不动** ✗ —— 「**闸全绿，推不出去**」✗。
#
# ```
#   钩子里只做三句 git fetch（秒级）        ⇒ 推成功 ✓
#   钩子里【纯睡 305 秒】（什么都不干）      ⇒ 推成功 ✓   ← 所以不是"闲久了被掐" ✗
#   钩子里只跑 check-scanner-parity（32s）  ⇒ 推成功 ✓
#   钩子里跑【非 gradle 的全部守卫】374s     ⇒ 141 ✗    ← gradlew 已换成空壳
#   钩子里跑满闸 ~300s（真钩子那两次）       ⇒ 141 ✗
# ```
# ⇒ 时长**不是**关键 ✓（纯睡 305 秒没事 ✓），**"闸里一堆子进程长跑"才是** ✗；
# ⚠️ **到底哪一步、什么机制 —— 没查出来** ✗（24 个守卫逐个跑 + 每个后面探 fd，全好 ✓）
#   ⇒ 这一条是**待复核** ✗，别当已经查清了 ✓。
#
# ⇒ 所以：**钩子只跑秒级的快档** ✓（`scripts/prepush-fast.sh` ✓，约 50 秒 ✓），
#   **满闸走 `scripts/push.sh`** ✓（先满闸、过了才推 ✓）。
#   ⚠️ 代价**明说** ✗：**直接 `git push` 只过了快档** ✓ ⇒ 下面那句提醒是**必须**的 ✗
#   （本仓那条"别让人以为跑过了" ✓）。
#
# ⚠️ **绝不能接管道** ✗（`| tee` / `| tail` 都会把退出码换成管道尾那头的 ✓ —— 就是本文件
#   开头那条真实事故 ✓）。⇒ 先**落盘**（退出码还是快档的 ✓），再回放 ✓。
if scripts/prepush-fast.sh > "$LOG" 2>&1 < /dev/null; then
    cat "$LOG"
    echo "" >&2
    echo "⚠️  钩子只跑了【快档】（${LOG} ↑）—— **满闸没跑** ✗" >&2
    echo "   要跑满闸再推：**bash scripts/push.sh** ✓" >&2
    exit 0
fi
cat "$LOG" >&2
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
# ⚠️⚠️ **这三类线不能直接提** ✗✓（2026-10-03 按用户定的模型校正 ✓✓）
#
# 判据只有一处权威 ✓：`CONTRIBUTING.md` §3.1 那张表。
# ```
#   main          只收 release/*、hotfix/*                  ⇒ ❌ 不能直接提
#   develop       只收各线的合入（集成主线）                 ⇒ ❌ 不能直接提
#   line/*        **只收合入**（每台机器的打包/验证线）✗✓    ⇒ ❌ 不能直接提
#   release/<x.y> 【冻结期只修 bug】                        ⇒ ✅ 能提（只修 bug）
#   feat/* fix/* diag/* ／ hotfix/*                         ⇒ ✅ 能提
# ```
# ⚠️ **`line/*` 这一条是用户 2026-10-03 定的** ✗✓（原话：**「line 不接受提交」** ✓）：
#   干活走 `feat/xx` / `fix/xx` ✓ ⇒ 合进 `line/xx` ✓ ⇒ **在各自那台机器上打包/跑** ✓
#   ⇒ 通过之后再合进 `develop` ✓；**别的线一律从 `develop` 拉新的、合进自己再推** ✓。
#   ⇒ 所以 `line/*` 与 `develop` 同类：**只收合入** ✓
#     —— ⚠️ **合并提交照样放行** ✓（下面那两行 `MERGE_HEAD` / `REBASE_HEAD` ✓），
#        它拦的**只是"直接开发"** ✗。
#
# ⚠️ **这里曾经拦着 `release/*`** ✗✓ —— 而文档明写它「**冻结期只修 bug**」✓
#   ⇒ **"修"本来就是允许的** ✗ ⇒ 那条把**正当的活**也拦了 ✓
#   ⇒ 结果只会逼人天天用 `AIRCONTROL_ALLOW_DIRECT_COMMIT=1` ✓ ⇒ **闸就废了** ✗✓
#   （本仓那条「一条永远红的守卫 = 大家学会忽略它」的同族 ✓）。
case "$branch" in
    main|develop|line/*) ;;
    *) exit 0 ;;   # release／feat／fix／hotfix：都是干活的线 ✓
esac

# ⚠️ **合并提交放行** ✓ —— `git merge` 会走这条路 ✓（`MERGE_HEAD` 存在就是合并 ✓）。
[ -f "$(git rev-parse --git-path MERGE_HEAD 2>/dev/null)" ] && exit 0
[ -f "$(git rev-parse --git-path REBASE_HEAD 2>/dev/null)" ] && exit 0

# ⚠️⚠️⚠️ **这段 heredoc 是【会展开】的**（`<<MSG` **没有**引号 ✓）⇒
#   里面**不许出现反引号、也不许出现 `$( )`** ✗✓ —— 它们会被 bash **当成命令执行** ✗✗。
#   ⚠️ 我 2026-10-03 **就在这儿踩了** ✓：文案里写了一句 `` `git switch -c feat/xx origin/develop` ``
#     ⇒ 钩子一触发就**真去执行了它** ✓ ⇒ **把工作区切到了一个新分支 `feat/xx`** ✗✓
#     （而当时正在做的是"拦截直接提交" ✓ —— 一个拦人的钩子顺手把人家切了分支 ✗）。
#   ⇒ 这里的规矩：**文案就是文案** ✓ —— 要举例就用普通文字写 ✓（想让人手敲，就写"手敲"✓）。
#     真要在文案里用反引号：把定界符改成 `<<'MSG'` ✓ —— 但那样 `${branch}` 也就不展开了 ✗。
cat >&2 <<MSG

⚠️  你正站在【${branch}】上，而这是一次【直接提交】✗。

    ⚠️ **这几条线【只收合入】，不在这儿直接开发** ✗：

      main        ⟵ 只收 release/* 和 hotfix/* 的合入
      develop     ⟵ 集成主线：只收各线（feat/* fix/* line/* hotfix/*）的合入
      line/*      ⟵ **每台机器的打包/验证线：也只收合入** ✗（2026-10-03 用户定的 ✓）

    ✅ **能直接提交的是这些**（照着找你现在该待的那条 ✓）：
      feat/<主题>        从这里开始干活 —— **从 develop 拉**（命令见下面 ✓）
      fix/<主题>         修问题走它 ✓（同上，从 develop 拉）
      release/<x.y>      发版冻结期【只修 bug】
      hotfix/<主题>      线上急修

    ⇒ **一条标准的活是怎么走完的** ✓：
        feat/xx 或 fix/xx  →（合进）→ line/xx（在各自平台打包/跑）
                           →（通过后）→ develop        ← 别的线再从 develop 拉

    ⇒ 先切到干活那条线（**这条命令请手敲** ✓）：
        git switch -c fix/<主题> origin/develop
    ⇒ 如果你【确实知道自己在做什么】（比如只改一行文档 ✓）：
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

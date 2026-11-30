#!/usr/bin/env bash
# **推代码走这条路** ✓ —— 它先跑**满闸**，过了才推（GitHub → Gitee ✓）。
#
# ## 为什么要有它 ✗✓（2026-10-03）
#
# `pre-push` 钩子在**这台机器上跑不动满闸** ✗：闸全绿（27/27 ✓）而 `git push`
# **退 141（SIGPIPE）** ✗、远端一个 ref 都不动 ✗ —— 见 `scripts/prepush-fast.sh`
# 开头那五个实验 ✓。⇒ 钩子只跑**秒级快档** ✓，**满闸挪到这儿** ✓。
#
# ⚠️ 所以：**直接 `git push` 只过了快档** ✗。要过满闸就走这条路 ✓。
#
# ## 用法 ✓
#
#     bash scripts/push.sh                 # 当前分支 → origin → gitee
#     bash scripts/push.sh line/windows    # 指定分支
#     bash scripts/push.sh --no-gate       # 只推（**知道自己在干什么**时才用 ✓）
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

# ⚠️⚠️ **自己先把 JDK 钉住** ✗✓（2026-10-03 实测踩到 ✓）：
#   不钉的话，`check-all.sh` 开头那道守卫会**当场拒绝** ✓ ——
#   这台机器的 `JAVA_HOME` 是 scoop 的 **JDK 27** ✗（Kotlin 读不懂它的版本号 ✓），
#   于是这条路**永远走不到"满闸通过"** ✗✓（第一次跑就是这样：闸一句 `❌ …「27」` 就退了 ✓）。
#   判据与钩子里那套一致 ✓：**验"实际在用的那台 java 是几版"** ✓，太新就换 17 ✓，并把结果**打出来** ✓。
_jdk_major() { [ -x "$1/bin/java" ] && "$1/bin/java" -XshowSettings:properties -version 2>&1 | sed -n 's/.*java\.specification\.version = //p' | head -1; }
_now="$(_jdk_major "${JAVA_HOME:-}")"
case "${_now:-}" in
    1.[0-9]*|[0-9]|1[0-9]|2[0-4]) : ;;   # Kotlin 认得的范围 ✓
    *)  for c in /d/jdk17 /d/jdk-17* "/c/Program Files/Java/jdk-17"* "/c/Program Files/Eclipse Adoptium/jdk-17"*; do
            if [ -x "$c/bin/java" ]; then export JAVA_HOME="$c"; break; fi
        done ;;
esac
echo "==> JAVA_HOME=${JAVA_HOME:-（没设）}（原版本 ${_now:-读不到} → 改用 $(_jdk_major "${JAVA_HOME:-}")）"

BRANCH=""
SKIP_GATE=0
for a in "$@"; do
    case "$a" in
        --no-gate) SKIP_GATE=1 ;;
        -*) echo "用法：scripts/push.sh [分支] [--no-gate]" >&2; exit 64 ;;
        *) BRANCH="$a" ;;
    esac
done
[ -n "$BRANCH" ] || BRANCH="$(git rev-parse --abbrev-ref HEAD)"

echo "════════ 推 ${BRANCH}（先满闸，再推两个远程）════════"

if [ "$SKIP_GATE" = 1 ]; then
    echo "⚠️  显式跳过满闸（--no-gate）—— **别把它当默认** ✗" >&2
else
    echo "==> 第 1 步：满闸（独占跑，别和 gradle 并行 ✓）"
    if ! bash scripts/check-all.sh; then
        echo "" >&2
        echo "❌ 满闸没过 ⇒ **不推** ✗（这就是这条路存在的意义 ✓）" >&2
        exit 1
    fi
    echo "✅ 满闸通过"
fi

# ⚠️⚠️ **远端名【别写死】** ✗✓（2026-10-03 修 ✓✓ —— 实测撞到 ✓）：
#   原来这里是 `for r in origin gitee` ✗，而这台 Mac 上那个远端叫 **`gitee-mac`** ✓
#   ⇒ GitHub 推上去了 ✓、Gitee 报 `'gitee' does not appear to be a git repository` ✗✓
#     —— **一半成功最坑** ✗（远端看起来推了，其实只推了一个 ✓）。
#   ⇒ 改成**自动发现** ✓：名字里含 `gitee` 的那个 ✓（`gitee` / `gitee-mac` / … 都认 ✓）。
GITEE_REMOTE="$(git remote 2>/dev/null | grep -i gitee | head -1)"
if [ -z "$GITEE_REMOTE" ]; then
    echo "⚠️ 没找到 Gitee 远端（名字里含 gitee 的 ✓）—— 只推 GitHub ✓" >&2
    GITEE_REMOTE="__none__"
fi
echo "  远端：origin ＋ $GITEE_REMOTE"
# pre-push 钩子会跑一两分钟，Gitee 可能关掉空闲 SSH；keepalive 避免推完钩子才断链。
if [ -z "${GIT_SSH_COMMAND:-}" ]; then
    export GIT_SSH_COMMAND="ssh -o ServerAliveInterval=20 -o ServerAliveCountMax=6"
fi
for r in origin "$GITEE_REMOTE"; do
    echo ""
    echo "==> 推 ${r}…"
    if ! git push "$r" "$BRANCH"; then
        echo "❌ 推 ${r} 失败 ✗" >&2
        exit 1
    fi
    echo "✅ ${r} 推上了"
done
echo ""
echo "✅ 两个远程都推上了（${BRANCH}）✓"

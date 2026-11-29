#!/usr/bin/env bash
#
# CI 环境的统一准备 —— 只做**每个 runner 都要做、做错了很难查**的三件事。
#
# ## 为什么单独一个脚本 ✗✓
#
# 这三件事以前散在各 workflow 的 `run:` 里（或根本没做）✓：
#   · `app/local.properties` 只有本机才有（`sdk.dir` ✓），干净 clone 上**没有** ✗
#     ⇒ `app` 的 gradle 步骤会报"SDK location not found"✓，看起来像代码坏了 ✗；
#   · `check-branch-flow.sh` 要比较 `main / develop / 平台线` ✓，
#     而默认的浅克隆只拿得到**一个 ref** ✗ ⇒ 守卫会打"没有这号分支 ⇒ 跳过"✓
#     —— **一条永远绿的检查** ✗（和 2026-09 那次一模一样 ✓）；
#   · Windows runner 上只有 `python`，没有 `python3` ✗，
#     而几个守卫写死了 `python3` ✓ ⇒ 直接 `command not found` ✓。
#
# 放在一处 ⇒ 三个平台跑的是**同一份准备** ✓，不用在每个 workflow 里各抄一遍 ✗。
#
# 用法：`bash scripts/ci-prepare.sh`（幂等；本地也能跑，不会覆盖已有配置 ✓）
set -euo pipefail
cd "$(dirname "$0")/.." || exit 2

say() { printf '[ci-prepare] %s\n' "$*"; }

# ── ① 拿全所有分支 ────────────────────────────────────────────
#
# `actions/checkout` 默认 `fetch-depth: 1` ⇒ 只有当前那个 ref ✓。
# 即使 workflow 写了 `fetch-depth: 0` ✓，这里再兜一次底：
# 分支守卫的判据是 `git merge-base --is-ancestor` ✓，缺 ref 时它会**静悄悄地跳过** ✗。
if [ "$(git rev-parse --is-shallow-repository 2>/dev/null || echo false)" = "true" ]; then
    git fetch --unshallow --tags origin 2>/dev/null || git fetch --tags origin 2>/dev/null || true
else
    git fetch origin '+refs/heads/*:refs/remotes/origin/*' --prune 2>/dev/null || true
fi

# ── ② Android SDK → app/local.properties ──────────────────────
#
# `app/` 是**另一套 Gradle 构建** ✓（见 AGENTS.md），它只认 `local.properties` 里的
# `sdk.dir` ✓，不认 `ANDROID_HOME` ✗。GitHub 的 runner 两样都带 SDK ✓，
# 缺的只是这个文件 ✓。
#
# ⚠️ Windows 上 Gradle 更认**正斜杠** ✓：`C:\Android\sdk` 里的 `\A` 会被当转义 ✓
#    ⇒ 用 `cygpath -m` 换成 `C:/Android/sdk` ✓（没有 cygpath 就原样写 ✓）。
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$sdk" ] || [ ! -d "$sdk" ]; then
    for cand in \
        "$HOME/Library/Android/sdk" \
        "$HOME/Android/Sdk" \
        /usr/local/lib/android/sdk \
        /usr/local/share/android-commandlinetools \
        /opt/homebrew/share/android-commandlinetools \
        /d/Android/sdk; do
        [ -n "$cand" ] && [ -d "$cand" ] && { sdk="$cand"; break; }
    done
fi
if [ -n "$sdk" ] && [ -d "$sdk" ]; then
    existing=""
    [ -f app/local.properties ] && \
        existing="$(awk -F= '/^sdk\.dir=/{print $2; exit}' app/local.properties)"
    if [ -n "$existing" ] && [ -d "$existing" ] && [ "${GITHUB_ACTIONS:-}" != "true" ]; then
        # 本地已经有一份**能用**的配置 ⇒ 不覆盖 ✓（有人可能故意指向另一套 SDK ✓）
        say "app/local.properties 已存在且可用：sdk.dir=${existing}（保留）"
    else
        sdk_path="$sdk"
        command -v cygpath >/dev/null 2>&1 && sdk_path="$(cygpath -m "$sdk")"
        printf 'sdk.dir=%s\n' "$sdk_path" > app/local.properties
        # check-all.sh 自己也会找 SDK，但让后续步骤显式拿到同一个路径更稳 ✓
        if [ -n "${GITHUB_ENV:-}" ]; then
            printf 'ANDROID_HOME=%s\nANDROID_SDK_ROOT=%s\n' "$sdk" "$sdk" >> "$GITHUB_ENV"
        fi
        say "app/local.properties：sdk.dir=$sdk_path"
    fi
elif [ "${GITHUB_ACTIONS:-}" = "true" ]; then
    # CI 上缺 SDK ⇒ app 的 gradle 步骤必红 ✓。提前说清，别让人等十分钟才看到
    # 一句 "SDK location not found" ✗。
    say "❌ CI 上找不到 Android SDK（ANDROID_HOME / ANDROID_SDK_ROOT 都为空）"
    exit 1
else
    # 本地只跑静态守卫时用不到 ✓；不替它假装成功 ✗。
    say "⚠️ 找不到 Android SDK —— app 的 gradle 步骤会失败（本地可设 ANDROID_HOME）"
fi

# ── ③ Windows：补一个 `python3` 别名 ─────────────────────────
#
# GitHub 的 Windows runner 装了 Python ✓，但只有 `python.exe` ✗；
# 而 `check-public-manifest.sh` / `check-version-chain.sh` 等写的是 `python3` ✓。
# 造一个一行 shim ✓，并写进 `GITHUB_PATH` ✓ —— 只影响**后续**步骤 ✓，
# 正好是 `check-all.sh` 那一步 ✓。
if [ "${RUNNER_OS:-}" = "Windows" ] && ! command -v python3 >/dev/null 2>&1; then
    if ! command -v python >/dev/null 2>&1; then
        say "❌ Windows 上既没有 python3 也没有 python"
        exit 1
    fi
    shim_dir="${RUNNER_TEMP:-/tmp}/ci-bin"
    mkdir -p "$shim_dir"
    printf '#!/usr/bin/env bash\nexec python "$@"\n' > "$shim_dir/python3"
    chmod +x "$shim_dir/python3"
    export PATH="$shim_dir:$PATH"
    [ -n "${GITHUB_PATH:-}" ] && printf '%s\n' "$shim_dir" >> "$GITHUB_PATH"
    say "python3 → python（${shim_dir}）"
fi

# ── 汇总（日志里一眼能看见用的是哪套工具）────────────────────
say "OS=${RUNNER_OS:-$(uname -s)}  bash=$(bash --version | awk 'NR==1{print $4}')"
say "JAVA_HOME=${JAVA_HOME:-（未设）}"
say "SDK=${sdk:-（未找到）}"
command -v python3 >/dev/null 2>&1 && say "python3=$(python3 --version 2>&1)"
say "HEAD=$(git rev-parse --short HEAD 2>/dev/null || echo '?')  分支=$(git symbolic-ref --short -q HEAD || echo 分离)"
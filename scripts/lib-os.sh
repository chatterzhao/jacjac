#!/usr/bin/env bash
#
# 打包 / 发布脚本共用的**平台判定**（源进来用：`. "$(dirname "$0")/lib-os.sh"`）。
#
# ## 为什么要有它
#
# 这些脚本原本都是按 macOS 写的 ✓：默认 `JAVA_HOME=/opt/homebrew/...` ✓、
# 提示清一色 `brew install …` ✓、工具名写死 `python3` ✓、
# 而"这台机器该打哪几个平台的包"从来没判过 ✗ ——
# 于是在 Windows 上跑：要么指到一个不存在的 JDK ✗、要么去编 macOS 才编得出来的原生库 ✗、
# 要么卡在一个根本没被用到的命令上 ✗（`publish-public.sh` 里 `_need zip` ✓ ——
# 而整个仓库**没有一处真的调用 zip** ✓✓）。
# 这些失败看起来都像"检查不过 / 脚本坏了" ✗，其实只是**平台不对** ✓。
#
# ## 用法
#
#   . "$(dirname "$0")/lib-os.sh"
#   ac_is_windows && ac_skip "windows 本机不打 linux 的包"
#   "$AC_PYTHON" scripts/scan-ips.py x.zip
#
# 约定：
#   · `AC_OS`     macos | linux | windows
#   · `AC_ARCH`   arm64 | x64 | <原样>
#   · `AC_PYTHON` 能用的 python 解释器（python3 优先；Windows 上常常只有 python）
#   · `ac_skip`   打印一条"⏭ 跳过（…）"并 **返回 0** —— 跳过不等于失败 ✓
#   · `ac_hint`   按平台给"怎么装"（winget / brew / apt 各说各的）

# Git Bash / MSYS / Cygwin 的 `uname -s` 是 MINGW64_NT-10.0 / MSYS_NT-… / CYGWIN_NT-… ✓
case "$(uname -s 2>/dev/null || echo unknown)" in
    Darwin)                 AC_OS=macos ;;
    Linux)                  AC_OS=linux ;;
    MINGW*|MSYS*|CYGWIN*)   AC_OS=windows ;;
    *)                      AC_OS=unknown ;;
esac

case "$(uname -m 2>/dev/null || echo unknown)" in
    arm64|aarch64)  AC_ARCH=arm64 ;;
    x86_64|amd64)   AC_ARCH=x64 ;;
    *)              AC_ARCH="$(uname -m 2>/dev/null || echo unknown)" ;;
esac

ac_is_windows() { [ "$AC_OS" = "windows" ]; }
ac_is_macos()   { [ "$AC_OS" = "macos" ]; }
ac_is_linux()   { [ "$AC_OS" = "linux" ]; }

# 跳过的统一说法：**说清为什么** ✓ —— 一句"跳过"会让人以为是漏了 ✗
ac_skip() {
    echo "⏭  跳过：$*"
    return 0
}

# 按平台给安装提示 ✓（原来清一色 brew，Windows 上照着敲只会更迷惑 ✗）
ac_hint() {   # ac_hint <工具> <它干什么用>
    local tool="$1" why="${2:-}"
    case "$AC_OS" in
        macos)   echo "   装：brew install ${tool}（${why}）" ;;
        linux)   echo "   装：sudo apt install ${tool}（${why}）" ;;
        windows) echo "   装：winget install ${tool}（${why}；或者用 Git Bash 里的包管理器）" ;;
        *)       echo "   装：装一个 ${tool}（${why}）" ;;
    esac
}

# python 解释器：Windows 上 `python3` 往往**不存在** ✗（装的是 `python` ✓），
# 而这些脚本里到处是 `python3 - <<'PY'` ✓ —— 所以这里既给出 `$AC_PYTHON` ✓，
# 也**补一个 `python3` 函数** ✓（inline 调用照旧能跑 ✓）。
if command -v python3 >/dev/null 2>&1; then
    AC_PYTHON=python3
elif command -v python >/dev/null 2>&1; then
    AC_PYTHON=python
    # 只在真的缺 python3 时补 ✓ —— 补的是函数，不是假可执行文件 ✓（不动 PATH ✓）
    python3() { python "$@"; }
    export -f python3 2>/dev/null || true
else
    AC_PYTHON=""
fi

ac_need_python() {
    [ -n "$AC_PYTHON" ] && return 0
    echo "❌ 缺少 python —— 这一步要它。" >&2
    ac_hint python "扫描 IP / 解析 JSON" >&2
    return 1
}

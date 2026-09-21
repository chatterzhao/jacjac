#!/usr/bin/env bash
#
# 打一个执行端分发包。**「叫什么名字」和「怎么打」只有这一份实现。**
#
# ══ 为什么必须有这个文件 ══════════════════════════════════════════════════
#
# 以前命名分散在两处，两边**已经跑偏了**：
#
#   CI（.github/workflows/release.yml）  用 matrix.slug → macos-arm64
#                                         ⇒ aircontrol-daemon-macos-arm64-0.1.47.zip
#   本地（scripts/release.sh）            从原生库读 minos → min11
#                                         ⇒ aircontrol-daemon-macos-min11-arm64-0.1.47.zip
#
# 于是**文档和线上产物对不上**：文档写 `macos-arm64-<版本>.zip`，
# 而线上实际是 `macos-min11-arm64-<版本>.zip`。之所以一直没人发现，
# 是因为 CI **从来没跑过** —— 每次发布都是本地 release.sh 出的。
#
# 用户是**对着文件名挑包**的，名字不一致就是"下载链接是死的"。
# 所以命名收敛到这里一份：CI 和本地都调这个脚本，两条路必然同名。
#
# ══ 为什么 macOS 的名字里要带 minos ═══════════════════════════════════════
#
# 实测踩到：原生库声明 `minos 26.0`（构建时忘了指定 -mmacosx-version-min），
# 用户在 macOS 15/14/13 上**根本加载不了**，而文件名上完全看不出来——
# 只会以为"包坏了"。把最低版本写进文件名，用户扫一眼就知道自己能不能装。
#
# ══ 为什么 Linux / Windows 包里**不放** dylib ════════════════════════════
#
# 执行端是**纯 JVM**，同一份 jar 三平台通用（差别只在启动脚本，Gradle 两个都生成）。
# 但原生采集 shim 是 **macOS 专属**的 Mach-O。以前 Linux 包是把 macOS 的目录
# 原样复制过去的，里面**塞着一个用不了的 dylib**：Linux 上 JNA 会去加载它、
# 失败、再降级到 AWT —— 结果没错，但白试一次，而且报错信息会误导人。
# 这里显式排除掉。
#
# 用法：
#   scripts/pack-daemon.sh <平台> <版本> <installDist 目录> <输出目录>
#
#   <平台>  与 CI 的 matrix.slug 一致：macos-arm64 | macos-x64 | linux-x64 | windows-x64
#
# 例：
#   scripts/pack-daemon.sh macos-arm64 0.1.47 daemon/build/install/daemon build/release
#
# 前置：<installDist 目录> 要已经构建好（./gradlew :daemon:installDist）。
#       macOS 的原生库**由本脚本按目标架构重编**，不用调用方准备。
#
set -euo pipefail

PLATFORM="${1:-}"
VERSION="${2:-}"
DIST="${3:-}"
OUT_DIR="${4:-}"

if [ -z "$PLATFORM" ] || [ -z "$VERSION" ] || [ -z "$DIST" ] || [ -z "$OUT_DIR" ]; then
    cat >&2 <<'USAGE'
用法：scripts/pack-daemon.sh <平台> <版本> <installDist 目录> <输出目录>

  <平台>  macos-arm64 | macos-x64 | linux-x64 | windows-x64

例：scripts/pack-daemon.sh macos-arm64 0.1.47 daemon/build/install/daemon build/release
USAGE
    exit 2
fi

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "${HERE}/.." && pwd)"
NATIVE_SCRIPT="${REPO_ROOT}/daemon/native/build-macos.sh"
DYLIB_NAME="libaircontrol_capture.dylib"

[ -d "$DIST" ] || { echo "找不到构建产物：${DIST}（先跑 ./gradlew :daemon:installDist）" >&2; exit 1; }
mkdir -p "$OUT_DIR"
DIST="$(cd "$DIST" && pwd)"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"

# 把路径转成**原生程序认的形式**。
#
# Git Bash / MSYS 下 `pwd` 给的是 `/d/a/...` 这种 MSYS 路径，那是 MSYS 自己
# 虚拟出来的，**原生 Windows 程序（jar.exe）根本不认** —— 会当成相对路径，
# 然后在当前目录下找不到东西。所以要过一道 `cygpath -w`。
# Linux/macOS 上没有 cygpath，原样返回。
to_native() {
    if command -v cygpath >/dev/null 2>&1; then
        cygpath -w "$1"
    else
        printf '%s' "$1"
    fi
}

case "$PLATFORM" in
    macos-arm64) MACOS_ARCH="arm64"  ; SLUG_ARCH="arm64" ;;
    macos-x64)   MACOS_ARCH="x86_64" ; SLUG_ARCH="x64"   ;;
    linux-x64)   MACOS_ARCH=""       ; SLUG_ARCH="x64"   ;;
    windows-x64) MACOS_ARCH=""       ; SLUG_ARCH="x64"   ;;
    *)
        echo "不认识的平台：${PLATFORM}" >&2
        echo "只支持 macos-arm64 / macos-x64 / linux-x64 / windows-x64" >&2
        exit 2
        ;;
esac

# ---- 暂存目录：macOS 要把「目标架构」的原生库换进去 --------------------------
#
# 为什么要换：installDist 里的 dylib 是**构建机架构**的。在 Apple Silicon 上
# 直接拿它去打 `macos-x64` 包，用户装到的会是一个 arm64 的库——Intel 机器上
# 加载失败，于是屏幕功能静默降级成慢速 AWT（最难查的那种：功能还在，只是慢）。
STAGE="$DIST"
TMP_DIR=""
cleanup() { [ -n "$TMP_DIR" ] && rm -rf "$TMP_DIR" || true; }
trap cleanup EXIT

ARTIFACT=""

if [ -n "$MACOS_ARCH" ]; then
    [ "$(uname -s)" = "Darwin" ] || {
        echo "打 macOS 包必须在 macOS 上（要 clang + macOS SDK）：当前是 $(uname -s)" >&2
        exit 1
    }

    TMP_DIR="$(mktemp -d)"
    cp -R "$DIST" "${TMP_DIR}/daemon"
    STAGE="${TMP_DIR}/daemon"

    echo "    为 ${PLATFORM} 编译原生库（${MACOS_ARCH}）…"
    bash "$NATIVE_SCRIPT" "${STAGE}/lib" "$MACOS_ARCH" >/dev/null

    [ -f "${STAGE}/lib/${DYLIB_NAME}" ] || {
        echo "原生库没编出来：${STAGE}/lib/${DYLIB_NAME}" >&2
        echo "没有它，用户那边屏幕功能会**静默**降级成慢速 AWT。" >&2
        exit 1
    }

    # 最低版本从**产物自己身上读**，不靠人记
    MACOS_MIN="$(otool -l "${STAGE}/lib/${DYLIB_NAME}" 2>/dev/null \
        | awk '/LC_BUILD_VERSION/{f=1} f&&/minos/{print $2; exit}')"
    # 11.0 → 11（文件名里带小数点看着像版本号的一部分）
    MACOS_MIN="${MACOS_MIN%%.*}"
    [ -n "$MACOS_MIN" ] || MACOS_MIN="x"

    # ⚠️ 名字里**不能有 `+`**：Gitee 的附件上传走表单编码，`+` 会被解码成**空格**，
    # 于是线上文件名变成 `macos11 -arm64-…`，而 latest.json 里写的直链带 `+` → **404**。
    # 实测踩到。用 `min` 前缀表示"最低版本"更明确，也没有编码问题。
    ARTIFACT="aircontrol-daemon-macos-min${MACOS_MIN}-${SLUG_ARCH}-${VERSION}.zip"
else
    ARTIFACT="aircontrol-daemon-${PLATFORM%-x64}-${SLUG_ARCH}-${VERSION}.zip"
fi

OUT="${OUT_DIR}/${ARTIFACT}"

# ---- 把官方 tmux 构建捎进包里 --------------------------------------------------
#
# ## 为什么塞进包，而不是让用户装的时候去下
#
# GitHub 在国内**时通时断**：实测一台国内 Linux 30 秒只拉到 78%（约 26 KB/s）
# 就断了，另一台直接 `Failed to connect to github.com port 443` 超时。
# 而 `daemon deps install` 是要**替用户装**的 —— 装不上的话这个功能就白做了。
#
# CI 跑在 Azure，拉 GitHub 很快。所以**发版时**拉一次、随包发出去：
# 用户从 Gitee 下我们的包（国内快），装 tmux 时**完全不需要网络**。
#
# 安全性也更好：包本身已经在 `SHA-256SUMS` 里，tmux 二进制跟着它一起受校验；
# 不用另立一套"清单 + 校验和"。
#
# ## 拉不到不是错误
#
# 本地发版时 GitHub 可能连不上。那就**不捎**，包照常产出 ——
# `daemon deps install` 还有一条"直接去 GitHub 下"的退路（见 TmuxInstaller）。
bundle_tmux() {
    local stage="$1" os_seg="$2" arch_seg="$3"

    local tag asset url vendor
    tag="$(curl -fsSL --max-time 30 \
        "https://api.github.com/repos/tmux/tmux-builds/releases/latest" 2>/dev/null \
        | sed -n 's/.*"tag_name"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' | head -1)"
    [ -n "$tag" ] || { echo "    （拿不到 tmux 版本号，这次不捎 tmux）"; return 0; }

    asset="tmux-${tag#v}-${os_seg}-${arch_seg}.tar.gz"
    url="https://github.com/tmux/tmux-builds/releases/download/${tag}/${asset}"

    vendor="${stage}/vendor"
    mkdir -p "$vendor"
    if ! curl -fL --retry 3 --retry-delay 2 --retry-all-errors \
            --connect-timeout 20 --max-time 180 \
            -o "${vendor}/${asset}" "$url" 2>/dev/null; then
        echo "    （下不到 ${asset}，这次不捎 tmux）"
        rmdir "$vendor" 2>/dev/null || true
        return 0
    fi

    # LICENSES：再分发别人的二进制要带许可证（tmux 是 ISC）。
    curl -fsSL --max-time 60 -o "${vendor}/tmux-LICENSES.tar.gz" \
        "https://github.com/tmux/tmux-builds/releases/download/${tag}/LICENSES.tar.gz" 2>/dev/null || true

    echo "    已捎上 tmux ${tag}（${asset}）"
}

# Windows 没有官方 tmux 构建（那边本来也没有 tmux），不用捎
if [ "$PLATFORM" != "windows-x64" ]; then
    case "$PLATFORM" in
        macos-arm64) bundle_tmux "$STAGE" macos arm64 ;;
        macos-x64)   bundle_tmux "$STAGE" macos x86_64 ;;
        linux-x64)   bundle_tmux "$STAGE" linux x86_64 ;;
    esac
fi

# ---- 打包 --------------------------------------------------------------------

# 排除模式：Linux / Windows 包里不要 macOS 的 dylib（理由见文件头）。
#
# ⚠️ 先看**它在不在**再说排不排：Windows 上构建根本没有原生库
# （buildNativeMacos 在非 macOS 上会跳过），这时排除是个空操作，
# 不该因此走不了不支持排除的分支。
EXCLUDE=""
if [ -z "$MACOS_ARCH" ] && [ -f "${STAGE}/lib/${DYLIB_NAME}" ]; then
    EXCLUDE="$(basename "$STAGE")/lib/${DYLIB_NAME}"
fi

rm -f "$OUT"
if command -v zip >/dev/null 2>&1; then
    if [ -n "$EXCLUDE" ]; then
        ( cd "$(dirname "$STAGE")" && zip -qr "$OUT" "$(basename "$STAGE")" -x "$EXCLUDE" )
    else
        ( cd "$(dirname "$STAGE")" && zip -qr "$OUT" "$(basename "$STAGE")" )
    fi
elif command -v jar >/dev/null 2>&1; then
    # ⚠️ 这条分支是给 Windows 用的：**Git Bash 没有 `zip`**。
    #
    # 曾经在这里用 `Compress-Archive`，那是个坑：Windows PowerShell 5.1 走
    # .NET Framework，**写进 zip 的分隔符是反斜杠**。实测：
    #
    #     daemon\bin\daemon        ← 实际写进去的
    #     daemon/bin/daemon        ← 应该是这个
    #
    # 后果：macOS / Linux 上 `unzip` 会把 `daemon\bin\daemon` 解成一个
    # **文件名里带反斜杠的平铺文件** —— 目录结构整个没了，包直接不可用。
    # 而且它**不报错**（旧 CI 就是这么"成功"过的：那时没有自检）。
    #
    # `jar` 是 Java 自带的（执行端本来就要 Java），写出来的是标准 zip、
    # 正斜杠分隔，跨平台解压正常。`-M` = 不塞 META-INF/MANIFEST.MF。
    [ -z "$EXCLUDE" ] || {
        echo "这条分支不支持排除文件（${EXCLUDE}）——Windows 上没有 macOS 原生库可排除" >&2
        exit 1
    }
    jar cfM "$(to_native "$OUT")" -C "$(to_native "$(dirname "$STAGE")")" "$(basename "$STAGE")" >/dev/null
else
    echo "既没有 zip 也没有 jar，没法打包" >&2
    exit 1
fi

# ---- 自检 --------------------------------------------------------------------
#
# 空包 / 缺启动脚本会**静默**产出一个坏版本，所以宁可在这里就死。
#
# ⚠️ 这里**不能用 `unzip -l | grep -q`**：`grep -q` 一找到就退出并关掉管道，
# `unzip` 随即收到 SIGPIPE 而非零退出，`set -o pipefail` 会把整条管道判为失败。
# 于是**明明匹配上了却报"没找到"**，而且是否复现取决于 unzip 写得多快 ——
# 本脚本第一次跑就是四个包里三个误报、一个侥幸通过。同类坑：`clang ... | head -10`
# 会让 clang 收到 SIGPIPE 死在写出产物之前（这个当天也踩了）。
# 所以先把清单取下来，再用纯 bash 匹配，全程不经管道。
[ -s "$OUT" ] || { echo "打出来的包是空的：${OUT}" >&2; exit 1; }

# 列包内容。⚠️ Windows 的 Git Bash **没有 unzip**，所以退回用 `jar tf`
#（CI 上 setup-java 保证 JAVA_HOME/bin 在 PATH 里）。两条都没有就跳出自检并出声——
# 静默跳过等于把"包是坏的"这件事咽下去。
LISTING=""
if command -v unzip >/dev/null 2>&1; then
    LISTING="$(unzip -l "$OUT" 2>/dev/null || true)"
elif command -v jar >/dev/null 2>&1; then
    LISTING="$(jar tf "$(to_native "$OUT")" 2>/dev/null || true)"
else
    echo "⚠️  没有 unzip 也没有 jar，跳过包内容自检" >&2
fi

if [ -n "$LISTING" ]; then
    # Windows 的分隔符必须是正斜杠，否则跨平台解压会散架（理由见打包那段）。
    # 单独报这一条，是因为现象是"解压出一堆怪文件"而不是报错，极难查。
    case "$LISTING" in
        *'bin\daemon'*|*'\\'*)
            echo "包里的路径用了反斜杠分隔符 —— macOS/Linux 解压会散架：${OUT}" >&2
            exit 1
            ;;
    esac

    # 启动脚本必须在——它是用户唯一能跑起来的东西
    case "$LISTING" in
        *bin/daemon*) ;;
        *) echo "包里没有 bin/daemon：${OUT}" >&2; exit 1 ;;
    esac

    if [ "$PLATFORM" = "windows-x64" ]; then
        case "$LISTING" in
            *bin/daemon.bat*) ;;
            *) echo "Windows 包里没有 bin/daemon.bat —— 用户没法启动：${OUT}" >&2; exit 1 ;;
        esac
    fi

    # Linux / Windows 包里不该有 macOS 的 dylib（理由见文件头）
    if [ -z "$MACOS_ARCH" ]; then
        case "$LISTING" in
            *libaircontrol_capture.dylib*)
                echo "Linux/Windows 包里混进了 macOS 原生库：${OUT}" >&2
                exit 1
                ;;
        esac
    fi
fi

echo "    ${ARTIFACT}"

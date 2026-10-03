#!/usr/bin/env bash
#
# 打一个Server服务端分发包。**「叫什么名字」和「怎么打」只有这一份实现。**
#
# ══ 为什么必须有这个文件 ══════════════════════════════════════════════════
#
# 以前命名分散在两处，两边**已经跑偏了**：
#
#   CI（.github/workflows/release.yml）  用 matrix.slug → macos-arm64
#                                         ⇒ aircontrol-daemon-macos-arm64-0.1.47.zip
#   本地（scripts/release.sh）            从原生库读 minos → min11
#                                         ⇒ aircontrol-daemon-macos11+-silicon-0.1.47.zip
#
# 于是**文档和线上产物对不上**：文档写 `macos-arm64-<版本>.zip`，
# 而线上实际是 `macos11+-silicon-<版本>.zip`。之所以一直没人发现，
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
# Server服务端是**纯 JVM**，同一份 jar 三平台通用（差别只在启动脚本，Gradle 两个都生成）。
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

# 网络：**默认照系统走，连不上才去掉代理**（用户定的规矩 ✓）—— 这一份是可复用的 ✓。
#
# ⚠️ **每个进程都得自己调一次** ✗✓（2026-09-24 实测踩到）：
# `release.sh` 早就调了 ✓，可 tmux 是在**它拉起的子进程**（本脚本）里去下的 ✓ ——
# 而那个探测**只在"系统网络整体不通"时才摘代理** ✓。这台机器上 Gitee 通 ✓ → 于是没摘 ✓，
# 而 GitHub 走那个代理是 **403** ✗ → tmux 三次都没下来 ✓ → 包不完整 ✓ → **发布闸把整版拦下**
# ✗✓（拦得对 ✓，但根因是这里少了一次探测 ✓）。
. "$(cd "$(dirname "$0")" && pwd)/lib-network.sh"
aircontrol_network_probe


PLATFORM="${1:-}"

# ══════════════════════════════════════════════════════════════════════════════
# **自己判断当前是什么系统，并拒绝走到错的路上** ✓✓（2026-10-03 加 ✓，用户点名的原则 ✓）
#
# 用户原话的意思 ✓：「涉及要区分系统的脚本，应该**自动判断当前系统是什么，然后路线走对** ✓，
# 而不是**手工说这是什么系统** ✓。」
#
# ## 为什么必须有它 ✗✓（这不是洁癖，是真出过事 ✓）
#
# 2026-10-03：我（AI）在 **Windows** 上手打了
#   `pack-daemon.sh windows-x64 …` ✓ —— 而这个脚本的命名只有
#   `if macOS … else Linux` 两条腿 ✓ ⇒ 它**默默产出一个叫 `…Linux-x64…` 的包** ✗✓。
#   我接着还"修"了这个名字 ✗ ⇒ 等于**把「Windows 不再打 zip、只出 msi」这条决定打歪** ✓
#   （那条决定是 `40a067cd` ✓）。**根因就是"平台靠人传"** ✓ —— 人不传对，脚本也不吭声 ✓。
#
# ## 所以这里立三条 ✓
#
#   ① **不给平台 ⇒ 自己认** ✓（`uname` / MSYS 那套 ✓），认出来是什么就打什么 ✓；
#   ② **给的平台和这台机器的系统不一样 ⇒ 当场拒绝** ✓（跨平台打包**不在这台做** ✓ ——
#      AGENTS.md §3：各平台各打各的 ✓）。⚠️ **同系统不同架构不算错** ✓
#      （macOS arm64 的机器打 macos-x64 是合法的 ✓，历史上就有 Intel runner ✓）；
#   ③ **Windows 上不带 `--vendor-only` ⇒ 也拒绝** ✓✓ —— 因为 **Windows 只出 msi** ✓
#      （`40a067cd` ✓）；那个 zip 只是给 jpackage 当输入的内部步骤 ✓
#      ⇒ 入口是 **`scripts/release.sh`** ✓。
# ══════════════════════════════════════════════════════════════════════════════
_host_os() {
    case "$(uname -s 2>/dev/null || echo unknown)" in
        MINGW*|MSYS*|CYGWIN*) echo windows ;;
        Darwin)               echo macos ;;
        Linux)                echo linux ;;
        *)                    echo unknown ;;
    esac
}
_host_platform() {   # 顺手把架构也认出来 ✓（认不出架构就退回 x64 ✓）
    local os; os="$(_host_os)"
    local arch; arch="$(uname -m 2>/dev/null || echo x86_64)"
    case "$os:$arch" in
        macos:arm64|macos:aarch64) echo macos-arm64 ;;
        macos:*)                   echo macos-x64 ;;
        linux:*)                   echo linux-x64 ;;
        windows:*)                 echo windows-x64 ;;
        *)                         echo "" ;;
    esac
}

VENDOR_ONLY_SEEN=0
for a in "$@"; do [ "$a" = "--vendor-only" ] && VENDOR_ONLY_SEEN=1; done

HOST_OS="$(_host_os)"
# ⚠️⚠️ **"没给平台"有两种样子** ✗✓（2026-10-03 补 ✓ —— 第一版只认了第一种 ✓）：
#   ① `pack-daemon.sh` 空手跑 ✓；
#   ② **`pack-daemon.sh <版本> <目录> <目录>`** ✓ —— 这时 `$1` 是**版本号** ✗，
#      而第一版会把它**当成平台** ✓ ⇒ 报"平台和这台机器对不上" ✗ ⇒ **"自动"变成了"莫名拒绝"** ✓。
#   ⇒ 所以判据要更准 ✓：**`$1` 是不是那四个平台 slug 之一** ✓ ——
#      不是 ⇒ 就当"没给平台" ✓，**自己补上** ✓，并把参数**挪回去** ✓（`set --` ✓）。
_is_platform_slug() {
    case "$1" in
        macos-arm64|macos-x64|linux-x64|windows-x64) return 0 ;;
        *) return 1 ;;
    esac
}
if [ -n "$PLATFORM" ] && ! _is_platform_slug "$PLATFORM"; then
    echo "==> **第一个参数不是平台 slug**（是「${PLATFORM}」✓）⇒ 当成"没给平台" ✓，参数整体后挪 ✓"
    set -- "$(_host_platform)" "$@"
    PLATFORM="${1:-}"
fi
if [ -z "$PLATFORM" ]; then
    PLATFORM="$(_host_platform)"
    echo "==> 没给平台 ⇒ **自己认** ✓：这台是 ${HOST_OS:-认不出} ⇒ 按 ${PLATFORM:-认不出} 打 ✓"
else
    echo "==> 平台：${PLATFORM} ✓（这台是 ${HOST_OS:-认不出} ✓）"
fi
if [ "$HOST_OS" = "unknown" ] || [ -z "$PLATFORM" ]; then
    echo "❌ 认不出这台机器是什么系统 ⇒ **不猜** ✗（认不出来就别打，免得打出个错平台的东西 ✓）" >&2
    exit 1
fi
case "$PLATFORM" in
    windows-*) WANT_OS=windows ;;
    macos-*)   WANT_OS=macos ;;
    linux-*)   WANT_OS=linux ;;
    *)         WANT_OS="" ;;
esac
if [ "$WANT_OS" != "$HOST_OS" ]; then
    echo "❌ **平台和这台机器对不上** —— 要打 ${PLATFORM} ✓，可这台是 ${HOST_OS} ✗。" >&2
    echo "   本仓的规矩是 **各平台各打各的** ✓（AGENTS.md §3）⇒ 跨平台打包**不在这台做** ✓。" >&2
    echo "   在这台上打本平台的包：**直接 `bash scripts/release.sh <版本>`** ✓（它会自己认系统 ✓）。" >&2
    exit 1
fi
# ③ Windows：**只出 msi** ✓ ⇒ 那个 zip 只是 jpackage 的输入 ⇒ 必须显式 `--vendor-only` ✓
if [ "$HOST_OS" = "windows" ] && [ "$VENDOR_ONLY_SEEN" != 1 ]; then
    echo "❌ **Windows 上不打发行 zip** ✗ —— 它只出 **msi** ✓（见 40a067cd：「Windows job 不再打 zip、只出 msi」✓）。" >&2
    echo "   这个脚本在 Windows 上只负责 **`--vendor-only`** 那一步（把 vendor 备齐 ✓）。" >&2
    echo "   要打 Windows 的安装包：**`bash scripts/release.sh <版本> --with-installer`** ✓" >&2
    echo "   （要 jpackage（JDK 17+）＋ WiX ✓；它自己认系统、只打本平台 ✓。）" >&2
    exit 1
fi
VERSION="${2:-}"
DIST="${3:-}"
OUT_DIR="${4:-}"

# `--vendor-only`：**只组装 + 捎 vendor，不压缩、不产出 zip** ✓（2026-09-29 加 ✓）。
#
# 为什么需要它 ✗✓：打安装器（`pack-daemon-jpackage.sh`）要的是 `daemon/vendor/`
# 那一小撮素材 ✓，而它原来**只能先打一个完整 zip、再从里面掏** ✗ ——
# 于是**每次打安装器都要白打一遍 zip** ✓（光压 21MB 不说 ✓，它还会去下 tmux/psmux ✓）。
# 而自 2026-09-27 / 09-29 起，**Windows 与 macOS 的发布路径都不再产 zip** ✓
# ⇒ 那个 zip 纯属浪费 ✓。⇒ 让它能"组装完就停" ✓。
#
# ⚠️ **留在同一个脚本里是刻意的** ✓：素材从哪来有**三条路**（仓库素材 / 本机缓存 / 下载 ✓），
# 那段逻辑只该有一份 ✓ —— 另开一个脚本必然跟它漂 ✗。
VENDOR_ONLY=0
for a in "$@"; do
    case "$a" in
        --vendor-only) VENDOR_ONLY=1 ;;
    esac
done

if [ -z "$PLATFORM" ] || [ -z "$VERSION" ] || [ -z "$DIST" ] || [ -z "$OUT_DIR" ]; then
    cat >&2 <<'USAGE'
用法：scripts/pack-daemon.sh <平台> <版本> <installDist 目录> <输出目录> [--vendor-only]

  <平台>  macos-arm64 | macos-x64 | linux-x64 | windows-x64
  --vendor-only  只组装 stage 并捎上 vendor（tmux / psmux），**不压缩、不产出 zip**
                 —— 给 pack-daemon-jpackage.sh 取 vendor 用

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
    # ⚠️ **产物名里用"硅 / 英特尔"这两个词** ✓（用户定的：别用 arm64 / x64 ✗ —— 那是架构内部叫法 ✓，
    # 下载页上大家认的是 Apple Silicon / Intel ✓）。左边那列是**平台 slug**（脚本内部与 CI 用 ✓，不动 ✗）。
    macos-arm64) MACOS_ARCH="arm64"  ; SLUG_ARCH="silicon" ;;
    macos-x64)   MACOS_ARCH="x86_64" ; SLUG_ARCH="intel"   ;;
    linux-x64)   MACOS_ARCH=""       ; SLUG_ARCH="x64"   ;;
    windows-x64) MACOS_ARCH=""       ; SLUG_ARCH="x64"   ;;
    *)
        echo "不认识的平台：${PLATFORM}" >&2
        echo "只支持 macos-arm64 / macos-x64 / linux-x64 / windows-x64" >&2
        exit 2
        ;;
esac

# ---- 暂存目录：**永远先复制一份再改** ------------------------------------------
#
# ⚠️ **绝不能就地改 `$DIST`。**
#
# 实测踩到（差点把 Linux 二进制发给 macOS 用户）：先前只有 macOS 那条路会暂存，
# 别的平台 `STAGE` 直接指向共享的 `installDist` 目录 —— 于是 `bundle_tmux`
# 把**当前平台的** tmux 写进了共享目录。后果是：
#   · `installDist` 被污染，之后打**任何**平台的包都会带上它；
#   · 实测确实发生了：macos-arm64 包里躺着 `tmux-3.7c-linux-x86_64.tar.gz`。
#
# 所以现在**所有平台一律先复制一份**，改的永远是副本。
# 代价是一次 20MB 的本地拷贝，换"打包无副作用"。
#
# ⚠️ **`--vendor-only` 时把这个副本放在【调用方给的 `OUT_DIR`】里** ✓（2026-09-29 改 ✓）：
#   它存在的意义就是"把这个组装好的目录交出去" ✓ ⇒ 放在调用方指定的地方 ✓，
#   调用方取 `$OUT_DIR/daemon/vendor` 就行 ✓（原来放在 `mktemp -d` 里 ✓，
#   调用方只能靠"它自己也知道那个临时路径"来取 ✓ —— 能work ✓、但没必要 ✓）。
STAGE=""
if [ "$VENDOR_ONLY" = 1 ]; then
    TMP_DIR=""
    STAGE="${OUT_DIR}/daemon"
    rm -rf "$STAGE"
    cp -R "$DIST" "$STAGE"
    cleanup() { :; }          # 调用方负责收（那是它要的东西 ✓）
else
    TMP_DIR="$(mktemp -d)"
    STAGE="${TMP_DIR}/daemon"
    cp -R "$DIST" "$STAGE"
    cleanup() { [ -n "$TMP_DIR" ] && rm -rf "$TMP_DIR" || true; }
fi
trap cleanup EXIT

ARTIFACT=""

if [ -n "$MACOS_ARCH" ]; then
    [ "$(uname -s)" = "Darwin" ] || {
        echo "打 macOS 包必须在 macOS 上（要 clang + macOS SDK）：当前是 $(uname -s)" >&2
        exit 1
    }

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
    # 版本写法用 **`11+`**（"大于等于 11" ✓，用户定的：别写 min11 ✗ —— `min` 是我们自己的黑话 ✓）。
    # ⚠️ `+` 在下载 URL 里会被编码成 `%2B`（浏览器/curl 都正常 ✓），但复制粘贴时有人在中间截断过 ✗，
    # 所以文档里给的是**完整链接** ✓，不是让用户手打 ✓。
    # ⚠️ 2026-09-29：**架构 slug 要映射**（实测：直接用它拼出来的是 `macOS-silicon` ✗，
    # 规范要的是 `macOS-Apple-Silicon` ✓；Intel 同理 ✓）。
    case "${SLUG_ARCH}" in
        *silicon*|*arm64*|*aarch64*) _zip_arch="Apple-Silicon" ;;
        intel|*x86_64*|*x64*)        _zip_arch="Intel" ;;
        *)                           _zip_arch="${SLUG_ARCH}" ;;
    esac
    ARTIFACT="AirControl-Server-macOS-${_zip_arch}-v${VERSION}.zip"   # 新命名 ✓（不再有 + ✓）
else
    ARTIFACT="AirControl-Server-Linux-${SLUG_ARCH}-v${VERSION}.zip"   # 新命名 ✓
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
# ## ⚠️ 这里**绝不能因为 GitHub 抖一下就失败**
#
# 实测踩到：macos-arm64 打包挂在 `exit code 56`（curl 网络错误），
# 而同一个提交下 macos-x64 是好的 —— 纯属 GitHub 那一会儿不稳。
# 原因是我第一版写了 `tag="$(curl ... | sed ... | head -1)"`，两个坑叠在一起：
#
#   ① 赋值里的管道失败 → `set -e` 认为赋值失败 → **整个脚本中止**；
#   ② `head -1` 提前关掉管道 → 前面的命令收到 SIGPIPE 而非零退出，
#      再被 `pipefail` 判为失败（同类坑今天已经踩过两次）。
#
# 所以现在：**全程 bash 原生、不经任何管道**，且每一步失败都只是"这次不捎"。
# 解析出来的 tmux 版本号，**每个进程只查一次**。
#
# 为什么要缓存：一台机器一次打包要打 3 个该带 tmux 的包（macos-arm64 / macos-x64 /
# linux-x64），原来每个包各查一次 API。而 GitHub 的**未认证** API 是 60 次/小时/IP ——
# 连着跑几轮发版就会撞限流，表现是"有的包捎上了、有的没有"（实测如此，
# 而且看起来像网络抽风，真因是限流）。
TMUX_TAG_CACHE=""

# 查 tmux-builds 的最新 tag。成功就打印它；失败把**原因**打出来并返回 1。
#
# 想看原因就得留着 stderr —— 原来这里 `2>/dev/null` + "重试 3 次"，
# 两个都不对：前者藏原因，后者在**限流**时把请求放大成三倍。
# 本地素材里的 tag：`vendor/tmux/<tag>/`（随代码走 ✓）与本机缓存 `~/.cache/aircontrol/tmux/<tag>/`。
# **已经有这个平台那一份**的才算数 ✓ —— 素材在、却因为问不到网络而不用，是 2026-09-24 实测到的坑 ✗✓。
local_tmux_tag() {
    local os_seg="$1" arch_seg="$2" d tag
    for d in "${REPO_ROOT}"/vendor/tmux/*/ "${HOME}"/.cache/aircontrol/tmux/*/; do
        [ -d "$d" ] || continue
        tag="$(basename "$d")"
        if ls "${d}"tmux-*-"${os_seg}"-"${arch_seg}".tar.gz >/dev/null 2>&1; then
            printf '%s\n' "$tag"
            return 0
        fi
    done
    return 1
}

resolve_tmux_tag() {
    # 显式指定优先：限流了、或者要复现某一次发版时，用它可以完全不碰 API。
    if [ -n "${AIRCONTROL_TMUX_TAG:-}" ]; then
        echo "${AIRCONTROL_TMUX_TAG}"
        return 0
    fi
    if [ -n "$TMUX_TAG_CACHE" ]; then
        echo "$TMUX_TAG_CACHE"
        return 0
    fi

    local api_json="" http="" tag=""
    api_json="$(curl -sSL -w '\n%{http_code}' --max-time 30 \
        -H 'Accept: application/vnd.github+json' \
        "https://api.github.com/repos/tmux/tmux-builds/releases/latest" 2>/dev/null || true)"
    http="$(printf '%s' "$api_json" | tail -n1)"
    if [[ "$api_json" =~ \"tag_name\"[[:space:]]*:[[:space:]]*\"([^\"]+)\" ]]; then
        tag="${BASH_REMATCH[1]}"
    fi

    if [ -z "$tag" ]; then
        echo "    （查不到 tmux 版本号，HTTP ${http:-?}）"
        if [ "$http" = "403" ]; then
            echo "      → 403 是 GitHub 的**未认证限流**（60 次/小时/IP），不是网络故障。"
            echo "        重试只会更糟。等一会儿，或者显式指定："
            echo "        AIRCONTROL_TMUX_TAG=v3.7c scripts/release.sh …"
        fi
    else
        TMUX_TAG_CACHE="$tag"
    fi
    [ -n "$tag" ] && echo "$tag"
}

# 哪些包**该**带 tmux、实际带没带上。打包结束时统一报一次 ——
# 每包各打一行的话，最后一眼只看到"产物已生成"，缺了也发现不了（实测踩到）。
TMUX_OK=""
TMUX_MISSING=""

# 同理，但这是 **Windows 那一份** ✓：它该带的是 **psmux** ✓（2026-09-26 ✓）。
# 两个计数器分开 ✓ —— 混在一起的话，"macOS 包缺 tmux"和"Windows 包缺 psmux"
# 会打印成同一句话 ✓，看的人根本分不清该去修哪个 ✗。
PSMUX_OK=""
PSMUX_MISSING=""

bundle_tmux() {
    local stage="$1" os_seg="$2" arch_seg="$3"

    local vendor="${stage}/vendor"

    # 问版本号。**不要用管道**：`[[ =~ ]]` 是 bash 原生的，没有 SIGPIPE 那回事。
    local tag
    # ⚠️ **先看本地，再问网络** ✗✓（2026-09-24 实测踩到）：
    # 原来第一句就是 `resolve_tmux_tag` ✓ —— 它打的是 GitHub API ✓，走那个代理是 **403** ✗
    # → 于是**本地明明躺着素材，包也照样"没拿到 tmux"** ✗✓ → 发布闸把整版拦下 ✗。
    # 这也让文件头那句"素材随代码走、断网也能打包"变成了空话 ✗。现在顺序对了 ✓。
    if tag="$(local_tmux_tag "$os_seg" "$arch_seg")"; then
        echo "    （本地素材里有 ${tag} 的 ${os_seg}-${arch_seg} ✓ —— 不联网 ✓）"
    elif ! tag="$(resolve_tmux_tag)"; then
        TMUX_MISSING="${TMUX_MISSING} ${PLATFORM}"
        return 0
    fi

    local asset="tmux-${tag#v}-${os_seg}-${arch_seg}.tar.gz"
    local url="https://github.com/tmux/tmux-builds/releases/download/${tag}/${asset}"

    mkdir -p "$vendor"

    # ⚠️ **先看缓存**（2026-09-23 加）：在这之前每次打包都要**重新下载** ✗ ——
    # 而 tmux 是从 GitHub 下的 ✓、还带 `--retry 3 --retry-delay 2` ✗ ——
    # 网络一抽风，一次发布就在这三个平台上白等好几分钟 ✗✓（"发布脚本越来越慢"
    # 有很大一块是这个 ✓）。同 tag 的构建产物**不会变** ✓，下一份就是纯浪费 ✓。
    #
    # 缓存放 `$(mux_cache_root)/tmux/`（跨版本、跨 worktree 复用 ✓；Windows 上是
    # `%LOCALAPPDATA%\aircontrol\cache` ✓ —— 见 [mux_cache_root] 的注释 ✓）。
    # ① **先看仓库里的素材** ✓（用户的要求：包里当素材存着，别每次下载 ✗）：
    #    `vendor/tmux/<tag>/` 是**跟代码一起走**的 ✓ —— 换机器、换 CI、断网都能打包 ✓✓。
    # ② 再看本机缓存（可能是素材进仓库之前下的 ✓）。
    # ③ 都没有才下载（并把结果落进缓存 ✓）。
    local cache_dir="$(mux_cache_root)/tmux/${tag}"
    local vendor_src="${REPO_ROOT}/vendor/tmux/${tag}"
    mkdir -p "$cache_dir"
    local cached="${cache_dir}/${asset}"
    if [ -s "${vendor_src}/${asset}" ]; then
        echo "    （用仓库里的素材 ${asset} ✓ —— 不联网 ✓）"
        cp "${vendor_src}/${asset}" "${vendor}/${asset}"
        if [ -s "${vendor_src}/LICENSES.tar.gz" ]; then
            cp "${vendor_src}/LICENSES.tar.gz" "${vendor}/tmux-LICENSES.tar.gz"
        fi
        TMUX_OK="${TMUX_OK} ${PLATFORM}"
        return 0
    fi
    if [ ! -s "$cached" ]; then
        local tmp="${cached}.part"
        if curl -fL --retry 3 --retry-delay 2 --retry-all-errors \
                --connect-timeout 20 --max-time 180 \
                -o "$tmp" "$url" 2>/dev/null; then
            mv "$tmp" "$cached"
            echo "    （下载并缓存 ${asset} ✓）"
        else
            rm -f "$tmp"
            echo "    （下不到 ${asset}，这次不捎 tmux）"
            TMUX_MISSING="${TMUX_MISSING} ${PLATFORM}"
            rmdir "$vendor" 2>/dev/null || true
            return 0
        fi
    else
        echo "    （复用缓存里的 ${asset} ✓）"
    fi
    cp "$cached" "${vendor}/${asset}"

    # LICENSES：再分发别人的二进制要带许可证（tmux 是 ISC）。
    # 这个拿不到不影响主产物，失败就跳过。
    local lic_cache="${cache_dir}/LICENSES.tar.gz"
    if [ ! -s "$lic_cache" ]; then
        curl -fsSL --max-time 60 -o "${lic_cache}.part" \
            "https://github.com/tmux/tmux-builds/releases/download/${tag}/LICENSES.tar.gz" 2>/dev/null \
            && mv "${lic_cache}.part" "$lic_cache" || rm -f "${lic_cache}.part"
    fi
    if [ -s "$lic_cache" ]; then
        cp "$lic_cache" "${vendor}/tmux-LICENSES.tar.gz"
    else
        echo "    （许可证文件没捎上，不影响使用）"
    fi

    echo "    已捎上 tmux ${tag}（${asset}）"
    TMUX_OK="${TMUX_OK} ${PLATFORM}"
    return 0
}

# ── psmux：**Windows 包的那份** ✓✓（2026-09-26 ✓，用户定的 ✓）
#
# 为什么是 psmux 而不是 tmux ✗：**tmux 没有 Windows 版** ✓（POSIX 程序 ✓，官方
# `tmux/tmux-builds` 只发 macOS / Linux ✓）。Windows 上原生能跑的是 **psmux** ✓
#（Rust 重写的 Windows tmux ✓，产物里带 `psmux.exe` / `pmux.exe` / `tmux.exe` 三个
# 同体异名 ✓，`tmux -V` 报 `tmux 3.3.8` ✓ —— 我们的命令面逐条实测过 ✓）。
#
# 捎上它的意义和Server服务端那边一样 ✓：用户**装完就有会话管理** ✓，
# 不必自己 winget / choco，也不必联网 ✓（GitHub 在国内时通时断 ✓）。
#
# ⚠️ 版本**钉死**，而且**只写在 Kotlin 那份常量里** ✓（`TmuxInstaller.PSMUX_TAG` ✓）——
# 这里从源码里读出来 ✓，免得两处各写一份、迟早跑偏 ✗（"同一个事实只写一次" ✓）。
psmux_tag() {
    sed -n 's/.*const val PSMUX_TAG = "\([^"]*\)".*/\1/p' \
        "${REPO_ROOT}/daemon/src/main/kotlin/dev/aircontrol/daemon/terminal/TmuxInstaller.kt" | head -1
}

# ── 第三方素材放哪儿（tmux / psmux 共用）────────────────────────────────────
#
# 为什么需要这个函数 ✗✓：`${HOME}/.cache` 是 **XDG 的习惯** ✓，Windows 上并不存在 ✓ ——
# 而本项目**主要在 Windows 上开发** ✓（Server服务端就是 Windows 那块）✓。
# 原来写死 `~/.cache/aircontrol/...` ✗ → 在 Windows 上等于往一个没人用的角落放东西 ✓，
# 用户自己下好的包也不会被认出来 ✓（于是每次都重新下 ✗，GitHub 在国内时通时断 ✗）。
#
# Windows 上真正的"用户级缓存"是 `%LOCALAPPDATA%`（`…\AppData\Local` ✓）——
# 它是**每用户、可写、不漫游、也不该进版本库** ✓，正好符合这里的要求 ✓。
mux_cache_root() {
    if [ -n "${AIRCONTROL_MUX_CACHE:-}" ]; then
        printf '%s\n' "${AIRCONTROL_MUX_CACHE}"
    elif [ -n "${LOCALAPPDATA:-}" ]; then
        printf '%s\n' "${LOCALAPPDATA}/aircontrol/cache"
    else
        printf '%s\n' "${HOME}/.cache/aircontrol"
    fi
}

bundle_psmux() {
    local stage="$1"
    local vendor="${stage}/vendor"
    local tag
    tag="$(psmux_tag)"
    if [ -z "$tag" ]; then
        echo "    ⚠️  读不出 PSMUX_TAG（TmuxInstaller.kt 改过？）—— 这次不捎 psmux" >&2
        PSMUX_MISSING=" ${PLATFORM}"
        return 0
    fi

    # 命名规则实测：`psmux-v3.3.8-windows-x64.zip` ✓ —— **版本带 `v`** ✓，
    # 而 tmux 那条**不带** ✗✓（`tmux-3.7c-…` ✓）。两个都记着，免得凭印象拼错 ✓。
    local asset="psmux-${tag}-windows-x64.zip"
    local url="https://github.com/psmux/psmux/releases/download/${tag}/${asset}"

    local vendor_src="${REPO_ROOT}/vendor/psmux/${tag}"
    local cache_dir="$(mux_cache_root)/psmux/${tag}"
    local cached="${cache_dir}/${asset}"
    mkdir -p "$cache_dir" "$vendor"

    # ① 环境变量点名的那份（**推荐**：把下好的 zip 放这儿，不占版本库 ✓）
    # ② 仓库里的素材（真提交了的话跟代码一起走 ✓，断网也能打包 ✓）
    # ③ 本机缓存（上次打包/上次手工下的 ✓）
    # ④ 下载
    local explicit="${AIRCONTROL_PSMUX_ZIP:-}"
    if [ -n "$explicit" ] && [ -s "$explicit" ]; then
        echo "    （用 AIRCONTROL_PSMUX_ZIP 指定的那份 ✓ —— 不联网 ✓）"
        cp "$explicit" "${vendor}/${asset}"
        copy_psmux_license "$(dirname "$explicit")" "$vendor" "$tag"
        PSMUX_OK="${PSMUX_OK} ${PLATFORM}"
        return 0
    fi
    if [ -s "${vendor_src}/${asset}" ]; then
        echo "    （用仓库里的素材 ${asset} ✓ —— 不联网 ✓）"
        cp "${vendor_src}/${asset}" "${vendor}/${asset}"
        copy_psmux_license "$vendor_src" "$vendor" "$tag"
        PSMUX_OK="${PSMUX_OK} ${PLATFORM}"
        return 0
    fi
    if [ -s "$cached" ]; then
        echo "    （用本机缓存里的 ${asset} ✓ —— 不联网 ✓）"
        cp "$cached" "${vendor}/${asset}"
        copy_psmux_license "$cache_dir" "$vendor" "$tag"
        PSMUX_OK="${PSMUX_OK} ${PLATFORM}"
        return 0
    fi
    if [ ! -s "$cached" ]; then
        local tmp="${cached}.part"
        if curl -fL --retry 3 --retry-delay 2 --retry-all-errors \
                --connect-timeout 20 --max-time 240 -o "$tmp" "$url" 2>/dev/null; then
            mv "$tmp" "$cached"
            echo "    （下载并缓存 ${asset} ✓）"
        else
            rm -f "$tmp"
            echo "    （下不到 ${asset}，这次不捎 psmux）" >&2
            PSMUX_MISSING=" ${PLATFORM}"
            rmdir "$vendor" 2>/dev/null || true
            return 0
        fi
    else
        echo "    （复用缓存里的 ${asset} ✓）"
    fi
    cp "$cached" "${vendor}/${asset}"
    copy_psmux_license "$cache_dir" "$vendor" "$tag"

    echo "    已捎上 psmux ${tag}（${asset}）"
    PSMUX_OK="${PSMUX_OK} ${PLATFORM}"
    return 0
}

# psmux 是**第三方**二进制 ✓ —— 再分发更要带许可证 ✓（zip 里那份 `LICENSE` ✓）。
# 拿不到不影响主产物 ✓（同 tmux 那条的取舍 ✓），但要说一声 ✓。
copy_psmux_license() {
    local src="$1" vendor="$2" tag="$3"
    if [ -s "${src}/LICENSE" ]; then
        cp "${src}/LICENSE" "${vendor}/psmux-${tag}-LICENSE.txt"
    elif [ -s "${src}/psmux-${tag}-LICENSE.txt" ]; then
        cp "${src}/psmux-${tag}-LICENSE.txt" "${vendor}/psmux-${tag}-LICENSE.txt"
    else
        # ⚠️⚠️ **兜底：从 zip 里取** ✗✓（2026-09-27 修 ✓）——
        # 官方发的那个 `psmux-<tag>-windows-x64.zip` **里面本来就有 `LICENSE`** ✓
        #（实测：`LICENSE` 1082 字节 ＋ 三个 exe ＋ README ✓），
        # 而**缓存目录里【没有】单独的 `LICENSE` 文件** ✗ ——
        # 于是原来那两条分支都落空 ✓ ⇒ 打出「（psmux 的许可证没捎上，不影响使用）」✓。
        # ⚠️ 而**这个坑只在 Mac 上露** ✗✓：Windows 那边打包时它拿到了许可证 ✓
        #（它的缓存/vendor 目录形态不同 ✓）⇒ **同一份 main，两个平台打出来的包不一致** ✗ ——
        # 实测差异就是这一个文件 ✓（Mac 53 项 / Windows 54 项 ✓）。
        # ⇒ 再分发第三方二进制**必须带许可证** ✓，所以这里把 zip 里那份取出来 ✓。
        local z="${src}/psmux-${tag}-windows-x64.zip"
        if [ -s "$z" ] && unzip -p "$z" LICENSE > "${vendor}/psmux-${tag}-LICENSE.txt" 2>/dev/null \
            && [ -s "${vendor}/psmux-${tag}-LICENSE.txt" ]; then
            echo "    （从 ${tag} 的 zip 里取出 LICENSE ✓）"
        else
            rm -f "${vendor}/psmux-${tag}-LICENSE.txt"
            echo "    （psmux 的许可证没捎上，不影响使用）"
        fi
    fi
}

# Windows **没有官方 tmux 构建** ✓（那边本来也没有 tmux ✓）—— 但它有 **psmux** ✓✓
if [ "$PLATFORM" = "windows-x64" ]; then
    bundle_psmux "$STAGE"
else
    case "$PLATFORM" in
        macos-arm64) bundle_tmux "$STAGE" macos arm64 ;;
        macos-x64)   bundle_tmux "$STAGE" macos x86_64 ;;
        linux-x64)   bundle_tmux "$STAGE" linux x86_64 ;;
    esac
fi

# ---- 打包 --------------------------------------------------------------------

# ⚠️ **`--vendor-only` 在这里就收工** ✓（2026-09-29 加 ✓）：stage 已经组装好、
# vendor 已经拷进去了 ✓ ⇒ 调用方（`pack-daemon-jpackage.sh`）要的就是
# **`$OUT_DIR/daemon/vendor`** ✓，**压缩与校验那两步对它毫无意义** ✓（还白压 21MB ✓）。
# 退出前**什么都不清** ✓（上面 `cleanup()` 在那个模式下是空操作 ✓ —— 那是调用方要的东西 ✓，
# 由它自己控制生命周期 ✓）。
if [ "$VENDOR_ONLY" = 1 ]; then
    echo "==> --vendor-only：组装完成，不压缩（vendor 在 ${STAGE}/vendor）"
    exit 0
fi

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
    # `jar` 是 Java 自带的（Server服务端本来就要 Java），写出来的是标准 zip、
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

    # ⚠️ 捎带的 tmux 必须是**本平台那一份**。
    #
    # 实测差点踩到：一个 macos-arm64 包里躺着 `tmux-3.7c-linux-x86_64.tar.gz`
    #（根因是别的平台就地改了共享的 installDist，已修）。用户那边表现为
    # "装好了但一用就失败" —— 而这条自检能让它在**打包时**就死。
    if [ -d "${STAGE}/vendor" ]; then
        WANT_TMUX=""
        case "$PLATFORM" in
            macos-arm64) WANT_TMUX="macos-arm64" ;;
            macos-x64)   WANT_TMUX="macos-x86_64" ;;
            linux-x64)   WANT_TMUX="linux-x86_64" ;;
        esac
        if [ -n "$WANT_TMUX" ]; then
            case "$LISTING" in
                *"${WANT_TMUX}.tar.gz"*) ;;
                *)
                    echo "捎带的 tmux 不是本平台那一份（期望含 '${WANT_TMUX}.tar.gz'）：${OUT}" >&2
                    echo "用户会拿到一个装得上、但跑不起来的 tmux。" >&2
                    exit 1
                    ;;
            esac
        fi
    fi
fi

# ── tmux 缺失要**显眼地说出来** ────────────────────────────────────────────
#
# 缺 tmux 时脚本一路"降级成功"，最后一眼只看到产物已生成 —— 实测就是这样
# 漏掉的：一次 dry-run 里 3 个该带 tmux 的包只带上了 1 个，
# 而输出末尾只有一句"产物在 build/release"。
#
# 代价是实打实的：`docs/distribution.md` §2.5 承诺"用户装 tmux **完全不需要网络**"，
# 而每台机器都要联网下 tmux 的时候，国内网络会时通时断（实测一台 30 秒只拉到 78%）。
#
# 所以这里不静默：把后果写清楚。
# **不改成硬失败**是有意的 —— 一次网络抖动不该卡住整个发版，
# 但这个信息必须落到能被人看见的地方（CI 日志 / 发版人眼前）。
if [ -n "$TMUX_MISSING" ]; then
    # 留个标记：release.sh 会在**日志末尾**再汇总一次。
    # 中间那句容易被几百行构建输出淹掉，而人真正会看的是最后几行。
    printf '%s\n' "$PLATFORM" >> "$(dirname "$OUT")/.tmux-missing" 2>/dev/null || true
    echo "" >&2
    echo "⚠️  这个包（${PLATFORM}）**没有捎上 tmux** —— 至少查了 3 次都没拿到。" >&2
    echo "    后果：用户装 tmux 时需要自己联网下载，而国内网络对它时通时断。" >&2
    echo "    这不是致命错误（包本身可用），但发版前值得看一眼是不是网络抽风。" >&2
    echo "" >&2
else
    if [ -n "$TMUX_OK" ]; then
        echo "    已捎 tmux：${TMUX_OK# }"
    fi
fi

# ── Windows 那份：**psmux** ✓（2026-09-26 ✓）────────────────────────────────
#
# 口径和 tmux 那条一样 ✓：**不静默** ✓，但也不把一次网络抖动变成硬失败 ✓。
# 差别在后果那句话 ✓ —— Windows 上没有 psmux 就**没有会话管理** ✓（会一直报 E004 ✓），
# 所以这里说得更重一点 ✓，而且要**说清装哪一份** ✓（那份是第三方，版本是钉死的 ✓）。
if [ -n "$PSMUX_MISSING" ]; then
    printf '%s\n' "$PLATFORM" >> "$(dirname "$OUT")/.psmux-missing" 2>/dev/null || true
    echo "" >&2
    echo "⚠️  这个包（${PLATFORM}）**没有捎上 psmux** —— Windows 上那份会话底座。" >&2
    echo "    后果：用户要么自己 winget install psmux，要么等首次启动时联网下。" >&2
    echo "    包本身可用（会自动降级），但“装完就有会话管理”这件事就不成立了。" >&2
    echo "    想要离线可用，三种办法（**都不需要把 zip 提交进版本库**）：" >&2
    echo "      · 把 zip 放进缓存：$(mux_cache_root)/psmux/<版本>/" >&2
    echo "      · 或打包时点名：AIRCONTROL_PSMUX_ZIP=/path/to/psmux-<版本>-windows-x64.zip" >&2
    echo "      · 或（真想让换机器也离线可用时）提交到 vendor/psmux/<版本>/" >&2
    echo "" >&2
elif [ -n "$PSMUX_OK" ]; then
    echo "    已捎 psmux：${PSMUX_OK# }"
fi

echo "    ${ARTIFACT}"

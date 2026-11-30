#!/usr/bin/env bash
#
# AirControl Server服务端一键安装。
#
#   curl -fsSL https://gitee.com/zhaoquan/aircontrol/raw/main/install.sh | bash
#
# 它做四件事：选对版本 → 从**能通的源**下载 → **校验 SHA-256** → 装好并打印配对信息。
#
# ## 为什么要有这个脚本
#
# 路线图评审里写得很直白：「装 daemon 要 ./gradlew installDist 再手敲一堆参数」——
# **装不上 = 没法真用**。这一步不做，前面的东西都只是能跑，不是能用。
#
# ## 为什么下载要回退多个源
#
# 实测：GitHub 的 Release 下载会 302 跳到 release-assets.githubusercontent.com
# 和 *.blob.core.windows.net，国内**连得上、下不动**（实测 19 KB/s，120 秒只下到 38%）。
# 所以**先试 Gitee**（国内直连），失败再退 GitHub。
#
# ## 为什么一定要校验
#
# 用户是照着一条命令从网上拉二进制然后执行。不校验的话，
# 中间任何一个环节被换掉，用户毫无知觉。**校验和不是可选项。**
#
set -euo pipefail

# ── 脚本自检：中文紧邻变量的坑 ──────────────────────────────────────────────
#
# `$VAR` 后面紧跟全角字符时，shell 把多字节字符的字节当成变量名的一部分，
# 报 `VAR（: unbound variable` 然后带着 `set -u` 直接死掉。
#
# ⚠️ **这个自检是补上的，因为本脚本已经犯过两次**（`$jre_dir（`、`$JAVA_HOME_EFFECTIVE，`）：
#    两处都在"没有 Java → 下载便携 JRE"那条路上，而那条路在 Linux 的 bash 5 上
#    恰好不触发（只有 macOS 自带的 bash 3.2 会），所以 e2e 一直没暴露。
#    现象也不是"少打印一段"，而是**整个安装中断**。
#
# release.sh 和 publish-public.sh 早就装了同样的自检 —— 现在三个脚本一致。
self_check() {
    local bad
    # 先剔掉注释行：注释里写 `$VAR（` 是在**说明这个坑**，不是代码。
    bad="$(sed 's/#.*$//' "$0" | perl -ne 'print "$.: $_" if /\$[A-Za-z_][A-Za-z0-9_]*(?=[^\x00-\x7F])/' 2>/dev/null | head -3 || true)"
    if [ -n "$bad" ]; then
        echo "❌ 本脚本有裸变量紧跟中文（必须写 \${VAR}）：" >&2
        printf '%s\n' "$bad" >&2
        exit 2
    fi
}
self_check

VERSION="${AIRCONTROL_VERSION:-}"       # 留空＝装最新
PREFIX="${AIRCONTROL_PREFIX:-$HOME/.aircontrol}"
PORT="${AIRCONTROL_PORT:-8080}"
PIN="${AIRCONTROL_PIN:-}"
TMUX_SESSION="${AIRCONTROL_SESSION:-aircontrol}"
START_AFTER=0
UNINSTALL=0

GITHUB_REPO="chatterzhao/aircontrol"
GITEE_REPO="zhaoquan/aircontrol"

usage() {
    sed -n '2,24p' "$0" | sed 's/^# \{0,1\}//'
    cat <<'EOF'

选项：
  --version X.Y.Z   装指定版本（默认最新）
  --prefix DIR      安装目录（默认 ~/.aircontrol）
  --port N          WS 端口（默认 8080）
  --pin NNNN        PIN（默认随机生成 6 位）
  --session NAME    tmux 会话名（默认 aircontrol）
  --start           装完直接启动
  --uninstall       卸载（保留 ~/.aircontrol 里的会话数据）
  -h, --help        显示本帮助
EOF
}

while [ $# -gt 0 ]; do
    case "$1" in
        --version)   VERSION="${2:?}"; shift 2 ;;
        --prefix)    PREFIX="${2:?}"; shift 2 ;;
        --port)      PORT="${2:?}"; shift 2 ;;
        --pin)       PIN="${2:?}"; shift 2 ;;
        --session)   TMUX_SESSION="${2:?}"; shift 2 ;;
        --start)     START_AFTER=1; shift ;;
        --uninstall) UNINSTALL=1; shift ;;
        -h|--help)   usage; exit 0 ;;
        *) echo "未知参数：$1（-h 看帮助）" >&2; exit 2 ;;
    esac
done

say()  { printf '  %s\n' "$*"; }
step() { printf '\n==> %s\n' "$*"; }
die()  { printf '\n❌ %s\n' "$*" >&2; exit 1; }

# ── 卸载 ─────────────────────────────────────────────────────────────────────

if [ "$UNINSTALL" = 1 ]; then
    step "卸载"
    if [ -d "$PREFIX" ]; then
        # 只删程序，保留用户数据目录（将来会话记录之类放这里）
        rm -rf "$PREFIX/bin" "$PREFIX/lib"
        say "已删除 $PREFIX 下的程序文件（保留其余内容）"
    else
        say "$PREFIX 不存在，无需卸载"
    fi
    say "tmux 里正在跑的会话没有动——它们不属于安装目录"
    exit 0
fi

# ── 1. 环境检查 ───────────────────────────────────────────────────────────────

step "检查环境"

case "$(uname -s)" in
    # ⚠️⚠️ **macOS 一律引导到 Mac App Store，本脚本不给它装** ✗✓（2026-10-25 用户定 ✓）：
    #   用户的规矩：「**苹果系只走商店路线**；**不允许在 GitHub / Gitee 的 Release 里出现苹果系**」✓。
    #   这不是技术限制，是**分发渠道**的约束 ⇒ 所以这儿【主动挡住】✗，
    #   而不是"下载失败再说找不到包" ✓（后者会让人以为是我们漏发了 ✓）。
    #   开发者本机要跑，用仓库里的 `scripts/pack-daemon-jpackage.sh` ✓，不走这条公开脚本。
    Darwin)
        die "macOS 版只在 Mac App Store 提供，本站不提供 .dmg / .zip 下载。
    Mac App Store 搜「AirControl」，或打开：https://apps.apple.com/cn/search?term=AirControl
    （本脚本只负责 Linux。macOS 上不需要、也不应该用命令行装 Server服务端。）" ;;
    Linux)  OS=linux ;;
    MINGW*|MSYS*|CYGWIN*)
        die "Windows 请用 PowerShell 手动安装：下载 zip 解压后跑 bin\\daemon.bat
    （本脚本是 bash 写的，Windows 上原生跑不了；Git Bash 里的路径和进程语义也不一致）" ;;
    *) die "不支持的平台：$(uname -s)" ;;
esac

case "$(uname -m)" in
    arm64|aarch64) ARCH=arm64 ;;
    x86_64|amd64)  ARCH=x64 ;;
    *) die "不支持的架构：$(uname -m)" ;;
esac

# ⚠️ 走到这儿的只可能是 **Linux**（Darwin 上面已经挡掉了 ✓）——
#   Release 里的 Linux 产物有 x64 / arm64 两种，缺了就说清楚，
#   别让用户下到一个装不上的包。
SLUG="$OS-$ARCH"

# ⚠️ 不能只看 `command -v java`：macOS 上 /usr/bin/java 是个 **stub**，
# 没装 JDK 时它也存在，但跑起来只打印 "Unable to locate a Java Runtime."。
# 所以必须**真的解析出版本号**才算数——这是实测踩到的。
java_major() {
    java -version 2>&1 | head -1 | sed -nE 's/.*version "([0-9]+).*/\1/p'
}

# ── 便携 JRE：没有 Java 时，**自己带一个**，不动系统 ──────────────────────────
#
# 为什么不在生产机上 `apt install openjdk-17-jre-headless`：
# 那是**改系统状态**（装包、可能升依赖、要 root）。这个脚本装到用户目录下，
# 本来就不需要 root；在生产机上装系统包是越界的——**用户没批准你动他的系统**。
#
# 做法：下载官方 Temurin JRE 的压缩包，解压到 $PREFIX/jre，
# 只让这一个程序用它。删掉 $PREFIX 就是完整卸载。
#
# **Linux 和 macOS 都做。**
#
# 原来只做 Linux，macOS 让人自己 `brew install openjdk@17`。
# 但实测发现这条太容易卡住：macOS 上 `/usr/bin/java` 是个 stub（见上），
# 而 Homebrew 的 openjdk 是 keg-only、装了也不进 PATH——
# 用户会得到"我明明装了 Java 却还用不了"。
# Adoptium 两个平台都有官方包，没理由让 macOS 用户自己折腾。
ensure_portable_jre() {
    local jre_dir="$PREFIX/jre"
    if [ -x "$jre_dir/bin/java" ]; then
        JAVA_HOME_EFFECTIVE="$jre_dir"
        return 0
    fi

    # Adoptium 的 os 段：linux / mac
    local os_seg
    case "$OS" in
        linux) os_seg="linux" ;;
        macos) os_seg="mac" ;;
        *) return 1 ;;
    esac

    # ⚠️ Adoptium 把 arm64 叫 **aarch64**。直接传 arm64 会 404——
    # 这是实测确认的（查它的 assets API 返回的就是 aarch64）。
    local arch
    case "$ARCH" in
        arm64) arch="aarch64" ;;
        x64)   arch="x64" ;;
        *) return 1 ;;
    esac

    local tmp="$PREFIX/.jre-dl.$$"
    mkdir -p "$PREFIX"

    # ⚠️ **先试国内镜像，最后才退官方。**
    #
    # 实测（同一台国内机器，同样 6 秒）：
    #   清华 TUNA      12 MB   ≈ 2.1 MB/s   → 44MB 约 22 秒
    #   Adoptium 官方  ~0      ≈ 54 KB/s    → 44MB 约 14 分钟
    # **差 40 倍。** 这和"GitHub Release 下载国内连得上、下不动"是同一类问题——
    # 脚本别处都在防，唯独 JRE 这段原来没防。
    #
    # 镜像要列目录拿文件名（它不是 latest 这种重定向接口），
    # 所以比官方多一次请求，但换来 40 倍速度，值。
    say "没有 Java —— 下载便携 JRE 到 ${jre_dir}（不动系统）"

    local mirror got=0
    for mirror in \
        "https://mirrors.tuna.tsinghua.edu.cn/Adoptium/17/jre/${arch}/${os_seg}" \
        "https://mirror.nju.edu.cn/adoptium/17/jre/${arch}/${os_seg}" ; do
        # 目录名两端不一致：Adoptium 用 mac，镜像也是 mac；保持一致
        local fname
        fname="$(curl -fsSL --connect-timeout 8 -m 25 "$mirror/" 2>/dev/null \
            | grep -oE 'OpenJDK17U-jre_[^"]+\.tar\.gz' | sort -V | tail -1)"
        [ -n "$fname" ] || continue
        say "  试镜像：$mirror/$fname"
        if curl -fSL --retry 2 --connect-timeout 10 -m 300 -o "$tmp" "$mirror/$fname" 2>/dev/null; then
            got=1; break
        fi
    done

    if [ "$got" != "1" ]; then
        local url="https://api.adoptium.net/v3/binary/latest/17/ga/${os_seg}/${arch}/jre/hotspot/normal/eclipse"
        say "  镜像都不通，退官方：$url"
        say "  ⚠️ 国内从官方下可能要十几分钟，耐心等（或者挂代理）"
        if ! curl -fSL --retry 3 -m 900 -o "$tmp" "$url" 2>/dev/null; then
            rm -f "$tmp"
            return 1
        fi
    fi
    mkdir -p "$jre_dir"
    # 官方包的顶层是个带版本号的目录，剥掉它
    if ! tar xzf "$tmp" -C "$jre_dir" --strip-components=1 2>/dev/null; then
        rm -f "$tmp"; rm -rf "$jre_dir"
        return 1
    fi
    rm -f "$tmp"
    [ -x "$jre_dir/bin/java" ] || { rm -rf "$jre_dir"; return 1; }
    JAVA_HOME_EFFECTIVE="$jre_dir"
    return 0
}

JAVA_HOME_EFFECTIVE=""
JAVA_MAJOR="$(java_major || true)"
if [ -z "$JAVA_MAJOR" ]; then
    if ensure_portable_jre; then
        JAVA_MAJOR="$(JAVA_HOME="$JAVA_HOME_EFFECTIVE" "$JAVA_HOME_EFFECTIVE/bin/java" -version 2>&1 \
            | head -1 | sed -nE 's/.*version "([0-9]+).*/\1/p')"
        say "便携 JRE ${JAVA_MAJOR} ✓（在 ${JAVA_HOME_EFFECTIVE}，不影响系统）"
    fi
fi
if [ -z "$JAVA_MAJOR" ]; then
    hint=""
    # Homebrew 的 openjdk 装了也不进 PATH（keg-only），顺手给条明路
    if [ -d /opt/homebrew/opt/openjdk@17 ] || [ -d /usr/local/opt/openjdk@17 ]; then
        brew_prefix="/opt/homebrew"
        [ -d /usr/local/opt/openjdk@17 ] && brew_prefix="/usr/local"
        hint="
    这台机器上其实装了 openjdk@17，只是没进 PATH。加一行就行：
        echo 'export PATH=\"$brew_prefix/opt/openjdk@17/bin:\$PATH\"' >> ~/.zshrc && source ~/.zshrc"
    fi
    die "没有可用的 Java。需要 **Java 17 或更高**。
    macOS:  brew install openjdk@17
    Ubuntu: sudo apt install openjdk-17-jre-headless
    Fedora: sudo dnf install java-17-openjdk-headless$hint"
fi

[ "$JAVA_MAJOR" -ge 17 ] 2>/dev/null || die "Java 版本太低（${JAVA_MAJOR}），需要 17 或更高"
say "Java $JAVA_MAJOR ✓"

if command -v tmux >/dev/null 2>&1; then
    say "tmux $(tmux -V | awk '{print $2}') ✓（断线后会话能保住）"
else
    say "⚠️  没装 tmux：能连，但**会话管理用不了**（新建/切换/重开都会报 E004）"
    say "   想让会话保住（断线不丢），装一个："
    say "     macOS:  brew install tmux"
    say "     Ubuntu: sudo apt install tmux"
    say "     CentOS/OpenCloudOS: sudo dnf install tmux"
    say "   装不了也没关系——单会话照样能用。"
fi

say "平台 ${SLUG}，装到 $PREFIX"

# ── 2. 选版本 ─────────────────────────────────────────────────────────────────

step "查最新版本"

# 两个源都问一遍，谁通用谁——和 App 里那套多源回退同一个道理：
# 国内连 Gitee 稳，国外/有代理的连 GitHub 稳。
# ⚠️ **先走"raw 文件"这条零依赖的路** ✗✓（2026-09-26 加，用户问"我们应用还依赖 python 吗"✓）：
# 下面那个 `fetch_latest` 要 **python3** 解 JSON ✗ —— 而**它从来没被声明为依赖** ✗，
# 于是没装 python 的用户会看到「两个源都查不到最新版本。**检查网络**」✗ ——
# **把人引到网络上，而真因是缺个解释器** ✓（这条比"装不上"更难查 ✓）。
# `latest.json` 本来就是**发布时写好的纯文本** ✓（App 的"检查更新"读的就是它 ✓，不走 API ✓），
# 所以 `grep` 一行就够 ✓ —— **一个字节的 python 都不需要** ✓。
#
# 四个源按顺序试 ✓：raw Gitee → raw GitHub → API(Gitee, 要 python3) → API(GitHub, 要 python3)
fetch_latest_raw() {
    local url="$1" field="$2" body
    body="$(curl -fsSL -m 20 "$url" 2>/dev/null)" || return 1
    printf '%s' "$body" \
        | grep -o "\"$field\"[[:space:]]*:[[:space:]]*\"[^\"]*\"" \
        | head -1 \
        | sed 's/.*"\([^"]*\)"$/\1/'
}

fetch_latest() {
    local url="$1" kind="$2" body
    body="$(curl -fsSL -m 20 "$url" 2>/dev/null)" || return 1
    printf '%s' "$body" | python3 -c "
import sys, json
kind = '$kind'
try:
    d = json.load(sys.stdin)
    rs = d if isinstance(d, list) else [d]
    tags = [r.get('tag_name','').lstrip('v') for r in rs if r.get('tag_name')]
    # Gitee 按「最旧在前」返回，所以**不能取第一条**，得自己比版本号
    def key(v):
        return [int(x) if x.isdigit() else 0 for x in v.replace('-', '.').split('.')]
    print(max(tags, key=key) if tags else '')
except Exception:
    print('')
" 2>/dev/null
}

if [ -z "$VERSION" ]; then
    # ── ①② 零依赖：直接读发布时写好的 raw 文件（**不需要 python** ✓）──────────
    VERSION="$(fetch_latest_raw "https://gitee.com/$GITEE_REPO/raw/main/latest.json" daemon || true)"
    [ -n "$VERSION" ] && say "Gitee 上最新：$VERSION"
    if [ -z "$VERSION" ]; then
        VERSION="$(fetch_latest_raw "https://raw.githubusercontent.com/$GITHUB_REPO/main/latest.json" daemon || true)"
        [ -n "$VERSION" ] && say "GitHub 上最新：$VERSION"
    fi
    # ── ③④ 兜底：老路，要 python3（raw 文件读不到时才走到这儿 ✓）──────────
    if [ -z "$VERSION" ]; then
        VERSION="$(fetch_latest "https://gitee.com/api/v5/repos/$GITEE_REPO/releases?per_page=20" gitee || true)"
        [ -n "$VERSION" ] && say "Gitee 上最新：$VERSION"
    fi
    if [ -z "$VERSION" ]; then
        VERSION="$(fetch_latest "https://api.github.com/repos/$GITHUB_REPO/releases/latest" github || true)"
        [ -n "$VERSION" ] && say "GitHub 上最新：$VERSION"
    fi
    [ -n "$VERSION" ] || die "四个源都查不到最新版本（raw 文件 ×2 ＋ releases API ×2）。
      先看网络；本机**有 python3** 的话 API 那条也能走通。
      也可以直接指定版本：--version X.Y.Z"
else
    say "指定版本：$VERSION"
fi

# ── 3. 下载（多源回退）────────────────────────────────────────────────────────

step "下载Server服务端 ${VERSION}（${SLUG}）"

ARTIFACT="aircontrol-daemon-${SLUG}-${VERSION}.zip"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

GITEE_BASE="https://gitee.com/$GITEE_REPO/releases/download/v$VERSION"
GITHUB_BASE="https://github.com/$GITHUB_REPO/releases/download/v$VERSION"

# 先 Gitee（国内直连），失败再 GitHub。顺序不是偏好，是实测定的。
download() {
    local base="$1" name="$2" out="$3"
    curl -fSL --connect-timeout 15 -m 600 -o "$out" "$base/$name" 2>/dev/null
}

ok=0
for src in "Gitee:$GITEE_BASE" "GitHub:$GITHUB_BASE"; do
    label="${src%%:*}"; base="${src#*:}"
    printf '  从 %s 下载 … ' "$label"
    if download "$base" "$ARTIFACT" "$TMP/$ARTIFACT" && [ -s "$TMP/$ARTIFACT" ]; then
        echo "✅"; ok=1; break
    fi
    echo "失败"
done
[ "$ok" = 1 ] || die "两个源都下载失败。可能是 $SLUG 这个平台还没有产物（当前只发 Linux 的 x64 与 arm64；macOS 走 App Store）。"

# ── 4. 校验 ───────────────────────────────────────────────────────────────────

step "校验完整性"

# 校验和是**必须的**：用户照着一条命令拉二进制然后执行，不校验的话
# 中间任何一环被换掉都毫无知觉。取不到、格式不对、没有本产物都中止。
download "$base" "SHA-256SUMS" "$TMP/SHA-256SUMS" || \
    die "取不到 SHA-256SUMS，无法验证下载文件。已中止，未安装。"

# 解析规则：只认「64 位十六进制 + 文件名」两列；同产物重复列出时，
# 哈希一致视为一条（不算错），哈希冲突才拒绝。任一行的格式非法都中止，
# 避免用一份残缺的校验和文件给出虚假的安全感。
SUMS_CHECK="$(awk -v artifact="$ARTIFACT" '
    function normalize(name) {
        sub(/\r$/, "", name)
        sub(/^\*/, "", name)
        sub(/^\.\//, "", name)
        sub(/^.*\//, "", name)
        return name
    }
    {
        line = $0
        sub(/\r$/, "", line)
        if (line ~ /^[[:space:]]*#/ || line !~ /[^[:space:]]/) next
        if (NF != 2 || length($1) != 64 || $1 !~ /^[0-9a-fA-F]+$/) { badline = 1; next }
        if (normalize($2) != artifact) next
        value = tolower($1)
        if (found) {
            if (value != expected) conflict = 1
            next
        }
        expected = value; found = 1
    }
    END {
        if (conflict)    print "CONFLICT"
        else if (badline) print "BADLINE"
        else if (!found)  print "MISSING"
        else              print "OK|" expected
    }
' "$TMP/SHA-256SUMS")"
SUMS_STATUS="${SUMS_CHECK%%|*}"
case "$SUMS_STATUS" in
    OK)   EXPECTED_SHA="${SUMS_CHECK#*|}" ;;
    MISSING)  die "SHA-256SUMS 里没有本产物（${ARTIFACT}）的校验值。已中止，未安装。" ;;
    CONFLICT) die "SHA-256SUMS 里本产物（${ARTIFACT}）有多个不同的校验值，无法判定哪个可信。已中止，未安装。" ;;
    BADLINE)  die "SHA-256SUMS 存在格式错误的行，无法可信校验。已中止，未安装。" ;;
    *)        die "解析 SHA-256SUMS 失败（未知状态：${SUMS_STATUS}）。已中止，未安装。" ;;
esac

if command -v sha256sum >/dev/null 2>&1; then
    ACTUAL_SHA="$(sha256sum "$TMP/$ARTIFACT" | awk '{print $1}')"
elif command -v shasum >/dev/null 2>&1; then
    ACTUAL_SHA="$(shasum -a 256 "$TMP/$ARTIFACT" | awk '{print $1}')"
else
    die "本机没有 sha256sum 或 shasum，无法验证下载文件。已中止，未安装。"
fi
[ "$ACTUAL_SHA" = "$EXPECTED_SHA" ] || \
    die "校验失败：下载到的文件和官方校验和不一致。
    这可能是网络中间环节被篡改，也可能是下载不完整。已中止，未安装。"
say "SHA-256 匹配 ✓"

# ── 5. 安装 ───────────────────────────────────────────────────────────────────

step "安装到 $PREFIX"

mkdir -p "$PREFIX"
rm -rf "$PREFIX/bin" "$PREFIX/lib"   # 幂等：重跑就是覆盖升级
( cd "$TMP" && unzip -q "$ARTIFACT" -d "$TMP/x" )
if [ -d "$TMP/x/daemon" ]; then
    mv "$TMP/x/daemon/bin" "$PREFIX/bin"
    mv "$TMP/x/daemon/lib" "$PREFIX/lib"
else
    die "压缩包结构不对，期望里面是 daemon/bin + daemon/lib"
fi
chmod +x "$PREFIX/bin/daemon"
say "已装好：${PREFIX}/bin/daemon"

# ── 5.5 环境依赖：能装的顺手装上 ────────────────────────────────────────────
#
# 位置很讲究：放在「装好Server服务端」之后、「告诉用户怎么启动」之前 ——
# 让用户看到"安装完成"的时候，东西已经**是配好的**了。
#
# 为什么这一步值得自动做：真实用户（老师、文员）不会自己去敲 `brew install tmux`。
# 我们提示语写得再清楚，这一步也基本不会发生 —— 而没有 tmux，会话管理就是残的
#（新建/切换/重开会话全报 E004）。
#
# 走的是 `daemon deps install`，**和 `daemon setup` 里那个入口是同一份实现**：
#   · 下的是**官方构建**（tmux/tmux-builds，tmux 组织自己发的）
#   · 解压到 ~/.aircontrol/bin/，**不用 sudo、不用包管理器、全程不问任何问题**
#   · 装完顺手把推荐的 tmux 配置安排好（鼠标滚动、历史行数、ESC 延迟）
#
# ⚠️ 失败**绝不影响安装**：没有 tmux 只是少几个能力，照常能用（终端会降级成
#    裸登录 shell）。所以这里全部 `|| true`，绝不让它把整个安装带崩。
step "环境依赖"
DEPS_JAVA_HOME="${JAVA_HOME_EFFECTIVE:-}"

# ⚠️ **必须加超时保护。**
#
# 实测踩到：如果装的是**还不认识 `deps` 子命令的旧版本**（比如 `--version` 钉到
# 一个老版本），它会把 `deps` 当成普通参数、**直接把Server服务端跑起来** ——
# 于是这里**永远不返回**，整个安装卡死在一个"正在启动的Server服务端"上。
# 这不是假想：新 install.sh + 老包就是这种情况。
#
# Linux 一定有 `timeout`；macOS 自带没有，那就直接跑（那边装的必然是新包）。
run_deps() {
    if command -v timeout >/dev/null 2>&1; then
        timeout 600 "$@"
    else
        "$@"
    fi
}

say "顺手把能装的环境依赖装上（tmux）——失败不影响使用"
if [ -n "$DEPS_JAVA_HOME" ]; then
    JAVA_HOME="$DEPS_JAVA_HOME" run_deps "$PREFIX/bin/daemon" deps install || \
        say "（这步没走完，不影响使用。想再试：${PREFIX}/bin/daemon deps install）"
else
    run_deps "$PREFIX/bin/daemon" deps install || \
        say "（这步没走完，不影响使用。想再试：${PREFIX}/bin/daemon deps install）"
fi

# ── 6. 配对信息 ───────────────────────────────────────────────────────────────

step "怎么启动"

# ⚠️ 不再传 --pin：连接码由Server服务端**随机生成**，每次启动都不一样，
#    3 分钟有效、连一次就换。让用户自己定一个固定 4 位数是不安全的
#    （1 万种可能，同一网络下暴力枚举几分钟就进来了）。
# 用便携 JRE 时，启动命令前面要带上 JAVA_HOME——
# `bin/daemon` 是 Gradle 生成的脚本，它从 PATH/JAVA_HOME 找 java。
JAVA_PREFIX=""
if [ -n "$JAVA_HOME_EFFECTIVE" ]; then
    JAVA_PREFIX="JAVA_HOME=$JAVA_HOME_EFFECTIVE "
fi
LAUNCH="${JAVA_PREFIX}$PREFIX/bin/daemon --ws-port $PORT --session $TMUX_SESSION"

cat <<EOF

  Server服务端是**命令行程序**——它跑在一个终端窗口里，连接码就显示在那个窗口里。

  启动命令（下次直接复制这条，粘进终端回车）：

      $LAUNCH

  启动后那个终端里会显示：

      [daemon] 连接码 1234（2 分 59 秒内有效，连接一次即失效）
      [daemon] 手机扫码即连：      ← 下面有个二维码
      [daemon] 换一个码：直接按回车。

  • 手机扫那个二维码最省事（不用手抄）
  • 手输的话就填上面那个 4 位数
  • 码 3 分钟自动换一次，**在那个终端里按回车也能立刻换**
  • 连上一次之后这台手机就记住了，**之后重连不用再输码**

  ⚠️ 别关那个终端窗口——关了Server服务端就停了。

EOF

if [ "$START_AFTER" = 1 ]; then
    step "启动"
    say "按 Ctrl-C 停止"
    echo
    # exec 让 daemon 直接接管这个进程，Ctrl-C 就是停它，不经过一层 shell
    [ -n "$JAVA_HOME_EFFECTIVE" ] && export JAVA_HOME="$JAVA_HOME_EFFECTIVE"
    exec "$PREFIX/bin/daemon" --ws-port "$PORT" --session "$TMUX_SESSION"
else
    printf '  现在启动：%s\n\n' "$LAUNCH"
    say "（加 --start 可以让本脚本装完直接启动）"
fi

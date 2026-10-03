#!/usr/bin/env bash
#
# 把**用户文档**和**构建产物**发到公开仓（GitHub + Gitee）。
#
# 这是「发布到公开仓」的**唯一实现**，但**通常不用你直接执行**：
#
#   scripts/release.sh <版本号> ...          ← 本地发一版，它内部调本文件
#   .github/workflows/release.yml            ← CI 正式发版，也调本文件
#
# 什么时候才直接执行它：产物**已经构建好了**，只想把它发出去
# （不想重跑构建）。这时：
#
#   scripts/publish-public.sh <版本号> --dir <产物目录>
#
# 本地和 CI 共用这一份实现——之前两边各一套，正是"每次结果不一样"的根源。
#
# 用法：
#   scripts/publish-public.sh <版本号> --dir <产物目录> [--notes <说明文件>] [--dry-run] [--no-docs]
#
# 例：
#   scripts/publish-public.sh 0.1.2 --dir build/release
#   scripts/publish-public.sh 0.1.2 --dir dist --dry-run
#
# 环境变量：
#   AIRCONTROL_PUBLIC_DIR     公开仓本地目录；不存在就按下面的 remote 克隆
#   AIRCONTROL_PUBLIC_REMOTE  GitHub 侧（默认本机的 SSH 别名）
#   AIRCONTROL_GITEE_REMOTE   Gitee 侧
#   GITEE_ACCESS_TOKEN        Gitee 令牌（发 Gitee Release 用）
#   GH_TOKEN / gh 登录         发 GitHub Release 用
#
set -euo pipefail

VERSION=""
ART_DIR=""
NOTES_FILE=""

# ⚠️ **App Store 的两个链接** ✗✓（2026-10-02 加 ✓）
#
# ⚠️ **现在还没上架** ✗ ⇒ 先用**搜索页**兜底 ✓（点进去一定能找到 ✓）；
#   别写一个空链接 ✗ —— 那种点开 404 ✓，比没有更糟 ✓。
# ⇒ **上架之后**：把下面两行换成正式链接 ✓（形如
#   `https://apps.apple.com/cn/app/id1234567890` ✓），**不用重新发版** ✓ ——
#   下次发版时新生成的发布说明就会带上它 ✓。
APPSTORE_IOS_URL="${AIRCONTROL_APPSTORE_IOS_URL:-https://apps.apple.com/cn/search?term=AirControl}"
APPSTORE_MAC_URL="${AIRCONTROL_APPSTORE_MAC_URL:-https://apps.apple.com/cn/search?term=AirControl}"
DRY_RUN=0
SKIP_GITHUB=0
SKIP_GITEE=0
ALLOW_MISSING_TMUX=0
SYNC_DOCS=1

while [ $# -gt 0 ]; do
    case "$1" in
        --dir)      ART_DIR="${2:?--dir 需要路径}"; shift 2 ;;
        --notes)    NOTES_FILE="${2:?--notes 需要路径}"; shift 2 ;;
        --dry-run)  DRY_RUN=1; shift ;;
        --no-docs)  SYNC_DOCS=0; shift ;;
        # 只发 Gitee（GitHub 够不着时用 —— 见下面的长注释）。**必须显式给** ✓。
        --skip-github) SKIP_GITHUB=1; shift ;;
        # 只发 GitHub（Gitee 够不着时用）—— 与 --skip-github 对称 ✓
        # 用户的话："上传如果某个网络不通就另外一个" ✓
        --skip-gitee) SKIP_GITEE=1; shift ;;
        # 明知道包里没有 tmux 也要发 —— 默认**不允许** ✓，见下面的内容级闸。
        --allow-missing-tmux) ALLOW_MISSING_TMUX=1; shift ;;
        # ⚠️ **「这批就是不带三方件」的显式声明** ✓（2026-10-03 加 ✓）：
        #   和 `--allow-missing-tmux`（那是**例外**通道 ✗「网络抽风也要发」✓）**不是一回事** ✗✓：
        #   它说的是「**从这一版起，三方件就从 release 取，不再打进包**」✓ —— 一条**政策** ✓。
        #   ⇒ 所以它会**大声声明**（下面那道闸里打一行带 `THIRD-PARTY-POLICY` 的 ✓，
        #     发布日志里 `grep THIRD-PARTY-POLICY` 就能回答"这版是按哪条政策发的" ✓）。
        --third-party=release) THIRD_PARTY_RELEASE=1; shift ;;
        --third-party=*) echo "❌ --third-party 只认 release（打包内嵌那条老路不用给参数 ✓）" >&2; exit 64 ;;
        -h|--help)  sed -n '2,26p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
        -*)         echo "未知参数：$1" >&2; exit 2 ;;
        *)          VERSION="$1"; shift ;;
    esac
done

[ -n "$VERSION" ] || { echo "用法：$0 <版本号> --dir <产物目录>" >&2; exit 2; }

if [ "$SKIP_GITHUB" = 1 ] && [ "$SKIP_GITEE" = 1 ]; then
    echo "❌ --skip-github 与 --skip-gitee 不能同时给 —— 那样两边都不发，等于什么都没做。" >&2
    exit 2
fi
[ -n "$ART_DIR" ] || { echo "缺少 --dir" >&2; exit 2; }
[ -d "$ART_DIR" ] || { echo "产物目录不存在：$ART_DIR" >&2; exit 1; }

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TAG="v$VERSION"

# ── 平台判定：**一处说了算** ✓（macOS / Linux / Windows ✓）──────────────────────
#
# 这个脚本原来处处假设 macOS/Linux ✗：提示清一色 `brew install …` ✓，
# 而且**硬性要求 `zip`** ✗✓ —— 可整个仓库**没有一处真的调用 zip** ✓（只用 `unzip` ✓），
# 于是在 Windows 的 Git Bash 上（那儿没有 zip ✓）脚本第一步就退出 ✗：
# 看起来像"发布缺工具" ✗，其实只是**要求了一个根本用不到的命令** ✓。
# shellcheck source=lib-os.sh
. "$REPO_ROOT/scripts/lib-os.sh"
# Gitee 附件名的规范化比较（`+` 会被它换成一个空格 ✓）—— 抽成一份，守卫能直接测 ✓。
# shellcheck source=lib-gitee-assets.sh
. "$REPO_ROOT/scripts/lib-gitee-assets.sh"
TAG="v$VERSION"
PUBLIC_REPO="${AIRCONTROL_PUBLIC_REPO:-chatterzhao/aircontrol}"
GITEE_REPO="${AIRCONTROL_GITEE_REPO:-zhaoquan/aircontrol}"

# ⚠️ **两个发布页的地址** ✓（2026-10-02 加 ✓）——
#   用户点名要在提示里写出来 ✓：
#   「Windows、Linux、Android 在 https://gitee.com/zhaoquan/aircontrol/releases
#     或 https://github.com/chatterzhao/aircontrol/releases」✓
#   ⚠️ **从上面那两行推出来** ✗✓（别硬写一遍 ✓ —— 那样改仓库名时会漏改 ✓）。
RELEASES_PAGE_GITHUB="https://github.com/${PUBLIC_REPO}/releases"
RELEASES_PAGE_GITEE="https://gitee.com/${GITEE_REPO}/releases"

# `owner/repo` 拆开——拼下载地址要分开用。
# ⚠️ 之前只定义了合并的那个，而拼 URL 的地方写的是 ${GITEE_OWNER}，
#    于是生成 latest.json 时 `GITEE_OWNER: unbound variable` 直接把发布打断。
#    （`set -u` 下未定义变量是**立刻死**，不是空串——这是好事，但得知道。）
GITHUB_OWNER="${PUBLIC_REPO%%/*}"
GITHUB_REPO="${PUBLIC_REPO##*/}"
GITEE_OWNER="${GITEE_REPO%%/*}"
GITEE_REPO_NAME="${GITEE_REPO##*/}"
PUBLIC_REMOTE="${AIRCONTROL_PUBLIC_REMOTE:-git@github-chatterzhao:chatterzhao/aircontrol.git}"
GITEE_REMOTE="${AIRCONTROL_GITEE_REMOTE:-git@gitee-zhaoquan:zhaoquan/aircontrol.git}"

# Gitee 没有官方 CLI，只能走 REST + 令牌。环境变量没有就退回本机已有的凭据文件。
GITEE_TOKEN="${GITEE_ACCESS_TOKEN:-}"
if [ -z "$GITEE_TOKEN" ] && [ -f "$HOME/.config/freely/credentials.env" ]; then
    GITEE_TOKEN="$(grep -m1 '^GITEE_ACCESS_TOKEN=' "$HOME/.config/freely/credentials.env" | cut -d= -f2- | tr -d '"'"'"' \r\n')"
    [ -n "$GITEE_TOKEN" ] && echo "==> 注意：Gitee 令牌取自 ~/.config/freely/credentials.env（另一个项目的凭据）"
fi

ART_DIR="$(cd "$ART_DIR" && pwd)"
# ── 前置体检：缺什么就**现在**说 ──────────────────────────────────────────────
#
# 为什么要有这一段：这个脚本会**先推文档、再传附件**。而"缺 unzip"原来是在
# 扫到第 n 个包时才发现（第 223 行那段），那时文档可能已经推上去了 ——
# 留下一个**半发布状态**（roadmap #20 记过）。
#
# **能在第一秒验的东西，别留到第五分钟。** 而且报错要带"怎么装"。
_need() {
    command -v "$1" >/dev/null 2>&1 || {
        echo "❌ 缺少 $1 —— 发布要它。${2}" >&2
        exit 2
    }
}
_need git     "装：系统自带；macOS 可 xcode-select --install"
_need gh      "装 GitHub CLI（发 GitHub Release 用它）"
_need unzip   "装：macOS 自带；Linux 用 apt install unzip"
# ⚠️ **不要求 zip** ✗✓（2026-09-26 删 ✓）：这个脚本**只用 `unzip`** ✓
#（`zip` 从来没被调用过 ✓，只在注释里出现过 ✓）—— 而 Windows 的 Git Bash 默认**没有 zip** ✗，
# 于是"缺一个用不到的命令"会让整个发布在第一步退出 ✗✓。要求工具要**对着真调用**来 ✓。
_need curl    "装：系统自带"
if ! ac_need_python; then exit 2; fi

# 凭据：**只在真要推的时候**要求 —— 预演（--dry-run）不需要，别误伤它。
if [ "$DRY_RUN" != 1 ]; then
    if ! gh auth status >/dev/null 2>&1; then
        # ⚠️ **`gh auth status` 会打网络** ✓ —— 所以它失败**不等于没登录** ✗✓（2026-09-24 实测：
        # 代理在发布中途死掉时，这里报的是"gh 没登录" ✗，而真相是连不上 GitHub ✓；
        # 同一时刻直连 api.github.com 明明是 **200** ✓）。
        # **把三种情况分开说** ✓（"说错了原因"比"报错"更坏 ✓：它会把人推去重新登录 ✗，
        # 而真正该做的是换条路或者等网络 ✓）：
        if env -u http_proxy -u https_proxy -u all_proxy -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY \
                curl -s -o /dev/null --max-time 10 https://api.github.com/ 2>/dev/null; then
            echo "⚠️  gh 的认证检查没通过，但**直连 GitHub 是通的** —— 多半是代理的问题 ✓" >&2
            echo "    （规矩：遇到网络问题先去掉代理 ✓）本次改用直连 ✓" >&2
            unset http_proxy https_proxy all_proxy HTTP_PROXY HTTPS_PROXY ALL_PROXY
        elif curl -s -o /dev/null --max-time 10 https://api.github.com/ 2>/dev/null; then
            echo "❌ gh 没登录（GitHub 连得上，但 gh 没有凭据）—— 发 GitHub Release 需要它。" >&2
            echo "   先：gh auth login（或用 GH_TOKEN 环境变量）" >&2
            exit 2
        else
            echo "❌ 连不上 GitHub（直连与走代理都不行）—— **这不一定是没登录** ✓。" >&2
            echo "    网络恢复后重跑即可（发布是幂等的 ✓）：" >&2
            echo "      $0 $VERSION --dir <产物目录>" >&2
            exit 2
        fi
    fi
    if [ -z "${GITEE_TOKEN:-}" ]; then
        echo "❌ 没有 Gitee 令牌（GITEE_ACCESS_TOKEN）—— 发 Gitee Release 需要它。" >&2
        echo "   设置：export GITEE_ACCESS_TOKEN=…（或写进 ~/.config/…/credentials.env）" >&2
        exit 2
    fi
fi

echo "==> 发布 ${TAG}（产物：${ART_DIR}）"

if [ "$SKIP_GITEE" = 1 ]; then
    echo ""
    echo "⚠️  --skip-gitee：这一版**只发 GitHub**，Gitee 侧会是空的。"
    echo "    注意：**App 的更新检查是先读 Gitee 的** ✓ —— 只发 GitHub 时，"
    echo "    已经装了 App 的用户**收不到这一版** ✗（他们得从 Gitee 才看得到 ✓）。"
    echo "    所以这个方向只在 Gitee 确实够不着时才用 ✓，恢复后务必补发 ✓。"
    echo ""
fi

if [ "$SKIP_GITHUB" = 1 ]; then
    echo ""
    echo "⚠️  --skip-github：这一版**只发 Gitee**，GitHub 侧会是空的。"
    echo "    为什么允许：这个项目的用户主要走 Gitee（App 的更新检查也先读 Gitee ✓），"
    echo "    而 GitHub 够不着时「整批不发」对用户是净损失 ✗。"
    echo "    **但必须记住补** ✓：网络恢复后原样重跑（去掉 --skip-github）即可，"
    echo "    Gitee 那边已存在会自动覆盖 ✓。"
    echo ""
fi

# Release 说明：优先用 --notes 给的文件，否则从 CHANGELOG 里切出本版本那一节
if [ -z "$NOTES_FILE" ]; then
    NOTES_FILE="$(mktemp)"
    NOTES="$(awk -v ver="$VERSION" '
        $0 ~ "^## \\[" ver "\\]" {f=1; next}
        f && /^## \[/ {exit}
        f {print}
    ' "$REPO_ROOT/dist/public-repo/CHANGELOG.md" 2>/dev/null || true)"
    {
        # ⚠️⚠️ **苹果那段必须排在最前面** ✗✓（2026-10-02 实测 ✓）
        #
        # 为什么 ✗：**Gitee 的发行版描述有长度上限** ✓ ——
        #   实测截到 **2000 个字符** ✓，而 **CHANGELOG 那一节自己就占满了** ✗✓
        #   （0.2.5 实测：Gitee 那边 body 长度正好 1999 ✓，**苹果那段一个字都没有** ✗；
        #    而 GitHub 那边是好的 ✓ —— 它走 `--notes-file` ✓，不限长 ✓）。
        #
        # ⇒ **越重要的越要排前面** ✓：拿 Mac ／ iPhone 的人**必须在被截断之前看到它** ✓，
        #   否则他翻遍下载区找不到自己的包 ✓，还以为没发布 ✓。
        # ⚠️⚠️ **苹果系请去 App Store** ✗✓（**2026-10-02 加，用户要求 ✓**）
        #
        # 用户原话：「**在发布文档和 README.md 写清楚苹果系应请到 App Store 安装给自动跳转**」✓
        #
        # ## 为什么必须放进【每一份】发布说明 ✗
        #
        # 这一页发的**只有 Windows / Linux / Android** ✓（macOS 与 iOS 改走 App Store 了 ✓）。
        # 而**拿 Mac 或 iPhone 的人照样会搜到这一页** ✓ ⇒ 他**找不到自己的包** ✗ ⇒
        # 要么以为没发布 ✓、要么去下那个**普通用户根本装不上**的 ipa ✗✓。
        #
        # ⇒ 这段的作用就是【在他白找之前把他送走】✓ —— 这就是"自动跳转" ✓。
        # ⚠️⚠️ **这一段是用户 2026-10-02 点名要的** ✓：
        #   「应该提示电脑端安装 Server服务端，手机安装 Client客户端。
        #     提示还行写 macOS 和 iOS 在 App Store 下载，
        #     Windows、Linux、Android 在 gitee 或 github 的 releases」
        #   ⇒ **一句话说清"哪台设备装哪个"＋"去哪儿拿"** ✓ ——
        #   这两件事【本来就是最容易搞混的】✗（有人拿手机去下 Server服务端 ✓）。
        echo "## 📥 装哪个？去哪儿拿？"
        echo
        echo "**先看你手上是什么设备** ✓ —— 两个应用【装的东西不一样】✗："
        echo
        echo "| 你的设备 | 装哪个 | 去哪儿拿 |"
        echo "|---|---|---|"
        echo "| **电脑**（要被看屏幕／被敲命令的那台） | **Server服务端** | 见下表 |"
        echo "| **手机 / 平板**（用来看和敲的那台） | **Client客户端** | 见下表 |"
        echo
        echo "然后按系统分 ✓："
        echo
        echo "| 系统 | 去哪儿 |"
        echo "|---|---|"
        echo "| **macOS** | [App Store](${APPSTORE_MAC_URL}) ✓ |"
        echo "| **iOS / iPadOS** | [App Store](${APPSTORE_IOS_URL}) ✓ **免费** ✓ |"
        echo "| **Windows** | [Gitee](${RELEASES_PAGE_GITEE}) ／ [GitHub](${RELEASES_PAGE_GITHUB}) ✓ |"
        echo "| **Linux** | [Gitee](${RELEASES_PAGE_GITEE}) ／ [GitHub](${RELEASES_PAGE_GITHUB}) ✓ |"
        echo "| **Android** | [Gitee](${RELEASES_PAGE_GITEE}) ／ [GitHub](${RELEASES_PAGE_GITHUB}) ✓ |"
        echo
        echo "⚠️ **苹果系（macOS ／ iOS）【不在这一页** ✗**】** —— 苹果的规矩是应用走 App Store ✓，"
        echo "所以上一张表里**找不到它们的安装包** ✓，这是对的 ✓。"
        echo "（下载区那个 \`.ipa\` **普通用户装不上** ✗，它只用于上架 ✓。）"
        echo
        echo
        echo "---"

        [ -n "$NOTES" ] && echo "$NOTES" || echo "版本 $VERSION"
        echo
        echo "---"
        echo
        echo '**校验**：下载后请核对 `SHA-256SUMS`：'
        echo
        echo '```bash'
        echo 'shasum -a 256 -c SHA-256SUMS'
        echo '```'
        echo
        echo "安装步骤见 [安装Server服务端](https://github.com/${PUBLIC_REPO}/blob/main/docs/install-server.md)。"
        echo
        echo "---"
        echo
    } > "$NOTES_FILE"
fi

# ⚠️⚠️ **按【字符】截 NOTES，不按字节** ✗✓（2026-10-02 修，用户报的 ✓）
#
# 原来写的是 `head -c 2000` ✗ —— 它是**按字节**的 ✓，而中文一个字 **3 字节** ✗
# ⇒ **必然切在半个字中间** ✗（实测末尾是 `\xef\xbc` ✓ = "，" 三字节只发了两个 ✓）。
# ⇒ Gitee 收到**非法 UTF-8** ⇒ 它把**整段**都存成了乱码 ✗✗
#   （用户原话：「**release 页面乱码的**」✓ —— 满屏 U+FFFD ✓；
#    而 **GitHub 那边是好的** ✓：它走 `--notes-file` ✓，不截断 ✓）。
#
# ⚠️ **必须定义在【顶层】** ✗✓ —— 我第一版把它塞进了「release 已存在 ⇒ PATCH」
#   那个分支里 ✓ ⇒ **「release 不存在 ⇒ 建」那条路【根本看不到它** ✗**】** ⇒
#   实测报 `_notes_2000: command not found` ✓，而 Gitee 那边**只见一句
#   "发行版的描述不能为空"** ✗✓（真正的错被它自己吞了 ✓）。
_notes_2000() {
    python3 - "$NOTES_FILE" <<'PYEOF'
import sys, pathlib
try:
    t = pathlib.Path(sys.argv[1]).read_text(encoding='utf-8')
except Exception:
    t = ''
sys.stdout.write(t[:2000])
PYEOF
}

# ── 安全闸：发布前扫敏感数据 ──────────────────────────────────────────────────
#
# **这是最后一道能拦住它的地方。** 实测教训：开发时顺手把真实地址填进 placeholder，
# 编进了 APK，0.1.3 和 0.1.4 两个包**发出去之后**才发现——那时它已经躺在公开平台上了。
#
# 所以：推任何东西之前先扫；**命中就中止**，没有"警告但继续"这一档。
#
# 扫两类东西：
#   1. 要推上去的**文档**（dist/public-repo/）
#   2. 要上传的**产物**（APK / zip —— 二进制也要扫，实测泄露就是发生在 APK 里）
#
# 规则在 scripts/sensitive-patterns.txt，一处维护。
SENSITIVE_FILE="$REPO_ROOT/scripts/sensitive-patterns.txt"

# ⚠️ **直接扫文件，不要把内容 cat 进 shell 变量** ✗✓ ——
#
# 原来的写法是 `scan_text "$f" "$(cat "$f")"` ✓：一个 71 MB 的 dmg 会变成
# 一个 71 MB 的 bash 变量 ✗，然后**每条规则各管一遍**（9 条 ≈ 640 MB 的管道流量 ✗）——
# 实测这一整段（扫描 + 文档同步）要 **95 秒** ✗✓，是发布里最后一块大头 ✓。
# 改成让 grep 直接读文件：**同样的规则、同样的判定** ✓，但那 95 秒掉到几秒 ✓。
# 另外先做一次"合并规则"的预扫 ✓：一条都没命中就直接结束（绝大多数情况 ✓），
# 真命中了再逐条跑一遍把**是哪条规则**说清楚 ✓（报错信息一个字都不少 ✓）。
scan_text() {   # scan_text <文件>
    local file="$1" hit=0 combined="" pattern
    [ -e "$file" ] || return 0
    while IFS= read -r pattern; do
        case "$pattern" in ''|'#'*) continue ;; esac
        combined="${combined}${combined:+|}( ${pattern} )"
    done < "$SENSITIVE_FILE"
    if [ -n "$combined" ] && ! grep -qE -- "$combined" "$file" 2>/dev/null; then
        return 0            # 一次读盘就排除了 ✓
    fi
    while IFS= read -r pattern; do
        case "$pattern" in ''|'#'*) continue ;; esac
        if grep -qE -- "$pattern" "$file" 2>/dev/null; then
            echo "    ❌ $file 命中敏感规则：$pattern" >&2
            hit=1
        fi
    done < "$SENSITIVE_FILE"
    return $hit
}

security_gate() {
    # ⚠️ **规则文件不在就中止，不能"跳过并放行"。**
    #
    # 安全闸是发布的最后一道防线；它"因为找不到自己的规则而通过"，
    # 等于把防线变成了装饰——文件被改名/漏拷/路径写错，闸会一声不响地全放过去，
    # 还照样打 "✅ 没发现敏感数据"。宁可挡住一次发布让人来查。
    [ -f "$SENSITIVE_FILE" ] || {
        echo "❌ 找不到敏感规则文件：${SENSITIVE_FILE}" >&2
        echo "   安全闸无法执行 —— 拒绝继续发布（这不是可以跳过的一步）。" >&2
        return 1
    }
    echo "==> 安全闸：扫敏感数据"
    local failed=0

    # ① 凭据的**实际值**——比查"变量名"强得多。
    #
    #    规则文件里写的是 `GITEE_ACCESS_TOKEN` 这类**名字**，只能拦住
    #    "把变量名写进文档"这种失误；真正要命的是**值本身被拼进某个文件**
    #    （比如拼 URL 时把带 token 的地址写进了产物）。那种情况名字根本不会出现。
    #
    #    所以这里把令牌的**值**也当成一条规则，临时加进检查。
    local secret_values=()
    [ -n "${GITEE_TOKEN:-}" ] && secret_values+=("$GITEE_TOKEN")
    [ -n "${PUBLIC_REPO_TOKEN:-}" ] && secret_values+=("$PUBLIC_REPO_TOKEN")
    [ -n "${GH_TOKEN:-}" ] && secret_values+=("$GH_TOKEN")

    scan_secret_value() {   # scan_secret_value <文件>
        local file="$1" hit=0 v
        [ -e "$file" ] || return 0
        for v in ${secret_values[@]+"${secret_values[@]}"}; do
            [ ${#v} -ge 8 ] || continue          # 太短的会误报
            if grep -qF -- "$v" "$file" 2>/dev/null; then
                echo "    ❌ ${file} 里出现了**凭据的实际值**（这条最严重）" >&2
                hit=1
            fi
        done
        return $hit
    }

    # ⓪ **任何看起来像真实 IPv4 的地址** —— 通用规则，不再逐条列 IP。
    #
    #    为什么不用规则表：那张表被 git 跟踪，写真实 IP 等于**闸自己成了泄漏源**；
    #    而且每来一个新 IP 都得手动加，一定会漏（实测漏过一次，
    #    等发现时那个 IP 已经随文档发出去了）。
    #
    #    允许的只有**文档示例段**：
    #      RFC 5737：192.0.2.x / 198.51.100.x / 203.0.113.x
    #      常见示例写法：192.168.1.100 / 10.0.0.1
    #    其余一律拦——**宁可误报让人来确认，也不能漏**。
    scan_ips() {   # scan_ips <文件>
        # ⚠️ 直接传**路径**给扫描器（它本来就能接路径 ✓，构建期闸 `check-artifact-safe.sh`
        # 就是这么调的 ✓）—— 不要再 `cat` 进变量 ✗：71 MB 的 dmg 走一遍变量，
        # 光这一步就是几十秒 ✗✓。
        local file="$1"
        # ⚠️ **路径要归一成绝对路径** ✓：ASSETS 里可能是相对路径 ✗，而调用点的工作目录
        # 未必是仓库根 ✓ → python 打不开文件 → 退出码 2 ✓ → 会报成"扫描器失败" ✗✓
        #（实测就是这么撞上的 ✓）。归一之后，"打不开"才是真的打不开 ✓。
        case "$file" in
            /*) ;;
            *) file="$REPO_ROOT/$file" ;;
        esac
        local hits rc
        # ⚠️ 必须把 python3 的退出码和"没命中"分开。
        #
        # 以前是 `... 2>/dev/null` + `[ -n "$hits" ] || return 0`：
        # 解释器不存在或崩了同样得到空串，于是**扫描失败被当成扫描通过**。
        # 这里显式判退出码，非 0 一律按"闸没跑成"处理。
        # 规则本身抽到 scripts/scan-ips.sh 里 —— **那样才能单测**，
        # 而且它能单独解释两类误报（JDK 版本号 / 压缩数据噪声）。见那个脚本的注释。
        hits="$(python3 "$REPO_ROOT/scripts/scan-ips.py" "$file" 2>/dev/null)"
        rc=$?
        # ⚠️ 扫描器的退出码约定：**0 = 干净 / 1 = 命中 / 2 = 扫描器自己出错**。
        # 所以这里只有 **>1** 才算"扫描没跑成" —— 早先写成 `-ne 0` 时，
        # "命中"（1）会被误判成"扫描器失败"，把正常的拦截说成了故障（实测撞到）。
        if [ "$rc" -gt 1 ]; then
            echo "❌ 安全闸：IP 扫描器执行失败（退出码 ${rc}，文件 ${file}）" >&2
            echo "   扫描没跑成 ≠ 没发现问题 —— 拒绝继续发布。" >&2
            return 1
        fi
        [ -n "$hits" ] || return 0
        echo "    ❌ $file 里有**看起来像真实 IP** 的地址（文档只能用示例段）：" >&2
        printf '%s\n' "$hits" | sed 's/^/         /' >&2
        return 1
    }

    # ① 文档（纯文本，直接读）
    if [ "$SYNC_DOCS" = 1 ]; then
        while IFS= read -r f; do
            scan_text "${f#$REPO_ROOT/}" || failed=1
            scan_ips "$f" || failed=1
            scan_secret_value "$f" || failed=1
        done < <(find "$REPO_ROOT/dist/public-repo" -type f ! -name '.gitignore')
    fi

    # ② 产物：二进制也要扫——**这次的泄露就发生在 APK 里**（一个 placeholder 字符串）。
    #    用 strings 把可打印串抠出来再匹配；APK 是 zip，得先解开。
    local tmp; tmp="$(mktemp -d)"

    # ⚠️ **把规则合并成一条**（2026-09-23）✗→✓：原来是"每条规则各扫一遍解压出来的树" ✗ ——
    # 而包里**带着一个 JRE** ✓（解压后上百 MB、几千个文件 ✓），9 条规则 × 4 个包
    # = 36 遍全树递归 grep ✗✓，实测这一段 **36 秒** ✓（`⏱ 安全闸…` 打出来的就是这个数 ✓）。
    # 合并之后：**一次**递归 grep 就能判定"有没有命中" ✓；真命中了再按老办法逐条跑一遍
    # 把"是哪条规则"说清楚 ✓（报错信息一个字都不少 ✓，而这种命中本来就极罕见 ✓）。
    # ⚠️ **用 `grep -f` 读规则文件本身**（2026-09-23 改）✗→✓：
    # 我先试的是"手工拼一条 `( p1 )|( p2 )|…` 的正则" ✗ —— 实测**匹配不上** ✗✓，
    # 而我把 stderr 丢进 /dev/null 了 ✗ → 于是合并预扫恒等于"没命中" ✓
    # → **规则检查等于被关掉** ✗✗（自己写优化把闸拆了 ✓，靠"临时加一条规则试试"才抓出来 ✓）。
    # `grep -f` 是正统做法 ✓：一行一条、天然是"或" ✓、不用管转义 ✓。
    # 但**必须先把注释和空行剔掉** ✓：`-E` 下空行会匹配一切 ✗，`#…` 会被当成模式 ✗。
    local pattern_file="$tmp/patterns.txt"
    : > "$pattern_file"
    while IFS= read -r __cp; do
        case "$__cp" in ''|'#'*) continue ;; esac
        printf '%s\n' "$__cp" >> "$pattern_file"
    done < "$SENSITIVE_FILE"
    local n_patterns; n_patterns="$(wc -l < "$pattern_file" | tr -d ' ')"
    [ "${n_patterns:-0}" -gt 0 ] || {
        echo "❌ 安全闸：规则文件里一条有效规则都没有 —— 拒绝发布（扫描没跑成 ≠ 没问题）" >&2
        return 1
    }

    # ⚠️ **每个产物并行扫**（2026-09-23）✓：解压 + 全树 grep + IP 扫描都是**逐文件独立**的 ✓，
    # 串着跑就是白白等 ✓ —— 实测串行这一段 ~25 秒 ✓，并行后墙钟≈最慢的那个 ✓。
    # 每个子 shell 用**自己的**临时目录 ✓（共用 `$tmp/x` 会互相 rm -rf ✗✓，那会扫出假干净 ✗）。
    local pids=() i=0
    for f in "${ASSETS[@]}"; do
        local name; name="$(basename "$f")"
        i=$((i + 1))
        (
            local atmp="$tmp/x-$i"
            case "$name" in
            *.apk|*.zip)
                rm -rf "$atmp"; mkdir -p "$atmp"
                # ⚠️ unzip 不在/解包失败时**必须中止**，不能 `|| true` 后去扫一个空目录 ——
                # 那会让"没解开"看起来像"扫过了没问题"。
                if ! command -v unzip >/dev/null 2>&1; then
                    echo "❌ 安全闸：需要 unzip 才能检查压缩包内容（本机没有）" >&2
                    echo "   装一个再发（brew install unzip / apt install unzip）—— 这一步不能跳。" >&2
                    return 1
                fi
                if ! unzip -q -o "$f" -d "$atmp" 2>/dev/null; then
                    echo "❌ 安全闸：解不开 ${f}（可能损坏或不是 zip）" >&2
                    return 1
                fi
                # grep -r 直接扫解开的目录（含 classes.dex 这类二进制，grep 会当文本找）
                #
                # ⚠️ **先合并扫一次**（2026-09-23）✗→✓：原来是每条规则各扫一遍全树 ✗ ——
                # 包里带着一个 JRE ✓（解压后上百 MB、几千个文件 ✓），9 条 × 4 个包
                # = 36 遍递归 grep ✗✓，实测这一段 **36 秒** ✓。合并后一次就能判定"有没有" ✓；
                # 真命中了才逐条跑一遍把"是哪条"说清楚 ✓（报错内容一字不少 ✓，命中本就罕见 ✓）。
                # ⚠️ 退出码要分清：0=没命中 / 1=命中 / **2=扫描器自己出错** ✓ ——
                # 出错绝不能当成"干净" ✗（那正是"扫描没跑成 ≠ 没问题" ✓）。
                # ⚠️ 退出码要分清：0=没命中 / 1=命中 / **2=扫描器自己出错** ✓ ——
                # 出错绝不能当成"干净" ✗（那正是"扫描没跑成 ≠ 没问题" ✓）。
                set +e
                grep -rqE -f "$pattern_file" "$atmp" 2>/dev/null
                local pat_rc=$?
                set -e
                case "$pat_rc" in
                    0)
                        # 命中了才逐条跑一遍 —— 目的是**说清是哪条** ✓
                        while IFS= read -r pattern; do
                            case "$pattern" in ''|'#'*) continue ;; esac
                            if grep -rqE -- "$pattern" "$atmp" 2>/dev/null; then
                                echo "    ❌ $name 命中敏感规则：$pattern" >&2
                                failed=1
                            fi
                        done < "$SENSITIVE_FILE"
                        ;;
                    1) : ;;   # 干净 ✓
                    *)
                        echo "❌ 安全闸：规则扫描器执行失败（文件 ${f}）—— 扫描没跑成 ≠ 没问题" >&2
                        failed=1
                        ;;
                esac
                # 凭据的**值**：二进制产物里也要查（token 被拼进字符串常量这种事
                # 完全可能发生，而它不会带任何"看起来像密钥"的形状）
                local v
                local sec_args=()   # bash 3.2 下空数组展开会炸 ✗ → 用计数判空 ✓
                for v in ${secret_values[@]+"${secret_values[@]}"}; do
                    [ ${#v} -ge 8 ] || continue
                    sec_args[${#sec_args[@]}]="-e"
                    sec_args[${#sec_args[@]}]="$v"
                done
                if [ "${#sec_args[@]}" -gt 0 ] && grep -rqF "${sec_args[@]}" "$atmp" 2>/dev/null; then
                    echo "    ❌ $name 里出现了**凭据的实际值**（这条最严重）" >&2
                    failed=1
                fi
                # ⚠️ **IP 也要查**（2026-09-23 补的漏洞 ✗）：这个分支原来只查"规则 + 凭据值" ✓，
                # **从来不跑 IP 扫描** ✗✓ —— 于是"压缩包里藏一个真实 IP"能大摇大摆过闸 ✓。
                # 实测：往真包里塞一个**未压缩**的 `8.8.8.8`，旧版本和新版本都放行 ✗
                # （A/B 跑过两遍 ✓，所以这不是我改出来的回归 ✓，是原来就有的洞 ✓）。
                # 扫描器本身**能直接吃 zip** ✓（单测过：`scan-ips.py <zip>` → 命中并返回 1 ✓）。
                scan_ips "$f" || failed=1
                ;;
            *)
                scan_text "$f" || failed=1
                scan_ips "$f" || failed=1
                ;;
        esac
            # ⚠️⚠️ **子 shell 必须把自己的失败"带出去"** ✓✓ ——
            # 里头那些 `failed=1` 改的是**子 shell 自己的副本** ✗，父进程看不到 ✗✓。
            # 第一版漏了这一句，实测后果很严重：**闸一边打印"命中敏感规则"、
            # 一边放行发布** ✗✗（退出码 0 ✓）—— 那比不扫还危险 ✓（"看起来扫过了" ✗）。
            # `exit $failed` 之后，父进程那句 `wait … || failed=1` 才有意义 ✓。
            exit "${failed:-0}"
        ) &
        pids[${#pids[@]}]=$!
    done
    local __pid
    for __pid in ${pids[@]+"${pids[@]}"}; do
        wait "$__pid" || failed=1
    done
    rm -rf "$tmp"

    if [ "$failed" = 1 ]; then
        cat >&2 <<'EOF'

❌ 安全闸拦截：产物或文档里含敏感数据，**已中止发布**。

   修掉之后重跑。规则在 scripts/sensitive-patterns.txt。
   （如果是规则本身误报，改规则——但**别绕过闸**：这道闸存在的唯一理由，
     就是有一次这种错误已经发出去了才被发现。）

EOF
        exit 1
    fi
    echo "    ✅ 没发现敏感数据"
}

# ── UI 文案检查：Kotlin 字符串里不许有 markdown ──
#
# Kuikly 的 `Text` **不解析 markdown**——写 `**加粗**` 会原样显示成 `**加粗**`。
# 这个坑本项目**犯过三次**（每次都是在截图里才看见，代码里完全正常），
# 所以放进发布闸：发之前扫一遍。
ui_text_lint() {
    echo "==> UI 文案检查（markdown 星号）"
    local bad
    bad="$(grep -rnE '"[^"]*\*\*[^"]*"' "$REPO_ROOT/app/shared/src" 2>/dev/null \
        | grep -vE ':\s*(//|\*)' | head -5 || true)"
    if [ -n "$bad" ]; then
        echo "    ❌ Kotlin 字符串里有 markdown 星号（界面会原样显示出来）：" >&2
        printf '%s\n' "$bad" >&2
        echo "    改成纯文字，或用 Kuikly 的富文本。" >&2
        exit 1
    fi
    echo "    ✅ 没有"
}

# ── 源码泄漏检查 ──────────────────────────────────────────────────────────────
#
# **项目不开源**，所以产物里不能有源码、也不能有能把源码还原出来的东西：
#
#   - `*.kt` / `*.java` / `*.kts`：源文件本身（构建配置写错就会被打进去）
#   - `*.map`：sourcemap——它**就是**用来把编译产物映射回源码的
#   - `*.dSYM` / `*-sources.jar`：调试符号与源码包
#   - 任何 `src/` 目录
#
# 编译产物（`.class` / `.dex` / `.dylib`）**不算**：那是二进制字节码，
# 能看出结构但看不到实现。附带说明一点：Kotlin 会在 class 里嵌 `@Metadata`
# 注解（描述类结构、签名、可空性）——那是 Kotlin 语言机制的一部分，
# 去掉会破坏反射，**不是"源码泄漏"**。这里不拦它，但记一笔让你知道。
LEAK_PATTERNS='\.kt$|\.kts$|\.java$|\.map$|\.dSYM$|-sources\.jar$|/src/'

source_leak_check() {
    echo "==> 源码泄漏检查（项目不开源）"
    local failed=0 tmp; tmp="$(mktemp -d)"
    for f in "${ASSETS[@]}"; do
        local name; name="$(basename "$f")"
        case "$name" in
            *.apk|*.zip)
                rm -rf "$tmp/x"; mkdir -p "$tmp/x"
                # ⚠️ unzip 不在/解包失败时**必须中止**，不能 `|| true` 后去扫一个空目录 ——
                # 那会让"没解开"看起来像"扫过了没问题"。
                if ! command -v unzip >/dev/null 2>&1; then
                    echo "❌ 安全闸：需要 unzip 才能检查压缩包内容（本机没有）" >&2
                    echo "   装一个再发（brew install unzip / apt install unzip）—— 这一步不能跳。" >&2
                    return 1
                fi
                if ! unzip -q -o "$f" -d "$tmp/x" 2>/dev/null; then
                    echo "❌ 安全闸：解不开 ${f}（可能损坏或不是 zip）" >&2
                    return 1
                fi
                # ① 文件名本身就暴露源码的（源文件、sourcemap、调试目录）
                #
                # ⚠️ 用 `find | grep -E` 而不是 `find -regex`：
                # macOS 的 BSD find **不支持 `-regextype`**，那条命令会静默失败，
                # 于是 `hits` 永远为空、检查**永远通过**——比没有检查更危险，
                # 因为它给的是假信心。（这个 bug 就是写完之后做阳性对照才发现的。）
                local hits
                hits="$(find "$tmp/x" 2>/dev/null | grep -E "$LEAK_PATTERNS" | head -5 || true)"
                if [ -n "$hits" ]; then
                    echo "    ❌ $name 里有源码类文件：" >&2
                    printf '        %s\n' $hits >&2
                    failed=1
                fi
                # ② **jar 里面**也要看——daemon 的依赖都是 jar，源码包很容易混进去
                while IFS= read -r j; do
                    local inner
                    inner="$(unzip -l "$j" 2>/dev/null | grep -E "$LEAK_PATTERNS" | head -3 || true)"
                    if [ -n "$inner" ]; then
                        echo "    ❌ $(basename "$j") 里含源码类条目：" >&2
                        printf '        %s\n' "$inner" >&2
                        failed=1
                    fi
                done < <(find "$tmp/x" -name '*.jar' 2>/dev/null)
                ;;
        esac
    done
    rm -rf "$tmp"
    if [ "$failed" = 1 ]; then
        cat >&2 <<'EOF'

❌ 源码泄漏检查未通过，**已中止发布**。

   本项目不开源。产物里出现源码、sourcemap、或调试符号都不能发。
   先查构建配置里是不是把 src/ 或 *.map 一起打进去了。

EOF
        exit 1
    fi
    echo "    ✅ 没有源码类文件"
}

# ── 脚本自检：中文紧邻变量的坑 ────────────────────────────────────────────────
#
# `$VAR` 后面**紧跟全角字符**时，shell 会把多字节字符的字节当成变量名的一部分，
# 于是报 `VAR）: unbound variable` 然后死掉。
#
# 这个坑在本项目**踩了四次**（中文文案密集的脚本特别容易中）。
# 所以让脚本自己先扫一遍——比靠人记住靠谱。
self_check() {
    local bad
    # ⚠️ 每一条都要 `|| true`：macOS 的 grep **没有 -P**，
    # 而 `set -o pipefail` 会让"grep 失败"变成"整条管道失败"，
    # 赋值语句失败 → `set -e` → **自检自己把脚本杀了**（实测踩到）。
    # 检查工具不能比被检查的东西更脆。
    bad="$(grep -nP '\$[A-Za-z_][A-Za-z0-9_]*(?=[^\x00-\x7F])' "$0" 2>/dev/null | head -3 || true)"
    # macOS 的 grep 没有 -P，退回用 perl 做同样的检查
    if [ -z "$bad" ] && command -v perl >/dev/null 2>&1; then
        # ⚠️ 先剔掉注释行：注释里写 `${VAR}（` 是在**说明这个坑**，不是代码。
    #    第一版没剔，结果自检把解释它自己的注释当成了违规（实测踩到）。
    bad="$(sed 's/#.*$//' "$0" | perl -ne 'print "$.: $_" if /\$[A-Za-z_][A-Za-z0-9_]*(?=[^\x00-\x7F])/' 2>/dev/null | head -3 || true)"
    fi
    if [ -n "$bad" ]; then
        echo "❌ 本脚本有裸变量紧跟中文（必须写 \${VAR}）：" >&2
        printf '%s\n' "$bad" >&2
        exit 2
    fi
}

# ── 0. 更新 latest.json ──────────────────────────────────────────────────────
#
# Client客户端「检查更新」读的就是它（raw 文件，**不走 API**）。
#
# 为什么不用 API：实测 **Gitee 的 API 对未认证请求直接限流**
# （`403 Forbidden (Rate Limit Exceeded)`，带 token 才 200），而 App 不可能带 token。
# 仓库里的普通文件没这个问题。
#
# 发版时**必须**更新它，否则Client客户端永远看到旧版本号。
# 产物清单要在 ASSETS 收齐之后才能算，所以 latest.json 挪到后面写（见下方）。
LATEST_JSON="$REPO_ROOT/dist/public-repo/latest.json"

# ⚠️ latest.json 必须在**文档同步之前**生成。
# 它是被 rsync 一起推上去的一个文件——生成晚了就赶不上这趟车，
# 结果是Client客户端永远看到**上一个版本**（实测踩到：公开仓的 commit 是 v0.1.15，
# 而里面的 latest.json 还写着 0.1.14）。
# ⚠️ 顺序是有依赖的，不能随便挪：
#     收产物 → 写 latest.json → 推文档 → 过闸 → 上传
#   latest.json 里要写各平台的**直链和各产物自己的最低系统版本**，所以得先收产物；
#   它又是随文档一起 rsync 推上去的，所以得在推文档之前写好。
#   （实测踩过两头：先写后收 → 读到空产物清单；先推后写 → 版本永远慢一拍。）
shopt -s nullglob
# ⚠️ 安装器（dmg/deb/msi）也要发 —— 它们是"双击就能装"的那条路。
# 安全闸对它们走的是**原始内容扫描**那条 fallback：压缩格式只能扫到未压缩的部分，
# 所以真正的保障是**它们由同一份 installDist 打出来**（那份的 zip 是被完整解开扫过的）。
# ⚠️⚠️ **安装器的文件名里，版本号后面还可能有别的东西** ✗✓（2026-09-29 实测踩到）：
#   Windows 那边定的是 `AirControl-<版本>-x64.msi` ✓（版本号后面还有 `-x64` ✗），
#   而这里原来只匹配 `*-<版本>.msi` ✗ ⇒ **msi 一个都收不进来** ✗✗ ⇒
#   于是 0.2.0 那次发布"成功"了、四个包也核对了 ✓，**唯独 msi 没上传** ✗
#   （日志里那句"产物 4 个"就是线索 ✓ —— 本该是 5 个 ✓）。
#   ⇒ 改成 `*-<版本>*.msi` / `*-<版本>*.deb`：版本号仍必须出现 ✓，后面跟什么都认 ✓。
# ⚠️⚠️ **一律用 `*<版本>*`，不许写字面的 `-`** ✗✓（2026-09-30 修 ✓，**这次发布就死在这上面** ✓）
#
# 现场：产物是 `AirControl-Client-Android-v0.2.4.apk` ✓（产物改名之后**版本号前面多了一个 `v`** ✗），
#   而这里写的是 `*-"$VERSION".apk` ⇒ 它要求**版本号前面紧跟一个 `-`** ✗ ⇒ **一个都匹配不上** ✗✗。
#   后果：脚本认为"产物 1 个：SHA-256SUMS"✓、`SHA-256SUMS` **覆盖 0 个文件** ✓，
#   接着安全闸去扫那个（空的）校验和文件 ⇒ 报"文件不存在"⇒ **整次发布中止** ✓。
#
# ⚠️ **同一段注释里早就写过这条教训** ✗✓（见上面 `.deb`/`.msi` 那段：0.2.0 那次"msi 没上传"✓）——
#   当时的结论是「**版本号仍必须出现，后面跟什么都认**」✓，**但只改了那两个后缀** ✗，
#   `.zip`/`.apk`/`.dmg` **漏了** ✗✓ ⇒ 同一个坑踩了第二次 ✓。
#   ⇒ 现在**六个后缀一个写法** ✓：`*"$VERSION"*` ✓ —— 版本号必须出现 ✓，前后跟什么都认 ✓。
# ⚠️⚠️⚠️ **macOS 的包【一个都不发】** ✗✓（**2026-10-02 用户拍板** ✓✓）
#
# 用户原话：「**我们是不允许上传 dmg 的，因为我们发布到 App Store**」✓
# 追问顾虑，答：「**就是不想让用户绕过 App Store**」✓（商业考量 ✓）。
#
# ⇒ 这条**推翻了 2026-09-28 那个决定**（原话：「macos 不应该打包 zip，
#   有 dmg 就够了」✓）—— 那次只讨论「dmg 与 zip 谁留」✗，
#   **这一次是「站外一个都不留」** ✓✓。两个都要改，别只改一半 ✗。
#
# ⇒ `dmg` 与 `zip` 都从 ASSETS 里去掉 ✓；**下面的 `SHA-256SUMS` 那段必须同步** ✗✓
#   （只改一处 ⇒ SUMS 会列一个根本没发出去的文件 ✗ ⇒ 用户照着校验必然失败 ✗✗，
#    这个坑 `publish-public.sh` 自己的注释里记着 ✓）。
ASSETS=("$ART_DIR"/*"$VERSION"*.zip "$ART_DIR"/*"$VERSION"*.apk \
        "$ART_DIR"/*"$VERSION"*.dmg "$ART_DIR"/*"$VERSION"*.deb "$ART_DIR"/*"$VERSION"*.msi \
        "$ART_DIR"/SHA-256SUMS)
shopt -u nullglob

# ⚠️⚠️ **macOS 的 zip 不发** ✓（2026-09-28，用户决定 ✓：
#   「**macos 不应该打包 zip，有 dmg 就够了**」✓）
#
# 理由（`docs/distribution.md:80~85` ✓）：`dmg` 是**双击安装 ＋ 自带运行时**，
# 而 zip 是**手动 ＋ 要先有 Java 17+** ⇒ ⭐ **dmg 是 zip 的超集** ✓。
# 两个都发只会让用户**不知道该下哪个** ✗（在 Gitee 上还会看着像"重复资产" ✗）。
#
# ⚠️ 而**这道过滤必须【两处都做**】✗（这里 ＋ 下面生成 `SHA-256SUMS` 那段 ✓）：
#   只做一处的话，SUMS 会列一个**根本没发出去的文件** ✗ ⇒ 用户照着校验**必然失败** ✗✗。
# 想临时恢复（比如重发一个老目录）：`AIRCONTROL_KEEP_MACOS_ZIP=1` ✓。
if [ "${AIRCONTROL_KEEP_MACOS_ZIP:-0}" != "1" ]; then
    # ⚠️⚠️ `"${arr[@]}"` 在 **bash 3.2**（macOS 自带那份 ✗）**＋ `set -u`**
    # **展开【空数组】时会报 `unbound variable`** ✗✗ —— 而它是**写入**也会炸 ✗
    # （实测：守卫里那个只有 `SHA-256SUMS` 的临时产物目录就把它踩出来了 ✓）。
    # ⇒ 一律用 `${arr[@]+"${arr[@]}"}` 这个惯用法 ✓（**空数组时展开成空 ✓**）。
    _ac_kept=()
    for _ac_a in ${ASSETS[@]+"${ASSETS[@]}"}; do
        case "${_ac_a##*/}" in
            # ⚠️ **新命名** ✗✓（2026-09-30 修 ✓）：`AirControl-Server-macOS-*.zip`
            AirControl-Server-macOS*.zip) ;;          # ← 丢掉 macOS 的 zip
            *) _ac_kept+=("$_ac_a") ;;
        esac
    done
    ASSETS=(${_ac_kept[@]+"${_ac_kept[@]}"})
fi

# ⚠️⚠️ **macOS 的包一律不发** ✗✓（2026-10-02 用户拍板 ✓✓ —— 见上面那段说明 ✓）
#   判据：文件名里带 `macOS` 的**全丢** ✓（dmg 与 zip 都算 ✓）。
#   ⇒ 想过临时恢复（比如给别人单独打个包）：`AIRCONTROL_KEEP_MACOS=1` ✓。
if [ "${AIRCONTROL_KEEP_MACOS:-0}" != "1" ]; then
    _ac_kept2=()
    for _ac_a in ${ASSETS[@]+"${ASSETS[@]}"}; do
        case "${_ac_a##*/}" in
            *macOS*) ;;                               # ← 丢掉 macOS 的（dmg ＋ zip）
            *) _ac_kept2+=("$_ac_a") ;;
        esac
    done
    ASSETS=(${_ac_kept2[@]+"${_ac_kept2[@]}"})
fi

if [ ${#ASSETS[@]} -eq 0 ]; then
    echo "⚠️  产物目录里没有 ${VERSION} 的文件，发布中止" >&2
    exit 1
fi
echo "==> 产物 ${#ASSETS[@]} 个：$(printf '%s ' "${ASSETS[@]##*/}")"

# SHA-256SUMS **只覆盖本版本的文件**，在这里重新生成一遍。
# 原先它在构建脚本里按「目录里所有文件」生成——于是每个 Release 都带着
# 别的版本的哈希，用户照着校验会一脸问号。
(
    cd "$ART_DIR"
    # ⚠️ 必须 nullglob：没有匹配时 `./*-1.2.3.zip` 会**原样传下去**当作文件名，
    # sha256sum 报错 → `set -e` → **整个脚本在这里就死了**，
    # 后面的安全闸根本没机会跑（实测踩到：阳性对照一直"通过"，因为压根没跑到闸）。
    shopt -s nullglob
    # ⚠️⚠️ **写法必须和上面 `ASSETS` 那一处完全一致** ✗✓（2026-09-30 修 ✓，**同一个坑的第二份拷贝** ✓）
    #   这里原来也写 `*-"$VERSION".ext` ✗ ⇒ 产物叫 `…-v0.2.4.apk`（版本号前有个 `v` ✓）
    #   ⇒ **一个都匹配不上** ✗ ⇒ `local_files` 为空 ⇒ **写出一个空的 SHA-256SUMS** ✗
    #   ⇒ 安全闸去扫它 ⇒ "文件不存在" ⇒ 退出 2 ⇒ **整次发布中止** ✓✓。
    #   ⚠️ 两处必须同步改 ✗：只改一处的话，这里仍会写出"覆盖 0 个文件"的校验和 ✓，
    #     而它照样会拦住发布 ✓（这次就是先只改了一处、又跑了一轮才发现的 ✓）。
    # ⚠️⚠️ **必须与上面 `ASSETS` 那道过滤【完全一致】** ✗✓（这个坑这里已经踩过一次 ✓，
    #   注释就在下面 ✓）—— **2026-10-02 又把 macOS 那条加了一层** ✓，
    #   所以这里也要跟着加 ✓，否则 SUMS 会列一堆没发出去的 macOS 文件 ✗✗。
    local_files=(./*"$VERSION"*.zip ./*"$VERSION"*.apk \
                 ./*"$VERSION"*.dmg ./*"$VERSION"*.deb ./*"$VERSION"*.msi)
    # ⚠️ 和上面 `ASSETS` 那道过滤**必须一致** ✓（不然 SUMS 会列一个没发出去的文件 ✗）
    if [ "${AIRCONTROL_KEEP_MACOS_ZIP:-0}" != "1" ]; then
        _ac_kept2=()
        for _ac_f in ${local_files[@]+"${local_files[@]}"}; do   # 同上：空数组要躲开 bash 3.2
            case "${_ac_f##*/}" in
                # ⚠️ **新命名** ✗✓（2026-09-30 修 ✓）：`AirControl-Server-macOS-*.zip`
            AirControl-Server-macOS*.zip) ;;
                *) _ac_kept2+=("$_ac_f") ;;
            esac
        done
        local_files=(${_ac_kept2[@]+"${_ac_kept2[@]}"})
    fi
    # ⚠️⚠️ **与上面 `ASSETS` 的【第二道】过滤同步** ✗✓（2026-10-02 ✓）：
    #   macOS 的包一律不发（用户拍板 ✓）⇒ 校验和也**不许列它们** ✗。
    if [ "${AIRCONTROL_KEEP_MACOS:-0}" != "1" ]; then
        _ac_kept3=()
        for _ac_f in ${local_files[@]+"${local_files[@]}"}; do
            case "${_ac_f##*/}" in
                *macOS*) ;;
                *) _ac_kept3+=("$_ac_f") ;;
            esac
        done
        local_files=(${_ac_kept3[@]+"${_ac_kept3[@]}"})
    fi
    shopt -u nullglob
    rm -f SHA-256SUMS
    if [ ${#local_files[@]} -gt 0 ]; then
        if command -v sha256sum >/dev/null 2>&1; then
            sha256sum "${local_files[@]}" > SHA-256SUMS 2>/dev/null || true
        else
            shasum -a 256 "${local_files[@]}" > SHA-256SUMS 2>/dev/null || true
        fi
    fi
)
echo "    SHA-256SUMS 覆盖本版本 $(grep -c . "$ART_DIR/SHA-256SUMS" 2>/dev/null || echo 0) 个文件"

self_check
# ── latest.json：Client客户端读它来决定「有没有新版 / 下哪个文件」──
#
# 为什么里面要有**直链**和**最低系统版本**：
#
#   - 直链：更新时**直接下文件**。只给 release 页面的话，用户还得在页面里
#     自己挑哪个包——他多半挑不准（文件名以前连系统和版本都没写）。
#   - 最低系统版本：从**产物自己身上读**（macOS 读 LC_BUILD_VERSION 的 minos，
#     Android 读 AndroidManifest 的 minSdk）。实测踩到：原生库声明 minos 26.0
#     而文件名完全看不出来，用户在旧系统上装完跑不起来。
#
# 平台从**实际上传的文件名**反推，不另立一份清单——那种清单一定会漂。
# 从 APK 里读 minSdk ✓（2026-09-30 加 ✓）
#
# ## 为什么需要它 ✗✓
#
# minSdk 原来是从**文件名**里抠的 ✓（旧命名是 `aircontrol-app-android-min7-<版本>.apk` ✓）——
# 而产物改名之后名字变成 `AirControl-Client-Android-v<版本>.apk` ✗，**里面没有 min 了** ✓
# ⇒ 抠不出来 ⇒ `latest.json` 的 android 条目就少一个字段 ✓
#（App 靠它判断"这个包我这台老设备装不装得上" ✓）。
#
# ⇒ **从包里读** ✓（那才是唯一的事实来源 ✓）—— 用 aapt2 ✓。
# ⚠️ **读不到就返回空** ✗ —— **绝不猜一个数** ✓：猜错会让老设备下到装不上的包 ✓，
#   而空值最多是"少一句提示" ✓，两害相权取其轻 ✓。
read_apk_min_sdk() {   # read_apk_min_sdk <apk 路径>
    local apk="$1" aapt2=""
    local sdk_home="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [ -n "$sdk_home" ]; then
        aapt2="$(ls "$sdk_home"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)"
    fi
    [ -n "$aapt2" ] || aapt2="$(command -v aapt2 2>/dev/null || true)"
    [ -n "$aapt2" ] || return 0                      # 没有 aapt2 ⇒ 返回空 ✓（不失败 ✗）
    "$aapt2" dump badging "$apk" 2>/dev/null \
        | sed -n "s/^sdkVersion:'\\([0-9]*\\)'.*/\\1/p" | head -1
}

write_latest_json() {
    local page_gitee="https://gitee.com/$GITEE_OWNER/$GITEE_REPO_NAME/releases"
    local page_github="https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"
    local dl_gitee="https://gitee.com/$GITEE_OWNER/$GITEE_REPO_NAME/releases/download/v$VERSION"
    local dl_github="https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/download/v$VERSION"

    local android_file="" android_min="" macos_file="" macos_min="" macos_arch=""
    local macos_x64_file="" macos_x64_min=""
    local linux_file="" linux_arch=""
    # Windows：2026-09-29 补 ✗ —— 此前 latest.json **从来没有 windows 这一项** ✓
    # （用户问"是不是命名方式变了、没有直接下载对应文件"指的就是这个 ✓：
    #   发布页里有 AirControl-<版本>-x64.msi ✓，latest.json 里却没有任何可直下的 windows 条目 ✗）
    local windows_file="" windows_arch=""
    for f in "${ASSETS[@]}"; do
        local n; n="$(basename "$f")"
        case "$n" in
            # ⚠️⚠️ **新命名** ✗✓（2026-09-30 修 ✓）：`AirControl-Client-Android-v<版本>.apk`
            #   旧的是 `aircontrol-app-android-min<N>-<版本>.apk` ✓ —— 而**新名字里没有 min 了** ✗，
            #   所以 minSdk 不再从文件名抠 ✗ ⇒ **从 APK 本身读** ✓（上一轮 `release.sh` 就是这么读的 ✓）。
            AirControl-Client-Android*.apk)
                android_file="$n"
                # minSdk **从 APK 里读** ✓（文件名已经不带它了 ✗）。
                # ⚠️ 读不到就**留空** ✗ —— 绝不猜一个数 ✗（猜错会让老设备下到装不上的包 ✓）。
                android_min="$(read_apk_min_sdk "$f")"
                ;;
            # ⚠️⚠️ **大小写** ✗✓（2026-09-30 修 ✓，**这一轮第三次栽在它上面** ✓）：
            #   实际文件名是 `AirControl-Server-macOS-Apple-Silicon-v<版本>.dmg` ✓ ——
            #   `macOS` 里的 **S 是大写** ✓，而这里原来写的是 `AirControl-macos*.dmg` ✗
            #   ⇒ **一个都匹配不上** ✗ ⇒ `macos_file` 一直为空 ✗ ⇒ `latest.json` 里没有 macos 字段 ✓
            #   （bash 的 `case`/glob **区分大小写** ✓，没有"忽略大小写"的开关 ✓）。
            # ⚠️ 而它**直到这一轮才被发现** ✗ —— 因为下面那条断言原来也匹配不上、被整条跳过了 ✓
            #   （"看着在断言、其实没断言" ✓）。修好断言之后它**当场就响了** ✓ —— 这就是断言的价值 ✓。
            AirControl-Server-macOS*.dmg)
                # ⚠️⚠️ **这条分支【必须有**】✗（2026-09-28 加 ✓）：
                # 以前只认 `aircontrol-daemon-macos*.zip` ✗ —— 而 zip 现在**不发了** ✓
                # ⇒ 没有这条的话 `macos_file` 会是**空串** ✗
                # ⇒ **`latest.json` 里整条 `macos` 都没了** ✗✗
                # ⇒ macOS 用户在「检查更新」里**拿不到任何下载链接** ✗。
                # 而那个坑**这个文件自己踩过一次** ✓（见下面 mac 那段的长注释 ✓）。
                local d_min d_arch
                d_min="$(printf '%s' "$n" | sed -n 's/.*macos\([0-9][0-9]*\)+.*/\1/p')"
                [ -n "$d_min" ] || d_min="$(printf '%s' "$n" | sed -n 's/.*macos-min\([0-9]*\)-.*/\1/p')"
                case "$n" in
                    # ⚠️⚠️ **大小写** ✗✓（2026-09-30 修 ✓，**这一轮的第三次** ✓）：
                    #   实际是 `…-Apple-Silicon-…` ✓ —— **`S` 大写** ✗，
                    #   而这里原来写的是 `*-silicon-*` ✗ ⇒ **认不出架构** ✗
                    #   ⇒ 下面那两个 `if/elif` **一个都不进** ✗ ⇒ `macos_file` **保持空** ✓
                    #   ⇒ `latest.json` 里整条 `macos` 都没了 ✗（macOS 用户拿不到直链 ✓）。
                    #   ⚠️ **失败方式是静默的** ✗✓：`d_arch=""` 不报错 ✓、`case` 不报错 ✓，
                    #   只是两个分支都不赋值 ✓ —— 比崩更难查 ✓。
                    # ⇒ 用**字符类**同时认大小写 ✓（`[Ss]` ✓），别再赌产物名的写法 ✗。
                    *-arm64-*|*-[Ss]ilicon-*) d_arch="arm64" ;;
                    *-x64-*|*-intel-*)     d_arch="x64" ;;
                    *)                     d_arch="" ;;
                esac
                if [ "$d_arch" = "arm64" ]; then
                    macos_file="$n"; macos_min="$d_min"; macos_arch="$d_arch"
                elif [ "$d_arch" = "x64" ]; then
                    macos_x64_file="$n"; macos_x64_min="$d_min"
                fi
                ;;
            # ⚠️ **新命名** ✗✓（2026-09-30 修 ✓）：`AirControl-Server-macOS-*.zip`
            AirControl-Server-macOS*.zip)
                # ⚠️ macOS 现在有**两个**包（arm64 / x64），这里必须按架构分开。
                #
                # 以前只认 arm64，于是 x64 那个包会：
                #   ① 让 `macos_arch` 解析成**空串**（sed 只匹配 arm64）；
                #   ② `macos_file="$n"` 把 arm64 那条**覆盖掉**
                #      （glob 顺序里 `…-arm64-…` 在 `…-x64-…` 前面）。
                # 结果 latest.json 里 `macos` 指向 **Intel 包**、arch 还是空的 ——
                # Apple 芯片用户照着直链下载会装不上。**实测踩到**。
                local m_min m_arch
                # ⚠️⚠️ **改名时这里忘了一起改** ✗✓（2026-09-24 实测踩到，代价是 latest.json 里
                # **整条 `macos` 都没了** ✗ → macOS 用户照着 latest.json 拿不到下载链接 ✓）。
                # 0.1.70 发出去之后才发现 ✓：产物名已经改成 `macos11+-silicon-…` ✓，
                # 而这里还在找 `macos-min11-…` ✗ → `m_min` 解析成空串 ✓ → 下面两个分支都不进 ✓。
                #
                # 所以现在：**两种写法都认** ✓（新的优先 ✓，老的留着 ✓ —— 旧产物目录还能解析 ✓）。
                # JSON 里的 `arch` 仍写 `arm64` / `x64` ✓：那是**协议字段** ✓，老版本 Client客户端认的就是它 ✓，
                # 换成 silicon/intel 会把它们全弄瞎 ✗（只有**文件名**改成给人看的词 ✓）。
                m_min="$(printf '%s' "$n" | sed -n 's/.*macos\([0-9][0-9]*\)+.*/\1/p')"
                [ -n "$m_min" ] || m_min="$(printf '%s' "$n" | sed -n 's/.*macos-min\([0-9]*\)-.*/\1/p')"
                case "$n" in
                    # ⚠️ 同上面 dmg 那处：产物里是 `-Apple-Silicon-`（S 大写 ✗）⇒ 用 [Ss] ✓
                    *-arm64-*|*-[Ss]ilicon-*) m_arch="arm64" ;;
                    *-x64-*|*-intel-*)     m_arch="x64" ;;
                    *)                     m_arch="" ;;
                esac
                if [ "$m_arch" = "arm64" ]; then
                    macos_file="$n"; macos_min="$m_min"; macos_arch="$m_arch"
                elif [ "$m_arch" = "x64" ]; then
                    macos_x64_file="$n"; macos_x64_min="$m_min"
                fi
                ;;
            # ⚠️ **新命名** ✗✓（2026-09-30 修 ✓）：`AirControl-Server-Linux-*.zip`
            # ⚠️ Windows 的 msi 由**另一条分支**收 ✓（`*.msi)` ✓）——
            #   我一度以为"没有分支认它" ✗，其实是我那条**新守卫的抠法不够全** ✗✓
            #   （只抠了 `AirControl*` 开头的 ✓，漏了 `*` 开头的 ✓）。
            #   ⇒ 教训：**守卫报红时，先怀疑守卫自己** ✗✓（它也可能是假的 ✓）。
            AirControl-Server-Linux*.zip)
                # ⚠️ 这里以前**漏了 Linux**——产物明明在，latest.json 里却没有它。
                # 后果：Client客户端按 latest.json 取 Linux 包会取到空。补上，并加断言防回归。
                linux_file="$n"
                linux_arch="$(printf '%s' "$n" | sed -n 's/.*-linux-\([a-z0-9_]*\)-[0-9].*/\1/p')"
                ;;
            # Windows 安装器：`AirControl-<版本>-x64.msi` ✓
            # ⚠️ 名字里**没有 windows 这个词** ✗ ⇒ 不能靠 "windows" 认它 ✓，只能靠 `.msi` ✓
            *.msi)
                windows_file="$n"
                windows_arch="$(printf '%s' "$n" | sed -n 's/.*-\([A-Za-z0-9_]*\)\.msi$/\1/p')"
                [ -n "$windows_arch" ] || windows_arch="x64"
                ;;
        esac
    done

    # ⚠️⚠️ **Gitee 会把文件名里的 `+` 规范化成【空格**】✗（2026-09-28 实测 ✓）：
    #   上传后它叫 `AirControl-macos11 -silicon-….dmg` ✓，而它 API 给的下载地址是
    #   `…/AirControl-macos11%20-silicon-….dmg` ✓；**GitHub 则保留原样的 `+`** ✓。
    #   ⇒ ⭐ **同一个文件名，两个站的直链【不一样**】✗ —— 以前两边都拼 `+` ✗
    #   ⇒ ⭐ **Gitee 上那条【必然 404**】✗（macOS 用户点「检查更新」**下载失败** ✗）。
    #     而 `macos` 恰好是**唯一带 `+` 的文件名** ⇒ **只有 macOS 中招** ✓。
    #   （`scripts/pack-daemon.sh:157` **早就记过这件事** ✓，只是**没接到这里** ✗。）
    gitee_name() { printf '%s' "$1" | sed 's/+/%20/g'; }

# ⚠️⚠️ **预发布不写 latest.json**（2026-09-28 加 ✓ ÷ 见 docs/release-formal.md §4-A）：
#   手机上的"检查更新"读的就是这个文件 ✓ ⇒ 要是把 `1.0.0-rc1` 写进去，
#   **所有用户都会被告知"有新版本"** ✗ ÷ 而他们装到的其实是候选版 ✗✓。
#   ⇒ 预发布**只发 Release ÷ 不动 latest.json** ✓（正式版才写 ✓）。
_ac_pre_release=0
case "${VERSION:-}" in *-*) _ac_pre_release=1 ;; esac
if [ "$_ac_pre_release" = 1 ]; then
    echo "    ⚠️ $VERSION 是**预发布** ⇒ **不更新 latest.json** ✓"
    if [ -f "$LATEST_JSON" ]; then cp "$LATEST_JSON" "$LATEST_JSON.pre-release-backup"; fi
fi
{
        printf '{\n'
        printf '  "client": "%s",\n' "$VERSION"
        printf '  "daemon": "%s",\n' "$VERSION"
        # 这一版**用户可见的变化**（一句话）。
        #
        # App 的「检查更新」原来只说"有新版本"，**不说变了什么** —— 而手机上
        # 没法顺手去看 release 页面。发布说明用的是 CHANGELOG 那一整节，
        # 这里把它压成一句话放进 `notes`（压法在 release-notes-brief.py，可单测）。
        #
        # 值由那个脚本**带引号输出**（它负责 JSON 转义），所以这里直接塞。
        NOTES_JSON="$(python3 "$REPO_ROOT/scripts/release-notes-brief.py" "$VERSION" 2>/dev/null || echo '""')"
        [ -n "$NOTES_JSON" ] && [ "$NOTES_JSON" != '""' ] && printf '  "notes": %s,\n' "$NOTES_JSON"
        printf '  "releases": {\n'
        printf '    "page": "%s",\n' "$page_gitee"
        printf '    "pageGithub": "%s",\n' "$page_github"
        [ -n "$android_file" ] && printf '    "android": { "minOs": "%s", "file": "%s", "url": "%s/%s" },\n' \
            "$android_min" "$android_file" "$dl_gitee" "$(gitee_name "$android_file")"
        [ -n "$macos_file" ] && printf '    "macos": { "minOs": "%s", "arch": "%s", "file": "%s", "url": "%s/%s" },\n' \
            "$macos_min" "$macos_arch" "$macos_file" "$dl_gitee" "$(gitee_name "$macos_file")"
        # Intel 单独一个键。
        #
        # `macos` **保持 arm64**：老版本 Client客户端只认那个键，而 Apple 芯片是绝大多数。
        # 新Client客户端按本机架构在 `macos` / `macosIntel` 之间挑。
        [ -n "$macos_x64_file" ] && printf '    "macosIntel": { "minOs": "%s", "arch": "x64", "file": "%s", "url": "%s/%s" },\n' \
            "$macos_x64_min" "$macos_x64_file" "$dl_gitee" "$(gitee_name "$macos_x64_file")"
        # Linux 没有"最低系统版本"这个概念，所以只有 arch
        [ -n "$linux_file" ] && printf '    "linux": { "arch": "%s", "file": "%s", "url": "%s/%s" },\n' \
            "$linux_arch" "$linux_file" "$dl_gitee" "$(gitee_name "$linux_file")"
        [ -n "$windows_file" ] && printf '    "windows": { "arch": "%s", "file": "%s", "url": "%s/%s" },\n' \
            "$windows_arch" "$windows_file" "$dl_gitee" "$(gitee_name "$windows_file")"
        printf '    "github": "%s"\n' "$page_github"
        printf '  }\n'
        printf '}\n'
} > "$LATEST_JSON"
if [ "$_ac_pre_release" = 1 ]; then
    # 预发布：刚才那段可能已经把它改了 ⇒ **还原回去** ✓（并说清 ✓）
    if [ -f "$LATEST_JSON.pre-release-backup" ]; then
        mv "$LATEST_JSON.pre-release-backup" "$LATEST_JSON"
    fi
    echo "    ✓ latest.json 保持原样（还是上一个正式版 ✓）"
fi

    # 防回归：产物里有 Linux 包，latest.json 里就必须有 linux 字段。
    # （这条断言的存在理由就是上一条注释里那个漏 —— 它悄悄漏了好几个版本。）
    # ⚠️ **预发布时跳过这几条** ✗✓（2026-09-28 实测：rc 就是栽在这上面 ✓）——
    #   预发布**故意不更新 latest.json** ✓ ⇒ 它当然还指向**上一个正式版** ✓，
    #   拿它跟本次产物对账必然对不上 ✗（实测 `❌ macos 字段没有指向 arm64 包` ⇒ 整个 rc 发布 exit 1 ✗）。
    # 防回归：产物里有 Windows 安装器，latest.json 里就必须有 windows 字段。
    if [ "$_ac_pre_release" != 1 ] && ls "$ART_DIR"/*.msi >/dev/null 2>&1; then
        grep -q '"windows": *{' "$LATEST_JSON" || {
            echo "❌ 产物里有 Windows 安装器（.msi），但 latest.json 里没有 windows 字段 —— Windows 用户拿不到直链" >&2
            exit 1
        }
    fi
    _ac_has_linux=0
    for _ac_f in ${ASSETS[@]+"${ASSETS[@]}"}; do
        case "${_ac_f##*/}" in *Linux*.zip) _ac_has_linux=1 ;; esac
    done
    if [ "$_ac_pre_release" != 1 ] && [ "$_ac_has_linux" = 1 ]; then
        grep -q '"linux"' "$LATEST_JSON" || {
            echo "❌ 产物里有 Linux 包，但 latest.json 里没有 linux 字段" >&2
            exit 1
        }
    fi

    # ⚠️⚠️ **不管有没有 Intel 包，`macos` / `android` / `linux` 都必须写出来** ✓✓
    #（2026-09-24 踩到，代价是 0.1.70 **发出去之后**才发现 latest.json 里没有 macOS 下载链接 ✗）。
    #
    # 为什么原来没拦住 ✓：下面那段只在"**有 Intel 包**"时才检查 ✗ —— 而 Intel 一停发 ✓
    #（见 release.sh 里那行注释 ✓），整段就被跳过 ✓ → 于是"产物名一改、解析写死老写法、
    # `macos` 整条不写"这件事，**从生成到发布一路没人拦** ✗✓。
    # 教训：**断言不要挂在"另一个可选产物存在"这个前提上** ✓ —— 要按"我有什么"来断言 ✓。
    # ⚠️ **预发布时跳过这几条** ✗✓（2026-09-28 实测：rc 就是栽在这上面 ✓）——
    #   预发布**故意不更新 latest.json** ✓ ⇒ 它当然还指向**上一个正式版** ✓，
    #   拿它跟本次产物对账必然对不上 ✗（实测 `❌ macos 字段没有指向 arm64 包` ⇒ 整个 rc 发布 exit 1 ✗）。
    # ⚠️⚠️ **判据要挂在【过滤后的产物清单】上，不是原始目录** ✗✓（2026-10-02 修 ✓✓）
    #   原来查的是 `ls "$ART_DIR"/*macOS*…` ✓ —— 而**2026-10-02 起 macOS 的包一律不发** ✓
    #   （用户拍板 ✓）⇒ 目录里**还躺着构建产物** ✓（`release.sh` 仍会打出来 ✓）
    #   ⇒ 守卫看见它们 ⇒ 报「有 macOS 产物，但 latest.json 里没有 macos 字段」✗✓
    #   ⇒ **而它们根本没进发布清单** ✗ —— **守卫在按旧政策告状** ✓。
    #   ⇒ 判据改成：**看 `ASSETS` 里有没有 macOS** ✓（那才是"真要发出去的东西" ✓）。
    #   ⚠️ 这正是本段自己的注释早就写着的那条教训 ✓：
    #     「**断言不要挂在"另一个可选产物存在"这个前提上** ✓ —— 要按"我有什么"来断言 ✓」
    #     —— 这次是它的**镜像版本**：**要按"我【发】什么"来断言** ✗✓。
    _ac_has_macos=0
    for _ac_f in ${ASSETS[@]+"${ASSETS[@]}"}; do
        case "${_ac_f##*/}" in *macOS*) _ac_has_macos=1 ;; esac
    done
    if [ "$_ac_pre_release" != 1 ] && [ "$_ac_has_macos" = 1 ]; then
        grep -q '"macos": *{' "$LATEST_JSON" || {
            echo "❌ 有 macOS 产物，但 latest.json 里没有 macos 字段 —— macOS 用户会拿不到下载链接" >&2
            exit 1
        }
        grep -q '"macos": *{[^}]*arm64' "$LATEST_JSON" || {
            echo "❌ latest.json 的 macos 字段没有指向 arm64 包（Apple 芯片是多数，老版本 Client客户端也只认这个键）" >&2
            exit 1
        }
    fi
    # ⚠️ **预发布时跳过这几条** ✗✓（2026-09-28 实测：rc 就是栽在这上面 ✓）——
    #   预发布**故意不更新 latest.json** ✓ ⇒ 它当然还指向**上一个正式版** ✓，
    #   拿它跟本次产物对账必然对不上 ✗（实测 `❌ macos 字段没有指向 arm64 包` ⇒ 整个 rc 发布 exit 1 ✗）。
    # ⚠️⚠️ **Windows 这条守卫是 2026-10-02 补的** ✗✓（用户点出来的缺口 ✓）：
    #   此前只有 macos / android / linux 三条 ✓ —— **windows 一条都没有** ✗。
    #   ⇒ 而 `latest.json` 的 `releases.windows` **是 2026-09-29 才补上的** ✓
    #     （见上面那段注释 ✓：此前**从来没有 windows 这一项** ✓，
    #      发布页里有 msi ✓、`latest.json` 里却没有可直下的条目 ✗）。
    #   ⇒ **一条新加的字段，配一条新加的守卫** ✓ —— 否则它下次再漏，还是没人拦 ✓
    #     （macOS 当年就是这么漏的 ✓，代价是 0.1.70 **发出去之后**才发现 ✓）。
    #   ⚠️ 判据看**后缀 `.msi`** ✗✓，**不看文件名里有没有 `windows`** ✓
    #     （见下面认产物那段注释 ✓：名字里没有那个词 ✓）。
    _ac_has_windows=0
    for _ac_f in ${ASSETS[@]+"${ASSETS[@]}"}; do
        case "${_ac_f##*/}" in *.msi) _ac_has_windows=1 ;; esac
    done
    if [ "$_ac_pre_release" != 1 ] && [ "$_ac_has_windows" = 1 ]; then
        grep -q '"windows": *{' "$LATEST_JSON" || {
            echo "❌ 有 .msi，但 latest.json 里没有 windows 字段 —— Windows 用户会拿不到下载链接" >&2
            exit 1
        }
    fi

    _ac_has_android=0
    for _ac_f in ${ASSETS[@]+"${ASSETS[@]}"}; do
        case "${_ac_f##*/}" in *Android*.apk) _ac_has_android=1 ;; esac
    done
    if [ "$_ac_pre_release" != 1 ] && [ "$_ac_has_android" = 1 ]; then
        grep -q '"android": *{' "$LATEST_JSON" || {
            echo "❌ 有 APK，但 latest.json 里没有 android 字段" >&2
            exit 1
        }
    fi
    # ⚠️ **预发布时跳过这几条** ✗✓（2026-09-28 实测：rc 就是栽在这上面 ✓）——
    #   预发布**故意不更新 latest.json** ✓ ⇒ 它当然还指向**上一个正式版** ✓，
    #   拿它跟本次产物对账必然对不上 ✗（实测 `❌ macos 字段没有指向 arm64 包` ⇒ 整个 rc 发布 exit 1 ✗）。
    if [ "$_ac_pre_release" != 1 ] && ls "$ART_DIR"/*Linux*"$VERSION"*.zip >/dev/null 2>&1; then
        grep -q '"linux": *{' "$LATEST_JSON" || {
            echo "❌ 有 Linux 产物，但 latest.json 里没有 linux 字段" >&2
            exit 1
        }
    fi

    # 防回归：有 Intel 包就必须有 macosIntel，而且 **`macos` 那条必须是 arm64**。
    # 后者正是踩过的坑 —— 两个包在时 `macos` 会被 glob 顺序里的 x64 覆盖掉。
    # ⚠️ **预发布时跳过这几条** ✗✓（2026-09-28 实测：rc 就是栽在这上面 ✓）——
    #   预发布**故意不更新 latest.json** ✓ ⇒ 它当然还指向**上一个正式版** ✓，
    #   拿它跟本次产物对账必然对不上 ✗（实测 `❌ macos 字段没有指向 arm64 包` ⇒ 整个 rc 发布 exit 1 ✗）。
    if [ "$_ac_pre_release" != 1 ] && echo " ${ASSETS[*]+${ASSETS[*]}} " | grep -q "macOS.*intel"; then
        grep -q '"macosIntel"' "$LATEST_JSON" || {
            echo "❌ 产物里有 macOS Intel 包，但 latest.json 里没有 macosIntel 字段" >&2
            exit 1
        }
        grep -q '"macos": *{[^}]*arm64' "$LATEST_JSON" || {
            echo "❌ latest.json 的 macos 字段没有指向 arm64 包（Apple 芯片是多数，老版本 Client客户端也只认这个键）" >&2
            exit 1
        }
    fi

    sed 's/^/    /' "$LATEST_JSON"
}

# ⚠️ latest.json **必须在闸之前生成**。
#
# 它原来排在闸后面，于是它从来没被扫过——而它是要推给所有Client客户端的
# 版本事实源，闸漏掉它就等于漏掉一个文件。顺序上它只依赖 VERSION 和产物名，
# 不依赖闸的结果，所以挪到前面没有任何副作用。
if [ "$DRY_RUN" = 1 ]; then
    # dry-run 就**别改文件**——实测踩到：预演一次把 latest.json 写成了假版本号 9.9.9，
    # 而它是要推给所有Client客户端的版本事实源。
    echo "==> [dry-run] latest.json 将写为 ${VERSION}（未落盘）"
else
    echo "==> 生成 latest.json"
    write_latest_json
fi

# 闸必须在**推任何东西之前**跑。
# 实测踩到：闸原来排在文档推送之后——等于"已经发出去了再检查"，
# 那这道闸就永远拦不住文档里的敏感数据。
ui_text_lint
# ── 闸内部也计时（用户问过"发布为什么慢" ✗ —— 一轮预演里这一段占 40 秒 ✓，
#    而"40 秒花在哪"必须有数 ✓，不能靠猜 ✓）。SECONDS 是 bash 内建 ✓。
__g0=${SECONDS:-0}
security_gate
__g1=${SECONDS:-0}
echo "     ⏱  安全闸（规则 + 凭据值 + IP）：$((__g1 - __g0)) 秒"
source_leak_check
echo "     ⏱  源码泄漏检查（解压 + 扫）：$((${SECONDS:-0} - __g1)) 秒"

# ── 1. 同步用户文档 ───────────────────────────────────────────────────────────

if [ "$SYNC_DOCS" = 1 ]; then
    echo "==> 同步用户文档到公开仓"
    push_failed=0
    PUBLIC_DIR="${AIRCONTROL_PUBLIC_DIR:-}"
    if [ -z "$PUBLIC_DIR" ]; then
        # 本地：与私有仓平级的克隆；CI：工作区下的临时目录
        if [ -d "$REPO_ROOT/../aircontrol-public/.git" ]; then
            PUBLIC_DIR="$REPO_ROOT/../aircontrol-public"
        elif [ -d "$REPO_ROOT/../aircontrolpublicrepo/.git" ]; then
            PUBLIC_DIR="$REPO_ROOT/../aircontrolpublicrepo"
        else
            PUBLIC_DIR="$(mktemp -d)/aircontrol-public"
        fi
    fi

    if [ ! -d "$PUBLIC_DIR/.git" ]; then
        echo "    克隆公开仓到 $PUBLIC_DIR"
        git clone -q "$PUBLIC_REMOTE" "$PUBLIC_DIR"
    fi

    # origin 挂**两个 push 地址**：一条 push 同时到 GitHub 和 Gitee。
    # 每次重设一遍而不是"没有才加"——否则换了 remote（本地 SSH ↔ CI 的 HTTPS 令牌）
    # 会残留旧地址，推到一半失败。
    git -C "$PUBLIC_DIR" remote set-url origin "$PUBLIC_REMOTE"
    # ⚠️ `--delete --push` **一次只删一条**，而且不带 pattern 时只删"第一个"。
    #    配合下面的 `--add --push`（每次追加），跑 N 次就攒出 2N 条 push URL——
    #    实测攒到了 **87 条**（44 遍 GitHub + 44 遍 Gitee），之后每次 push 都要
    #    对着一长串重复地址挨个试。
    #    用 `.*` 正则**一次清空**，再重新加两条，幂等。
    git -C "$PUBLIC_DIR" remote set-url --delete --push origin '.*' 2>/dev/null || true
    if [ "$SKIP_GITHUB" = 1 ]; then
        # ⚠️ 一次 push 会**依次**推所有 push 地址 ✓ —— GitHub 够不着时那条会失败 ✗，
        # 整条 push 跟着失败 ✓（Gitee 明明通着也推不上去 ✗）。所以这时**只挂 Gitee** ✓。
        git -C "$PUBLIC_DIR" remote set-url --add --push origin "$GITEE_REMOTE"
    elif [ "$SKIP_GITEE" = 1 ]; then
        # 对称：只发 GitHub 时只挂 GitHub ✓（理由同上 ✓）
        git -C "$PUBLIC_DIR" remote set-url --add --push origin "$PUBLIC_REMOTE"
    else
        git -C "$PUBLIC_DIR" remote set-url --add --push origin "$PUBLIC_REMOTE"
        git -C "$PUBLIC_DIR" remote set-url --add --push origin "$GITEE_REMOTE"
    fi

    # ⚠️⚠️ **推之前必须先拉**（2026-09-28 修 ✓ ÷ 见 §353 ÷ 用户指出的 ✓）：
    #   原来这里**只推不拉** ✗ ⇒ 克隆停在旧的地方 ⇒ 推被拒（`! [rejected]` ✗）÷
    #   而脚本**不看退出码** ⇒ 还以为推送成功了 ✗ ⇒ `latest.json` 停在旧版本 ✗ ÷
    #   **手机上的"检查更新"就一直是旧的** ✗✓（0.1.83 那次实测：线上还是 0.1.82 ✗）。
    #
    # ⚠️ **两个远端会各自往前跑**（实测 GitHub c5cffe7 ÷ Gitee a2c8017 ✗）⇒
    #   **一个提交没法同时快进两边** ✗ ⇒ 所以**每个远端各来一遍**：
    #     拉它 → 对齐到它的尖 → 灌生成物 → 有改动就提交 → 推 → **从它读回来核对** ✓
    push_targets=()
    # ⚠️⚠️ **分隔符不能用 `:`** ✗✓（2026-09-28 我自己栽的 ✓）：URL 里本来就有冒号
    #   （`git@github-chatterzhao:chatterzhao/aircontrol.git` ✓）⇒ `url="${t%%:*}"`
    #   会把 URL **截成主机名** ✗ ⇒ fetch 报「Please make sure you have the correct
    #   access rights and the repository exists.」✗✓（实测：rc 发布时 GitHub 和 Gitee
    #   **同时**报这句 ✓ —— 两边同时坏，正是"解析错了"的特征 ✓）。改用 `|` ✓。
    [ "$SKIP_GITHUB" = 1 ] || push_targets+=("$PUBLIC_REMOTE|GitHub")
    [ "$SKIP_GITEE" = 1 ] || push_targets+=("$GITEE_REMOTE|Gitee")
    # ⚠️ **一个成功就够**（2026-09-28 ÷ 用户的话 ✓）：两个平台各自可能网络抽风 ✓ ⇒
    #   "只成了一个" **不算发布失败** ✓（app 那边两个都查、取最新 ⇒ 用户照样拿到新版 ✓）。
    #   **两个都失败**才真算失败 ✗。所以这里数数 ÷ 而不是见错就炸 ✓。
    push_ok=0
    push_bad=0
    for t in ${push_targets[@]+"${push_targets[@]}"}; do
        url="${t%%|*}"; name="${t##*|}"
        # 防御：拆出来的必须像个 URL（有 @ 或 /），否则**当场停下**别去 fetch ✗
        case "$url" in
            *@*|*/*) ;;
            *) echo "    ⚠️ 远端地址解析错（'$url' 不像 URL）—— 停下，别拿它去 fetch ✗" >&2
               push_failed=1; push_bad=$((push_bad + 1)); continue ;;
        esac
        if [ "$DRY_RUN" = 1 ]; then echo "    [dry-run] 跳过 ${name}（未拉未推）"; continue; fi
        # ① **先拉**（这一步以前没有 ✗ —— 它是这整件事故的根 ✓）
        if ! git -C "$PUBLIC_DIR" fetch -q "$url" main 2>&1 | tail -2 | sed 's/^/      /'; then
            echo "    ⚠️ 拉 $name 失败（上面是原文）✗"
            push_failed=1
            continue
        fi
        git -C "$PUBLIC_DIR" reset --hard -q FETCH_HEAD   # 对齐到该远端此刻的尖
        # ② 灌生成物（latest.json 等）
        rsync -a --delete --exclude '.git' "$REPO_ROOT/dist/public-repo/" "$PUBLIC_DIR/"
        if ! git -C "$PUBLIC_DIR" diff --quiet || ! git -C "$PUBLIC_DIR" diff --cached --quiet; then
            git -C "$PUBLIC_DIR" add -A
            git -C "$PUBLIC_DIR" commit -q -m "docs: 同步用户文档（${TAG}）"
        fi
        local_head="$(git -C "$PUBLIC_DIR" rev-parse HEAD)"
        # ③ 推
        if ! git -C "$PUBLIC_DIR" push -q "$url" HEAD:main 2>&1 | tail -3 | sed 's/^/      /'; then
            echo "    ⚠️ 推 $name 失败（上面是原文）✗"
            push_failed=1
            continue
        fi
        # ④ **判据永远是对方** ✓：从远端读回来核对（不看本地 ✓）
        remote_head="$(git -C "$PUBLIC_DIR" ls-remote "$url" refs/heads/main 2>/dev/null | cut -f1)"
        if [ "$remote_head" = "$local_head" ]; then
            echo "    ✓ ${name} 已推并核对（远端 = ${local_head}）"
            push_ok=$((push_ok + 1))
        else
            echo "    ⚠️ $name 核对不符：远端 ${remote_head:-<读不到>} ÷ 本地 $local_head ✗"
            push_failed=1
        fi
    done

    # ⚠️⚠️ **失败必须炸出来**（2026-09-28 加 ✓ ÷ 见 §353 ✓）：上面每一处失败都置了
    #   `push_failed=1` ✓，而**如果不在这儿拦**，脚本会带着"发布成功"的假象退出 0 ✗ ⇒
    #   于是线上 `latest.json` 停在旧版本 ÷ **而手机上"检查更新"一直说旧版本** ✗✓
    #   （实测：0.1.83 发出去 ÷ 用户报"还是 0.1.82" ✗）。
    # ⭐ **一个成功就够**（用户 2026-09-28 的话 ✓）：两个平台各自可能网络抽风 ÷
    #   只成了一个 **不算失败** ✓ —— 因为 app 那边两个都查、取最新 ⇒ 用户照样拿到新版 ✓。
    #   **两个都没成**才真算失败 ✗（那才是"没人能看到新版本" ✗）。
    if [ "$push_ok" = 0 ] && [ "$push_bad" -gt 0 ]; then
        echo "  ⚠️ 公开仓同步**两边都没成**（上面写了原文）—— 发布不算完成 ✗" >&2
        echo "     修法：到 $PUBLIC_DIR 里看 'git status -sb'（常见是克隆落后于远端 ✗）" >&2
        exit 1
    fi
    if [ "$push_bad" -gt 0 ]; then
        echo "  ⚠️ 公开仓同步**只成了一边**（$push_ok 成 ÷ $push_bad 败）—— 发布算完成 ✓" >&2
        echo "     app 那边两个源都查、取最新 ✓ ⇒ 用户仍能拿到新版 ✓（下次发版会补上落后那边 ✓）" >&2
    fi
fi

# ── 1.5 tmux 内容级闸 ────────────────────────────────────────────────────────
#
# 为什么要有这道闸（**实测踩过两次** ✗）：
#   docs/distribution.md §2.5 对用户承诺的是"tmux 随包发、完全不需要网络" ✓。
#   而 tmux 是从 GitHub Releases 下的 ✗ —— 网络一抽风，打出来的包就**没有 tmux** ✗，
#   发布脚本**只警告不拦** ✓ → 于是 0.1.62 那一版真的把"没带 tmux 的 linux 与
#   macos-x64 包"发出去了 ✗✗（用户装 tmux 时又得联网，而国内对它时通时断 ✓）。
#
# 所以改成**看包里的内容**（比标记文件结实 ✓ —— 标记文件会被下一次打包清掉 ✓）：
# 每个 `aircontrol-daemon-*.zip`（Windows 除外 —— 那边不用 tmux ✓）里必须能找到 tmux ✓。
# 真要在缺 tmux 的情况下发（比如明知网络不行、又必须发），显式给 --allow-missing-tmux ✓。
tmux_missing=()
for z in "$ART_DIR"/aircontrol-daemon-*.zip; do
    [ -f "$z" ] || continue
    case "$(basename "$z")" in
        *windows*) continue ;;   # Windows 包不带 tmux，是正常的 ✓
    esac
    # ⚠️ **不要写成 `unzip … | grep -q tmux`**：`grep -q` 一命中就关管道 ✗，
    # unzip 拿到 SIGPIPE（141 ✓），而本脚本开头是 `set -o pipefail` ✓ →
    # 整条管道被判成失败 ✗ → **有 tmux 的包也会被报成 "missing"** ✗✓（第一版就这么错了 ✓）。
    # 先把清单收进变量，再在变量里找 —— 没有管道，也就没有 SIGPIPE ✓。
    listing="$(unzip -l "$z" 2>/dev/null || true)"
    case "$listing" in
        *tmux*) ;;
        *) tmux_missing+=("$(basename "$z")") ;;
    esac
done
if [ "${#tmux_missing[@]}" -gt 0 ]; then
    if [ "${THIRD_PARTY_RELEASE:-0}" = 1 ]; then
        # ⚠️ **政策声明**（不是例外 ✓）：这批包**故意**不带三方件 ✓，用户从 release 取 ✓。
        #   判据要能被 grep 到 ✓ —— 以后回头看发布日志，得能回答"这版按哪条政策发的" ✓。
        echo "THIRD-PARTY-POLICY=release：这版**故意不把三方件打进包** ✓（用户从 release 附件取 ✓）"
        echo "  ⇒ 这些包里没有 tmux，是**预期**的：${tmux_missing[*]}"
        echo "  ⇒ ⚠️ 发版前请确认 release 附件里确实有那几份 ✓（bash scripts/upload-third-party.sh 看一眼 ✓），"
        echo "     清单见 dist/public-repo/THIRD-PARTY.json ✓ —— **附件没到位就切过去 = 用户的会话功能当场没了** ✗。"
    elif [ "$ALLOW_MISSING_TMUX" = 1 ]; then
        echo "⚠️  这些包**没有 tmux**，但 --allow-missing-tmux 明确要求照发：${tmux_missing[*]}"
        echo "    用户体验会打折：他们装 tmux 时要自己联网（国内时通时断）。"
    else
        echo "❌ 这些包**没有 tmux**：${tmux_missing[*]}" >&2
        echo "   docs/distribution.md §2.5 承诺的是「随包发、完全不需要网络」✓，" >&2
        echo "   就这么发出去等于**悄悄破坏一条已写进文档的承诺** ✗。" >&2
        echo "   多半是 GitHub 下载抽风 ✓ —— 重跑打包即可（网络好一点的时候 ✓）。" >&2
        echo "   确实必须照发就显式加 --allow-missing-tmux ✓（会打警告，但不再拦）。" >&2
        exit 1
    fi
fi

# ── 2. 收集本版本的产物 ───────────────────────────────────────────────────────

# **只挑本版本的**：早先用 *.zip 通配，把上一版的包也传了上去（真踩过）。

if [ "$DRY_RUN" = 1 ]; then
    echo "==> [dry-run] 到此为止，未发布"
    exit 0
fi

# ── 3. GitHub Release ─────────────────────────────────────────────────────────

echo "==> 发布 ${TAG} 到 ${PUBLIC_REPO}"

# ⚠️ **建 release 和传附件分开做，而且传完必须校验数量。**
#
# 网络调用重试。**只给改变远端状态的那两次调用用**（view 那种探测不用：
# 它失败的含义就是"还没建"，重试只会让判断变慢）。
#
# 实测踩到：`gh release create` 撞 `net/http: TLS handshake timeout`，
# 于是停在半发布状态 —— 文档已推到公开仓、`latest.json` 已指向新版本，
# 但 release 和产物都没上传（用户看到新版本号却下载不到东西）。
# 这类 TLS 握手超时是**瞬时**的，重试一次通常就好。
# ── 网络：默认照系统走，连不上才去掉代理 ────────────────────────────────────
#
# ⚠️ 这段原来**内联在这里** ✗ —— 于是 `release.sh` 自己收尾的 `gh` 调用没被覆盖 ✓
#（实测：发布本体全对，之后一个 `gh` 调用撞 TLS 超时 ✗，整轮退出码变 1 ✓）。
# 现在抽到 `scripts/lib-network.sh` ✓，两个脚本共用一份 ✓。
# shellcheck source=lib-network.sh
. "$REPO_ROOT/scripts/lib-network.sh"
aircontrol_network_probe

gh_retry() {
    local attempt=1
    while :; do
        if "$@"; then return 0; fi
        if [ "$attempt" -ge 3 ]; then
            echo "    ❌ 重试 3 次仍失败：$1" >&2
            return 1
        fi
        # ⚠️ **第一次重试起就换直连** ✓✓（2026-09-24 实测踩到，代价是一整版发不出去）：
        # `aircontrol_network_probe` 是**开工那一刻**的判断 ✓ —— 而一次发布要跑好几分钟 ✓，
        # 网络是会在**中途**变的 ✗✓。这轮就是：开工时代理还通 ✓（文档都推送成功了 ✓），
        # 传到一半代理死了 ✗，而重试**一直走那个死代理** ✓ → GitHub 全程 400 / EOF ✗、
        # 一个附件都没上去 ✓（API 直连 200、走代理 000 —— 两边都实测过 ✓）。
        # 所以重试时按用户那条规矩办：**遇到网络问题，先去掉代理** ✓。
        # （代理没坏就不会走到这里 ✓；它坏了还硬走，只会把"网络问题"拖成"发版失败" ✗。）
        if [ -n "${http_proxy:-}${https_proxy:-}${all_proxy:-}${HTTP_PROXY:-}${HTTPS_PROXY:-}${ALL_PROXY:-}" ]; then
            echo "    ⚠️  重试改为**直连**（去掉代理 ✓）—— 规矩：遇到网络问题先去掉代理 ✓" >&2
            unset http_proxy https_proxy all_proxy HTTP_PROXY HTTPS_PROXY ALL_PROXY
        fi
        echo "    ⚠️  网络调用失败（第 $attempt 次），$((attempt * 5)) 秒后重试：$1" >&2
        sleep $((attempt * 5))
        attempt=$((attempt + 1))
    done
}

# 实测踩到：`gh release create ... "${ASSETS[@]}"` 一次带多个附件时
# **会静默丢文件**——v0.1.46 那次只上去了 SHA-256SUMS，另外三个（两个 daemon 包
# 加 APK）全没了，而 `gh` 返回 0、脚本照样打印"发布完成"并列出四个文件名。
# 比直接报错更糟：用户看到的是"发好了"。
#
# 现在：先建（不带附件）→ 再逐个传 → **最后数一遍附件数**，对不上就 exit 1。
if [ "$SKIP_GITHUB" = 1 ]; then
    echo "    ⏭  跳过 GitHub Release（--skip-github）—— **GitHub 侧现在是空的** ✓，网络恢复后重跑补上"
elif gh release view "$TAG" --repo "$PUBLIC_REPO" >/dev/null 2>&1; then
    echo "    Release 已存在，覆盖产物"
    # ⚠️⚠️ **说明也要一起更新** ✗✓（2026-10-02 实测逮到 ✓）
    #
    # 现场 ✗：我改了三次"装哪个／去哪儿拿"那段文案 ✓，**线上一个字都没变** ✓。
    # 真因 ✓：这条路【只 `upload --clobber` 附件** ✗**】——
    #   **`--notes-file` 只在【建】那条路（下面那个 create）里用过** ✗，
    #   而 release 一旦建过 ✓，就**再也没人碰过说明** ✗✓
    #   ⇒ **说明永远是第一次建的那份** ✗（实测 GitHub 那边还停在最早的 🍎 版 ✓）。
    #
    # ⚠️ 教训同族于本仓记过的 ✓：「**只改了"建"那条路，忘了"改"那条路**」✗✓
    #   —— 两条路要**成对改** ✓。
    # ⚠️ 失败**不该让发布失败** ✓（说明没刷上，包还是好的 ✓）⇒ `|| true` ＋ 明说 ✓。
    if gh_retry gh release edit "$TAG" --repo "$PUBLIC_REPO" --notes-file "$NOTES_FILE" >/dev/null 2>&1; then
        echo "    说明已更新（$(wc -c < "$NOTES_FILE" | tr -d ' ') 字节）"
    else
        echo "    ⚠️  说明没更新上 —— **包还是好的** ✓，只是那一页的文字是旧的 ✓" >&2
    fi
else
    # ⚠️⚠️ **预发布要标出来**（2026-09-28 加 ✓ ÷ 见 docs/release-formal.md §4-A ✓）：
    #   版本号带 `-` 后缀（如 `1.0.0-rc1`）就是预发布 ✓ ⇒ 必须带 `--prerelease` ✗
    #   否则它会**变成 Latest** ✗ ÷ 而用户会以为那是正式版 ✓。
    _ac_pre=()
    case "$VERSION" in *-*) _ac_pre=(--prerelease) ;; esac
    gh_retry gh release create "$TAG" --repo "$PUBLIC_REPO" \
        --title "$TAG" --notes-file "$NOTES_FILE" ${_ac_pre[@]+"${_ac_pre[@]}"}
fi
# ⚠️⚠️ **这一句原来在 `--skip-github` 的开关外面** ✗✓（2026-09-24 实测踩到，代价是 Gitee 那半永远轮不到）：
# 给了 `--skip-github` 之后，上面那半确实跳过了 ✓，可这一句**照样跑** ✓ —— 于是脚本卡在
# "往一个够不着的 GitHub 传 7 个包" 上 ✓（实测子进程 `gh release upload` 一直在 ✓），
# 而 Gitee 的附件**一个都没轮到** ✗。用户视角：这个开关说了"跳过"，实际没跳过 ✗。
if [ "$SKIP_GITHUB" != 1 ]; then
    gh_retry gh release upload "$TAG" --repo "$PUBLIC_REPO" --clobber "${ASSETS[@]}"

    # ⚠️⚠️ **清理陈旧附件（GitHub）** ✗✓（2026-10-02 加 ✓✓）
    #
    # `--clobber` 只覆盖**同名**的 ✓ —— 而这次的问题是**改名/撤掉了** ✗：
    # macOS 的 dmg 从清单里去掉了 ✓，`--clobber` **根本不知道它存在** ✓
    # ⇒ 它**一直挂着** ✓（实测：v0.2.6 上那份 dmg 是我手工 `gh release delete-asset` 删的 ✓）。
    #
    # 判据与 Gitee 那条**完全一致** ✓（同一套三条规则 ✓）：
    #   只删 `AirControl-` 开头 ＋ 含 `-v<本次版本>` ＋ 不在本次清单里的 ✓。
    # ⚠️ **源码包 `v<版本>.zip` / `.tar.gz` 是 GitHub 自己生成的** ✓ ⇒ 名字不带
    #   `AirControl-` ✓ ⇒ 天然不会误删 ✓（但还是要靠这条前缀判据 ✓，别只靠"不在清单里" ✗）。
    if [ "$DRY_RUN" != 1 ]; then
        _ac_keepfile="$(mktemp)"; printf '%s\n' "${ASSETS[@]##*/}" > "$_ac_keepfile"
        gh release view "$TAG" --repo "$PUBLIC_REPO" --json assets \
            -q '.assets[].name' 2>/dev/null \
            | AC_KEEP="$_ac_keepfile" AC_VERS="$VERSION" python3 -c '
import sys, os
keep = set(x for x in open(os.environ["AC_KEEP"]).read().split("\n") if x)
ver = "-v" + os.environ["AC_VERS"]
for line in sys.stdin:
    n = line.strip()
    if not n or n in keep: continue
    if not n.startswith("AirControl-"): continue
    if ver not in n: continue
    print(n)
' 2>/dev/null | while IFS= read -r aname; do
            [ -n "$aname" ] || continue
            if gh_retry gh release delete-asset "$TAG" "$aname" --repo "$PUBLIC_REPO" --yes >/dev/null 2>&1; then
                echo "    🧹 清掉陈旧附件：${aname}（政策变了，它不该再挂着 ✓）"
            else
                echo "    ⚠️  清不掉：${aname}" >&2
            fi
        done
        rm -f "$_ac_keepfile"
    fi
fi

# 数一遍：附件名里带本版本号的应当都在
want=0
for f in "${ASSETS[@]}"; do want=$((want + 1)); done
# 数一遍附件：名字里带本版本号的 + SHA-256SUMS 应当都在。
# 用 contains 而不是正则——正则要跨 shell/gh/jq 三层转义，实测层级一错就数成 0，
# 那样校验形同虚设（明明没传上去却判定通过）。
if [ "$SKIP_GITHUB" != 1 ]; then
    got="$(gh release view "$TAG" --repo "$PUBLIC_REPO" --json assets \
        -q "[.assets[] | select((.name | contains(\"$VERSION\")) or (.name == \"SHA-256SUMS\"))] | length" 2>/dev/null || echo 0)"
    if [ "${got:-0}" -lt "$want" ]; then
        echo "❌ GitHub 发布的附件不全：期望 ${want} 个，实际 ${got} 个" >&2
        echo "   发布**没有真正完成**，别当作成功。重跑本脚本会补齐（--clobber 覆盖）。" >&2
        exit 1
    fi
    echo "    GitHub 附件 ${got} 个 ✅"
fi

if [ "$SKIP_GITEE" = 1 ]; then
    echo "    ⏭  跳过 Gitee Release（--skip-gitee）—— **Gitee 侧现在是空的** ✓，网络恢复后重跑补上"
else
    # ── 4. Gitee Release ──────────────────────────────────────────────────────────
    #
    # 为什么两边都发：GitHub 的下载会 302 跳到 release-assets.githubusercontent.com
    # 和 *.blob.core.windows.net，国内常连不上——页面能开、下载没进度。
    # Gitee 是国内可达的那条路。

    if [ -z "$GITEE_TOKEN" ]; then
        echo "⚠️  没有 Gitee 令牌，跳过 Gitee。设 GITEE_ACCESS_TOKEN 后重跑本脚本即可（GitHub 侧不会重复发）。" >&2
    else
    echo "==> 发布 ${TAG} 到 Gitee（${GITEE_REPO}）"
    api="https://gitee.com/api/v5/repos/${GITEE_REPO}"

    gitee_id() {
        # ⚠️⚠️ **按【字符】截，不是按字节** ✗✓（**2026-10-02 修，用户报的 ✓**）
        #
        # 原来写的是 `head -c 2000` ✗ —— 它是**按字节**的 ✓，而中文一个字 **3 字节** ✗
        # ⇒ **必然切在半个字中间** ✗（实测末尾是 `\xef\xbc` ✓ = "，" 三字节只发了两个 ✓）。
        # ⇒ Gitee 收到**非法 UTF-8** ⇒ 它把**整段**都存成了乱码 ✗✗
        #   （用户原话：「**release 页面乱码的**」✓ —— 满屏 U+FFFD ✓，
        #    而 **GitHub 那边是好的** ✓：它走 `--notes-file` ✓，不截断 ✓）。
        #
        # ⇒ 用 python 按**字符**切 ✓：`[:2000]` 对 str 是 2000 个字符 ✓，不会切坏编码 ✓。

        python3 -c 'import sys,json
try:
    print(json.load(sys.stdin).get("id",""))
except Exception: print("")'
    }

    rid="$(curl -sS -m 30 "$api/releases/tags/$TAG?access_token=$GITEE_TOKEN" 2>/dev/null | gitee_id || true)"

    # Gitee 的附件对象**只有 name 和 browser_download_url，没有 id**，
    # 无法单独替换某个附件。重发同一版本只能整条删掉重建，
    # 否则会留下上一次构建的包——发出去的 0.1.2 就曾带着已修的 bug。
    # ⚠️ **已存在就更新，绝不删了重建。**
    #
    # Gitee 删 release **不会删 git tag** ✗ —— 而用**已存在的 tag** 再建
    # release 会失败（API 原话："验证错误，该标签已经存在发行版"）。
    #
    # 更糟的是**查 release 那一步没带 token** → 回 404 → `rid` 永远为空
    # → 永远走"创建"分支 → 必然失败 → 打一句含糊的
    # "⚠️ Gitee Release 没建成（令牌权限？仓库不存在？）" → **继续走**
    # → 附件一个都没传 → 最后照样报"发布完成" ✗✗
    #
    # 实测后果：0.1.43 / 0.1.44 / 0.1.45 **三个版本全都没有附件**，
    # 用户自己发现下载 404 才知道。**静默失败比构建失败糟得多。**
    if [ -n "$rid" ]; then
        echo "    Release 已存在，更新说明"
        curl -sS -m 60 -X PATCH "$api/releases/$rid" \
            --data-urlencode "access_token=$GITEE_TOKEN" \
            --data-urlencode "body=$(_notes_2000)" \
            >/dev/null 2>&1 || true
    else
        create_resp="$(curl -sS -m 60 -X POST "$api/releases" \
            --data-urlencode "access_token=$GITEE_TOKEN" \
            --data-urlencode "tag_name=$TAG" \
            --data-urlencode "name=$TAG" \
            --data-urlencode "body=$(_notes_2000)" \
            --data-urlencode "target_commitish=${GITEE_BRANCH:-main}" 2>&1)"
        rid="$(printf '%s' "$create_resp" | gitee_id)"
        if [ -z "$rid" ]; then
            echo "    ❌ Gitee Release 建不出来" >&2
            printf '%s\n' "$create_resp" | head -c 500 | sed 's/^/       /' >&2
            exit 1
        fi
    fi
    # rid 到这里**一定有值**：要么查到了已存在的，要么刚建出来。
    # 建不出来上面已经 exit 1，不会再往下走到这里。
    #
    # ⚠️ **Gitee 不能替换单个附件**：assets 只有 name / browser_download_url，
    # **没有 id**，也就没有"删掉这一个再传"的接口。重复上传只会**再挂一份同名的**
    # （实测踩到：SHA-256SUMS 在 v0.1.45 上挂了两份）。
    # 所以先取一次已有附件名，同名的跳过。
    export AC_KEEP="$(printf '%s\n' "${ASSETS[@]##*/}")"
    export AC_VERS="$VERSION"
    existing_names="$(curl -sS -m 40 "$api/releases/$rid?access_token=$GITEE_TOKEN" 2>/dev/null \
        | python3 -c 'import sys,json
try:
    for a in (json.load(sys.stdin).get("assets") or []): print(a.get("name",""))
except Exception: pass')"

    # ⚠️⚠️ **比之前要先把两边都规范化** ✗✓（2026-09-29 实测踩到 ✓）：
    #   Gitee 会把文件名里的 `+` 规范化成**一个空格** ✗ ——
    #   本地叫 `AirControl-macos11+-silicon-0.2.0.dmg` ✓，
    #   传上去它叫 `AirControl-macos11 -silicon-0.2.0.dmg` ✓（它 API 给的下载地址里是 `%20` ✓）。
    #   而这里原来拿**本地名**去 `grep -Fxq` 精确比**它报回来的名** ✗ ⇒ 永远比不上 ✓
    #   ⇒ 每次补发都**重传一份** ⇒ v0.2.0 的 dmg 在 Gitee 上挂了**两条** ✗（实测 ✓）。
    #   判据本体抽在 `scripts/lib-gitee-assets.sh` ✓（守卫 `check-gitee-asset-skip.sh` 打的就是它 ✓）。
    # ⚠️⚠️ **清理陈旧附件（Gitee）** ✗✓（2026-10-02 加 ✓✓）
    #
    # ## 为什么必须清 ✗
    #
    # 本次按新政策**撤掉了 macOS 的包** ✓，而 release 上**旧的还挂着** ✗ ——
    # 实测：`AirControl-Server-macOS-Apple-Silicon-v0.2.6.dmg` 一直留在 v0.2.6 上 ✓，
    # 而发布脚本对此**一个字都不说** ✓（它只会上传/跳过 ✓，从不删 ✓）
    # ⇒ 用户照样下得到那个**我们本来不想发的包** ✗✓ —— 政策改了、货架没跟着改 ✓。
    #
    # ## 判据（**只删"本产品的、本版本的、且不在本次清单里的"** ✓）
    #
    # ```
    #   删：名字以 AirControl- 开头 【且】含 -v<本次版本>
    #       且不在本次 ASSETS 里
    #   留：① 本次要发的 ✓
    #       ② Git【源码包】v<版本>.zip / .tar.gz（不以 AirControl- 开头 ✓）
    #       ③ 别的版本的历史附件 ✗ —— **不动** ✓
    # ```
    # ⚠️ 第 ③ 条很要紧 ✗：混着删会把**历史版本**的包也清掉 ✓ ——
    #   那属于 `scripts/prune-releases.sh` 的职责（只留最近 3 个 ✓），别在这儿越权 ✓。
    #
    # ## 怎么删（**这就是那条错注释的代价** ✓）
    #
    # 原来这儿写着「Gitee 无附件级删除接口」✗ ⇒ 只能"跳过同名" ✓ ⇒ 旧附件**永远清不掉** ✓。
    # **实测它有** ✓：
    # ```
    #   GET    …/releases/<id>/attach_files        → 每项带 id ✓
    #   DELETE …/releases/<id>/attach_files/<id>   → HTTP 204 ✓
    # ```
    # ⚠️ 而 `GET …/releases/<id>`（查 release 详情那个）给的 `assets` **没有 id** ✗ ——
    #   **两个接口不一样** ✓，这正是当年判成"没有接口"的直接原因 ✓✓。
    if [ "$DRY_RUN" != 1 ]; then
        _ac_keepfile="$(mktemp)"; printf '%s\n' "${ASSETS[@]##*/}" > "$_ac_keepfile"
        _ac_stale="$(curl -sS -m 60 "$api/releases/$rid/attach_files?access_token=$GITEE_TOKEN" 2>/dev/null \
            | AC_KEEP="$_ac_keepfile" AC_VERS="$VERSION" python3 - <<'PYEOF' 2>/dev/null || true
import sys, json, os
try: items = json.load(sys.stdin)
except Exception: items = []
keep = set(x for x in open(os.environ["AC_KEEP"]).read().split("\n") if x)
ver = "-v" + os.environ["AC_VERS"]
for a in items:
    n = a.get("name", "") or ""
    # ⚠️ **顺序要紧** ✗✓：**先看"本次要发"** ✓ ——
    #   否则 `SHA-256SUMS`（不以 AirControl- 开头 ✓）会被归到"源码包"那一类 ✓，
    #   结论虽然一样（都留 ✓），但**理由写错了** ✓ ⇒ 将来读日志的人会被带偏 ✓。
    if n in keep:                         # 本次要发的 ⇒ 留
        continue
    if not n.startswith("AirControl-"):   # 源码包等 ⇒ 留
        continue
    if ver not in n:                      # 别的版本的历史附件 ⇒ 留（prune-releases 管）
        continue
    print(str(a.get("id", "")) + "\t" + n)
PYEOF
)"
        rm -f "$_ac_keepfile"
        if [ -n "$_ac_stale" ]; then
            while IFS="$(printf '\t')" read -r aid aname; do
                [ -n "$aid" ] || continue
                code="$(curl -sS -m 60 -o /dev/null -w '%{http_code}' -X DELETE \
                    "$api/releases/$rid/attach_files/$aid?access_token=$GITEE_TOKEN" 2>/dev/null)"
                if [ "$code" = "204" ]; then
                    echo "    🧹 清掉陈旧附件：${aname}（政策变了，它不该再挂着 ✓）"
                else
                    echo "    ⚠️  清不掉（HTTP ${code}）：${aname}" >&2
                fi
            done <<< "$_ac_stale"
        fi
    fi

    for f in "${ASSETS[@]}"; do
        name="$(basename "$f")"
        if gitee_asset_present "$existing_names" "$name"; then
            echo "    跳过 ${name}（同名附件已存在；Gitee 有附件级删除接口（**2026-10-02 实测 ✓✓**：`GET …/releases/<id>/attach_files` 拿 id ⇒ `DELETE …/releases/<id>/attach_files/<id>` ⇒ **HTTP 204** ✓）—— ⚠️ **这里原来写的是「Gitee 无附件级删除接口」✗，是错的** ✓）"
            continue
        fi
        printf "    传 %s … " "$name"
        resp="$(curl -sS -m 600 -X POST "$api/releases/$rid/attach_files" \
            -F "access_token=$GITEE_TOKEN" -F "file=@$f" 2>&1)"
        if printf '%s' "$resp" | grep -q "browser_download_url"; then
            echo "✅"
        else
            # **失败必须响**。静默失败比构建失败糟得多：脚本报"发布完成"、
            # 平台上一个附件都没有，用户下载 404 才发现
            #（0.1.43 / 0.1.44 / 0.1.45 就是这么丢的）。
            echo "❌ 上传失败"
            printf '%s\n' "$resp" | head -c 400 | sed 's/^/       /' >&2
            exit 1
        fi
    done
    # ── 只保留最新 N 个 release ──
    #
    # 「只保留最新 3 个」是明确要求：Gitee 免费附件配额 1 GB，
    # 三个平台约 47 MB/版本，不清理迟早撑满——0.1.43~45 就曾因为
    # 配额耗尽而**一个附件都没传上去**，还静默报了发布完成。
    #
    # 列表是**旧的在前**，所以保留末尾 N 个；当前 TAG 无论如何都保留
    # （宁可多留一个，也绝不删掉刚发布的这个）。
    KEEP_RELEASES="${AIRCONTROL_KEEP_RELEASES:-3}"
    stale="$(curl -sS -m 40 "$api/releases?access_token=$GITEE_TOKEN&per_page=100" 2>/dev/null \
        | KEEP="$KEEP_RELEASES" CURRENT="$TAG" python3 -c 'import sys,json,os
try:
    rs = json.load(sys.stdin)
except Exception:
    rs = []
keep = {r.get("tag_name") for r in rs[-int(os.environ["KEEP"]):]}
keep.add(os.environ["CURRENT"])
for r in rs:
    if r.get("tag_name") not in keep:
        print(r.get("id",""), r.get("tag_name",""))')"

    if [ -n "$stale" ]; then
        echo "    清理旧 release（只留最新 ${KEEP_RELEASES} 个）"
        while read -r oid otag; do
            [ -n "$oid" ] || continue
            # ⚠️ token 必须在**查询参数**里：放 body 会回 404 Not Found Project
            code="$(curl -sS -m 60 -X DELETE "$api/releases/$oid?access_token=$GITEE_TOKEN" \
                -o /dev/null -w '%{http_code}' 2>/dev/null || echo 000)"
            if [ "$code" = "204" ] || [ "$code" = "200" ]; then
                echo "      已删 ${otag}"
            else
                echo "      ⚠️  删 ${otag} 失败（HTTP ${code}）" >&2
            fi
        done <<< "$stale"
    fi

    echo "    Gitee: https://gitee.com/${GITEE_REPO}/releases/tag/${TAG}"
fi


# ══ 核对：两侧附件都要齐，不齐就**失败** ══════════════════════════════════
#
# 这是这套流程里最重要的一步。前面每一步都可能"看起来成功"：
# create release 返回 0 却丢了附件、上传循环被跳过、Gitee 配额耗尽……
# 光看返回值分不出来。**唯一可靠的办法是回头数一遍。**
#
# 数不对就 exit 1，并且明说"别当作成功"——宁可让 CI 红，
# 也不能让人以为发好了、结果下载页是空的（0.1.46 就发生过）。
echo
echo "==> 核对发布结果"

# 核对**单独成脚本**（`scripts/check-release-assets.sh`），因为它有三种结局，
# 而原来那段只有两种 —— 把「查不到」也当成了「不够」✗：
# 0.1.57 那次上传日志 7 个全 ✅，这段却打印 `❌ GitHub 附件 0/7` + "别当作成功"，
# 把做成的事判成了失败。三种结局用**退出码**表达：0 齐了 / 1 确实不够 / 2 没核成。
want=${#ASSETS[@]}
verify_fail=0
set +e
# 令牌在这份脚本里叫 GITEE_TOKEN，核对脚本读的是 GITEE_ACCESS_TOKEN —— 显式传过去，
# 别让"名字不一样"变成"Gitee 那半被静默跳过"✗
GITEE_ACCESS_TOKEN="$GITEE_TOKEN" ./scripts/check-release-assets.sh \
    --version "$VERSION" --tag "$TAG" \
    --repo "$PUBLIC_REPO" --gitee "$GITEE_REPO" --want "$want"
verify_rc=$?
set -e
case "$verify_rc" in
    0) : ;;
    1) verify_fail=1 ;;
    2)
        echo >&2
        echo "⚠️  **有一步没核成**（查询连续失败）—— 这不等于发布失败，也不等于没问题。" >&2
        echo "    请自己核一眼（这正是'发完自己核五条'那条规矩的用处）：" >&2
        echo "      gh release view $TAG --repo $PUBLIC_REPO --json assets -q '.assets[].name'" >&2
        ;;
    *) echo "  ❌ 核对脚本自身出错（退出码 ${verify_rc}）" >&2; verify_fail=1 ;;
esac

if [ "$verify_fail" != "0" ]; then
    echo >&2
    echo "❌ **发布没有真正完成**：附件不全，别当作成功。" >&2
    echo "   重跑本脚本即可补齐（GitHub 用 --clobber、Gitee 跳过已存在的同名文件）。" >&2
    exit 1
fi

echo
fi
echo "==> 发布完成（两侧附件已核对）"
gh release view "$TAG" --repo "$PUBLIC_REPO" --json url,assets \
    --jq '"  GitHub " + .url + "\n" + ([.assets[].name] | map("    - " + .) | join("\n"))'


# ── 发完顺手把本地Server服务端换成新版本，并把连接码打出来 ──
#
# 「发布后，最后给我打印一个 PIN 码，我看着去连接」——发完还得自己去翻日志找码，
# 那这个发布就没闭环。发完就能连才是完整的一圈。
#
# CI 里跳过：那边没有本地Server服务端（`CI` 是通行约定）；
# 也可以显式 AIRCONTROL_NO_SERVE=1 关掉。
if [ -z "${CI:-}" ] && [ "${AIRCONTROL_NO_SERVE:-}" != "1" ]; then
    PORT="${AIRCONTROL_PORT:-8080}"
    SESSION="${AIRCONTROL_SESSION:-aircontrol}"
    DAEMON_BIN="$REPO_ROOT/daemon/build/install/daemon/bin/daemon"
    # ⚠️⚠️ **这里原来找的是【旧命名】** ✗✓（2026-09-30 修 ✓ —— **"最后退出码 1"的真凶** ✓）
    #
    # 现场：它写的是 `aircontrol-app-android-min*-"$VERSION".apk` ✓ ——
    #   而那是 **0.2.2 时代**的名字（那版的资产就叫 `aircontrol-app-android-min7-0.2.2.apk` ✓）；
    #   产物改名之后实际叫 `AirControl-Client-Android-v0.2.4.apk` ✗ ⇒ **一个都匹配不上** ✗。
    # ⚠️ 而它外面是 `set -euo pipefail` ✗ ⇒ `ls` 失败 ⇒ **整脚本当场退出** ✓ ——
    #   位置又恰好在「**发布完成（两侧附件已核对）**」**之后** ✓
    #   ⇒ **发布成功了、退出码却是 1** ✗✗ ⇒ "成功看起来像失败" ✓
    #   （本仓那句「真正的判据永远是对方」在这件事上是对的：API 和 latest.json 都说成了 ✓ ——
    #    但**退出码骗人**这件事本身必须修 ✓，不然下次有人照它把已成功的发布重跑一遍 ✗）。
    #
    # ⚠️ 写法与上面 `ASSETS` / `local_files` **保持一致** ✗✓（`*"$VERSION"*.apk` ✓）——
    #   而且**不要再用 `ls … | head`** ✗：那是 SIGPIPE + pipefail 的经典坑 ✓
    #   （本仓 `scan-ips.sh` 的注释里就记着这个坑 ✓）。
    shopt -s nullglob
    _apks=("$ART_DIR"/*"$VERSION"*.apk)
    shopt -u nullglob
    APK_IN_DIST="${_apks[0]:-}"
    echo

    # ⚠️ `bin/daemon` 是 Gradle 生成的启动脚本，**不自带 JRE**——需要一个可用的 java。
    # 不先把 JDK 找好就会**静默失败**：日志里只有一句
    # "Unable to locate a Java Runtime"，脚本却继续往下走、只把连接码读成空。
    # 用户看到"（没读到，看日志）"完全不知道是缺 JDK（实测踩到）。
    if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/java" ]; then
        for cand in "$(/usr/libexec/java_home 2>/dev/null || true)" \
                    /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
                    /opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home \
                    /usr/lib/jvm/default-java; do
            if [ -n "$cand" ] && [ -x "$cand/bin/java" ]; then
                export JAVA_HOME="$cand"
                break
            fi
        done
    fi
    if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/java" ]; then
# ⭐ **只保留最近 3 个 Release** ✓（用户定的规矩 ✓ 2026-09-28：
#   「历史发布版本，从 github，gitee，全部删除。……永远只保留最近三个版本。
#     因为我们是免费版空间不足。」）
#
# ⚠️ 放在**发布成功之后** ✓ ÷ 而**在本机Server服务端重启之前** ✓ ——
#   清理失败**不该**影响"本机Server服务端换新版"这件正事 ✓（反过来也一样 ✓）。
#   实现全在 `scripts/prune-releases.sh` ✓（它自己会跳过"正在发的这个版本" ✓）。
if [ -x "$REPO_ROOT/scripts/prune-releases.sh" ]; then
    "$REPO_ROOT/scripts/prune-releases.sh" 3 "$VERSION" || \
        echo "⚠️  清理旧 Release 失败（不影响这次发布 ✓）—— 可手工跑 scripts/prune-releases.sh ✓"
fi

        echo "⚠️  找不到 JDK，跳过自动重启本地Server服务端（**发布本身已经完成**）。"
        echo "    设好 JAVA_HOME 后手工重启："
        echo "      JAVA_HOME=<你的JDK> $DAEMON_BIN --ws-port $PORT --session $SESSION"
        DAEMON_BIN=""
    fi
    if [ -x "$DAEMON_BIN" ]; then
        # 远端也铺一份（脚本自带预检：连不上就**跳过并说明**，不会让发布失败）
        if [ -x scripts/deploy-remote.sh ]; then
            echo "==> 铺到远端Server服务端（如果配了的话）"
            scripts/deploy-remote.sh "$VERSION" --dir "$ART_DIR" || \
                echo "⚠️  远端部署没成功 —— **发布本身已经完成**，远端请手工处理。"
        fi

        echo "==> 重启本地Server服务端（换成刚发布的 ${VERSION}）"
        # ⚠️⚠️ **只杀【这个端口上】那一个** ✗✓（2026-09-28 改 ✓）——
        # 原来这里是 `pkill -f "dev.aircontrol.daemon.MainKt"` ✗：
        # **它会把机器上【所有】** daemon 一起杀掉 ✓ ——
        # **包括开发/调试用的那个**（**比如 `18080` ✗**）✗✗，
        # 而本脚本之后**只会起回 `$PORT`（默认 `8080`）这一个** ✗ ⇒
        # **别人那条就【再也没人拉回来** ✗（**实测踩到：调试用的 daemon 被发布脚本杀掉 ✓**）。
        # ⇒ 现在：**只按端口找** ✓ ÷ 而且**明确说清楚"没动别的"** ✓。
        # ⚠️ **优先用 `daemon stop`**（2026-09-28 改）✗✓：它会读 `service.pid`（服务自己的自述）
        #   ⇒ **只停我们那一个** ✓。原来用 `lsof -tiTCP:$PORT | kill` ✗ —— 那会**误杀
        #   任何**占用这个端口的别的进程 ✓（用户机器上那个端口未必只属于我们 ✓）。
        #   读不到记录（比如第一次、或手起的）才退回按端口找 ✓。
        "$DAEMON_BIN" stop --home "${AIRCONTROL_HOME:-$HOME/.aircontrol}" >/dev/null 2>&1 || true
        OLD_PIDS="$(lsof -tiTCP:"$PORT" -sTCP:LISTEN 2>/dev/null || true)"
        if [ -n "$OLD_PIDS" ]; then
            # shellcheck disable=SC2086
            kill $OLD_PIDS 2>/dev/null || true
            echo "    停掉了 ${PORT} 上那个（pid: $(echo "$OLD_PIDS" | tr '\n' ' '))"
        else
            echo "    ${PORT} 上本来就没有在跑的 —— 不用停"
        fi
        echo "    ⚠️ 别的端口上的 daemon（比如开发用的 18080）**没动** ✓"
        sleep 2
        LOG=/tmp/aircontrol-daemon.log
        # ⚠️ **等端口真的空出来再起** ✓（2026-09-23 加）：只 `sleep 2` 是不够的 ✗ ——
        # 旧进程刚被 kill 时端口可能还没松手 ✓，新进程一起来就报"端口被占" ✗，
        # 而这一步的失败**不该影响已经完成的发布** ✗✓。
        for _ in $(seq 1 20); do
            lsof -nP -iTCP:"$PORT" -sTCP:LISTEN >/dev/null 2>&1 || break
            sleep 1
        done
        # 永久连接码（用户 2026-09-28 的要求：「每次打包后就重启正式的，并给出永久连接码」）
        #
        # Server服务端只存 SHA-256，明文是找不回来的 —— 所以**这个码由本脚本自己记住**：
        #   AIRCONTROL_PIN（显式给）-> ~/.aircontrol/permanent-pin（上次记下的）-> 新生成一个并存下
        # 它放在**默认 home** 里（正式那台），而开发用的那个是另一个 home（见 docs/daemon-lifecycle.md）。
        # ⚠️ 永久码的真实格式是 **6 位混合字符**（大小写字母+数字，60 个字符的字母表），
        #    不是 6 位纯数字 —— 纯数字只有 10^6 种，太弱（`PermCode.kt:11~33` 有对照表）。
        #    也**不要自己造**：让Server服务端自己生成（首次），从它的启动日志里抓下来存住，
        #    以后每次用存下的那个显式传 `--pin`（同一个码 ⇒ 设备不用重新配对）。
        #    为什么必须自己存：它只落 SHA-256 的哈希，**明文不可恢复**，
        #    重启后它只肯说"已有一个"，不会再显示（`PermCode.load()`）。
        PERM_PIN_FILE="${AIRCONTROL_PIN_FILE:-$HOME/.aircontrol/permanent-pin}"
        PERM_PIN=""
        if [ -n "${AIRCONTROL_PIN:-}" ]; then
            PERM_PIN="$AIRCONTROL_PIN"
            echo "    永久码：用 AIRCONTROL_PIN 给的那个"
        elif [ -f "$PERM_PIN_FILE" ]; then
            PERM_PIN="$(tr -d '[:space:]' < "$PERM_PIN_FILE" | head -c 32)"
            echo "    永久码：沿用上次记下的（${PERM_PIN_FILE}）"
        else
            echo "    永久码：还没有 —— 这次让它自己生成，起来后从日志里抓下来存住"
        fi
        if [ -n "$PERM_PIN" ] && ! printf '%s' "$PERM_PIN" | grep -qE '^[0-9A-Za-z]{4,16}$'; then
            echo "    ⚠️  记下的永久码形状不对（${PERM_PIN}）—— 这次不传，让它自己生成 ✗"
            PERM_PIN=""
        fi

        # shellcheck disable=SC2086
        nohup "$DAEMON_BIN" --ws-port "$PORT" --session "$SESSION" \
            ${PERM_PIN:+--pin "$PERM_PIN"} \
            ${APK_IN_DIST:+--apk "$APK_IN_DIST"} > "$LOG" 2>&1 &
        sleep 8
        # ⚠️⚠️ **这里原来会"发布成功却报失败"** ✗✓：`PIN="$(grep …)"` 读不到时 grep 返回 1 ✓，
        # 而本脚本开头是 `set -e` ✗ → **整轮被判失败** ✗（2026-09-23 实测就是这样 ✓：
        # GitHub 7/7 ✓、Gitee 9/7 ✓、latest.json 都写好了 ✓，退出码却是 1 ✗）。
        # 读不到连接码只说明"没抓到那行" ✓，跟发布成不成毫无关系 ✗ → 加 `|| true` ✓。
        # 首次它自己生成的那个永久码，只在启动日志里出现这一次 ⇒ 抓下来存住
        if [ -z "$PERM_PIN" ]; then
            GRABBED="$(grep -aoE '永久连接码[：:] *[0-9A-Za-z]{4,16}' "$LOG" 2>/dev/null | tail -1 | grep -oE '[0-9A-Za-z]{4,16}$' || true)"
            if [ -n "$GRABBED" ]; then
                mkdir -p "$(dirname "$PERM_PIN_FILE")"
                ( umask 077; printf '%s\n' "$GRABBED" > "$PERM_PIN_FILE" )
                PERM_PIN="$GRABBED"
                echo "    永久码：抓到并存到 ${PERM_PIN_FILE}（下次起会显式带上它）"
            else
                echo "    ⚠️  没抓到永久码（它可能已经有哈希了，只肯说'已有一个'）"
            fi
        fi
        # 码卡是Server服务端自己写的，权威；读它（**别假设格式**：永久码是混合字符，一次性码是 4 位数字）
        CARD="${AIRCONTROL_HOME:-$HOME/.aircontrol}/connect.txt"
        PIN="$(grep -aE '^连接码' "$CARD" 2>/dev/null | tail -1 | grep -oE '[0-9A-Za-z]{4,16}' | head -1 || true)"
        [ -n "$PIN" ] || PIN="${PERM_PIN:-}"
        # 起没起来，用**端口答不答**来说话 ✓（别只看进程在不在 ✗）
        if curl -s -o /dev/null --max-time 5 "http://127.0.0.1:${PORT}/update"; then
            echo "    ✅ 本机Server服务端已换成 ${VERSION}"
        else
            echo "    ⚠️  本机Server服务端**没能起来**（多半是 ${PORT} 还被占着）—— **发布本身已经完成** ✓，" >&2
            echo "        稍后手工起一下即可：JAVA_HOME=… $DAEMON_BIN --ws-port $PORT --session $SESSION" >&2
        fi
        LAN="$(ifconfig 2>/dev/null | awk '/inet /{print $2}' | grep -v '^127\.' | grep -v '^100\.' | head -1)"
        TS="$(ifconfig 2>/dev/null | awk '/inet /{print $2}' | grep '^100\.' | head -1)"
        echo
        echo "  ┌────────────────────────────────────────────────┐"
        printf "  │  永久码    %-35s│\n" "${PIN:-（没读到，看 ${LOG}）}"
        echo "  ├────────────────────────────────────────────────┤"
        printf "  │  局域网     %-34s│\n" "${LAN:-（无）}:${PORT}"
        printf "  │  Tailscale  %-34s│\n" "${TS:-（无）}:${PORT}"
        echo "  └────────────────────────────────────────────────┘"
        echo "  **永久码**：不失效、不用每次重配（换码见 docs/daemon-lifecycle.md）。日志：$LOG"
        echo "  开发用的那个是另一套（默认 18080 + /tmp 里的 home），和这个正式的各跑各的。"

        # ⚠️⚠️ **把"我留下了什么在跑"说清楚** ✗✓（2026-10-02 加，用户报"电脑烫得很" ✓）
        #
        # 现场 ✗：用户说机器烫 ✓ ⇒ 一查，**两个 daemon 各吃 ~24% CPU** ✓：
        #   · 一个是我另外起的截图用 daemon（home 在 /tmp ✓）—— 那个不归本脚本管 ✓；
        #   · **另一个就是本脚本这一行起的** ✗（`--ws-port 8080` ＋
        #     `--apk /tmp/…/AirControl-Client-Android-v0.2.5.apk` ✓，跑了 39 分钟 ✓）。
        # ⇒ **`--apk` 是故意的** ✓（让手机连上就能拿到安装包 ✓），
        #   **但脚本起完【就再也不提它了** ✗**】** ——
        #   用户既不知道"现在有个东西在跑" ✓，也不知道"怎么让它停" ✓，
        #   更不知道"它可能在采屏"（**实测 24% CPU，多半就是在编码屏幕** ✓）。
        #
        # ⚠️ 这属于本仓**早就记过一次的同族毛病** ✗✓（roadmap 1139：
        #   「测试会写进用户真实的 `~/.aircontrol`（两个 worker 跑了一小时、占着 8080）」✓）——
        #   **又犯了一次** ✓。⇒ 这次**不靠自觉** ✗：**脚本自己把话说全** ✓。
        if command -v lsof >/dev/null 2>&1; then
            NEW_PID="$(lsof -tiTCP:"$PORT" -sTCP:LISTEN 2>/dev/null | head -1 || true)"
        else
            NEW_PID=""
        fi
        if [ -n "$NEW_PID" ]; then
            echo
            echo "  ⚠️ **注意：本脚本在后台留下了一个Server服务端在跑** ✓"
            echo "     pid ${NEW_PID}（端口 ${PORT}）"
            if [ -n "${APK_IN_DIST:-}" ]; then
                echo "     ⚠️ 它是带 \`--apk\` 起的 ✓ —— **手机连上时会开始采屏** ✓，"
                echo "        实测空跑也能吃到 ~24% CPU ✓（**笔记本上会明显发烫** ✗）。"
            fi
            echo "     要停它 ✓："
            echo "       $DAEMON_BIN stop --home \"${AIRCONTROL_HOME:-$HOME/.aircontrol}\""
            echo "     或者：kill ${NEW_PID}"
            echo "     （**发布本身与它无关** ✓ —— 停了不影响你已经发出去的东西 ✓）"
        fi
    elif [ -n "$DAEMON_BIN" ]; then
        echo "（没找到 ${DAEMON_BIN}，跳过重启——先跑 :daemon:installDist）"
    fi
fi

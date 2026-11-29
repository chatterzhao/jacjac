#!/usr/bin/env bash
#
# 构建Server服务端 → 打包 → 发到**公开仓**的 Release，并同步用户文档。
#
# ══ 发布到底该执行哪个文件（路径都相对项目根目录）══════════════════════
#
#   正式发版     不执行任何文件。打 tag 触发 CI：
#                  git tag v0.1.x && git push origin v0.1.x
#                流程定义在 .github/workflows/release.yml —— 它在 CI 上
#                matrix 构建，**可复现、不依赖本机环境**，这是正式路径。
#
#   本地发一版   scripts/release.sh <版本号> [--app <APK 路径>]
#                ← 本文件。适合"我就想现在发一版"或在本机预演。
#                **不加 --dry-run 就是真发布**（会推到 GitHub + Gitee）。
#
#   只发已有产物 scripts/publish-public.sh <版本号> --dir <产物目录>
#                ← 不构建，只发布。本文件和 CI 内部都调它。
#                **「发布到公开仓」的实现只有这一份。**
#
#   前置：版本号要先改好再构建（**两处** —— 见下 ✓）。
#
#   ⚠️⚠️ **这里原来写的是「app / daemon / client 三处」** ✗✓（2026-10-01 核 ✓）——
#   **而 `client/src/main/.../AirMessage.kt` 【早就不存在了** ✗**】** ✓。
#   **现在【只有两处** ✓**】** ✓：
#     app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol/AirMessage.kt:  CLIENT_VERSION
#     daemon/src/main/kotlin/dev/aircontrol/daemon/protocol/AirMessage.kt:         DAEMON_VERSION
#   **⚠️ 别在文档里抄第三处路径** ✗ —— **`AGENTS.md §3` 已经因为同一个原因改过一次了** ✓
#   （**它那儿也留着同一句"原来列了三处"的说明** ✓）。
#   **判据交给守卫** ✓：`scripts/check-version-parity.sh` ✓（**已接进 `check-all.sh`** ✓），
#   或者直接 `scripts/bump-version.sh --check` ✓。
#         本脚本会校验 APK 内部版本 == 发布版本，不一致直接中止。
#
# 用法：
#   scripts/release.sh 0.1.0                 # **默认本地构建 + 发布**（CI 已放弃，见下）
#   scripts/release.sh 0.1.0 --via local     # 强制本地构建（四个平台都能出）
#   scripts/release.sh 0.1.0 --via ci        # 强制 CI，不可用就直接失败（不降级）
#   scripts/release.sh 0.1.0 --app out.apk   # 顺手带上Client客户端 APK（隐含走本地）
#   scripts/release.sh 0.1.0 --dry-run       # 只构建打包，不推送（隐含走本地）
#   scripts/release.sh 0.1.0 --with-installer  # **这一版必须有安装器**（.msi/.dmg/.deb），
#                                              # 打不出来就当场失败、不许发（见下）
#
# ══ 安装器（.msi / .dmg / .deb）：参数还是环境？════════════════════════════
#
# **两个都要，但分工不同** ✓（2026-09-27 用户点名要这条 ✓）：
#
#   · **环境检测是必须的** ✓ —— 没有 jpackage（JDK 17+）/ 没有 WiX（Windows 的 msi）/
#     没有 hdiutil（macOS 的 dmg），就是**物理上打不出来** ✓，这不是选择问题 ✓。
#   · 但**只**靠环境检测有个很难查的后果 ✗✓：**"要不要发安装器"由"我这台机器装了什么"替你决定** ✓
#     —— 同一句 `release.sh 0.1.0`，A 机器发出的 Release 里多一个 msi ✓，B 机器少一个 ✓，
#     而两边**看起来都成功** ✓（`SHA-256SUMS` 也自洽 ✓：少一个文件就少一行 ✓，条数照样对得上 ✓）。
#     实测就是这么发生的 ✓：0.1.82 那次本地发布**只出了 zip、没有 msi** ✓，原因是这台机器
#     当时没装 WiX ✓ —— 而这件事**直到构建完看 `ls` 才知道** ✗。
#   ⇒ 所以默认行为**保持自动检测** ✓（缺什么就**明说**跳过 ✓，并且**在开工前**先说 ✓），
#     另给 **`--with-installer`** ✓ 把"要不要它"变成一个**显式决定** ✓：
#     要了就**要到位** ✓，打不出来 → `exit 1`、**不许发** ✗。
#
# ══ 为什么默认交给 CI ══════════════════════════════════════════════════════
#
# 四个Server服务端平台的产物本来就该在**各自系统上**编（macOS 的原生采集 shim 只有
# mac 编得出来），而且 CI 构建可复现、有记录，不会出现「我本地那份和发布那份
# 不一样」。Windows 那台机器也不是总在线。
#
# 源码仓是 public ⇒ Actions 免费 ✓，所以**默认就交给 CI**（`--via auto` ✓）。
# 真要降级也只在「CI 根本没能跑起来」时降 ✓ —— 判据见下面 ci_build_and_publish()：
# **绝不在「CI 真的编失败了」时降级** ✗（后者会把真正的原因咽掉，
# 还把一个 CI 从没验证过的产物发出去）。
#
# 环境变量：
#   AIRCONTROL_PUBLIC_REPO   默认 chatterzhao/aircontrol
#   AIRCONTROL_PUBLIC_DIR    公开仓的本地克隆，默认 ../aircontrolpublicrepo
#   AIRCONTROL_SOURCE_REPO   源码仓（默认从 origin 推出来），CI 派发用
#
# 设计约束（都是踩过坑才这么定的）：
#   1. **源码仓私有、分发仓公开**。这个脚本是两者之间唯一的桥，
#      所以它只往公开仓推「文档 + 构建产物」，**不推任何源码**。
#   2. **产物必须带 SHA-256**。用户是侧载安装，没有应用商店的签名背书，
#      得让他们能验证自己下到的东西没被掉包。
#   3. **remote 必须走 SSH 别名**（本机有多个 GitHub 账号，各用独立密钥）。
#      写死 `git@github.com` 会用到一个没授权的默认 key——直接 Permission denied。
#
set -euo pipefail

# ── 网络：默认照系统走，连不上才去掉代理（用户定的规矩 ✓，一处维护 ✓）────────
#
# 为什么在 release.sh 里也要：它自己会在**发布之后**调 `gh`（核对附件、读远端状态 ✓）——
# 上轮实测那些调用**没被覆盖** ✗，于是发布本体全对、收尾却撞 TLS 超时 ✓，整轮报 FAILED ✗。
# shellcheck source=lib-network.sh
. "$(cd "$(dirname "$0")" && pwd)/lib-network.sh"

# ── 平台判定：**一处说了算** ✓（macOS / Linux / Windows 各打各的 ✓）────────────
#
# ⚠️ 这段被覆盖过一次 ✗✓（2026-09-26 晚 ✓：同一个 worktree 里有人在改这个文件 ✓）——
# 合并/回退时如果又发现它没了 ✓，把三处一起捡回来 ✓：
# ① 这里 source `lib-os.sh` ✓；② JDK 缺失的提示按平台分 ✓；③ 打包段里
# Windows 跳过 macOS / Linux 的 zip ✓（用的是 `ac_skip` ✓）。
# shellcheck source=lib-os.sh
. "$(cd "$(dirname "$0")" && pwd)/lib-os.sh"
aircontrol_network_probe

# ── 最早处理 --status / --wait ────────────────────────────────────────────────
# 必须放在"取版本号"之前 ✓：脚本把第一个位置参数当版本号 ✗，
# 于是 `release.sh --status` 会被吃成 `VERSION=--status` ✗✓（实测就是如此 ✓）。
# ⚠️ **原样参数要在最开头留一份**：脚本进 while 循环后会把每个参数 shift 掉 ✗，
# 我第一版的转发逻辑是"循环之后再用 $@" → 结果只剩版本号 ✗✓
# （实测：`--no-build` 丢了 → 子进程照样去构建、还把产物清了 ✗，最后 rc=127 ✗）。
__BG_ARGS_QUOTED=""
for __a in "$@"; do
    [ "$__a" = "--background" ] && continue
    __BG_ARGS_QUOTED="${__BG_ARGS_QUOTED} $(printf '%q' "$__a")"
done

BG_DIR="${TMPDIR:-/tmp}/aircontrol-release"
# ⚠️ **每次运行一个自己的日志与状态文件** ✓（2026-09-23 改）：
# 原来所有运行共用 `last.log` / `last.status` ✗ —— 我因此**误读过一次** ✓：
# 两个后台任务叠在一起时，读到的**头**来自 A、**尾**来自 B ✗✓，
# 于是得出了"没给 --dry-run 却按预演跑、还报 OK"这种假结论 ✗（实际转发是对的 ✓）。
# 现在：`run-<时间戳>.log/.status` 各自独立 ✓，另外维护一个 `latest` 指针 ✓
# 给 `--status` / `--wait` 用 ✓。
BG_LATEST="${BG_DIR}/latest"

__bg_show_status() {
    if [ ! -f "$BG_LATEST" ]; then
        echo "没有后台发布的记录（${BG_DIR} 里还没有 latest 指针 ✓）"
        return 0
    fi
    local run_dir; run_dir="$(cat "$BG_LATEST")"
    echo "状态：$(cat "${run_dir}.status" 2>/dev/null || echo 无记录)"
    echo "日志：${run_dir}.log（最后 5 行）"
    tail -5 "${run_dir}.log" 2>/dev/null | sed 's/^/    /'
}

for __a in "$@"; do
    case "$__a" in
        --status) __bg_show_status; exit 0 ;;
        --wait)
            for _ in $(seq 1 720); do
                # ⚠️ 这里**不能用 `local`** ✗ —— 这一整段在脚本顶层（不在函数里）✓，
                # bash 会直接报 "local: can only be used in a function" ✓（实测撞到 ✓）。
                __w_dir="$(cat "$BG_LATEST" 2>/dev/null || echo /dev/null)"
                st="$(cat "${__w_dir}.status" 2>/dev/null || echo 无记录)"
                case "$st" in
                    RUNNING*) sleep 5 ;;
                    *) echo "状态：$st"; exit 0 ;;
                esac
            done
            echo "等了 60 分钟还没结束 —— 去看看日志：${BG_LOG}" >&2
            exit 1
            ;;
    esac
done

# ── 分段计时 ──────────────────────────────────────────────────────────────────
# 为什么要有它：用户问过"发布脚本好像越来越慢，问题出哪里？" ✗ —— 那次是我**手工**
# 一段段量出来的（冷缓存打包 71 秒 vs 热缓存 4 秒 ✓）。这种问题不该靠人肉计时 ✓：
# 日志里直接写着每一段花了多久，"越来越慢"就永远是可查的 ✓。
__phase_last=${SECONDS:-0}
phase() {
    local now=${SECONDS:-0}
    echo "     ⏱  ${1}：$((now - __phase_last)) 秒（累计 ${now} 秒）"
    __phase_last=$now
}



# ── Java 前置：**早点说清楚，别让打包脚本抛一句"去 java.com 下载"** ────────────
#
# 实测踩到：在没设 JAVA_HOME 的 shell 里跑，jpackage/gradle 会抛
#   "The operation couldn't be completed. Unable to locate a Java Runtime.
#    Please visit http://www.java.com/ ..."
# —— 而机器上**明明装着** JDK 17，只是这个 shell 没带上 ✗。那句话对用户毫无用处。
if ! command -v java >/dev/null 2>&1; then
    HB_JAVA="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
    if [ -x "$HB_JAVA/bin/java" ]; then
        export JAVA_HOME="$HB_JAVA"
        echo "==> 没找到 java，自动用 Homebrew 的 JDK 17：$JAVA_HOME"
    else
        echo "❌ 找不到 java —— 打包Server服务端需要 JDK 17+。" >&2
        # ⚠️ 提示要**按平台**给 ✗✓（原来不管在哪儿都教人敲 brew ✓ —— Windows 上照着敲只会更迷惑 ✗）
        case "$AC_OS" in
            macos)   echo "   装一个：brew install openjdk@17" >&2 ;;
            linux)   echo "   装一个：sudo apt install openjdk-17-jdk" >&2 ;;
            windows) echo "   装一个：winget install EclipseAdoptium.Temurin.17.JDK（装完重开一个 Git Bash）" >&2 ;;
            *)       echo "   装一个 JDK 17 或更高版本。" >&2 ;;
        esac
        echo "   然后让这个 shell 用它：" >&2
        echo "     export JAVA_HOME=<JDK 的目录>" >&2
        echo "   再重跑这条命令。" >&2
        exit 2
    fi
elif [ -z "${JAVA_HOME:-}" ]; then
    # java 在 PATH 上但没有 JAVA_HOME —— gradle 有些任务仍然要它
    JH="$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")"
    [ -x "$JH/bin/java" ] && export JAVA_HOME="$JH"
fi

VERSION="${1:-}"
APP_PATH=""
DRY_RUN=0
NO_BUILD=0
BACKGROUND=0
STATUS_ONLY=0
WAIT_BG=0
# 安装器（.msi/.dmg/.deb）：**默认自动**（缺工具就明说跳过 ✓，与改动前一致 ✓）；
# `--with-installer` ⇒ **这一版必须有它**，打不出来当场失败、不许发 ✓。
# 判据与取舍写在下面"安装器：到底会不会有"那一段的注释里 ✓。
WITH_INSTALLER=0
# ⚠️ **默认是 auto**（2026-11-28 改回 ✓）。
#
# 源码仓已改为 **public** ⇒ GitHub Actions 对公开仓**免费** ✓，
# 「四个平台在各自系统上编」重新成为首选 ✓（本机只能出本机平台的那份 ✓）。
# `auto` = 先派发 CI ✓；**只有 CI 根本没能跑起来**（令牌/权限/派发失败 ✓）
# 才降级到本地 ✓。CI 真编失败**不降级** ✗（见 ci_build_and_publish ✓）。
#
# 想强制本机：`--via local` ✓；--dry-run / --app 自动走本地 ✓（各有用处 ✓）。
VIA="auto"

shift || true
while [ $# -gt 0 ]; do
    case "$1" in
        --app) APP_PATH="${2:?--app 需要路径}"; shift 2 ;;
        --dry-run) DRY_RUN=1; shift ;;
        # ⚠️ **这一版必须有安装器** ✓（2026-09-27 加 ✓，用户点名的"传参数还是检查环境" ✓）。
        #
        # 为什么值得一个**显式**开关 ✗✓：只靠环境检测的话，
        # **"要不要发安装器"就由"我这台机器装没装 WiX"替你决定** ✓ ——
        # 而这件事**在发布产物上看不出来** ✗（Release 页面照样成功 ✓，
        # `SHA-256SUMS` 照样自洽 ✓，只是少一个文件、少一行 ✓）。
        # 加了它之后：想要就明确要 ✓，要不到就**红** ✓，而不是悄悄降级 ✓。
        --with-installer) WITH_INSTALLER=1; shift ;;
        # 跳过构建打包，直接用 $OUT_DIR 里**已有**的产物 ✓（做发布闸检查/补发时用）。
        # 为什么要它：一次全量构建 = Server服务端 dist ×4 + APK + dmg（jpackage），
        # 几分钟起步 ✗ —— 而"只是想再核一遍产物"根本不需要重造它们 ✓。
        --no-build) NO_BUILD=1; shift ;;
        # ── 后台跑（用户的要求 ✓）──────────────────────────────────────────
        # "打包/发布能在后台做的就后台做，别挡着前台继续开发 ✓，但不要用 subagent ✗，
        #  是脚本自己去后台执行 ✓，出问题把错误返回 ✓。"
        #
        # 做法：**把参数原样交给自己**，用 `( … & )` 起一个脱离当前 shell 的进程 ✓
        #（macOS 没有 setsid ✗，`( … & )` 是最稳的那一手 ✓），日志写文件 ✓，
        # 结束状态写 `<log>.status` ✓ —— 于是"出问题返回错误"是**可以随时查的** ✓，
        # 而不是"后台跑着、错了没人知道" ✗。
        --background) BACKGROUND=1; shift ;;
        # 查最近一次后台跑的状态（RUNNING / OK / FAILED <rc>）
        --status) STATUS_ONLY=1; shift ;;
        # 等最近一次后台跑结束（前台阻塞，但要它的时候才要 ✓）
        --wait) WAIT_BG=1; shift ;;
        --via) VIA="${2:?--via 需要 auto|ci|local}"; shift 2 ;;
        *) echo "未知参数：$1" >&2; exit 2 ;;
    esac
done

if [ "$BACKGROUND" = 1 ]; then
    mkdir -p "$BG_DIR"
    # 去掉 --background 再把自己交给自己 ✓（子进程是前台跑法 ✓，只是整体在后台 ✓）
    # ⚠️ 不要用 `args=()` + `"${args[@]}"`：本脚本开头是 `set -u` ✓，
    # 空数组展开会报 `args[@]: unbound variable` ✗✓（第一版就这么错了 ✓）。
    # `set --` 是安全的：它把位置参数整个换掉，不涉及未定义数组 ✓。
    # ⚠️ 这台机器的 bash 是 **3.2**（macOS 自带）✗ —— 空数组展开 `"${arr[@]}"`
    # 在 `set -u` 下会直接报 unbound variable ✗✓（我前两版都栽在这儿 ✓）。
    # 改用"每个参数过一遍 printf %q 拼成字符串、再 eval"：bash 3.2 也稳 ✓。
    # 用**开头留的那份原样参数** ✓（含版本号与所有开关 ✓）——
    # 别在这里重算 ✗：走到这里 `$@` 早被循环 shift 空了 ✗✓。
    __bg_args="$__BG_ARGS_QUOTED"
    # ⚠️ **正在跑就拒绝再起一个** ✓（2026-09-23 加）：共用日志那个坑的另一半 ——
    # 两个任务叠着跑时，谁也说不清"现在这个状态"是谁的 ✓。要再起就先等它结束 ✓
    #（或者 `--status` 看一眼 ✓），别把两个混在一起 ✗。
    if [ -f "$BG_LATEST" ]; then
        __prev="$(cat "$BG_LATEST" 2>/dev/null || true)"
        __prev_st="$(cat "${__prev}.status" 2>/dev/null || echo '')"
        case "$__prev_st" in
            RUNNING*)
                echo "❌ 已经有一个后台发布在跑：${__prev_st}" >&2
                echo "   日志：${__prev}.log" >&2
                echo "   等它结束（$0 --wait）或看看状态（$0 --status）；真要多开请先等它跑完。" >&2
                exit 1
                ;;
        esac
    fi
    # 每次运行**自己的**日志与状态 ✓（不再共用 last.* ✗）
    __run="${BG_DIR}/run-$(date '+%Y%m%d-%H%M%S')"
    echo "$__run" > "$BG_LATEST"
    BG_LOG="${__run}.log"
    BG_STATUS="${__run}.status"
    printf 'RUNNING 开始于 %s\n' "$(date '+%F %T')" > "$BG_STATUS"
    echo "==> 后台发布已启动 ✓（前台可以继续干别的 ✓）"
    echo "    日志：${BG_LOG}"
    echo "    查状态：$0 --status       等它结束：$0 --wait"
    # ⚠️ 把重建出来的命令打出来（2026-09-23 加）：排查过一个很坑的现象 ——
    # 明明没给 --dry-run，后台那一发却按预演跑完了，而且照样报 OK！
    #（"没发出去"被报成成功，比失败更危险。）查这种问题第一件事就是
    # 看子进程到底收到了什么，别猜。
    echo "    实际命令：$0 ${__bg_args}"
    # ⚠️ 外面这层重定向是**必须的** ✓：子 shell 会继承当前 stdout ✗，
    # 于是调用方那条管道（`| tail` 之类）要一直等到子进程结束才返回 ✗✓ ——
    # 实测：脚本明明 0.03 秒就返回了，整条命令却被拖了 **2 分 45 秒** ✗。
    # 三个都断掉（stdout/stderr/stdin）才算真的"不阻塞" ✓。
    (
        # ⚠️ 子 shell 里先 `set +e`：不然脚本开头的 `set -e` 会在命令失败时**直接掐掉
        # 这个子 shell** ✗ → 状态文件永远停在 RUNNING ✗✓（实测踩到：进程早死了，
        # `--status` 还报"RUNNING" ✗ —— 那正是"后台跑着、错了没人知道" ✗）。
        set +e
        # `( … & )`：脱离当前 shell，父进程退出也不受影响 ✓
        # （macOS 没有 setsid ✗，这是最稳的一手 ✓；实测 nohup 单用会被上层 shell 收走 ✗）
        eval "nohup bash \"\$0\" ${__bg_args} > \"\$BG_LOG\" 2>&1"
        rc=$?
        if [ "$rc" = 0 ]; then
            printf 'OK 结束于 %s\n' "$(date '+%F %T')" > "$BG_STATUS"
        else
            printf 'FAILED rc=%s 结束于 %s\n' "$rc" "$(date '+%F %T')" > "$BG_STATUS"
        fi
    ) > /dev/null 2>&1 < /dev/null &
    exit 0
fi
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+([.-].+)?$ ]] || {
    echo "版本号要形如 0.1.0（可带 -beta.1）：$VERSION" >&2; exit 2
}

# ── `--app` 指的 APK 必须**现在**就存在 ────────────────────────────────────────
#
# 实测两次踩到：在**新的 worktree** 里跑发布（每个 worktree 有自己的
# `app/build/`，不会共享构建产物），于是 `--app` 指过去是个不存在的路径 ——
# 而检查原来在**打包之后**（十几道工序、四分钟），四分钟完全是白等的。
#
# 早失败，并且**把补救命令直接印出来** —— 报"文件不存在"谁都会写，
# 有用的是"接下来敲哪一行"。
if [ -n "$APP_PATH" ] && [ ! -f "$APP_PATH" ]; then
    echo "❌ --app 指的 APK 不存在：${APP_PATH}" >&2
    echo "" >&2
    echo "   多半是在**一个新的 worktree** 里跑 —— 每个 worktree 有自己的" >&2
    echo "   \`app/build/\`，**不会共享**构建产物，所以要各建一次。" >&2
    echo "" >&2
    echo "   先构建（约半分钟）：" >&2
    echo "     cd \"\$(git rev-parse --show-toplevel)/app\" && ./gradlew :androidApp:assembleDebug" >&2
    echo "" >&2
    echo "   然后照原样跑（默认产物路径就是下面这个）：" >&2
    echo "     scripts/release.sh ${VERSION} --dry-run \\" >&2
    echo "       --app app/androidApp/build/outputs/apk/debug/androidApp-debug.apk" >&2
    exit 2
fi

# ── 脚本自检：中文紧邻变量的坑 ──
#
# `$VAR` 后面紧跟全角字符时，shell 把多字节字符的字节当成变量名的一部分，
# 报 `VAR（: unbound variable` 然后死掉。本项目**在 publish-public.sh 和
# release.sh 里各踩过一次**，所以两个脚本都装上这个自检。
self_check() {
    local bad
    # ⚠️ 先剔掉注释行：注释里写 `${VAR}（` 是在**说明这个坑**，不是代码。
    #    第一版没剔，结果自检把解释它自己的注释当成了违规（实测踩到）。
    bad="$(sed 's/#.*$//' "$0" | perl -ne 'print "$.: $_" if /\$[A-Za-z_][A-Za-z0-9_]*(?=[^\x00-\x7F])/' 2>/dev/null | head -3 || true)"
    if [ -n "$bad" ]; then
        echo "❌ 本脚本有裸变量紧跟中文（必须写 \${VAR}）：" >&2
        printf '%s\n' "$bad" >&2
        exit 2
    fi
}

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"

self_check
PUBLIC_REPO="${AIRCONTROL_PUBLIC_REPO:-chatterzhao/aircontrol}"
PUBLIC_DIR="${AIRCONTROL_PUBLIC_DIR:-$REPO_ROOT/../aircontrolpublicrepo}"
PUBLIC_REMOTE="${AIRCONTROL_PUBLIC_REMOTE:-git@github-chatterzhao:chatterzhao/aircontrol.git}"
GITEE_REPO="${AIRCONTROL_GITEE_REPO:-zhaoquan/aircontrol}"
# Gitee 没有像 gh 那样的官方 CLI，只能走 REST API + 令牌。
# 令牌从环境变量读；没有就退回那个已有的凭据文件（会提示，不静默）。
GITEE_TOKEN="${GITEE_ACCESS_TOKEN:-}"
if [ -z "$GITEE_TOKEN" ] && [ -f "$HOME/.config/freely/credentials.env" ]; then
    GITEE_TOKEN="$(grep -m1 '^GITEE_ACCESS_TOKEN=' "$HOME/.config/freely/credentials.env" | cut -d= -f2- | tr -d '"'"'"' \r\n')"
    [ -n "$GITEE_TOKEN" ] && echo "==> 注意：Gitee 令牌取自 ~/.config/freely/credentials.env（另一个项目的凭据）"
fi
TAG="v$VERSION"
OUT_DIR="$REPO_ROOT/build/release"

cd "$REPO_ROOT"
mkdir -p "$OUT_DIR"

# **每次发版前先清空产物目录。**
#
# 实测踩到：目录里留着上一版的包，于是 SHA-256SUMS 覆盖了**两个版本共 10 个文件** ——
# 而那个文件是发给用户验证下载完整性的，混着旧版本就自相矛盾了。
# 当时的清理靠我手写的通配符 `*0.1.5[0-9]*`，它匹配不到 `0.1.49`（差一位就漏）。
#
# 所以不靠通配符猜版本号：直接清掉**这个脚本自己会产出的那几类文件**。
# 只删这几类，目录里别的东西不动。
STALE_GLOBS=( -name '*.zip' -o -name '*.apk' -o -name 'SHA-256SUMS' \
    -o -name '*.dmg' -o -name '*.deb' -o -name '*.msi' )
stale_n="$(find "$OUT_DIR" -maxdepth 1 -type f \( "${STALE_GLOBS[@]}" \) | wc -l | tr -d ' ')"
if [ "$NO_BUILD" = 1 ] && [ "$stale_n" -gt 0 ]; then
    # ⚠️ `--no-build` 的语义是"**直接用这里已有的产物**" ✓ —— 先把它们删掉就荒唐了 ✗
    #（第一版真这么干了 ✗：加上 --no-build 一跑，7 个产物当场没了 ✓）。
    echo "==> --no-build：保留产物目录里已有的 $stale_n 个文件（它们就是要发的东西 ✓）"
elif [ "$stale_n" -gt 0 ]; then
    find "$OUT_DIR" -maxdepth 1 -type f \( "${STALE_GLOBS[@]}" \) -delete
    echo "==> 清掉产物目录里上一版留下的 $stale_n 个文件（避免校验和混版本）"
fi
rm -f "$OUT_DIR/.tmux-missing"

# ---- 平台标识 ---------------------------------------------------------------

case "$(uname -s)" in
    Darwin) OS=macos ;;
    Linux)  OS=linux ;;
    MINGW*|MSYS*|CYGWIN*) OS=windows ;;
    *) echo "不支持的平台：$(uname -s)" >&2; exit 1 ;;
esac
case "$(uname -m)" in
    arm64|aarch64) ARCH=arm64 ;;
    x86_64|amd64)  ARCH=x64 ;;
    *) ARCH="$(uname -m)" ;;
esac

# 本机平台的安装器 = 哪个类型 + 哪个 slug ✓（**一处定义** ✓）。
#
# 为什么抽出来 ✗✓（2026-09-27 ✓）：这段映射原来**只写在下面打安装器那一段里** ✓，
# 于是"**这台机器会产出什么**"这件事在脚本开头**问不出来** ✗ ——
# 而发布最怕的正是"跑完才发现少了一个产物" ✓（实测：0.1.82 那次本地发布
# **只出了 zip、没有 msi** ✓，因为这台机器当时没装 WiX ✓ —— 而这件事
# 直到构建完、看 `ls` 才知道 ✗）。抽成函数之后，**开头就能先说清楚** ✓（见下面那段预检 ✓）。
local_installer_plan() {
    case "$OS" in
        macos) echo "$([ "$ARCH" = arm64 ] && echo macos-arm64 || echo macos-x64) dmg" ;;
        linux) echo "linux-x64 deb" ;;
        *)     echo "windows-x64 msi" ;;
    esac
}

# ── 安装器：到底会不会有？（**先问清楚，再干活** ✓）────────────────────────────
#
# ⚠️ **为什么不能只靠"检查环境"** ✗✓（用户这一轮问的就是这个 ✓）：
# 环境检查（有没有 jpackage / WiX / clang）**是必须的** ✓ —— 没有工具就是打不出来 ✓。
# 但**只**靠它有一个更难查的后果 ✗：**同一句命令，在 A 机器上发出去的包里多一个安装器，
# 在 B 机器上少一个** ✓ —— 而用户拿到的 Release 页面看起来都"成功" ✓，
# `SHA-256SUMS` 也自洽 ✓（少一个文件就少一行 ✓，条数照样对得上 ✓）。
# 这个项目已经为同类问题付过代价 ✓（"同一个脚本、两条路、结果不一样" ✓，
# 见上面那段注释 ✓；还有 CI 发布与本机发布分头走那次 ✓）。
# ⇒ 所以：**默认照旧（自动检测 ✓，缺工具就明说跳过 ✓）**，
#    但**多一个 `--with-installer`** ✓：明确要求"这一版必须有安装器" ✓，
#    打不出来就**当场失败、不许发** ✗ —— 把"要不要它"变成一个**显式决定** ✓，
#    而不是让"我装没装 WiX"替你做决定 ✗。
installer_plan="$(local_installer_plan)"
INSTALLER_TYPE="${installer_plan##* }"
INSTALLER_OK=1
INSTALLER_WHY=""
if [ ! -x "$JAVA_HOME/bin/jpackage" ]; then
    INSTALLER_OK=0
    INSTALLER_WHY="没有 jpackage（要 JDK 17+，并让 JAVA_HOME 指过去）"
elif [ "$OS" = "windows" ]; then
    # jpackage 自己不产 msi ✓ —— 它去调 WiX 的 candle/light ✓（实测确认过 ✓）。
    if ! command -v candle >/dev/null 2>&1 || ! command -v light >/dev/null 2>&1; then
        INSTALLER_OK=0
        INSTALLER_WHY="没有 WiX Toolset 3（candle/light）—— 不打它 jpackage 产不出 msi"
    fi
elif [ "$OS" = "macos" ] && [ "$INSTALLER_TYPE" = "dmg" ]; then
    command -v hdiutil >/dev/null 2>&1 || { INSTALLER_OK=0; INSTALLER_WHY="没有 hdiutil"; }
fi

if [ "$INSTALLER_OK" = 1 ]; then
    echo "==> 这一版会有安装器：${INSTALLER_TYPE}（自带运行时）"
else
    if [ "$WITH_INSTALLER" = 1 ]; then
        echo "❌ --with-installer：这台机器打不出 ${INSTALLER_TYPE} —— ${INSTALLER_WHY}" >&2
        case "$OS" in
            windows) echo "   Windows 上装 WiX 3 的两种办法（**不需要管理员**那种在最后 ✓）：" >&2
                     echo "     winget install WiXToolset.WiXToolset        # 要管理员（还要 NetFx3）" >&2
                     echo "     scoop install wixtoolset3                    # 用户级，实测可用 ✓" >&2 ;;
            macos)   echo "   macOS 上 dmg 靠系统自带的 hdiutil —— 正常机器都有。" >&2 ;;
        esac
        exit 1
    fi
    echo "⚠️  这一版**不会有安装器**（${INSTALLER_TYPE}）：${INSTALLER_WHY}"
    echo "   ⇒ 只有 zip / APK ✓。**要不许缺，就加 --with-installer** ✓（打不出来当场失败 ✓）。"
    case "$OS" in
        windows) echo "   想让它有：scoop install wixtoolset3（用户级、不要管理员 ✓）" ;;
    esac
fi

# ── 产物命名 ─────────────────────────────────────────────────────────────────
#
# **不在这里拼名字。** 命名（含 macOS 的最低系统版本段）和打包规则只有在
# scripts/pack-daemon.sh 里那一份实现 —— CI 和本地都调它。
#
# 以前两边各拼一套，已经跑偏了：CI 用 matrix.slug 出 `macos-arm64-…`，
# 本地从原生库读 minos 出 `macos-min11-arm64-…`，于是**文档和线上产物对不上**。
# 之所以一直没人发现，是因为 CI 从来没跑过 —— 每次发布都是本地这个脚本出的。

# ---- CI 优先：默认不在本机编，交给 GitHub Actions ----------------------------
#
# 「以后编译还是得依赖 GitHub 的编译，当额度耗尽再用本地，自动降级。」
#
# ⚠️ **降级只在「CI 根本没能跑起来」时发生，绝不在「CI 真的编失败了」时发生。**
#
# 判据是「所有 job 加起来执行过的步骤数是不是 0」：
#   - 额度耗尽 / runner 起不来：GitHub 会建出 run，但**一个步骤都不跑** → 降级
#   - 真的构建失败：一定跑过步骤（至少 checkout 和 setup-java）→ **不降级，直接失败**
#
# 后者必须硬失败：偷偷转本地编一遍发出去，等于把一个 CI 从没验证过的产物
# 推到线上，还把真正的失败原因咽掉了 —— 而「同一个脚本，两条路，结果一样」
# 是本仓库唯一的规矩。

SOURCE_REPO="${AIRCONTROL_SOURCE_REPO:-}"
if [ -z "$SOURCE_REPO" ]; then
    SOURCE_REPO="$(git -C "$REPO_ROOT" remote get-url origin 2>/dev/null \
        | sed -E 's#^(git@[^:]+:|https://[^/]+/)##; s#\.git$##' || true)"
fi

CI_REASON=""

# CI 构建并发布。成功返回 0；「CI 不可用」返回 1 并把原因写进 CI_REASON；
# 「CI 真的失败了」直接 exit 1（不返回）。
ci_build_and_publish() {
    command -v gh >/dev/null 2>&1 || { CI_REASON="没装 gh（GitHub CLI）"; return 1; }
    gh auth status >/dev/null 2>&1 || { CI_REASON="gh 没登录"; return 1; }
    [ -n "$SOURCE_REPO" ] || { CI_REASON="认不出源码仓（origin 不是 GitHub？）"; return 1; }

    # ⚠️ **先确认令牌真能看见这个仓的 Actions** ✗✓（2026-11-28 加 ✓）。
    #   不先问这一句，`gh workflow run` 只会回一句 HTTP 404 ✓ ——
    #   看起来像"workflow 名字写错了"✗，其实是令牌的仓库范围/权限不够 ✓。
    if ! gh api "/repos/${SOURCE_REPO}" >/dev/null 2>&1; then
        CI_REASON="gh 令牌看不到 ${SOURCE_REPO}（细粒度令牌要把它加进仓库范围）"
        return 1
    fi
    if ! gh api "/repos/${SOURCE_REPO}/actions/workflows" >/dev/null 2>&1; then
        CI_REASON="gh 令牌没有 ${SOURCE_REPO} 的 Actions 权限（细粒度令牌要勾 Actions: Read and write）"
        return 1
    fi

    # `gh workflow run` 不回 run id，只能记下当前最新那次、再看新冒出来的是哪个
    local prev_id run_id=""
    prev_id="$(gh run list --repo "$SOURCE_REPO" --workflow Release --limit 1 \
        --json databaseId --jq '.[0].databaseId // 0' 2>/dev/null || echo 0)"

    # ⚠️⚠️ **`run_builds=true` 不能少** ✗✓（2026-11-28 修 ✓✓）：
    #   release.yml 里 `server` / `app-android` 的 `if` 是
    #   `event == 'push' || inputs.run_builds` ✓ —— 而 `workflow_dispatch` 不算 push ✗。
    #   原来这里只传 `publish=true` ⇒ 派发出去的那次运行**一个平台都不编** ✓，
    #   `publish` 又 `needs` 那两个 job ⇒ 整条 CI 发布路**永远空跑** ✗✓。
    #   计费修好之后才看得见 ✓（以前 0 步失败把这件事盖住了 ✓）。
    if ! gh workflow run Release --repo "$SOURCE_REPO" \
            -f version="$VERSION" -f publish=true -f run_builds=true \
            >/tmp/aircontrol-ci-dispatch.log 2>&1; then
        CI_REASON="派发失败：$(awk 'NR==1' /tmp/aircontrol-ci-dispatch.log 2>/dev/null)"
        return 1
    fi

    # 等 run 出现（一般几秒）
    local i
    for i in $(seq 1 24); do
        run_id="$(gh run list --repo "$SOURCE_REPO" --workflow Release --limit 1 \
            --json databaseId --jq '.[0].databaseId // 0' 2>/dev/null || echo 0)"
        [ "$run_id" != "$prev_id" ] && [ "$run_id" != "0" ] && break
        run_id=""
        sleep 5
    done
    [ -n "$run_id" ] || { CI_REASON="派发后 2 分钟没等到 run 出现"; return 1; }

    echo "    run ${run_id}：https://github.com/${SOURCE_REPO}/actions/runs/${run_id}"

    # 等它跑完。四个平台并行 + 发布，通常十几分钟；给足 90 分钟。
    local status=""
    for i in $(seq 1 540); do
        status="$(gh api "/repos/${SOURCE_REPO}/actions/runs/${run_id}" \
            --jq '.status' 2>/dev/null || echo '')"
        [ "$status" = "completed" ] && break
        sleep 10
    done
    if [ "$status" != "completed" ]; then
        CI_REASON="等了 90 分钟还没跑完（status=${status:-未知}）"
        return 1
    fi

    local conclusion steps
    conclusion="$(gh api "/repos/${SOURCE_REPO}/actions/runs/${run_id}" \
        --jq '.conclusion // "unknown"' 2>/dev/null || echo unknown)"

    if [ "$conclusion" = "success" ]; then
        echo "==> CI 构建并发布成功 ✅"
        return 0
    fi

    steps="$(gh api "/repos/${SOURCE_REPO}/actions/runs/${run_id}/jobs" \
        --jq '[.jobs[].steps | length] | add // 0' 2>/dev/null || echo 0)"

    if [ "${steps:-0}" -eq 0 ]; then
        CI_REASON="建了 run 但一个步骤都没跑（额度耗尽 / runner 起不来），结论：$conclusion"
        return 1
    fi

    echo "" >&2
    echo "❌ CI 真的构建失败了（跑了 ${steps} 个步骤，结论：${conclusion}）。" >&2
    echo "   **不降级** —— 降级会把一个 CI 从没验证过的产物发出去，还吞掉真正的原因。" >&2
    echo "   看日志：gh run view $run_id --repo $SOURCE_REPO --log-failed" >&2
    exit 1
}

if [ "$VIA" = "local" ]; then
    echo "==> --via local：强制本机构建"
elif [ "$DRY_RUN" = 1 ]; then
    echo "==> --dry-run：只在本机构建，不碰 CI"
elif [ -n "$APP_PATH" ]; then
    echo "==> 带了 --app：走本地（CI 自己会编 APK，用不上你这份）"
else
    echo "==> 尝试交给 CI 构建（GitHub Actions）"
    if ci_build_and_publish; then
        exit 0
    fi
    if [ "$VIA" = "ci" ]; then
        echo "❌ --via ci 但 CI 不可用：$CI_REASON" >&2
        exit 1
    fi
    echo "⚠️  CI 不可用：$CI_REASON"
    echo "==> 自动降级到本机构建（四个平台都能出）"
fi

# ---- 构建 -------------------------------------------------------------------

tmux_summary() {
    local marker="$OUT_DIR/.tmux-missing"
    [ -s "$marker" ] || return 0
    echo ""
    echo "⚠️  以下包**没有捎上 tmux**：$(tr '\n' ' ' < "$marker")"
    echo "    后果：这些平台的用户装 tmux 时要自己联网下（国内对它时通时断）。"
    echo "    docs/distribution.md §2.5 承诺的是"随包发、完全不需要网络"。"
    echo "    多半是 GitHub API / 下载抽风 —— 网络好的时候重跑一次打包即可。"
    echo ""
}

if [ "$NO_BUILD" = 1 ]; then
    echo "==> --no-build：跳过构建打包，直接用 ${OUT_DIR} 里已有的产物 ✓"
    # ⚠️ **这个清单必须和上面清理用的 `STALE_GLOBS` 一致** ✗✓（2026-09-27 修 ✓）：
    #   它原来少了 `*.deb` 与 `*.msi` ✗ —— 而 Windows 自 0.1.82 起**只发 msi** ✓
    #   ⇒ `--no-build` 在这台机器上数出 **0 个** ✓ ⇒ 判自己"几乎没有产物"并 `exit 1` ✗✓
    #   （实测就是这样 ✓：产物目录里明明躺着 73.6MB 的 msi ✓）。
    #   改法：**直接复用同一个数组** ✓ —— 两处各写一份清单，迟早会再次不一致 ✗。
    have="$(find "$OUT_DIR" -maxdepth 1 -type f \( "${STALE_GLOBS[@]}" \) | wc -l | tr -d ' ')"
    if [ "${have:-0}" -lt 2 ]; then
        echo "❌ --no-build 但 ${OUT_DIR} 里几乎没有产物（找到 ${have} 个）——" >&2
        echo "   先去掉 --no-build 跑一次完整构建 ✓（或确认产物目录对不对 ✓）。" >&2
        exit 1
    fi
else
echo "==> 构建Server服务端（:daemon:installDist）"
#
# 看门狗 + trap —— 为什么必须有（真实事故，2026-09-23 查出）：
# 这个脚本当时被丢在后台跑（`release.sh … > /tmp/wa1.log 2>&1 &`），会话一死
# release.sh 被杀、gradlew 却被 launchd 收养成孤儿（PPID=1）；恰好那几个 worktree
# 随后被删，构建的 cwd 挂在**已删除的目录**上，永远退不出来 —— 实测 6 个
# GradleWrapperMain 空转 15~17 小时、单个烧掉 400+ 分钟 CPU。
# 两层防护：
#   ① 看门狗**故意脱离本脚本**（disown）：就算 release.sh 先死，它到点也会把
#      gradlew 杀掉 —— "会话没了"的场景下它是唯一还活着的清理者；
#   ② trap：release.sh 自己收到 INT/TERM/HUP 时顺手带走 gradlew，不留给孤儿。
# 超时默认 30 分钟（正常 installDist 是分钟级），要改：RELEASE_BUILD_TIMEOUT=秒数。
GRADLE_RC=0
./gradlew :daemon:installDist --console=plain &
GRADLE_PID=$!
(
    sleep "${RELEASE_BUILD_TIMEOUT:-1800}"
    kill -0 "$GRADLE_PID" 2>/dev/null || exit 0
    echo "❌ 构建超过 ${RELEASE_BUILD_TIMEOUT:-1800}s 未完成 —— 杀掉 gradlew（pid ${GRADLE_PID}），不留孤儿。" >&2
    pkill -TERM -P "$GRADLE_PID" 2>/dev/null || true
    kill -TERM "$GRADLE_PID" 2>/dev/null || true
    sleep 10
    kill -KILL "$GRADLE_PID" 2>/dev/null || true
) &
WATCHDOG_PID=$!
disown "$WATCHDOG_PID" 2>/dev/null || true
trap 'kill "$GRADLE_PID" "$WATCHDOG_PID" 2>/dev/null || true' EXIT
trap 'kill "$GRADLE_PID" "$WATCHDOG_PID" 2>/dev/null || true; exit 130' INT
trap 'kill "$GRADLE_PID" "$WATCHDOG_PID" 2>/dev/null || true; exit 143' TERM HUP
wait "$GRADLE_PID" || GRADLE_RC=$?
# ⚠️⚠️ **这个脚本不跑测试** ✓✓（2026-09-25 实测确认 ✓）—— 它只跑安全闸（"会不会泄露" ✓），
#    不跑"功能对不对" ✗。而 `check-all.sh` **默认也只跑 4 个 daemon 测试类** ✗（全量要 --full ✓）。
#    → 结果就是：**一个失败的测试可以一路发到线上** ✗（2026-09-25 真的撞到过一条稳定失败的用例 ✓）。
#    所以发版前自己先做三件事（详见 docs/distribution.md §5.5.1 ✓）：
#      ① 清干净端口：本机别留着占 8080 / 18099 的Server服务端（残留会让 E2E 红得莫名其妙 ✓）
#      ② scripts/check-all.sh --full —— **必须全绿**才继续 ✓
#      ③ 画面类用例若红，先看清是不是"这台机器抓不到屏" ✓（那是环境，不是产品 ✓）
echo "⚠️  发版前提醒：本脚本不跑测试 —— 请确认已跑过 scripts/check-all.sh --full 且全绿（见 docs/distribution.md §5.5.1）" >&2

phase "构建Server服务端（Gradle installDist）"
kill "$WATCHDOG_PID" 2>/dev/null || true
if [ "$GRADLE_RC" -ne 0 ]; then
    echo "❌ 构建失败（退出码 ${GRADLE_RC}）" >&2
    exit "$GRADLE_RC"
fi

DIST="$REPO_ROOT/daemon/build/install/daemon"
[ -d "$DIST" ] || { echo "构建产物不存在：$DIST" >&2; exit 1; }

# ---- 打包：一次构建，四个平台各打一个包 --------------------------------------
#
# 命名（含 macOS 的 minos 段）和打包规则**只有在 scripts/pack-daemon.sh 里那一份实现**，
# CI 走的是同一个脚本，所以两条路产出的文件名和内容必然一致。
# 这里只负责决定「这台机器该打哪几个平台」。
#
# 为什么一台机器能打出别的平台的包：
#   Server服务端是**纯 JVM**——同一份 jar 在 macOS / Linux / Windows 上都能跑
#   （差别只在启动脚本，而 Gradle 的 `bin/daemon` 和 `bin/daemon.bat` 两个都生成了）。
#   唯一分架构的是 macOS 的采集 shim，而 pack-daemon.sh 会**按目标架构重新编**它：
#   Apple Silicon 上交叉编 x86_64 实测可行，所以 Intel 包本地也出得来，
#   不需要第二台机器 —— 这一点很重要，因为 CI 上那台 Intel runner 已经没了（见下）。
#
# 这修的是实测踩到的问题：以前在 macOS 上发版**只产 macOS 包**，
# Linux 用户拿不到东西 ✗ —— 而代码本来就是同一份。

# 有包没捎上 tmux 的话，在**最后**再说一次（见 pack-daemon.sh 里那段注释）



echo "==> 打包"

PACK="$REPO_ROOT/scripts/pack-daemon.sh"

# macOS 两个架构都出。
#
# ⚠️ CI 上 Intel 包只能靠 `macos-15-intel` 那台标准 runner —— `macos-13`
#    已于 2025-12-04 被 GitHub 下线（实测表现：job 排 15 分钟也起不来）。
#    本地这条路不依赖任何额外机器，是交叉编出来的。
if [ "$OS" = "macos" ]; then
    rm -f "$OUT_DIR/.tmux-missing"

bash "$PACK" macos-arm64 "$VERSION" "$DIST" "$OUT_DIR"
    # ⚠️ **暂时不打 macOS Intel 的包** ✗（2026-09-24 用户定的 ✓："ci 不付款，那暂时打不了 intel 就不打它" ✓）。
    # 为什么不打：jpackage / 运行时都不能跨架构 ✗ —— 本机是 arm64 ✓，打不出 x64 的自带运行时 ✓；
    # 唯一的正道是让 **Intel 的 CI runner**（`macos-13` ✓）去原生打 ✓，而 CI 现在**卡在计费** ✗
    #（GitHub 原话：recent account payments have failed or your spending limit needs to be increased ✓）。
    # 所以：先只发 Apple Silicon ✓；`publish-public.sh` 那边的 `macosIntel` 字段是**条件生成**的 ✓
    #（没有 Intel 产物就不写 ✓，还有防回归守卫 ✓），不用动 ✓。
    # ⚠️ **已有的 Intel 用户可以继续用** ✓，只是暂时拿不到新版本 ✓ —— 这一点要写进 CHANGELOG ✓。
    # 恢复办法 ✓：计费修好之后，把下面这行取消注释 ✓ + 把 CI 里 `macos-13` 那条也打开 ✓。
    # bash "$PACK" macos-x64   "$VERSION" "$DIST" "$OUT_DIR"
fi

# ⚠️⚠️ **Windows 上不打 macOS / Linux 的包** ✗✓（2026-09-26 用户定 ✓）：
# Server服务端本身是纯 JVM ✓（同一份 jar 哪儿都能跑 ✓），但**包**不是：
#   · linux 包要捎上 `tmux-*-linux-x86_64.tar.gz` ✓（得从 GitHub 拉 ✓）；
#   · macOS 包要用 **clang + macOS SDK** 现场编采集 shim ✓（`pack-daemon.sh` 里就有那道闸 ✓：
#     `打 macOS 包必须在 macOS 上` ✓）。
# 在 Windows 上做这些：要么下一堆用不上的二进制 ✗、要么当场失败 ✗ —— 都是噪音 ✓。
# 规矩：**各平台只在本机打自己那一份** ✓，别的平台交给 CI 的 matrix ✓（它本来就是干这个的 ✓）。
# macOS / Linux 上**照旧三个 zip 都打** ✓（那条路是刻意的 ✓：以前在 macOS 上发版只产 macOS 包 ✗，
# Linux 用户拿不到东西 ✗ —— 见上面那段注释 ✓，别顺手给"统一"掉 ✗）。
#
# ⚠️⚠️ **Windows 不再打 zip 了** ✗✓（2026-09-27 用户定 ✓："windows不再打 zip 包了吧，直接打 msi"✓）：
#   理由（三条都是实测过的 ✓）：
#     ① **zip 那条路上用户还得自己装 JDK 17** ✓ —— 而我们要发的是一个**能双击装上的软件** ✓
#        （`docs/distribution.md` 里那句"Windows 10+"下面，现在写的是 msi ✓）；
#     ② 同一个东西发两种形态 ⇒ **用户不知道该下哪个** ✗（实测这次我就在两个目录里各留了一份 ✓）；
#     ③ msi 里**自带运行时 + psmux** ✓，zip 能给的东西它一样不少 ✓（见 `pack-daemon-jpackage.sh` ✓）。
#   ⇒ `windows-x64` 这个 slug **只喂给下面打安装器那一步** ✓（那步会按需请 `pack-daemon.sh`
#     现捎一份 vendor ✓，所以**不需要先有一个 zip** ✓ —— 这一条是这次改动的关键 ✓，
#     否则装出来的包会静默地少掉 psmux ✗）。
#   ⚠️ `pack-daemon.sh windows-x64` **本身还能用** ✓（CI 与调试仍会调它 ✓）——
#     只是**发布路径不再产这个 zip** ✓。
if [ "$OS" = "windows" ]; then
    ac_skip "macOS / Linux 的 zip（Windows 本机不打别的平台 ✓ —— 那两条路要 clang 编 shim / 拉 linux 的 tmux ✓）"
    echo "   别的平台交给 CI 的 matrix ✓（.github/workflows/release.yml ✓）—— 它本来就是干这个的 ✓"
    echo "   Windows 本机：**只出 msi**（不再出 zip ✓）—— 见下面那步 ✓"
else
    if [ "$OS" = "macos" ]; then
        # ⚠️ pack-daemon 现在会拒绝跨平台（各平台只在本机打自己那份 ✓）。
        # 所以 macOS 本机发布只出 macOS 的 zip + 本机安装器；Linux/Windows 交给 CI matrix。
        ac_skip "Linux / Windows 的 zip（本机是 macOS，pack-daemon 禁止跨平台打包）"
        echo "   别的平台交给 CI 的 matrix（.github/workflows/release.yml）"
    else
        bash "$PACK" linux-x64   "$VERSION" "$DIST" "$OUT_DIR"
        bash "$PACK" windows-x64 "$VERSION" "$DIST" "$OUT_DIR"
    fi
fi

# ── 安装器（自带运行时）────────────────────────────────────────────────────
#
# ⚠️ **本地只出本机平台那一份**：jpackage **不能交叉编** —— 它要拿本机的运行时
#    镜像去打包。四平台各出一份只有 CI 的 matrix 做得到。
#    所以本地发布时安装器**只有本机那一个**，这是真实限制，不是漏了。
#
# 之前本地这条路**完全不产安装器**，而 CI 那条产 —— 于是"同一个脚本、两条路、
# 结果一样"这条规矩在安装器上不成立（实测：0.1.53 那版发出去就没有 dmg/deb/msi）。
#
# 它自己会从刚打好的 zip 里找 vendor，所以必须放在上面几行**之后**。
if [ -x "$JAVA_HOME/bin/jpackage" ]; then
    read -r LOCAL_SLUG LOCAL_TYPE <<EOF
$(local_installer_plan)
EOF
    echo "==> 打包安装器（自带运行时；本机平台 $LOCAL_SLUG / ${LOCAL_TYPE}）"
    # 失败**不中止发布**：安装器是"多一种装法"，zip 与 APK 才是主产物。
    # ⚠️ 但 `--with-installer` 时下面有另一条路（见那段注释 ✓）。
    if ! bash "$REPO_ROOT/scripts/pack-daemon-jpackage.sh" "$VERSION" \
            --out "$OUT_DIR" --type "$LOCAL_TYPE" --slug "$LOCAL_SLUG"; then
        if [ "$WITH_INSTALLER" = 1 ]; then
            echo "❌ --with-installer：安装器（${LOCAL_TYPE}）没打出来 —— 这一版**不该发**。" >&2
            echo "   要么把它修好，要么去掉 --with-installer 并接受『这一版没有安装器』。" >&2
            exit 1
        fi
        echo "⚠️  安装器没打出来 —— **不影响 zip 与 APK**，它们的发布照常。"
    fi
else
    if [ "$WITH_INSTALLER" = 1 ]; then
        echo "❌ --with-installer：本机没有 jpackage（JDK 17+ 才有）—— 打不出安装器。" >&2
        echo "   装一个 JDK 17+ 并把 JAVA_HOME 指过去，或去掉 --with-installer。" >&2
        exit 1
    fi
    echo "⚠️  没有 jpackage（JDK 17+ 才有）—— 跳过安装器；zip 与 APK 照常。"
fi

# ── 版本一致性闸 ────────────────────────────────────────────────────────────
#
# ## 为什么必须有（真实事故）
#
# 实测发现发布的 APK **文件名和内容整体错位一位**：
#
#     aircontrol-app-0.1.11.apk  里面 versionName 是 0.1.10
#     aircontrol-app-0.1.10.apk  里面 versionName 是 0.1.9
#     aircontrol-app-0.1.9.apk   里面 versionName 是 0.1.8
#
# 原因是：改了 `AirMessage.kt` 里的版本号，但**中间没重新构建 APK**，
# 而 release.sh 只是把旧包**改个名复制**过去——它从不看包里到底是什么。
#
# 用户的症状：App 说"有 0.1.10"，下载装上却是 0.1.9。
# 这比"没更新"更糟——**它让人以为更新成功了**。
#
# ## 怎么读版本
#
# 优先用 aapt2（最权威，读的是 AndroidManifest 的 versionName）。
# 没有 SDK 时退回读 classes.dex 里的字符串常量——`CLIENT_VERSION` 是编译期常量，
# 一定会进 dex 的字符串池。两条都拿不到就**中止**：
# 一个读不出自己版本的产物，本来就不该发出去。
apk_version() {
    local apk="$1" v=""
    local aapt
    for cand in "${ANDROID_HOME:-}/build-tools"/*/aapt2 "${ANDROID_HOME:-}/build-tools"/*/aapt; do
        [ -x "$cand" ] && aapt="$cand" && break
    done
    if [ -n "$aapt" ]; then
        case "$aapt" in
            *aapt2) v="$("$aapt" dump badging "$apk" 2>/dev/null | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -1)" ;;
            *)      v="$("$aapt" dump badging "$apk" 2>/dev/null | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -1)" ;;
        esac
    fi
    if [ -z "$v" ]; then
        # 退回 dex 字符串池：形如 0.1.11 的常量
        v="$(unzip -p "$apk" 'classes*.dex' 2>/dev/null | strings 2>/dev/null \
             | grep -oE '^0\.[0-9]+\.[0-9]+$' | head -1)"
    fi
    printf '%s' "$v"
}

# 读 APK 的 minSdk（同 apk_version：优先 aapt2，退回 dex —— 不过 minSdk 只在
# AndroidManifest 里，dex 读不到，所以没有 aapt2 时**直接报错**，不猜）
apk_min_sdk() {
    local apk="$1" v=""
    local aapt
      # ⚠️ **ANDROID_HOME 没设时要说出真正的原因** ✓✓（2026-09-25 修）。
      #
      # 实测踩到 ✓：我只设了 JAVA_HOME 就跑发布 ✓ → 这里找不到 aapt2 ✓ → 返回空 ✓ →
      # 上层报的是"读不出 APK 的最低 Android 版本" ✗ —— 听起来像 **APK 有问题** ✓，
      # 而其实 APK 好好的 ✓，问题在**环境变量**上 ✓
      #（同一个 APK，设上 ANDROID_HOME 立刻就过了 ✓）。
      # 这正是本项目最忌讳的那类反馈 ✓：**报错指向了错误的嫌疑人** ✗。
      if [ -z "${ANDROID_HOME:-}" ]; then
          echo "❌ 没设 ANDROID_HOME，找不到 aapt2 去读 minSdk —— **APK 本身没问题** ✓。" >&2
          echo "   设上再跑： export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools" >&2
          return 2
      fi
    for cand in "${ANDROID_HOME:-}/build-tools"/*/aapt2 "${ANDROID_HOME:-}/build-tools"/*/aapt; do
        [ -x "$cand" ] && aapt="$cand" && break
    done
    [ -n "$aapt" ] || return 0
    v="$("$aapt" dump badging "$apk" 2>/dev/null | sed -n "s/.*sdkVersion:'\([0-9]*\)'.*/\1/p" | head -1)"
    printf '%s' "$v"
}

if [ -n "$APP_PATH" ]; then
    [ -f "$APP_PATH" ] || { echo "APK 不存在：$APP_PATH" >&2; exit 1; }
    APK_VER="$(apk_version "$APP_PATH")"
    if [ -z "$APK_VER" ]; then
        echo "❌ 读不出 APK 的版本号：$APP_PATH" >&2
        echo "   读不出自己版本的产物不该发出去（装个 Android SDK 的 build-tools 再试）。" >&2
        exit 1
    fi
    if [ "$APK_VER" != "$VERSION" ]; then
        cat >&2 <<EOF

❌ 版本不一致，已中止发布。

   APK 里的版本：$APK_VER
   要发布的版本：$VERSION

   说明这个 APK 是**改版本号之前**构建的（实测踩过：发出去的包名和内容
   整体错位一位，用户看到"有 0.1.10"、装上却是 0.1.9）。

   先重新构建再发布：
       cd app && ./gradlew :androidApp:assembleDebug
       scripts/release.sh $VERSION --app app/androidApp/build/outputs/apk/debug/androidApp-debug.apk

EOF
        exit 1
    fi
    # Android 最低版本从 **APK 自己**读 minSdk，不靠人记（minSdk 24 → Android 7.0）
    MIN_SDK="$(apk_min_sdk "$APP_PATH")"
    ANDROID_MIN=""
    case "$MIN_SDK" in
        21) ANDROID_MIN="5" ;; 22) ANDROID_MIN="5.1" ;; 23) ANDROID_MIN="6" ;;
        24) ANDROID_MIN="7" ;; 25) ANDROID_MIN="7.1" ;; 26) ANDROID_MIN="8" ;;
        27) ANDROID_MIN="8.1" ;; 28) ANDROID_MIN="9" ;; 29) ANDROID_MIN="10" ;;
        30) ANDROID_MIN="11" ;; 31) ANDROID_MIN="12" ;; 32) ANDROID_MIN="12L" ;;
        33) ANDROID_MIN="13" ;; 34) ANDROID_MIN="14" ;; 35) ANDROID_MIN="15" ;;
        *)  ANDROID_MIN="" ;;
    esac
    if [ -z "$ANDROID_MIN" ]; then
        cat >&2 <<'EOF'

❌ 读不出 APK 的最低 Android 版本（minSdk），已中止发布。

   文件名要回答「哪个系统 + 最低哪个版本」——用户是对着文件名挑包的，
   写不出最低版本的名字等于没写（实测踩到：macOS 包声明 minos 26.0
   而文件名完全看不出来，用户在旧系统上装完跑不起来）。

   装 Android SDK 的 build-tools（aapt2 在 $ANDROID_HOME/build-tools/*/aapt2）
   再重试。

EOF
        exit 1
    fi
    # 同上：不用 `+`（Gitee 会把它变成空格）
    APK_NAME="AirControl-Client-Android-v${VERSION}.apk"   # 2026-09-29 新命名规范 ✓
    cp "$APP_PATH" "$OUT_DIR/$APK_NAME"
    echo "    已带上 APK：${APK_NAME}（内含版本 $APK_VER / minSdk $MIN_SDK ✅）"
fi

# ---- 校验和 -----------------------------------------------------------------

echo "==> 生成 SHA-256"
# 用 sha256sum 兼容格式（`shasum -a 256 -c SHA-256SUMS` 能直接校验）
#
# ⚠️ **只对实际存在的产物算。**
#
# 原来写的是 `shasum -a 256 ./*.zip ./*.apk`。没有 APK 时 `./*.apk` **不展开**，
# 字面量被原样喂给 shasum → 报 "No such file or directory" → 退出码 1 →
# 配上 `set -e` 就是**脚本静默死掉**：停在"生成 SHA-256"后面一个字都不说，
# 而 stderr 还被 `2>/dev/null` 吞了（实测：`--dry-run` 不带 `--app` 时必现）。
#
# 现在把存在的文件收进数组、逐个数，并且**条数对不上就报错** ——
# 一个产物没有校验和，侧载安装的用户就没法验证自己下到的东西没被掉包，
# 而 `docs/security.md` 是把校验和当作前提的。
CHECK_LIST="$(mktemp)"
find "$OUT_DIR" -maxdepth 1 -type f \
    \( -name '*.zip' -o -name '*.apk' -o -name '*.dmg' -o -name '*.deb' -o -name '*.msi' \) \
    -print > "$CHECK_LIST"
EXPECTED_N="$(wc -l < "$CHECK_LIST" | tr -d ' ')"
[ "$EXPECTED_N" -gt 0 ] || { echo "❌ 没有可算校验和的产物（$OUT_DIR 里没有 zip/apk）" >&2; rm -f "$CHECK_LIST"; exit 1; }

rm -f "$OUT_DIR/SHA-256SUMS"
while IFS= read -r f; do
    [ -n "$f" ] || continue
    if command -v sha256sum >/dev/null 2>&1; then
        ( cd "$OUT_DIR" && sha256sum "./$(basename "$f")" )
    else
        ( cd "$OUT_DIR" && shasum -a 256 "./$(basename "$f")" )
    fi
done < "$CHECK_LIST" > "$OUT_DIR/SHA-256SUMS"
rm -f "$CHECK_LIST"

GOT_N="$(wc -l < "$OUT_DIR/SHA-256SUMS" | tr -d ' ')"
if [ "$EXPECTED_N" != "$GOT_N" ]; then
    echo "❌ 校验和条数对不上：产物 $EXPECTED_N 个，只写出 $GOT_N 条" >&2
    echo "   这绝不能发出去 —— 缺校验和的产物，用户无法验证没被掉包。" >&2
    exit 1
fi
sed 's/^/    /' "$OUT_DIR/SHA-256SUMS"

if [ "$DRY_RUN" = 1 ]; then
    echo
    echo "==> --dry-run：产物在 ${OUT_DIR}，未推送"
    ls -la "$OUT_DIR"
    # 放在**最后**：中间的警告会被几百行构建输出和上面的 ls 淹掉
    # ⚠️⚠️ **这里必须 `exit 0`** ✓✓（2026-09-23 补）：原来**只打印不退出** ✗ ——
    # 于是 `--dry-run` 会**一路走到真发布** ✗✗：嘴里说着"未推送" ✓，手上把版本推出去了 ✓。
    # 实测后果：我 kòng 了几轮都以为"预演没发、真发布发了" ✗，其实是**反的** ✓ ——
    # 0.1.63 就是被一次 `--dry-run` 发出去的 ✓（所以后来真发布才看到"Release 已存在" ✗）。
    # **一个会发布的"预演"，比没有预演更危险** ✗：它会让人对发布状态产生错误的确信 ✓。
    exit 0
fi

    tmux_summary
phase "打包（四个平台 + dmg）"

    # ── 发布闸也要跑 ────────────────────────────────────────────────────────
    #
    # `--dry-run` 原来只验"**构建出来了**"，不验"**发得出去**" —— 于是
    # "预演通过"之后，真发版才发现问题。**实测两次**：
    #   ① UI 文案里的 markdown 星号（界面会原样显示 `**`）
    #   ② dmg 撞上 IP 规则误报（jpackage 元数据里的 JDK 版本号）
    # 两次都让发布**中途被拦下**，而这两件事在那个"通过"的预演里根本看不见。
    #
    # `publish-public.sh --dry-run` **不推任何东西**，只跑那些检查
    #（文档、UI 文案、敏感数据、校验和、IP 规则）—— 所以在这里跑它是安全的。
    # **闸不过就让预演失败** —— 否则"预演通过"这四个字没有意义。
    echo
    echo "==> 在真实产物上跑发布闸（不推送）"
    phase "打包结束（准备进闸）"
    # ⚠️⚠️ **Windows 上不许碰公开仓** ✗✓（2026-10-03 加 ✓，用户点名的判断 ✓）
#
# 用户原话的意思 ✓：「目前的设计，**Windows 打包只是本机测试，不会发布到公开仓** ✓，
# 你看脚本是不是写个判断 ✓。」
#
# ## 为什么必须加 ✗✓（两个理由，第二个是真风险 ✓）
#
#   ① 现在每次打 Windows 包，都会走到 `publish-public.sh` 里那步
#      「**同步用户文档到公开仓**」✗ —— 它要访问 `github-chatterzhao` 那个 SSH 别名 ✓，
#      这台机器上没配 ⇒ **每次都撞一句 `Could not resolve hostname` 然后 exit 1** ✓
#      ⇒ 看起来像"打包失败"✗，其实包早就打好了 ✓（我这几轮就被它误导过 ✓）。
#   ② 更糟的是**方向** ✗✓：`--dry-run` 只管"不推 release"✓，**那步文档同步照样做** ✓
#      ⇒ **万一哪天别名配好了，一个"只用于本机测试"的 Windows 包，
#      就会把公开仓的文档同步掉** ✗✓。这不是"报个错"级别，是**发错东西** ✓。
#
# ## 判据：**这台机器是不是 Windows** ✓（自己判断 ✓，不问人 ✗）
#
# 用 `uname -s` 认 ✓（MSYS/MINGW/CYGWIN 都是 Windows 上的 Git Bash ✓）。
# 是 Windows ⇒ 加 **`--no-docs`** ✓（跳过那步碰网络的同步 ✓），并**大声说清楚**为什么 ✓。
# ⚠️ 别的系统**一个字不改** ✗（macOS/Linux 那条线上，发布仍然是完整流程 ✓）。
_WIN_HOST=0
case "$(uname -s 2>/dev/null || echo unknown)" in MINGW*|MSYS*|CYGWIN*) _WIN_HOST=1 ;; esac
_PUB_EXTRA=()
if [ "$_WIN_HOST" = 1 ]; then
    echo "==> **本机是 Windows** ⇒ 包**只用于本机测试** ✓（按设计**不发公开仓** ✗）"
    echo "    ⇒ 给发布预演加 --no-docs ✓：跳过"同步用户文档到公开仓"那一步 ✓"
    echo "    （否则它会去连 github-chatterzhao，连不上就 exit 1 ✓，把"打包成功"盖成"失败" ✗。）"
    _PUB_EXTRA=(--no-docs)
fi
if ! "$REPO_ROOT/scripts/publish-public.sh" "$VERSION" --dir "$OUT_DIR" --dry-run "${_PUB_EXTRA[@]+"${_PUB_EXTRA[@]}"}"; then
        echo "" >&2
        echo "❌ 发布闸没过 —— 这一版**发不出去**（产物在 ${OUT_DIR}，但先别发）。" >&2
        exit 1
    fi
    echo
    phase "发布闸扫描 + 文档同步"
    # ⚠️⚠️ **这一句必须包在 `--dry-run` 里** ✗✓（2026-09-24 修，代价一整版发不出去）：
    # 它原来是**无条件**的（而且缩进跑到了第 0 列 ✓，是一次改坏的编辑留下的 ✓）——
    # 而这一段**预演和真发布都会走到** ✓ → 于是**每次真发布都在跑完闸之后直接 `exit 0`** ✗✓，
    # 还打印"✅ 预演完整通过" ✓ —— **看着成功、其实什么都没推** ✗✗。
    # 实测：`release.sh 0.1.68`（前台、后台各一次）退出码都是 0 ✓，
    # 而 `gh release view v0.1.68` 说 "release not found" ✗、`latest.json` 还停在 0.1.67 ✗。
    # 这正是本脚本注释里反复警告的那种坏情况：**"没发出去"被报成成功，比失败更危险** ✓。
    if [ "$DRY_RUN" = 1 ]; then
        echo "✅ 预演完整通过：构建 ✓ + 发布闸 ✓（产物在 ${OUT_DIR}，未推送）"
        exit 0
    fi
fi

# ---- 发布到公开仓 -----------------------------------------------------------
#
# 真要推送之前再说一次（dry-run 那条路已经说过了）
tmux_summary

# ⚠️⚠️ **预演在这里一刀切断** ✓✓（2026-09-23 修）：原来 `--dry-run` 的判断散在**构建段里面**
# 两处 ✗ —— 而 `--no-build` 会把整个构建段跳过 ✗✓，于是 `--no-build --dry-run` **一次都不检查**
# ✓，直接一路走到真发布 ✗✗：**嘴里说"未推送"、手上把版本推出去了** ✓。
# 实测代价：我连着几轮把"预演"和"真发布"搞反了 ✓（0.1.63 就是被一次 `--dry-run` 发出去的 ✓）。
# 现在**只有这一处**判断 ✓，就挡在发布调用前面 ✓ —— 谁也绕不过去 ✓。
if [ "$DRY_RUN" = 1 ]; then
    echo
    echo "==> --dry-run：产物在 ${OUT_DIR}，未推送 ✓（发布调用就在下一行，被这一处挡住 ✓）"
    exit 0
fi

# 发布的实现**只有一份**，在 scripts/publish-public.sh 里。
# 本地和 GitHub Actions 都调它——「同一个脚本，两条路，结果一样」。
# 早先本地一套、CI 一套，那正是"每次结果不一样"的根源。

"$REPO_ROOT/scripts/publish-public.sh" "$VERSION" --dir "$OUT_DIR"

# ── ★★ App Store 那一段 ✗✓（2026-10-02 加 ✓✓）
#
# ## 为什么必须接在这儿 ✗
#
# 本脚本原来**提到 App Store 的次数是 0** ✗ —— 于是"商店那一段"全靠人记着 ✓，
# 而 2026-10-02 就漏了 ✓：
# ```
#   仓库发到 0.2.6  ÷  商店还是 0.2.5  ÷  macOS 的包甚至标着 1.0
#   ⇒ 用户是【看着商店页面】问出来的：「怎么两个都还是 0.2.5？」✓✓
# ```
# ⇒ 按本仓的规矩「**每条规矩都要有守卫**」✓：「商店要跟着仓库走」也得有个东西管 ✓。
#
# ## ⚠️ 但它**不判死** ✗✓（这一点很要紧 ✓）
#
# Apple 有条硬约束（2026-10-02 实测 ✓）：
# ```
#   You cannot create a new version of the App in the current state.
#   Version 0.2.5 is WAITING_FOR_REVIEW
# ```
# ⇒ **队列非空时，商店那一段【本来就做不了】** ✓ —— 那是**排队**，不是失败 ✓。
# ⇒ 所以这里**接住它的退出码、只把结论打出来** ✓，**不让整条发布链失败** ✗✓
#   （一条永远红的闸 = 大家学会忽略它 ✗ ⇒ 比没有还糟 ✓）。
#
# ⚠️ 想只看商店状态、不动任何东西：`bash scripts/publish-appstore.sh --status` ✓
if [ -x "$REPO_ROOT/scripts/publish-appstore.sh" ]; then
    echo
    if "$REPO_ROOT/scripts/publish-appstore.sh"; then
        :
    else
        echo "⚠️  App Store 那一段有 ❌（见上）—— **本地那部分已经发完了** ✓，" >&2
        echo "    商店这段可以稍后单独补：bash scripts/publish-appstore.sh ✓" >&2
    fi
fi

# ── 清理构建产物 ──────────────────────────────────────────────────
# 发布完成后，build/ 目录不再需要。清理掉释放空间。
echo "==> 清理构建产物"
./gradlew clean --console=plain 2>/dev/null || true

exit $?

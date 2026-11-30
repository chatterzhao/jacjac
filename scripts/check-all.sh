#!/usr/bin/env bash
#
# 一条命令跑完本项目**所有能自动跑的守卫**。
#
# 为什么需要它：goal 要求"每次循环都要验"，但散着好几处 ——
# 谁会记得每次都手动跑？串起来才有落脚点。
#
# 分两档：
#   默认     快档：静态守卫 + 协议/规则的定向测试（每次改完都跑）
#   --full   连完整测试套件一起（daemon 全量 + app 全量），慢，合并前/发版前跑
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2
FULL=0
[ "${1:-}" = "--full" ] && FULL=1

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"

# ⚠️⚠️ **上面那两个默认值是 macOS 的** ✗✓（2026-09-26 真机实测 ✓）：
# Windows（Git Bash）上 `JAVA_HOME` 常常压根没设 ✓ → 于是它被指到
# `/opt/homebrew/opt/openjdk@17/...`（一个不存在的目录 ✓）→ 后面**每一个 gradle 步骤都失败** ✗，
# 而那看起来像"检查不过" ✓ —— 其实一个用例都没跑 ✓（那天的三项"❌"就是这么来的 ✓）。
#
# 修法：**只在没设的时候**从 PATH 上的 `java` 反推 ✓ ——
# 两个平台都成立 ✓，macOS 上（本来就设了 JAVA_HOME，或者压根没 java）行为不变 ✓。
if [ -z "${JAVA_HOME:-}" ] && command -v java >/dev/null 2>&1; then
    JAVA_HOME="$(java -XshowSettings:properties -version 2>&1 \
        | awk -F'= *' '/^ *java\.home *=/{print $2; exit}')"
    [ -n "$JAVA_HOME" ] && export JAVA_HOME
fi

# ⚠️⚠️⚠️ **反推出来的 JDK 也得"能用"** ✗✓（2026-10-02 加 ✓，真机逮到 ✓）。
#
#   上面那段（2026-09-26 ✓）修好的是"JAVA_HOME **没设**"✓ —— 但**没管它指到哪台 JDK** ✗。
#   本机 PATH 上的 `java` 是 scoop 的 **JDK 27** ✗ ⇒ gradle 起得来 ✓、而
#   **Kotlin 编译器在读「JVM 版本号」时炸** ✗✓：
#   ```
#   * What went wrong:
#   27
#   * Exception is:
#   java.lang.IllegalArgumentException: 27
#       at org.jetbrains.kotlin.com.intellij.util.lang.JavaVersion.parse(JavaVersion.java:305)
#   ```
#   ⇒ 终端上只剩一句**没法读的 `27`** ✗，三项 gradle 步骤（daemon / client / app ✓）2 秒全红 ✓，
#     而它看起来像"用例挂了"✗ —— 其实**一个用例都没跑** ✓（和上面那段当年踩的坑一模一样 ✓）。
#   ⚠️ 它还会**只在某些入口**发作 ✗：我自己 shell 里一直设着 `JAVA_HOME=D:\jdk17` ✓ 所以全绿 ✓，
#     而 `pre-push` 钩子里没设（或被设成 27 ✓）⇒ 同一提交、同一棵树，**钩子里 4 项红、手跑全绿** ✗✓
#     （查了十来轮才落到这一句上 ✓）。
#   ⇒ 把它变成一句**能读的话** ✓：Kotlin 认不出的版本就别往下跑 ✗，直接说清"换一台 17/21" ✓。
_jdk_spec="$("${JAVA_HOME}/bin/java" -XshowSettings:properties -version 2>&1 \
    | awk -F'= *' '/^ *java\.specification\.version *=/{print $2; exit}')"
case "${_jdk_spec:-}" in
    1.[0-9]*|[0-9]|1[0-9]|2[0-4]) : ;;   # Kotlin 编译器认得的范围 ✓（8 / 11 / 17 / 21 …）
    *)
        echo "❌ JAVA_HOME 那台 JDK 的版本是「${_jdk_spec:-读不到}」：${JAVA_HOME}" >&2
        echo "   Kotlin 编译器读不了它 ✗ ⇒ gradle 只会报一句 '* What went wrong: <版本号>'（极难查 ✓）。" >&2
        echo "   ⇒ 换一台 17（或 21）再来：export JAVA_HOME=<那台的路径> ✓" >&2
        exit 1
        ;;
esac
if [ -z "${ANDROID_HOME:-}" ] || [ ! -d "${ANDROID_HOME:-/nonexistent}" ]; then
    # 同理：SDK 位置也按"真的存在"来挑 ✓（Windows 上常见的是 D:\Android\sdk ✓）
    for cand in "$HOME/Android/Sdk" /d/Android/sdk "${ANDROID_SDK_ROOT:-}"; do
        [ -n "$cand" ] && [ -d "$cand" ] && { export ANDROID_HOME="$cand"; break; }
    done
fi
echo "[check-all] JAVA_HOME=${JAVA_HOME:-（未设）}  ANDROID_HOME=${ANDROID_HOME:-（未设）}"

# ⚠️ **Windows（Git Bash / MSYS）上 Python 的 stdout 默认是 GBK** ✗✓（2026-09-26 实测 ✓）：
# 下面几个守卫的 python 段会 `print("✅ …")` → 直接抛
# `UnicodeEncodeError: 'gbk' codec can't encode character '\u2705'` ✓，
# **守卫自己崩了**，看起来像"检查失败" ✗（其实一个检查都没跑 ✓）。
# 钉成 UTF-8 即可 ✓ —— 这一行不影响 macOS / Linux（那边本来就是 UTF-8 ✓）。
export PYTHONIOENCODING="${PYTHONIOENCODING:-utf-8}"

pass=(); fail=()

step() {   # step <名字> <命令…>
    local name="$1"; shift
    printf '\n──── %s ────\n' "$name"
    if "$@"; then pass+=("$name"); else fail+=("$name"); fi
}

# ── 静态守卫（秒级）────────────────────────────────────────────────
step "Kuikly 线程纪律（桥里不许存 Kuikly 回调）" ./scripts/check-bridge-discipline.sh
step "合并规则两张用例表一致" ./scripts/check-merge-rule-parity.sh
step "文档地图完整（docs 下每份都在 docs/README.md 里）" ./scripts/check-docs-map.sh
# ★ 结构那条：集合（对比 HEAD）＋ 顺序（编号递增），两个层级各查一遍 ✓
#   ⚠️ 为什么要它 ✗✓：第 87 轮我加过「章节守恒」自查 ✓，而第 130 轮发现
#   §10 的小节【顺序乱了】✗ —— ★ 那条自查只问大节的【集合】，抓不到顺序 ✓。
#   ⇒ ★【自查有它的视野，视野之外的坏它看不见】✓ ⇒ 这条把四条【都查】✓。
step "文档章节结构（集合 ＋ 顺序，大节与小节）" ./scripts/check-doc-sections.sh docs/code-taste.md
step "产物名模式认得出每个真要发的产物（这一族咬过六次）" ./scripts/check-artifact-name-patterns.sh
step "shell 里没有 \$VAR 紧跟中文（三次踩过的坑）" ./scripts/check-shell-cjk-vars.sh
# 这个守卫顺带补了一个盲区：**发布前的那些检查**（UI 文案里的 markdown 星号、
# 敏感数据）原本只在真发版时跑 —— CI 的构建预演（publish=false）跑不到它们。
# 而这个守卫会真的调一次 publish-public.sh --dry-run，于是那些检查进了 CI。
step "两个安全扫描器行为一致（顺带跑到发布前的检查）" ./scripts/check-scanner-parity.sh
step "IP 规则判对（含两类误报）" ./scripts/check-ip-rule.sh
step "roadmap 条目表没有孤立续行" ./scripts/check-roadmap-structure.sh
# 发布核对脚本**必须把三种结局分开**（齐了 / 不够 / 没核成）：
# 0.1.57 那次它把"查不到"当成了"不够"，打印 `❌ GitHub 附件 0/7` + "别当作成功"，
# 把一件已经做成的事判成了失败 ✗ —— 用假 gh 制造"查询失败"，完全确定、不碰网络。
step "发布核对分得开三种结局（齐了 / 不够 / 没核成）" ./scripts/check-release-verify.sh

# Gitee 的附件名判据：`+` 会被它规范化成**一个空格** ✗✓（2026-09-29 实测踩到 ✓）——
# 原来拿本地名精确比它报回来的名 ⇒ **永远比不上** ⇒ 每次重跑**再挂一份同名附件** ✗，
# 而 Gitee **没有附件级删除接口** ⇒ 多挂的那份**删不掉** ✓（实测 v0.2.0 的 dmg 挂了两条 ✓）。
# 判据抽在 `scripts/lib-gitee-assets.sh` ✓，这条守卫打真函数 ＋ 查接线（发布脚本确实用它 ✓）。
step "Gitee 附件名判据（+ 与空格 / 空清单 / 整行精确）" \
    ./scripts/check-gitee-asset-skip.sh

step "安装校验失败即中止（缺校验 / 缺条目 / 格式错 / 内容错）" \
    ./scripts/test-install-integrity.sh

# 「哪个版本更新」这个判断在**两处各有一份实现**（跨 Gradle 工程、共享不了代码）——
# Server服务端 `/update` 一份、App 自查一份，而**两份回答会同时摆到用户面前** ⇒ 漂移了就会
# "随Server服务端在不在而变" ✗。2026-09-29 那个真 bug（预发布顶替正式版）正好长在这个函数里 ✓，
# 修的时候必须**两边同时改对** ✓ —— 这条守卫钉的就是"同时"两个字 ✓（自带判据自测 ✓）。
step "版本号比较：App 与Server服务端两份不漂移" \
    ./scripts/check-version-parity.sh

# macOS 的 bundle id 也是**两处各有一份**（shell 里打进去那份 ＋ daemon 里判"我是不是
# 打包好的 .app"那份）—— 漂移的症状是「从访达双击**不弹窗**」✗，而且**不报错** ✓
#（连接码/二维码/权限状态全进虚空 ✓，正是 2026-09-27 那条真 bug 的样子 ✓）。
step "macOS bundle id：打包脚本与 daemon 两份不漂移" \
    ./scripts/check-bundle-id-parity.sh

# ⚠️ 依赖安全闸：**看解析后的版本**，不是 build 文件里写了啥 ✓（2026-10-23 加 ✓）。
#   现场：Ktor 2.3.12 把 netty 4.1.111 拉进来 —— OSV 对它报了 8 条 codec-http2 等已知漏洞。
#   只在 build 文件里写 BOM 不够，必须读 `./gradlew :daemon:dependencies` 的结果 ✓。
step "依赖安全（Netty ≥4.1.139 / Ktor ≥2.3.13）" \
    ./scripts/check-deps-security.sh

# ⚠️ 这条查的是「**交付物和代码对不对得上**」✓（2026-09-30 加 ✓）——
# 我先改了共享层的字符串（UI 文案里的 markdown 星号 ✓），却发现 dmg 是**改之前**打的 ✗
# （旧 dmg 06:47、改动 06:54 ✓，实测确认 ✓）⇒ 交付的东西和代码对不上 ✓。
# **那次是靠我自己想起来才发现的** ✗ —— 而"靠人记得"的事迟早会忘 ✓
# ⇒ 按本仓规矩：每条规矩都要有守卫 ✓。
# 没有产物时它会**带着理由跳过** ✓（干净 clone / CI 上本来就没有 ✓）。
step "交付物不比源码旧（改完源码要重打产物）" \
    ./scripts/check-artifacts-fresh.sh

# ⚠️⚠️ **版本号【全链】一致** ✗✓（2026-10-02 加 ✓✓）：
#   上面那条 `check-version-parity.sh` 查的是**比较函数** ✓，
#   而**「源码改了、商店没跟上」这件事一直没人管** ✗✓ ——
#   2026-10-02 那天就是这样：仓库发了 0.2.6，App Store 上还是 0.2.5，
#   macOS 的包甚至标着 `1.0` ✓，而**用户是看屏幕发现的** ✓✓。
#   ⇒ 这条会同时核：源码三处 / MAS 包 / iOS 归档 / **App Store 上的版本** / tag ✓。
#   ⚠️ 它**联网**（要打 App Store Connect ✓）+ 要解包 ⇒ 慢几秒 ✓；
#     查不到时按「**没核成**」报（**不判死** ✗）—— 干净 clone 上照样能跑 ✓。
step "版本号全链一致（源码 / MAS 包 / iOS 归档 / App Store）" \
    ./scripts/check-version-chain.sh --quiet

# ⚠️ **shell 通用坑守卫** ✗✓（2026-10-02 加 ✓✓）—— 本仓规矩「每条规矩都要有守卫」✓。
#   被守卫的是这几条**只写在注释里**的坑 ✓（于是换个脚本照样踩 ✓）：
#     · 签名顺序：**改 plist 必须在签名之前** ✗（判死 ✓）
#     · 管道末尾挂 `head` ＋ pipefail ⇒ SIGPIPE ⇒ 当场退出 ✗（**只提醒** ✓ ——
#       小输出其实没事 ✓，静态判不出运行时数据量 ✗）
#     · `(cd … && …)` 里的相对路径（**只提醒** ✓ —— 大多是对的 ✓）
step "shell 通用坑（签名顺序判死 ／ head管道与 cd 只提醒）" \
    ./scripts/check-shell-hazards.sh

# ── 协议与规则的定向测试 ────────────────────────────────────────────
# 这三个是"三份线协议副本不许漂移"和"合并规则语义"的守卫。
step "daemon：协议镜像 / 往返 / 审批往返 / 合并规则" \
    ./gradlew :daemon:test --console=plain \
    --tests '*ProtocolMirrorTest' --tests '*ProtocolRoundTripTest' \
    --tests '*ApprovalRoundTripTest' --tests '*AcpMergeRuleTest'

# ⚠️⚠️ **`:client:test` 补进来** ✗✓（2026-10-01 ✓）——
#   它以前**从来没被这个脚本跑过** ✗✓，而那个模块**是活着的** ✓
#  （`settings.gradle.kts:20` 有 `include(":client")` ✓，里面有自己的 `AirSession` ✓
#    和 17 条测试 ✓）。**实测那 17 条全过 ✓** —— **但在此之前，谁改坏了都不会有人知道** ✗。
#
#   ⚠️ **这一类洞【不止一个** ✗**】**：同一天还发现 `commonTest` 只在 **Android 变体**上跑过 ✓
#   （iOS 那份**链不过** ✗，见 `docs/architecture.md` ✓）——
#   **`commonTest` 是跨端的** ✓，**"跑了"和"在每一端都跑了"不是一回事** ✗。
#
#   ⇒ 判据：**凡是 `settings.gradle.kts` 里 include 了的模块** ✓，
#   **只要有 `src/test`，就得在闸门里出现** ✗✓ —— 不然它就是个沉默的摆设 ✓。
step "client：协议编解码 + 会话" ./gradlew :client:test --console=plain

# 第 11 项：**脚本自己得能解析** ✓（2026-09-23 补的空档 ✗）——
# 实测：解合并冲突时把标记留在了 release.sh 里，而当时 10 项**全绿** ✗✓。
# 第 14 项：**发布这条路必须真的走得通** ✓（2026-09-24 补）——
# 那轮连着踩了两个"看着成功、其实没做"的坑 ✗✗：一句顶格的 `exit 0` 卡在发布闸之后 ✓
# （于是每次"发布成功"其实什么都没推 ✓）、以及 tmux 明明本地有素材却先去问网络 ✓。
# 见 scripts/check-release-path.sh 的注释 ✓。
step "发布路径：调用可达 + 先本地后网络" \
    ./scripts/check-release-path.sh

step "shell 脚本语法 / 冲突标记" \
    ./scripts/check-shell-syntax.sh

# 第 12 项：**合并得像那么回事** ✓（2026-09-23 补的空档 ✗）——
# 实测：`git merge … | tail -1` 藏掉了失败 ✗，我随后 `git commit -m "merge: …"` ✓
# 造出一个**假合并**（只有一个父 ✓）—— 分支对已有文件的改动**静静消失** ✗，
# 而 `git log` 里看着完全正常 ✗。当时是"数 roadmap 条目数"才发现的 ✓。
step "合并完整性（假合并）" \
    ./scripts/check-merge-integrity.sh

# 第 13 项：**仓库别被大文件撑胖** ✓（2026-09-23 补的空档 ✗）——
# 实测：为真机验证造了个 29MB 的测试文件 ✓，`git add -A` 把它**一起提交了** ✗，
# 而 `git status` 看着完全正常 ✓。仓库胖了 29MB 且没人会注意 ✓。
# 测试函数缺 @Test 会**静默不跑** ✗✓（2026-09-25 一天撞到两次 ✓，其中一次吃掉了
# 一条专门盯着用户反馈的测试 ✓）—— 这条守卫就盯这个 ✓。
# 子进程的流不指定字符集会跟 locale 走 ✗ → `LC_ALL=C` / 中文 Windows 下中文变 `?` ✓
# （实测让一条 E2E 稳定红过 ✓）—— 用户提过的"Windows 乱码"就是这一类 ✓。
step "子进程 IO 显式指定字符集（防 locale 乱码）" \
    ./scripts/check-child-io-charset.sh

step "测试函数都带 @Test（缺了会静默不跑）" \
    ./scripts/check-test-annotations.sh

# ⚠️⚠️ **这个位置被插坏过两次** ✗✓（2026-09-27 ✓，两次合并都踩 ✓）：
#   下面那句 `step "仓库卫生（大文件）" \` **是靠行尾反斜杠接下一行的** ✓，
step "测试起的进程有没有跑完还不收（用户点名过的泄露）" ./scripts/check-leaked-test-daemons.sh

# ⚠️ **那条守卫的判据自己也要有判据** ✗✓（2026-10-03 加 ✓✓）——
#   实测：kill-stray-daemons.sh 一直是坏的（判据筛的东西不在命令行上 ✓），
#   而它【照样报「没有跑飞的」】✗ ⇒ 门禁全绿、用户点名两次的泄露从没被拦过 ✓✓。
#   ⇒ 这条自测钉的就是那个工具的眼睛 ✓：没泄漏说干净 ✓／种了泄漏必须会报 ✓。
step "泄露守卫的判据自测（那条工具的眼睛还好不好使）" ./scripts/test-kill-stray-daemons.sh

# ⚠️ **不许有"裸的"对话框** ✗✓（2026-10-03 加 ✓✓ —— 用户点名四次 ✓）：
#   裸的 `JOptionPane.showMessageDialog` 会弹到用户屏幕上 ✓，而它是**模态**的 ✗
#   ⇒ 阻塞 EDT ⇒ 测试 JVM **永不退出**（实测挂了 30 分 36 秒 ✓，
#     而且一直占着屏幕上那个框 ✓ —— 用户："达到目的要合理收尾，不然就卡着了"✓）。
#   ⇒ 全走 `desktop/Dialogs.kt` 那道闸 ✓（测试模式下只打日志 ✓）。
#   ⚠️ 这条守卫【一上来就抓到了一处真的】✓：`StatusFloater` 的 `showConfirmDialog` ✗
#      —— 我先前只数了 `showMessageDialog` ⇒ 漏了它 ✓✓。
step "没有裸的对话框（全走 Dialogs 那道闸）" ./scripts/check-no-raw-dialogs.sh
# 用户看得见的字里不许有 ✓/✗/**（2026-10-23 独立评审在模拟器上实测到泄漏）。
step "用户可见文案没有内部记号（✓/✗/**、裸术语）" ./scripts/check-ui-copy.sh
# App Store Guideline 2.1：商店描述/App 内帮助不许出现 VPN / Tailscale / 100.x。
step "App Store 文案不含 VPN 产品名（Guideline 2.1）" ./scripts/check-appstore-vpn-copy.sh
# 苹果系只走 App Store（用户 2026-10-25 定）：公开仓 / install.sh / 文档里
# **不许出现苹果包的下载指引** —— 发布脚本会把 macOS 产物丢掉，但"去哪儿下"是**另一条路**：
# 实测当时 install.sh 与两份文档都还在教人去 Release 下 `aircontrol-daemon-macos-*`，
# 而那些文件**永远不会存在** ⇒ 用户只会看到"两个源都下载失败"。
step "公开仓没有苹果系下载指引（只指向 App Store）" ./scripts/check-public-apple-policy.sh
# App「检查更新」读的 latest.json：有包就必须写真实机型门槛。
# 0.2.10 发布时缺 aapt2 ⇒ android.minOs 被抹成空（511ab478）；0.2.6 已修过一次（28a9705）。
step "公开仓 latest.json 的机型门槛没有被抹空" ./scripts/check-public-manifest.sh
#   而两次都有人把新 step **插进了那两行之间** ✗ ⇒
#   `step` 拿到**空命令**（必红）✓，而 `./scripts/check-repo-hygiene.sh` 反倒成了
#   **下一项的参数** ✗✓（实测就是这样 ✓）。
#   ⇒ 加新 step 时**认准两行一组** ✓：名字行 + 它的命令行 ✓，插在**整组之后** ✓。
step "仓库卫生（大文件）" \
    ./scripts/check-repo-hygiene.sh

# 链条守卫：`main ⊆ develop ⊆ 每条平台线` ✓（2026-09-28 换 gitflow 时从
# `check-dev-contains-main.sh` 改名而来 ✓；2026-09-27 那两处「假绿」修复一并移植了过来 ✓，
# 见那个脚本文件头的注释 ✓）。
step "分支链条完整（main ⊆ develop ⊆ 平台线）" ./scripts/check-branch-flow.sh

# 上面那条守卫的**判据自测** ✓ —— 它自己以前从没被验过 ✓，而实测它在 Windows 上
# 打了半年"跳过 ✓"然后 exit 0 ✗（一条永远绿的检查 ✗）。自测放在**单独一步** ✓：
# 守卫内部绝不回头调它 ✓（否则互相调用 ⇒ 无限递归，实测挂出过 18 层 bash ✓）。
step "上面那条守卫的判据自测（该红的会红）" \
    ./scripts/test-guard-branch-flow.sh

# ⚠️ **真机探针有没有静悄悄地不跑** ✓（2026-09-25 加）：那些 `*LiveTest` 默认自己跳过 ✓，
# 而它们**不在 JUnit 里报 skipped** ✗ —— 只往 stdout 打一句 `[skip] …` ✓ →
# 于是"全量 0 跳过"这个数字会让人误以为真机也验过了 ✓（实测数过：32 条里 11 条自跳过 ✓）。
# 这条守卫把"有哪些真机探针"每次打出来 ✓，并拦住"新加一个静悄悄跳过的探针" ✗。
step "真机探针都有跳过说明" \
    ./scripts/check-live-probes.sh

# ⚠️ **这一步要连打包一起跑** ✓（2026-09-26 加）：`testDebugUnitTest` 编的是 Android/JVM 目标 ✓，
# 打包（`assembleDebug`）才会走完整条链 ✓ —— 判据仍用 **Gradle 的退出码** ✓（这是可靠的 ✓）。
#
# ⚠️⚠️ **不要拿"输出里有没有 `e:` 行"当判据** ✗✓（2026-09-26 差点犯的错 ✓，记下来 ✓）：
#   Kuikly 插件会**恒定**打一行 `e: Daemon compilation failed: null` ✗（它前面就是
#   `[KuiklyGradle]… JS config not configured, skipping JS split processing` ✓）——
#   而**构建其实是成功的** ✓（退出码 0 ✓、APK 正常产出 ✓）。
#   我一度据此断定"守卫有洞" ✗，还写了个"扫 e: 行就判失败"的版本 ✗ ——
#   **那会让守卫从此永远失败** ✗✓（因为那行永远在 ✓）。**实验一做，假设当场被推翻** ✓✓。
#   ⇒ 规矩照旧：**判据要拿系统给的事实**（退出码 ✓），别拿日志里的字符串猜 ✗。
step "app：转录合并规则 + 打包" \
    ./gradlew -p app :shared:testDebugUnitTest :androidApp:assembleDebug --console=plain


if [ "$FULL" = "1" ]; then
    step "daemon：完整测试套件" ./gradlew :daemon:test --console=plain
fi

# ⚠️⚠️ **一份【会自己判定】的诚实提示** ✗✓（2026-10-01 加 ✓）：
#   `commonTest` 是**跨端的** ✓ —— 但**这个脚本【从来没编过 iOS 那份测试** ✗**】**
#   ⇒ 有人往 `commonTest` 里加用例 ✓，会**以为它在 iOS 上也跑** ✗ —— **其实一次都没跑过** ✓。
#
#   ⚠️ **为什么不是写死一句话** ✗：写死的提示**一定会过期** ✓
#   （谁把这个脚本改了、加上 iOS 测试了，那句话就变成假的 ✗）。
#   ⇒ **让它自己去脚本里数** ✓：**数得到就不吭声** ✓，**数不到才说** ✓。
#
#   ⚠️ **而且它【故意不判失败** ✗✓**】**：iOS 那份现在【链不过** ✗**】
#   （缺 `com_tencent_kuikly_IsCurrentOnContextThread` ✓，见 `docs/architecture.md` ✓），
#   把它判红 ⇒ **闸门永远是红的** ✗ ⇒ **大家就会开始无视它** ✓ —— 那比不提示更糟 ✓。
#   ⇒ **只提示，不拦路** ✓；**真正要做的是让 Kuikly 提供一个 Gradle 能依赖的 iOS 制品** ✓。
#   ⚠️⚠️ **形状里【必须带 `gradlew`** ✗✓**】** —— 第一版写的是
#   `grep -qE 'iosSimulatorArm64Test|…|allTests' "$0"` ✗，
#   **而那一行【它自己就含这些词** ✗**】** ⇒ **它匹配到了自己** ✓ ⇒ **永远不吭声** ✗✓。
#   （实测：加了之后闸门照旧 24/24 ✓，一个字都没多打 ✓。）
#   ⇒ 换成**只在真调用里才会出现的形状** ✓：`gradlew` ＋ 任务名 ✓ ——
#   **这一行自己没有 `gradlew`** ✓，骗不了自己 ✓。
if ! grep -qE 'gradlew[^|]*([Ii]os[A-Za-z]*[Tt]est|linkDebugTestIos|allTests)' "$0"; then
    echo "  ℹ️  iOS 那份测试【没在跑】—— 本脚本没编它（commonTest 加用例的话，iOS 上不会被执行）"
fi

printf '\n════════ 汇总 ════════\n'
for p in "${pass[@]:-}"; do [ -n "$p" ] && echo "  ✅ $p"; done
for f in "${fail[@]:-}"; do [ -n "$f" ] && echo "  ❌ $f"; done
if [ "${#fail[@]}" -gt 0 ]; then
    echo
    echo "有 ${#fail[@]} 项不过 —— 别往下走。" >&2
    exit 1
fi
echo
echo "全部通过（${#pass[@]} 项）。"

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

# ── 协议与规则的定向测试 ────────────────────────────────────────────
# 这三个是"三份线协议副本不许漂移"和"合并规则语义"的守卫。
step "daemon：协议镜像 / 往返 / 审批往返 / 合并规则" \
    ./gradlew :daemon:test --console=plain \
    --tests '*ProtocolMirrorTest' --tests '*ProtocolRoundTripTest' \
    --tests '*ApprovalRoundTripTest' --tests '*AcpMergeRuleTest'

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

step "仓库卫生（大文件）" \
    ./scripts/check-repo-hygiene.sh

# ⚠️ **真机探针有没有静悄悄地不跑** ✓（2026-09-25 加）：那些 `*LiveTest` 默认自己跳过 ✓，
# 而它们**不在 JUnit 里报 skipped** ✗ —— 只往 stdout 打一句 `[skip] …` ✓ →
# 于是"全量 0 跳过"这个数字会让人误以为真机也验过了 ✓（实测数过：32 条里 11 条自跳过 ✓）。
# 这条守卫把"有哪些真机探针"每次打出来 ✓，并拦住"新加一个静悄悄跳过的探针" ✗。
step "真机探针都有跳过说明" \
    ./scripts/check-live-probes.sh

# ⚠️⚠️ **这一步必须同时盯"任何 target 的编译错误"** ✗✓（2026-09-26 补，实测逼出来的 ✓）：
#   · 只跑 `:shared:testDebugUnitTest` 时，它编的是 **Android（JVM）** 目标 ✓ ——
#     而 `lineSequence()` 这类 **JVM 专有**的扩展在 JVM 上**是有的** ✓ → 编得过 ✓；
#     真正编不过的是**非 JVM 那个 target**（Kuikly Daemon ✓），它只在打包时才被碰 ✓。
#   · **实测**（2026-09-26 ✓）：故意塞一个 `lineSequence()` 进去 ✗ →
#     这一步的**退出码是 0** ✗、还报 `BUILD SUCCESSFUL` ✗ —— 日志里只有一行
#     `e: Daemon compilation failed: null` ✓ → **守卫完全没挡住** ✗✓。
#   · 所以：**跑完必须再扫一遍输出里的 `e:` 行** ✓ —— 任何 target 的编译失败都不许溜过去 ✓。
step "app：转录合并规则 + 任何 target 都不许有编译错误" bash -c '
    cd "$(dirname "$0")/.." 2>/dev/null || true
    # ⭐ **必须把打包也跑上** ✓✓（2026-09-26 实测定位 ✓）：`e: Daemon compilation failed`
    #    **不在** `testDebugUnitTest` 里出现 ✗（那条只编 Android/JVM 目标 ✓），
    #    只在 **`assembleDebug`**（真打包 ✓）里出现 ✓ —— 所以守卫必须跑打包 ✓，
    #    否则「非 JVM 目标编不过」这件事**永远溜得过去** ✗✓。
    out=$(./gradlew -p app :shared:testDebugUnitTest :androidApp:assembleDebug --console=plain 2>&1); rc=$?
    if [ $rc -ne 0 ]; then
        echo "$out" | grep -aE "^e: |FAILED|BUILD FAILED" | head -8
        exit 1
    fi
    # ⭐ 关键的一句 ✓：退出码是 0 也**不算过** ✗ —— 还要看有没有 `e:` 编译错误行 ✓
    if echo "$out" | grep -aqE "^e: .*compilation failed|^e: .*\.kt:"; then
        echo "⚠️ Gradle 退出码是 0，但输出里有编译错误行 ✗（非 JVM target 的失败会被吞掉 ✓）："
        echo "$out" | grep -aE "^e: " | head -8
        exit 1
    fi
    true
' 

if [ "$FULL" = "1" ]; then
    step "daemon：完整测试套件" ./gradlew :daemon:test --console=plain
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

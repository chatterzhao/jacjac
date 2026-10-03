#!/usr/bin/env bash
# ⚠️⚠️ **shell 通用坑守卫** ✗✓（2026-10-02 建 ✓✓）。
#
# 本仓的规矩是「**每条规矩都要有守卫**」✓ —— 而下面这几条**只写在注释里** ✗，
# 于是**同一个坑换个脚本照样踩** ✓✓（这是它们的共同点，也是建这个脚本的理由 ✓）。
#
# ## ① 管道末尾挂 `head` ＋ `set -o pipefail` ⇒ **SIGPIPE ⇒ 当场退出** ✗✓
#
# **2026-10-02 真踩到** ✓，代价是**打不出 dmg** ✓：
# ```
#   BAD="$(find … | while read …; do …; done | head -5)"
# ```
# `head -5` 读够就**关掉管道** ✓ ⇒ 上游的 `while` 收 **SIGPIPE** ✓
# ⇒ **整条管道返回非零** ✗ ⇒ `set -e` **当场退出** ✗✓。
#
# ⚠️ 现象**极具迷惑性** ✓：日志**停在上一行** ✓、这段的提示**一句都没打** ✓，
#   外面只看到「⚠️ 安装器没打出来」✓ —— **看着像 dmg 那步坏了** ✗，
#   **其实是脚本死在这儿** ✓✓。
# ⇒ **改用 `awk 'NR<=5'`** ✓（它读完不关管道 ✓）。
#
# ## ② 签名三条**顺序死规矩** ✗✓（每条都真踩过 ✓）
#
# ```
#   1. 改 Info.plist / 加 JVM 参数  【必须】在签名【之前】
#      踩过：签完又 plutil -replace ⇒ 签名作废 ⇒
#            Apple 报 "App sandbox not enabled"（而权利明明在 ✓ —— 这句会把你带偏 ✗）
#   2. jspawnhelper 【必须】在签 .app 本体【之前】单独签
#      踩过：签完 .app 再回来改它 ⇒ "a sealed resource is missing or invalid"
#   3. 拷进来的 dylib 改过 install_name ⇒ 签名失效 ⇒ 【必须】一起重签
# ```
#
# ⚠️ 这三条**没法用静态检查证明"顺序对"** ✗（那要读语义 ✓）——
#   所以这里只查**最容易写成错序的那几个特征** ✓：
#   **同一个脚本里** `plutil -replace` 出现在 `codesign` **之后** ⇒ 红 ✓。
#
# ## 用法 ✓（接进 `check-all.sh` ✓）
#
# ```bash
# bash scripts/check-shell-hazards.sh
# ```
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 2

FAIL=0
FILES=()
while IFS= read -r f; do FILES+=("$f"); done < <(find scripts -maxdepth 1 -name "*.sh" 2>/dev/null | sort)

# ── ① 管道末尾挂 head（且脚本用了 pipefail）
echo "── ① 管道末尾挂 \`head\` ＋ pipefail ✗ ────────────"
HITS=0
for f in "${FILES[@]}"; do
    # 只有真的开了 pipefail 才会被 SIGPIPE 打死 ⇒ 先看这个前提 ✓
    grep -qE "set -[a-z]*o? *pipefail|set -[a-z]*o pipefail|set -euo pipefail|set -o pipefail" "$f" 2>/dev/null || continue
    # ⚠️ 判据：**同一行**里既有管道 `|` 又有 `head` ✓（跨行的管道没法可靠判 ✗，宁缺勿误报 ✓）
    while IFS= read -r line; do
        n="${line%%:*}"
        # 跳过注释行 ✓（注释里举例说明"别这么写"是正常的 ✓）
        case "$(printf '%s' "${line#*:}" | sed 's/^[[:space:]]*//')" in \#*) continue ;; esac
        echo "  ⚠️  ${f}:${n}" >&2
        echo "     $(printf '%s' "${line#*:}" | sed 's/^[[:space:]]*//' | cut -c1-88)" >&2
        echo "     ⇒ 想稳就换 awk 'NR<=N'（head 会关管道 ⇒ 上游 SIGPIPE ⇒ pipefail 判死 ⇒ set -e 退出）" >&2
        HITS=$((HITS + 1))
    done < <(grep -nE "\|[[:space:]]*head([[:space:]]|$)" "$f" 2>/dev/null)
done
if [ "$HITS" = 0 ]; then echo "  ✅ 没有「管道末尾挂 head」的写法"
else
    # ⚠️⚠️ **这条【只提醒，不判死】** ✗✓（2026-10-02 建成当天就更正过一次 ✓✓）
    #
    # 我第一版把它写成了**硬失败** ✗ —— 而它一跑就把**全仓十来处**全部标红 ✓，
    # 包括 `find … | head -1` 这种**一直好好的**写法 ✓。**为什么它们没事** ✓：
    # ```
    #   SIGPIPE 只在【上游在 head 关闭管道之后还在写】时才触发 ✓。
    #   小输出（几行 ✓）在 head 退出前就已经写进管道缓冲区了 ✓ ⇒ 上游正常收尾 ✓
    #   ⇒ 管道退出码是 0 ✓ ⇒ 什么事都没有 ✓。
    # ```
    # **⇒ 静态判不出"这次输出会不会超过缓冲区"** ✗ —— 那取决于运行时数据量 ✓。
    # **⇒ 我踩到的那个为什么炸了** ✓：它是
    #   `find <整棵 .app> | while read … | head -5` ✓ —— 上游**输出很多行** ✓，
    #   于是**真的写在了 head 关闭之后** ✗ ⇒ SIGPIPE ⇒ pipefail ⇒ `set -e` 退出 ✓✓。
    # ⇒ 按本仓那条「**不能拿一条没定到根因的检查去否决整条链路**」的精神 ✓，
    #   这条**只提醒** ✓：看到它就去想想"这次输出会不会很大" ✓。
    echo "  ⚠️  有 ${HITS} 处「管道末尾挂 head」（**只提醒** ✗ —— 小输出实际上没事 ✓，"
    echo "     但输出量大时会 SIGPIPE ⇒ pipefail 判死 ⇒ set -e 当场退出 ✓，"
    echo "     而那时【日志会停在上一步、什么提示都不打】✗ ⇒ 极难查 ✓。想稳就换 awk 'NR<=N' ✓）"
fi

# ── ② 签名顺序：同一个脚本里 plutil -replace 落在 codesign 之后 ✗
echo "── ② 签名顺序（改 plist 必须在签名【之前】）✗ ──"
HITS=0
for f in "${FILES[@]}"; do
    # 只查**同时**出现这两件事的脚本 ✓（只签名不改 plist 的脚本不受这条约束 ✓）
    PL=$(grep -nE "^[[:space:]]*plutil -replace" "$f" 2>/dev/null | head -1 | cut -d: -f1)
    CS=$(grep -nE "^[[:space:]]*codesign .*--sign" "$f" 2>/dev/null | head -1 | cut -d: -f1)
    [ -z "$PL" ] && continue; [ -z "$CS" ] && continue
    if [ "$PL" -gt "$CS" ]; then
        echo "  ❌ ${f}：plutil -replace 在第 ${PL} 行，而第一次 codesign 在第 ${CS} 行" >&2
        echo "     ⇒ **改 plist 必须在签名之前** ✗ —— 签完再改 ⇒ 签名作废 ⇒" >&2
        echo "       Apple 会报 "App sandbox not enabled"（而权利明明在 ⇒ 把你带偏 ✓）" >&2
        HITS=$((HITS + 1)); FAIL=1
    fi
done
[ "$HITS" = 0 ] && echo "  ✅ 没有「签完再改 plist」的脚本"

# ── ③ 通用：`rm -rf` 的参数里有变量且没引号（会误删）✗
echo "── ③ \`rm -rf \$VAR\` 没加引号 ✗ ─────────────────"
HITS=0
for f in "${FILES[@]}"; do
    while IFS= read -r line; do
        n="${line%%:*}"
        case "$(printf '%s' "${line#*:}" | sed 's/^[[:space:]]*//')" in \#*) continue ;; esac
        echo "  ⚠️  ${f}:${n}  $(printf '%s' "${line#*:}" | sed 's/^[[:space:]]*//' | cut -c1-70)" >&2
        HITS=$((HITS + 1))
    done < <(grep -nE "rm -rf[[:space:]]+\\\$[A-Za-z_][A-Za-z0-9_]*([[:space:]]|$)" "$f" 2>/dev/null)
done
# ⚠️ 这条只**提醒不判死** ✗✓：`rm -rf $VAR` 在变量确定非空时是安全的 ✓，
#   而本仓有多处这样写且带前置守卫 ✓ ⇒ 判死会误报一片 ✓（**宁缺勿滥** ✓）。
[ "$HITS" = 0 ] && echo "  ✅ 没有裸写 \`rm -rf \$VAR\` 的地方"

# ── ④ 通用：`cd` 之后再用相对路径（本仓记过两次）✗
echo "── ④ \`(cd … && …)\` 里用相对路径的已知形态 ──────"
HITS=0
for f in "${FILES[@]}"; do
    # 已知真踩过的两种：`cd "$T" && unzip … "$JAR"`（$JAR 是 find 出来的相对路径 ✓）
    #                  `cd "$work" && zip … "$jar"`（同族 ✓）
    while IFS= read -r line; do
        n="${line%%:*}"
        case "$(printf '%s' "${line#*:}" | sed 's/^[[:space:]]*//')" in \#*) continue ;; esac
        HITS=$((HITS + 1))
        [ "$HITS" -le 3 ] && echo "  ⚠️  ${f}:${n}  $(printf '%s' "${line#*:}" | sed 's/^[[:space:]]*//' | cut -c1-70)" >&2
    done < <(grep -nE "\([[:space:]]*cd[[:space:]]" "$f" 2>/dev/null)
done
# ⚠️ 同样**只提醒** ✓ —— 这个形态**大多是对的** ✓（`cd` 之后用的常常是绝对路径 ✓），
#   静态判不出变量里装的是相对还是绝对 ✗ ⇒ 报死会误伤一大片 ✓。
if [ "$HITS" = 0 ]; then echo "  ✅ 没有 \`(cd … && …)\` 形态"
else echo "  ⚠️  共 ${HITS} 处（**只提醒** ✗ —— 这个形态【大多是对的】✓，"
     echo "     \`cd\` 之后用的常常是绝对路径 ✓；静态判不出变量里装的是相对还是绝对 ✗。"
     echo "     ⚠️ 本仓真踩过两次：\`cd "\$T" && unzip … "\$JAR"\` / \`cd "\$work" && zip … "\$jar"\` ✓）"
fi

# ── ⑤ **所有 `scripts/*.sh` 都必须可执行** ✗✓（2026-10-03 加 ✓✓）
#
# ## 为什么要有它 ✗（**这是第 4 次** ✓✓）
#
# 本仓 `AGENTS.md` §4 早就记着这条 ✓：
# > **`Files.writeString` 不给可执行位** ✗ —— 拿它造「假可执行文件」的测试
# > **只在 Unix 上红**（`Files.isExecutable` 恒假）✓，**Windows 上看不出来** ✓（已踩三次）
#
# **⇒ 2026-10-03 又踩了第 4 次** ✓✓，而且是**两台机器各踩一半**：
# ```
#   我的:   bundle-jdk-deps.sh ／ check-mas-package.sh ／ fix-mas-app.sh      ✗
#   那台的: check-leaked-test-daemons.sh ／ prepush-fast.sh ／ push.sh ／
#           upload-third-party.sh                                          ✗
# ```
# ⚠️ **它的表现极具误导性** ✗✓：`check-all.sh` 里那条跑到它时报的是
# ```
#   ❌ 测试起的进程有没有跑完还不收（用户点名过的泄露）
#   scripts/check-all.sh: line 82: ./scripts/check-leaked-test-daemons.sh: Permission denied
# ```
# ⇒ **看着像"真发现了进程泄露"** ✗，**其实是脚本压根没跑起来** ✓✓
#   （"没跑成"被报成了"跑出来是坏的" ✓ —— 正是本仓那条
#    「**没核成 ≠ 没问题**」的反面 ✓）。
# ⇒ 所以这条守卫**必须单独存在** ✓：它一眼就能把"权限错"和"真问题"分开 ✓。
#
# ## 判据
#
# `git ls-files scripts/` 里每个 `.sh` ⇒ **工作区那一份必须可执行** ✓。
# ⚠️ 看的是**工作区**（`-x`）而不是 `git ls-files -s` 里的 mode ✗✓ ——
#   因为**真出事的是"跑到它的时候"** ✓（check-all.sh 是 `./scripts/…` 直接调的 ✓）。
echo "── ⑤ 每个 scripts/*.sh 都可执行 ✗ ──────────────"
NOEXEC=""
while IFS= read -r f; do
    [ -f "$f" ] || continue
    [ -x "$f" ] || NOEXEC="$NOEXEC$f\n"
done < <(git ls-files scripts/ 2>/dev/null | grep '\.sh$')
if [ -z "$NOEXEC" ]; then
    echo "  ✅ 全部可执行 ✓（$(git ls-files scripts/ | grep -c '\.sh$') 个）"
else
    echo "  ❌ 这些没有可执行位 ⇒ check-all.sh 跑到它们会 'Permission denied' ✗" >&2
    printf '%s' "$NOEXEC" | sed 's/^/     /' >&2
    echo "     ⇒ 修：chmod +x <上面那些>" >&2
    echo "     ⚠️ **Windows 上这个错【看不出来】** ✗✓（NTFS 没有这个位 ✓）——" >&2
    echo "        所以它【只在 Unix 上红】✓，AGENTS.md §4 记着这条（这是第 4 次 ✓）" >&2
    echo "     📖 规矩与做法：AGENTS.md §4 ／ CONTRIBUTING.md §3.1" >&2
    FAIL=1
fi

echo
if [ "$FAIL" != 0 ]; then
    echo "❌ shell 通用坑守卫【没过】—— 上面标 ❌ 的是真问题，别往下走" >&2
    exit 1
fi
echo "✅ shell 通用坑守卫通过 ✓（只有 ② 判死 ✓ —— ①③④ 都只提醒 ✗：它们判不出运行时 ✓）"
exit 0

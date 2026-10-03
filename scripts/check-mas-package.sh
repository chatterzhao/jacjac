#!/usr/bin/env bash
# ⚠️⚠️ **给 `.pkg` 补一条"装上去真跑一次"的门禁** ✗✓（2026-10-02 建 ✓）。
#
# ## 它为什么必须存在 ✗（**这条是花了一个被撤回的提交换来的** ✓✓）
#
# 2026-10-02 我把 macOS 版提交审核了 ✓ —— 而那个包**用户装上一点就闪退** ✗✓。
#
# 两道关**都过了**，却都没拦住它：
# ```
# ① 单测 / check-all.sh      ⇒ 测的是【代码】✓，不是【打好的包】✗
# ② Apple 的自动校验          ⇒ 只查【签名 / 权利 / 架构】这些【静态】项 ✓
# ```
# ⇒ **中间那一段没人管** ✗：
# ```
#   代码测试 ✓ ──── ✗【缺口】──── 静态校验 ✓
#                       ↑
#            「把包解开、装成沙箱生效的样子、真的启动一次」
# ```
# 而真凶恰恰只在**运行时**才现形 ✓：沙箱里 **JVM 起不来** ✗
# （崩在 `Threads::create_vm` → `pthread_jit_write_protect_np` ✓，
#   缺 `com.apple.security.cs.allow-jit` ✓）。
#
# ## 它查什么 ✓（**每条都对应一个真踩过的坑** ✓）
#
# ```
# ① 签名有效            codesign --verify --strict
# ② 无 Homebrew 依赖     otool -L 全树扫 /opt/homebrew 与 /usr/local
#                        ★ 打进去的 JDK 硬链到 10 个 Homebrew 库 ✗（用户机器上没有 ✓）
# ③ 关键权利齐           app-sandbox ＋ **allow-jit**（★ 少了它 = 闪退 ✓）
# ④ 最低系统版本 ≥ 12.0  只出 arm64 时 Apple 的硬要求 ✓
# ⑤ ★ 沙箱里真启动一次    换成"可本地运行"的权利副本 ⇒ 起进程 ⇒ 断言：
#      · 没崩 ✓
#      · 日志里出现「屏幕自检：采到的是真画面」✓
# ```
#
# ## ⚠️ 为什么 ⑤ 要换一份权利 ✗✓
#
# 带 `com.apple.application-identifier` 的包**只有 App Store 装上去才跑得起来** ✗ ——
# 从命令行直接跑会被 AMFI 杀掉 ✓（判据：`No matching profile found` / `Code=-413` ✓）。
# ⇒ **测试副本必须去掉那两个【受限】权利** ✓，**而沙箱照常生效** ✓
#   （`app-sandbox` 本身**不是**受限权利 ✓）。
#
# ## 用法 ✓
#
# ```bash
# bash scripts/check-mas-package.sh build/release/AirControl-Server-macOS-v1.0.pkg
# ```
#
# ⚠️ **慢** ✗（解包 ~20s ＋ 重签 ~60s ＋ 跑 90s ✓）⇒ **别接进 `check-all.sh` 的快档** ✓。
set -uo pipefail

PKG="${1:-}"
if [ -z "$PKG" ] || [ ! -f "$PKG" ]; then
    echo "用法：bash scripts/check-mas-package.sh <路径.pkg>" >&2
    exit 2
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
WORK="$(mktemp -d /tmp/ac-mascheck.XXXXXX)"
# ⚠️⚠️ **测试副本必须用 `Developer ID Application` 签，不能用 `Apple Distribution`** ✗✓
#   （2026-10-02 实测逼出来的 ✓）：后者在 App Store 之外**不算"已知开发者"** ✗
#   ⇒ 一动就被 Gatekeeper 拦 ✓ ⇒ **自动跑的时候没人点「允许」** ✗✓
#   ⇒ 现象：进程起不来 / 读不到注入行 ✓ —— 而我一度把它误判成"沙箱不给注入" ✗✗。
#   ⚠️ **只在测试副本上换** ✗✓ —— **上架包仍然是 `Apple Distribution` ＋ MAS 描述文件** ✓。
DIST="${TEST_SIGN_IDENTITY:-}"
if [ -z "$DIST" ]; then
    DIST="$(security find-identity -v 2>/dev/null | sed -n 's/.*"\(Developer ID Application: [^"]*\)".*/\1/p' | head -1)"
fi
[ -z "$DIST" ] && DIST="Apple Distribution: quan zhao (N2566Z4264)"
echo "  测试副本签名身份：$DIST"
FAIL=0
ok()   { echo "  ✅ $*"; }
bad()  { echo "  ❌ $*" >&2; FAIL=1; }

cleanup() { rm -rf "${WORK:-/tmp/ac-mascheck}" 2>/dev/null; }
trap cleanup EXIT

echo "── ① 解开 .pkg ✓ ─────────────────────────────────"
pkgutil --expand "$PKG" "$WORK/x" || { bad "pkgutil --expand 失败"; exit 1; }
P=$(find "$WORK/x" -name Payload | head -1)
[ -z "$P" ] && { bad "包解不出 Payload"; exit 1; }
mkdir -p "$WORK/out" && (cd "$WORK/out" && gunzip -dc "$P" | cpio -idm --quiet 2>/dev/null)
APP="$(find "$WORK/out" -maxdepth 1 -name "*.app" -type d | head -1)"
[ -z "$APP" ] && { bad "Payload 里没有 .app"; exit 1; }
ok "解出：$(basename "$APP")"

echo "── ② 签名有效 ✓ ──────────────────────────────────"
# ⚠️⚠️ **先验签名，【再】动描述文件** ✗✓（2026-10-02 自己踩到 ✓）：
#   第一版是**先** `mv` 描述文件**再**验 ✓ —— 而描述文件是**被签名覆盖的** ✗
#   ⇒ 一挪走签名当场失效 ✓ ⇒ **假红** ✗（脚本报"签名校验失败"，而包其实是好的 ✓）。
#   ⇒ **顺序反过来** ✓：验完再挪 ✓。
if codesign --verify --deep --strict "$APP" 2>/dev/null; then ok "codesign --verify --strict 通过"; else bad "签名校验失败"; fi
# 挪走它只是为了让后面 ⑥ 能本地跑（受限权利在没 App Store 上下文时必被 AMFI 杀 ✓）
mv "$APP/Contents/embedded.provisionprofile" "$WORK/prof" 2>/dev/null

echo "── ③ 没有 Homebrew 依赖 ✓ ────────────────────────"
HB="$(find "$APP/Contents" -type f \( -name "*.dylib" -o -perm -u+x \) 2>/dev/null \
      | while read -r f; do otool -L "$f" 2>/dev/null | grep -oE "/(opt/homebrew|usr/local)/[^ ]*"; done | sort -u)"
if [ -z "$HB" ]; then ok "全树无 /opt/homebrew 与 /usr/local 引用"; else
    bad "还有 Homebrew 依赖（用户机器上没有 ⇒ 那部分功能会废）："; echo "$HB" | sed 's/^/       /' >&2; fi

echo "── ④ 关键权利齐 ✓ ────────────────────────────────"
ENT="$(codesign -d --entitlements - "$APP" 2>/dev/null)"
for k in com.apple.security.app-sandbox com.apple.security.cs.allow-jit; do
    if echo "$ENT" | grep -q "$k"; then ok "$k"; else bad "缺 ${k}（★ 缺 allow-jit ⇒ 沙箱里 JVM 起不来 ⇒ 闪退）"; fi
done

echo "── ⑤ 最低系统版本 ≥ 12.0 ✓ ───────────────────────"
MIN="$(plutil -extract LSMinimumSystemVersion raw "$APP/Contents/Info.plist" 2>/dev/null)"
ARCHS="$(lipo -archs "$APP/Contents/MacOS/AirControl" 2>/dev/null)"
if [ "$ARCHS" = "arm64" ]; then
    case "$MIN" in 1[2-9].*|[2-9][0-9].*) ok "arm64-only 且 LSMinimumSystemVersion=$MIN ✓";;
        *) bad "arm64-only 但最低版本是 $MIN ⇒ Apple 要求 ≥ 12.0 ✗";; esac
else ok "架构 ${ARCHS}（非 arm64-only，不受该条约束）"; fi

echo "── ⑥ ★ 沙箱里真启动一次 ✓ ────────────────────────"
python3 - "$APP" <<'PY'
import plistlib, subprocess, sys
app = sys.argv[1]
# ⚠️⚠️ **必须是 `--entitlements :-`（带冒号）** ✗✓（2026-10-02 自己踩到 ✓）：
#   写成 `--entitlements -` 拿到的是**给人看的**缩进格式（`[Dict] [Key] …` ✓），
#   里面**根本没有 `<?xml`** ✗ ⇒ 解析出一个空 dict ✓ ⇒ **重签时权利全丢** ✗✓
#   ⇒ 现象就是"测试副本一跑就崩" ✓ —— 而**真凶是脚本自己** ✗（第一版就这么误报了一次 ✓）。
raw = subprocess.run(["codesign","-d","--entitlements",":-",app],capture_output=True,text=True).stdout
i = raw.find("<?xml")
if i < 0:
    print("  ❌ 读不出权利（codesign 输出里没有 XML）—— 别继续，重签会丢权利", file=sys.stderr)
    sys.exit(1)
d = plistlib.loads(raw[i:].encode())
for k in ("com.apple.application-identifier","com.apple.developer.team-identifier"): d.pop(k, None)
if "com.apple.security.app-sandbox" not in d:
    print("  ❌ 测试权利里【没有 app-sandbox】—— 那这条测试就测不到沙箱了", file=sys.stderr)
    sys.exit(1)
plistlib.dump(d, open("/tmp/ac-mascheck-test.entitlements","wb"))
print(f"  测试权利：{sorted(d)}")
PY
if [ $? -ne 0 ]; then bad "准备测试权利失败"; exit 1; fi
TAPP="$WORK/test.app"
cp -R "$APP" "$TAPP"
# ⚠️⚠️ **测试副本必须换一个 bundle id** ✗✓（2026-10-02 实测逼出来的 ✓✓）
#
# ## 为什么 ✗
#
# 本脚本每跑一次就重签一次，而**签名身份／权利一变**，macOS 就认为
# 「**这是同一个 App 的另一个版本**」✓ ⇒ 弹那个框：
# ```
#   "AirControl" 与之前打开的版本不同。确定要打开它吗？
#   打开"AirControl"将允许其访问"AirControl"之前使用版本中的数据。
#                                              [不打开] [仍要打开]
# ```
# **自动跑的时候没人点它** ✗ ⇒ 进程**没完整启动** ✓ ⇒ 注入那行永远不出现 ✓。
# ⚠️ 我为此**误判了两次** ✗✓：先怪"沙箱不给注入" ✗，再怪"Gatekeeper 拦签名" ✗ ——
#   **真凶是这个框** ✓（用户截图给我看才发现的 ✗）。
#
# ⇒ **换个 bundle id** ✓：macOS 就当它是**另一个 App** ✓ ⇒ 不弹这个框 ✓
#   （容器也跟着换 ⇒ 每次都是全新状态 ✓，对冒烟测试**正好** ✓）。
plutil -replace CFBundleIdentifier -string "com.aircontrol.server.mac.zhaoyu.mascheck" "$TAPP/Contents/Info.plist"
# ⚠️ 改 plist 必须在【重签之前】✗✓（这条踩过三次 ✓）
codesign --remove-signature "$TAPP" 2>/dev/null
N=0
while IFS= read -r f; do
    if file "$f" | grep -q "Mach-O"; then
        codesign --force --sign "$DIST" --entitlements /tmp/ac-mascheck-test.entitlements \
                 --timestamp --options runtime "$f" 2>/dev/null && N=$((N+1))
    fi
done < <(find "$TAPP/Contents" -type f \( -name "*.dylib" -o -name "jspawnhelper" -o -perm -u+x \) 2>/dev/null)
codesign --force --sign "$DIST" --entitlements /tmp/ac-mascheck-test.entitlements \
         --timestamp --options runtime "$TAPP" >/dev/null 2>&1
echo "  重签了 $N 个嵌套文件"

H="$HOME/Library/Containers/com.aircontrol.server.mac.zhaoyu.mascheck/Data/ac-mascheck"
rm -rf "$H" 2>/dev/null
LOG="$WORK/run.log"
"$TAPP/Contents/MacOS/AirControl" service --home "$H" --ws-port 18299 > "$LOG" 2>&1 &
PID=$!
sleep 120
ALIVE=0
ps -p "$PID" >/dev/null 2>&1 && ALIVE=1
kill "$PID" 2>/dev/null

if [ "$ALIVE" = "1" ]; then ok "沙箱里启动后 120 秒仍活着"; else
    bad "沙箱里【起来了就死】（★ 这正是那个被撤回的提交的毛病 ✗）"; fi

if grep -q "屏幕自检：采到的是真画面" "$LOG"; then ok "屏幕采集拿到真画面"; else
    bad "没采到画面（日志在 $WORK/run.log）"; fi
# ⚠️ **这条别写成"沙箱边界"** ✗✓（2026-10-02 改 ✓）：
#   它当初报 false 的真因是 **JNA 被 Gatekeeper 拦着**（见 docs §★★★ ✓），
#   不是"沙箱不给注入" ✗ —— 那个错误归因害我白提了一条 AX API 方案 ✓。
# ⚠️ **这是一条【硬判据】** ✗✓（2026-10-02 改 ✓）——
#   实测已证沙箱下【能】注入 ✓，所以读不到就是**真出问题了** ✓，不是"边界" ✗。
if grep -q "输入注入：click=true" "$LOG"; then ok "输入注入可用 ✓"; else
    bad "输入注入不可用 ✗ —— 按这个顺序查：" >&2
    echo "      1) 测试副本是不是 Gatekeeper 拦了（看签名身份是不是 Developer ID）" >&2
    echo "      2) libjnidispatch 打进包了吗？cfg 有 jna.nounpack 吗？" >&2
    echo "      3) **最后**才怀疑沙箱本身 ✗✓（它已实测可用 ✓）" >&2; fi

echo "──────────────────────────────────────────────────"
if [ "$FAIL" = "0" ]; then echo "✅ MAS 包体检通过 ✓"; else echo "❌ MAS 包体检【没过】✗ —— 别提交" >&2; fi
exit "$FAIL"

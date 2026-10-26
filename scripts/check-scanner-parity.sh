#!/usr/bin/env bash
#
# 守卫：**两个安全扫描器必须都能拦住同一件事**。
#
# ## 为什么需要它
#
# 敏感数据检查现在有两处扫描代码：
#   ① `scripts/check-artifact-safe.sh` —— 构建期，扫 app-image（安装器的内容）；
#   ② `scripts/publish-public.sh` 里的 `security_gate` —— 发布前，扫要发出去的文件。
#
# 两处**共用同一份规则**（`scripts/sensitive-patterns.txt`），所以规则不会漂。
# **但扫描的代码是两份** —— 一条路径被无意改弱（比如"解不开就当它干净"），
# 另一条不会知道。这正是"两处实现各自漂移"那类问题的标准形状。
#
# 所以这里种一个**真的敏感串**，然后问两边："你拦得住吗？" 两边都必须说要拦。
#
# ⚠️ 用真的敏感串（从规则文件里取第一条）而不是编一个 —— 编的串可能刚好不被某条规则命中，
# 那这个守卫就变成"看起来在测其实没测"。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

PATTERNS="scripts/sensitive-patterns.txt"
[ -f "$PATTERNS" ] || { echo "❌ 找不到 ${PATTERNS}" >&2; exit 2; }
SECRET="$(grep -vE '^#|^$' "$PATTERNS" | head -1)"
[ -n "$SECRET" ] || { echo "❌ 规则文件里没有有效规则" >&2; exit 2; }

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
V="9.9.9"

# 造一个"产物"：一个 jar（其实是 zip），里面藏着那条敏感串
mkdir -p "$TMP/app"
printf 'class Demo { // %s }\n' "$SECRET" > "$TMP/app/Demo.class"
mkdir -p "$TMP/dir"
# ⚠️ **不能用 `zip`** ✗✓（2026-09-26 实测 ✓）：Windows 的 Git Bash **不带 `zip`** ✓ →
# `zip: command not found` → jar 没造出来 → 扫描器扫了个空目录 ✓ →
# 报"**它放行了**"✗ —— 看起来像"安全闸被改弱了" ✓，而真相是**这项检查压根没跑** ✗。
# 用 python 打（标准库 ✓，两个平台都有 ✓ —— 这个仓库的守卫本来就依赖 python ✓）。
# ⚠️ 写 `python3` 而不是 `python` ✗✓（2026-09-26 修 ✓，macOS 上实测 ✓）：
# **全仓约定是 `python3`** ✓ —— Windows 上 `python3` 往往不存在 ✗，由 `scripts/lib-os.sh`
# 补一个同名函数顶上 ✓（见那里的注释 ✓）。而裸写 `python` 在 **macOS 上不存在** ✗ →
# 这一行失败 → jar 没造出来 → 扫描器扫了个空目录 → 报"它放行了" ✗
# —— 看起来像"**安全闸被改弱了**" ✗，和上面 `zip` 那个坑**一模一样** ✓。
python3 - "$TMP/app/Demo.class" "$TMP/dir/daemon.jar" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[2], "w", zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[1], "Demo.class")
PY
# ⚠️⚠️ **载体【不能再用 mac 的 zip**】✗✓（2026-09-28 改 ✓）：
#   `publish-public.sh` 从 2026-09-28 起**不再发 macOS 的 zip** ✓（只发 dmg ✓，
#   用户决定：「macos 不应该打包 zip，有 dmg 就够了」✓）——
#   它会在扫描**之前**就把那个文件**过滤掉** ✓ ⇒ 产物目录里**啥也没有** ✗ ⇒
#   安全闸会以「**IP 扫描器执行失败**」中止 ✗（**而不是「命中敏感规则」** ✗）⇒
#   这一项就报"两个扫描器行为不一致" ✗ —— **看起来像安全闸被改弱了 ✗，
#   而真相是【这项检查压根没扫到东西**】✓（和上面 `zip` ✗ ÷ `python` ✗ 那两个坑**同一族** ✓）。
#   ⇒ 换成一个**仍然会发**的产物名（linux 的 zip ✓）。
cp "$TMP/dir/daemon.jar" "$TMP/aircontrol-daemon-linux-x64-${V}.zip"
rm -rf "$TMP/app"

fail=0
skip_pub=0

# ⚠️ **发布闸那半在缺工具时明确跳过** ✗✓（2026-09-26 实测 ✓）：
# 它要 `gh`（GitHub CLI ✓）才能走完 ✓，而 Windows 上默认**没装** ✓ →
# 于是它失败的原因**永远**是"缺少 gh"✗ → 本脚本报"两个扫描器行为不一致"✗ ——
# 那看起来像"安全闸被改弱了" ✓，其实**发布闸那一半压根没跑** ✗（构建期那一半是真跑了的 ✓）。
# 所以：缺 gh 就把那一半标成**跳过**并说清 ✓，别把它算成不一致 ✗。
if ! command -v gh >/dev/null 2>&1; then
    skip_pub=1
    echo "⚠️  本机没有 \`gh\`（GitHub CLI）—— **发布闸那一半跳过** ✓" >&2
    echo "    （构建期扫描器那一半照跑 ✓；装了 gh 之后这里会自动恢复对比 ✓）" >&2
fi

echo "── ① 构建期扫描器（check-artifact-safe.sh）"
if ./scripts/check-artifact-safe.sh "$TMP/dir" >"$TMP/o1" 2>&1; then
    echo "   ❌ 它放行了 —— 种进去的敏感串没被拦住" >&2
    sed 's/^/     /' "$TMP/o1" | head -3 >&2
    fail=1
else
    echo "   ✓ 拦住了"
fi

echo "── ② 发布前扫描器（publish-public.sh 的 security_gate）"
# publish-public.sh 要一个产物目录；里面放那个含敏感串的 zip
mkdir -p "$TMP/arts"
cp "$TMP/aircontrol-daemon-linux-x64-${V}.zip" "$TMP/arts/"
if [ "$skip_pub" = "1" ]; then
    echo "   ⏭  跳过（本机没有 gh ✓）"
elif ./scripts/publish-public.sh "$V" --dir "$TMP/arts" --dry-run >"$TMP/o2" 2>&1; then
    echo "   ❌ 它放行了 —— 种进去的敏感串没被拦住" >&2
    tail -5 "$TMP/o2" | sed 's/^/     /' >&2
    fail=1
else
    if grep -q "命中敏感规则" "$TMP/o2"; then
        echo "   ✓ 拦住了（命中敏感规则）"
    else
        echo "   ⚠️  它失败了，但**不是**因为敏感数据 —— 这不算拦住。最后几行：" >&2
        tail -5 "$TMP/o2" | sed 's/^/     /' >&2
        fail=1
    fi
fi

# ── 第二轮：**IP 规则**这条维度 ─────────────────────────────────────────────
#
# ⚠️ 为什么单独一轮：这两个扫描器**能力差点不对等**过 —— 发布闸会扫 IP，
# 而构建期那个只扫规则文件。实测 0.1.54 的 dmg 被发布闸拦下、
# 构建期脚本却报"干净"。**只测规则文件那条路是不够的。**
echo "── ③ IP 规则：真 IP 两边都要拦"
mkdir -p "$TMP/ip"
# ⚠️ 文件名要**像真产物**：发布闸只扫 `*-<版本>.zip/apk/dmg/deb/msi` 那几类。
# 我第一版写成 `leak.txt` → 根本不在它的扫描范围内 → 得到"发布闸放行"的**假结论**。
#
# ⚠️⚠️ **载体不能再用 `.dmg`** ✗✓（2026-10-25 改 ✓，用户定的规矩逼出来的 ✓）：
#   「**苹果系只走 App Store**，Release 里不许出现苹果系」⇒ `publish-public.sh`
#   现在**按扩展名丢掉所有 `.dmg` / `.pkg`** ✓ ⇒ 产物目录被清空 ⇒ 发布闸
#   **根本没扫到东西** ⇒ 本项会报"发布闸放行了一个真 IP" ✓（**假红** ✓）。
#   ⇒ 换成一个**仍会发布**的类型：Linux 的 zip ✓。
#   用 `ZIP_STORED`（不压缩）打 —— 让那条 IP 在**原始字节**里也看得见 ✓，
#   这样"扫压缩包内部"和"扫原始字节"两条路都能被真正走到 ✓。
python3 - "$TMP/ip/AirControl-Server-Linux-x64-${V}.zip" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w", zipfile.ZIP_STORED) as z:
    z.writestr("note.txt", "连接 116.169.71.200 试试\n")
PY
if ./scripts/check-artifact-safe.sh "$TMP/ip/AirControl-Server-Linux-x64-${V}.zip" >"$TMP/i1" 2>&1; then
    echo "   ❌ 构建期扫描器放行了一个真 IP" >&2; fail=1
else
    echo "   ✓ 构建期扫描器拦住了"
fi
if [ "$skip_pub" = "1" ]; then
    echo "   ⏭  发布闸跳过（本机没有 gh ✓）"
elif ./scripts/publish-public.sh "$V" --dir "$TMP/ip" --dry-run >"$TMP/i2" 2>&1; then
    echo "   ❌ 发布闸放行了一个真 IP" >&2; fail=1
elif grep -q "真实 IP" "$TMP/i2"; then
    echo "   ✓ 发布闸拦住了"
else
    echo "   ⚠️  发布闸失败了，但不是因为 IP（这不算拦住）" >&2
    tail -3 "$TMP/i2" | sed 's/^/     /' >&2; fail=1
fi

echo "── ④ 版本号两边都不该拦（实测误报）"
mkdir -p "$TMP/ver"
printf '<jpackage-state version="17.0.20.1" platform="macOS">\n' > "$TMP/ver/n.bin"
if ./scripts/check-artifact-safe.sh "$TMP/ver/n.bin" | grep -q "真实 IP"; then
    echo "   ❌ 构建期扫描器把版本号当 IP 了" >&2; fail=1
else
    echo "   ✓ 构建期扫描器不误报"
fi

if [ "$fail" = "1" ]; then
    echo "❌ 两个扫描器的行为不一致（或有一个被改弱了）" >&2
    exit 1
fi
echo "✅ 两个扫描器都拦得住同一件事（规则文件 + IP 两条维度）"

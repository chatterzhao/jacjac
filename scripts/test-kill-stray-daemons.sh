#!/usr/bin/env bash
# **`kill-stray-daemons.sh` 的判据自测** ✓（2026-10-03 加 ✓✓）
#
# ## 为什么非要有它 ✗✓（**这是本笔存在的全部理由** ✓✓）
#
# 2026-10-03 实测 ✓：这个工具**一直是坏的** ✗ ——
# 它筛进程用的判据（命令行里的 `-Dapple.awt.UI`）**在那台机器上一个真进程都匹配不到** ✗✓，
# 唯一命中的是**工具自己那次调用** ✓ ⇒ 变量未绑定 ⇒ 报错 ⇒
# **却照样打印「✅ 没有跑飞的 Server服务端」** ✗✓ ⇒ 用户点名两次的那条泄露**从来没被拦过** ✓✓。
#
# ⚠️ 而它**没有测试** ✗ ⇒ 坏了**没人知道** ✓（门禁 28/28 全绿 ✓）。
# ⇒ 所以我第一次试着修它，**又把它改坏了**（`case` 那块语法错 ✗），
#   而"改坏了"这件事**也是跑一下才发现的** ✓ —— 不是测试发现的 ✗✓。
#
# ⇒ 本测试钉的就是那条**最要紧的判据** ✓✓：
# ```
#   ① 没有泄漏  ⇒ 必须说「没有跑飞的」✓
#   ② 种一个泄漏 ⇒ 必须说「发现 N 个」✓✓   ← ★ 这条才是"眼睛好不好使"的判据 ✓
# ```
# ⚠️ **② 是重点** ✗✓：只验 ① 的话，一个**永远说"干净"**的坏工具**也能过** ✓✓。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

TOOL="scripts/kill-stray-daemons.sh"
FAIL=0
note() { printf '  %s\n' "$*"; }

# ── ① 没有泄漏 ⇒ 必须说「没有跑飞的」✓ ─────────────────────────────
OUT="$(bash "$TOOL" 2>&1 || true)"
if printf '%s' "$OUT" | grep -qa "没有跑飞的"; then
    note "✓ a) 没有泄漏时说「没有跑飞的」✓"
else
    note "❌ a) 没有泄漏时没说「没有跑飞的」✗ —— 实际："
    printf '%s\n' "$OUT" | head -6 | sed 's/^/       /'
    FAIL=1
fi
# ⚠️ 而且**不许报错** ✗（报错说明枚举坏了 ⇒ 那个"没有跑飞的"是假的 ✓）
if printf '%s' "$OUT" | grep -qaE "unbound variable|command not found|syntax error"; then
    note "❌ a2) 它自己报错了 ⇒ 上面那句「没有跑飞的」是【假绿】✗"
    printf '%s\n' "$OUT" | grep -aE "unbound variable|command not found|syntax error" | head -3 | sed 's/^/       /'
    FAIL=1
else
    note "✓ a2) 它自己没报错 ✓（那个结论才是可信的 ✓）"
fi

# ── ② 种一个泄漏 ⇒ 必须说「发现 N 个」✓✓（★ 重点）─────────────────
# Windows 看不到 MSYS 的 exec -a；真起 java 才能同时满足两平台的进程形状。
LEAK_PID=""
FIXTURE_DIR="$(mktemp -d)" || exit 2
cleanup() {
    if [ -n "$LEAK_PID" ]; then
        kill -9 "$LEAK_PID" 2>/dev/null || true
        wait "$LEAK_PID" 2>/dev/null || true
    fi
    rm -rf "$FIXTURE_DIR"
}
trap cleanup EXIT
cat > "$FIXTURE_DIR/FakeLeak.java" <<'JAVA'
public class FakeLeak {
    public static void main(String[] args) throws Exception {
        Thread.sleep(120_000L);
    }
}
JAVA
JAVA_BIN="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
command -v "$JAVA_BIN" >/dev/null 2>&1 || JAVA_BIN=java
"$JAVA_BIN" -Dapple.awt.UIElement=true "$FIXTURE_DIR/FakeLeak.java" \
    dev.aircontrol.daemon.MainKt service --home /tmp/guard-selftest &
LEAK_PID=$!
sleep 2
if ! kill -0 "$LEAK_PID" 2>/dev/null; then
    note "⚠️ b) 造不出假泄漏 ⇒ 这条【没验到】✗（不是"通过"✗）"
    FAIL=1
else
    OUT2="$(bash "$TOOL" 2>&1 || true)"
    if printf '%s' "$OUT2" | grep -qa "发现 "; then
        note "✓ b) 种了泄漏就报「发现 N 个」✓✓（★ 眼睛好使 ✓）"
    else
        note "❌ b) 种了泄漏却说没有 ✗✗ —— 这就是那个"假绿"病 ✓"
        printf '%s\n' "$OUT2" | head -6 | sed 's/^/       /'
        FAIL=1
    fi
fi
# ── ③ ★★ 守卫【必须拦得住】✓✓（这才是"拦截好"那条 ✓）─────────────────
#
# ⚠️ 只验工具的"眼睛"是不够的 ✗✓：**守卫**才是门禁那一步 ✓ ——
#   2026-10-03 实测就撞到过：工具说有、而守卫走了另一条路说"干净" ✓✓。
# ⇒ 所以这一条直接测**守卫**：种上泄漏 ⇒ 它必须给非 0 ✓✓。
if kill -0 "$LEAK_PID" 2>/dev/null; then
    bash scripts/check-leaked-test-daemons.sh >/dev/null 2>&1
    rc=$?
    if [ "${rc}" != 0 ]; then
        note "✓ c) 种着泄漏时【守卫会红】✓✓（EXIT=${rc}）—— 门禁拦得住 ✓"
    else
        note "❌ c) 种着泄漏而守卫说"干净" ✗✗ —— 门禁【拦不住】✓"
        FAIL=1
    fi
else
    note "⚠️ c) 造不出假泄漏 ⇒ 这条【没验到】✗（不是"通过"✗）"
    FAIL=1
fi
cleanup; LEAK_PID=""
sleep 1
# 清掉之后守卫必须绿 ✓（不然它就是个"永远红"的守卫 ⇒ 大家学会忽略它 ✗）
bash scripts/check-leaked-test-daemons.sh >/dev/null 2>&1
if [ $? = 0 ]; then
    note "✓ d) 清了之后守卫会绿 ✓（不是"永远红"✓）"
else
    note "❌ d) 清了之后守卫还是红 ✗ —— 那它会变成"永远红"⇒ 大家学会忽略它 ✓"
    FAIL=1
fi

echo
if [ "$FAIL" != 0 ]; then
    echo "❌ 判据自测没过 ✗ —— 这个工具的结论【不能信】✓（别拿它的绿当绿 ✗）" >&2
    exit 1
fi
echo "✅ 判据自测通过 ✓（没有泄漏说干净 ✓／种了泄漏会报 ✓）"

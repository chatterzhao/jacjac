#!/usr/bin/env bash
#
# 守卫：**打包脚本的 bundle id 与 daemon 里那份副本不许漂移** ✓。
#
# ## 为什么需要它
#
# macOS 的 bundle id 在**两处各有一份** ✓（一个在 shell 里、一个在 Kotlin 里，跨语言共享不了常量 ✓）：
#
#   scripts/pack-daemon-jpackage.sh                      ← `--mac-package-identifier`（真正打进去的 ✓）
#   daemon/…/desktop/StatusWindow.kt  `MAC_BUNDLE_ID`    ← 判"我是不是那个打包好的 .app" ✓
#
# 漂移的症状**特别难发现** ✗✓：从访达双击Server服务端时，StatusWindow 认不出自己是打包好的应用 ⇒
# **窗口不弹** ✗ —— 用户看到的是「**双击了没反应**」✓（这正是 2026-09-27 那条真 bug 的样子 ✓），
# 而且**一句错都不报** ✗：连接码 / 二维码 / 权限状态全进了虚空 ✓，
# 开发者这边 stdout 也是干净的 ✓。**"看起来成功了"是本仓最忌讳的一类** ⇒ 用守卫钉死 ✓。
#
# 本仓对"同一条规则有两份实现"一律这么办 ✓（同 `check-version-parity.sh` /
# `check-merge-rule-parity.sh` / `check-scanner-parity.sh` ✓）—— 那三份的由来都是**已经漂移过一次** ✓。
#
# ## 判据怎么选
#
# 取**最终值**逐字比较 ✓：
#   · 脚本侧：`MAC_BUNDLE_ID="${AIRCONTROL_MAC_BUNDLE_ID:-<默认值>}"` ⇒ 取**默认那半** ✓
#     （比的是"发出去的包会带哪个 id" ✓，不是"shell 里出现过哪个字符串" ✓）；
#   · Kotlin 侧：`const val MAC_BUNDLE_ID = "…"` ✓。
#
# ⚠️ **不许用跨行匹配偷懒** ✗✓：本仓踩过 —— Kotlin 的 `=` 和值**可能分两行** ✓
#   （AGENTS.md §4 那条 ✓）。所以这里的正则允许 `=` 与值之间换行 ✓，自测里也钉了这条 ✓。
#
# ## 自己也得能被验（`--selftest`）
#
# 「永远绿的检查」是本仓踩过的坑 ✓（守卫在别的 worktree 里名字不存在 ⇒ 一直静悄悄绿 ✗）。
# 所以自带判据自测 ✓：故意改坏任一侧 ⇒ **必须报出差异** ✓；
# 声明被改名/搬走 ⇒ **必须报红**（而不是"没找到就算过" ✗）；`=` 与值分两行 ⇒ **仍要取到** ✓。
#
# 用法：scripts/check-bundle-id-parity.sh [--selftest]
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

PACK=scripts/pack-daemon-jpackage.sh
KT=daemon/src/main/kotlin/dev/aircontrol/daemon/desktop/StatusWindow.kt
for f in "$PACK" "$KT"; do
    [ -f "$f" ] || { echo "❌ 找不到 ${f}"; exit 1; }
done

# ⚠️ Windows（Git Bash）上 Python 的 stdout 默认 GBK ⇒ 带 ✅/❌ 的 print 会抛
# UnicodeEncodeError（看起来像"检查失败"，其实一个检查都没跑 ✓）。2026-09-26 实测 ✓。
export PYTHONIOENCODING="${PYTHONIOENCODING:-utf-8}"

python3 - "$PACK" "$KT" "$@" <<'PY'
import re
import sys

pack_path, kt_path = sys.argv[1], sys.argv[2]
selftest = "--selftest" in sys.argv[3:]


def pack_bundle_id(text):
    """取 `MAC_BUNDLE_ID="${AIRCONTROL_MAC_BUNDLE_ID:-<默认>}"` 里的**默认值**。

    没有环境变量兜底那层时（将来简化了写法 ✓）退回到直接取字面量 ✓。
    """
    m = re.search(r'MAC_BUNDLE_ID="\$\{AIRCONTROL_MAC_BUNDLE_ID:-([^}"]+)\}"', text)
    if m:
        return m.group(1)
    m = re.search(r'MAC_BUNDLE_ID="([^"$]+)"', text)
    return m.group(1) if m else None


def kt_bundle_id(text):
    """取 `const val MAC_BUNDLE_ID = "…"`。

    ⚠️ `=` 与值之间**允许换行** ✓（Kotlin 可以那么写 ✓，见 AGENTS.md §4 ✓）。
    """
    m = re.search(
        r'const\s+val\s+MAC_BUNDLE_ID\s*(?::\s*String\s*)?=\s*"([^"]+)"',
        text,
        re.DOTALL,
    )
    return m.group(1) if m else None


def verdict(pack_id, kt_id):
    """返回 `(过不过, 说明)` —— 自测与真跑**共用这一个判据** ✓。"""
    if pack_id is None:
        return False, f"❌ 在 {pack_path} 里找不到 MAC_BUNDLE_ID（声明被改名/搬走了？✗）"
    if kt_id is None:
        return False, f"❌ 在 {kt_path} 里找不到 `const val MAC_BUNDLE_ID`（改名/搬走了？✗）"
    if pack_id != kt_id:
        return False, (
            "❌ bundle id 漂移了：\n"
            f"     打包脚本（真正打进去的）：{pack_id}\n"
            f"     daemon 里那份副本        ：{kt_id}\n"
            "   ⇒ 症状是「从访达双击**不弹窗**」✗，而且**不报错** ✓ —— 两边改成一致再提交 ✓"
        )
    return True, f"✅ bundle id 一致：{pack_id}"


pack_text = open(pack_path, encoding="utf-8").read()
kt_text = open(kt_path, encoding="utf-8").read()


def check(p_text, k_text):
    return verdict(pack_bundle_id(p_text), kt_bundle_id(k_text))


if selftest:
    # 基线：改动前的真文件**必须判过** ✓ —— 不然"自测通过"什么都证明不了 ✓
    ok, msg = check(pack_text, kt_text)
    if not ok:
        print(f"❌ 自测前提不成立：真文件本身就没过 —— {msg}")
        sys.exit(1)

    good_id = pack_bundle_id(pack_text)
    cases = []

    # ① 打包脚本侧被改坏 ⇒ 必须报红 ✓
    cases.append((
        "打包脚本侧的 id 改了",
        check(pack_text.replace(good_id, "com.example.broken"), kt_text),
        False,
    ))
    # ② Kotlin 侧被改坏 ⇒ 必须报红 ✓
    cases.append((
        "daemon 里那份副本改了",
        check(pack_text, kt_text.replace(good_id, "com.example.broken")),
        False,
    ))
    # ③ 声明被删掉 ⇒ 必须报红（**不是**"没找到就算过" ✓）
    cases.append((
        "Kotlin 侧声明整个删掉",
        check(pack_text, re.sub(r"const\s+val\s+MAC_BUNDLE_ID[^\n]*\n", "", kt_text)),
        False,
    ))
    # ④ 打包脚本侧声明被删掉 ⇒ 必须报红 ✓
    cases.append((
        "打包脚本侧声明整个删掉",
        check(re.sub(r"MAC_BUNDLE_ID=.*\n", "", pack_text), kt_text),
        False,
    ))
    # ⑤ `=` 与值**分两行** ⇒ 仍要取到（AGENTS.md §4 那条坑 ✓）
    two_line = kt_text.replace(
        f'const val MAC_BUNDLE_ID = "{good_id}"',
        f'const val MAC_BUNDLE_ID =\n        "{good_id}"',
    )
    cases.append((
        "Kotlin 侧 `=` 与值分两行",
        check(pack_text, two_line),
        True,
    ))

    bad = 0
    for title, (got_ok, got_msg), want_ok in cases:
        if got_ok == want_ok:
            print(f"  ✓ 自测：{title} → 判为{'过' if got_ok else '红'}（符合预期 ✓）")
        else:
            bad += 1
            print(f"  ❌ 自测：{title} → 判为{'过' if got_ok else '红'}，"
                  f"期望{'过' if want_ok else '红'} ✗ —— 这条守卫抓不住这种情况 ✓")
    if bad:
        print(f"❌ 自测失败：{bad} 条判据不成立 ⇒ 这条守卫**不可信** ✓")
        sys.exit(1)
    print(f"✅ 自测通过（{len(cases)} 条判据都按预期动作 ✓）")
    sys.exit(0)

ok, msg = check(pack_text, kt_text)
print(msg)
sys.exit(0 if ok else 1)
PY

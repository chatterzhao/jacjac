#!/usr/bin/env bash
#
# 守卫：**App 与Server服务端那两份版本号比较不许漂移** ✓。
#
# ## 为什么需要它
#
# 「哪个版本更新」这个判断在**两处各有一份实现** ✓（跨 Gradle 工程，共享不了代码 ✓）：
#
#   daemon/src/main/kotlin/dev/aircontrol/daemon/dist/ReleaseFeed.kt   ← Server服务端 /update
#   app/shared/src/commonMain/kotlin/dev/aircontrol/app/update/Updater.kt ← App 自己查
#
# 而**两份回答会同时摆到用户面前** ✓：App 先问Server服务端 ✓，问不到才自己查 ✓
# ⇒ 两份一旦漂移，同一台手机上「检查更新」的答案会**随"Server服务端在不在"而变** ✗。
#
# 这个风险不是假想 ✓：本仓的合并规则那两份副本**已经漂移过一次** ✓
#（"界面条数对不上原始条数" 161 vs 140 那次 ✓，见 `check-merge-rule-parity.sh` ✓）；
# 而**2026-09-29 那个真 bug 恰好就长在这个函数里** ✗✓ ——
# 旧的 `compareVersions` 把 `0.2.0-rc1` 与 `0.2.0` 判成相等 ⇒ 预发布顶替了正式版 ✓。
# ⇒ 那次的修法必须**两边同时改对** ✓，这条守卫就是钉住"同时"两个字 ✓。
#
# ## 判据怎么选
#
# 比对的是**规范化后的函数体** ✓：去掉注释、空行、行首缩进，并把
# `internal `/`private ` 这类**可见性修饰**归一（两个模块的需要不同 ✓，
# 那不算规则不同 ✓）。**比的是规则本身** ✓，不是排版 ✓。
#
# ## 自己也得能被验（`--selftest`）
#
# 「永远绿的检查」是本仓踩过的坑 ✓（守卫在别的 worktree 里名字不存在 ⇒ 一直静悄悄绿 ✗）。
# 所以这里自带判据自测 ✓：故意改坏一份副本 ⇒ **必须报出差异** ✓；
# 函数被改名/搬走 ⇒ **必须报红**（而不是"没找到就算过" ✗）。
#
# 用法：scripts/check-version-parity.sh [--selftest]
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

DAEMON=daemon/src/main/kotlin/dev/aircontrol/daemon/dist/ReleaseFeed.kt
APP=app/shared/src/commonMain/kotlin/dev/aircontrol/app/update/Updater.kt
for f in "$DAEMON" "$APP"; do
    [ -f "$f" ] || { echo "❌ 找不到 $f"; exit 1; }
done

# ⚠️ Windows（Git Bash）上 Python 的 stdout 默认 GBK ⇒ 带 ✅/❌ 的 print 会抛
# UnicodeEncodeError（看起来像"检查失败"，其实一个检查都没跑 ✓）。2026-09-26 实测 ✓。
export PYTHONIOENCODING="${PYTHONIOENCODING:-utf-8}"

python3 - "$DAEMON" "$APP" "$@" <<'PY'
import difflib
import re
import sys

daemon_path, app_path = sys.argv[1], sys.argv[2]
selftest = "--selftest" in sys.argv[3:]
FUNCS = ("compareVersions", "splitVersion")


def body(path: str, name: str):
    """取出 `fun <name>(…) { … }` 的函数体（顶层函数，右花括号顶格 ✓）。"""
    src = open(path, encoding="utf-8").read()
    m = re.search(r"^(?:public |internal |private )?fun " + name + r"\(", src, re.M)
    if m is None:
        return None
    start = src.index("\n", m.start()) + 1
    try:
        end = src.index("\n}", start)
    except ValueError:
        return None
    return src[start:end]


def norm(text: str):
    """去掉注释/空行/缩进差异 ⇒ 只留**规则本身** ✓。"""
    out = []
    for line in text.split("\n"):
        line = re.sub(r"//.*$", "", line).strip()
        if line:
            out.append(re.sub(r"\s+", " ", line))
    return out


bodies = {}
missing = []
for name in FUNCS:
    a, b = body(daemon_path, name), body(app_path, name)
    if a is None or b is None:
        # ⚠️ 找不到 = **报红**，不是"没什么可比的就算过" ✗（本仓那个"永远绿"的教训 ✓）
        missing.append(f"{name}（{'Server服务端' if a is None else 'App'}那份没找到）")
        continue
    bodies[name] = (norm(a), norm(b))

if missing:
    print("❌ 这些函数在一边找不到 —— 改名或搬走了？守卫必须跟着搬：")
    for m in missing:
        print(f"    · {m}")
    sys.exit(1)


def diff_of(pair):
    a, b = pair
    return list(difflib.unified_diff(a, b, "daemon", "app", lineterm=""))


if selftest:
    # 判据自测：把一份副本**故意改坏** ⇒ 必须报出差异 ✓
    name = FUNCS[0]
    a, b = bodies[name]
    broken = list(b)
    for i, line in enumerate(broken):
        if line.startswith("if (preA.isEmpty()) return"):
            broken[i] = "if (preA.isEmpty()) return 999   // ← 故意改坏"
            break
    else:
        print(f"❌ 自测失败：{name} 里找不到那句可以改坏的判断（守卫的实现变了？）")
        sys.exit(1)
    if not diff_of((a, broken)):
        print("❌ 自测失败：故意改坏了却**没报出差异** —— 这条守卫是个永远绿的摆设 ✗")
        sys.exit(1)
    print(f"  ✅ 判据自测：故意改坏 {name} ⇒ 报出了差异 ✓")
    # 顺带自测"找不到就报红"那条路 ✓
    if body(app_path, "compareVersionsRenamed"):
        print("❌ 自测失败：不存在的函数居然取到了内容 ✗")
        sys.exit(1)
    print("  ✅ 判据自测：函数找不到 ⇒ 会被报红（不是静悄悄放过）✓")
    sys.exit(0)

bad = 0
for name, pair in bodies.items():
    if pair[0] == pair[1]:
        print(f"  ✅ {name}：两份规则一致（{len(pair[0])} 行规范化后逐行相同 ✓）")
    else:
        print(f"❌ {name}：两份规则**不一致** —— 同一台手机上答案会随「Server服务端在不在」而变 ✗")
        for line in diff_of(pair)[:40]:
            print("    " + line)
        bad = 1

if bad:
    print()
    print("改一处就必须改另一处（两边是同一份规则的两份副本）✗", file=sys.stderr)
    sys.exit(1)
print()
print("版本号比较：两份实现一致（App ＋ Server服务端）。")

# ⚠️⚠️ 下面这半段管的是【另一件事】✗✓（2026-10-01 加 ✓）：
# 上面管「两份**比较实现**一致」✓ —— 那是**逻辑** ✓；
# 这半段管「**版本号本身**到底是几」✓ —— 那是**值** ✓。
#
# ## 为什么要加 ✗
#
# 版本号有**三份副本** ✓（不是文档一直说的两份 ✗）：
#   daemon/.../AirMessage.kt        DAEMON_VERSION
#   app/.../AirMessage.kt           CLIENT_VERSION
#   app/iosApp/iosApp/Info.plist    CFBundleShortVersionString   ← ★ 这一份【没人管过】✗
#
# **实测（2026-10-01）**：iOS 那份**停在 `0.2.3`** ✗，而代码已经到 `0.2.5` ✗
# ⇒ **同一个 App 会自报两个版本号** ✗✓。
#
# ## 后果不是「显示难看」✗
#
# **App 内部自报的（`CLIENT_VERSION`）和系统读到的（`CFBundleShortVersionString`）
# 会不一致** ✓ ⇒ **更新检查 / 商店版本 / 用户看到的，三处说法能各不相同** ✗
# —— 正是本仓最恨的那种**「静默不一致」** ✓。
# ⚠️ 而它**没有任何守卫管** ✗✓：`bump-version.sh` 只改那两处 Kotlin ✗、
# 文档里也只列了两处 ✗ ⇒ **它会一路发出去** ✗。
#
# ## 判据 ✓
#
# **三处必须逐字相同** ✓ ⇒ 不同就报红 ✓，**并且把三个值都打出来** ✓
#（**只喊「不一致」没用** ✗ —— 得让人一眼看出**是哪一份落后了** ✓）。
import re as _re
import pathlib


def _grab(path, pat):
    try:
        txt = pathlib.Path(path).read_text(encoding="utf-8")
    except OSError:
        return None
    m = _re.search(pat, txt)
    return m.group(1) if m else None


trio = {
    "daemon DAEMON_VERSION": _grab(
        "daemon/src/main/kotlin/dev/aircontrol/daemon/protocol/AirMessage.kt",
        r'DAEMON_VERSION:\s*String\s*=\s*"([^"]+)"'),
    "app CLIENT_VERSION": _grab(
        "app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol/AirMessage.kt",
        r'CLIENT_VERSION:\s*String\s*=\s*"([^"]+)"'),
    "iOS CFBundleShortVersionString": _grab(
        "app/iosApp/iosApp/Info.plist",
        r"CFBundleShortVersionString</key>\s*<string>([^<]+)</string>"),
}

print()
for _k, _v in trio.items():
    print(f"  {'✅' if _v else '❌'} {_k} = {_v if _v else '（没读到 ✗）'}")

_missing = [_k for _k, _v in trio.items() if not _v]
if _missing:
    print(f"❌ 上面这几处【没读到】✗：{_missing} —— 路径改了？守卫失效了 ✗", file=sys.stderr)
    sys.exit(1)

_vals = {_v for _v in trio.values()}
if len(_vals) != 1:
    print()
    print("❌ **三处版本号不一致** ✗ —— 同一个 App 会自报三个数 ✗", file=sys.stderr)
    print("   改的时候【三处一起改】✓（`scripts/bump-version.sh` 就是为这个存在的 ✓）", file=sys.stderr)
    sys.exit(1)
print(f"  ✅ 三处同号（{_vals.pop()}）✓ —— App 自报的和商店读到的是一回事 ✓")
PY

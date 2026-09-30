#!/usr/bin/env bash
#
# 守卫：**我们真要发的每个产物，发布脚本里至少得有一个模式认得出它** ✓
#
# ## 为什么需要它（2026-09-30 —— 同一族在这一天里咬了【六次】✗✓）
#
# 产物改过名（"产物改名第一批"那次 ✓），而"**按产物名匹配**"的地方散在发布脚本里 ✓
# ⇒ **漏一处就是"静默不匹配"** ✗✓：不报错、不崩 ✓，只是那个平台的**字段 / 过滤 / 断言
# 悄悄不生效** ✓ —— 比崩更难查 ✓（崩了至少知道有事 ✓）。
#
# 实测撞到的三次 ✓：
#   · `latest.json` 里**整条 `macos` 都没了** ✗ ⇒ macOS 用户在「检查更新」里拿不到直链 ✓；
#   · `android` 的 `minSdk` **抠不出来** ✗（旧名字里有 `min7` ✓，新名字里没有 ✓）；
#   · 三处 `ls …` 断言**被整条跳过** ✗ ⇒ "**看着在断言、其实没断言**" ✓。
#
# 而每次的现象都是**同一句话** ✓：**模式一个都匹配不上** ✗。
# 名字换过之后仍在用的写法（都是"大小写"或"旧前缀" ✗）：
#   `*-silicon-*`（而产物是 `-Apple-**S**ilicon-` ✓）、
#   `*linux*`（而产物是 `-**L**inux-` ✓）、
#   `AirControl-macos*.dmg`（而产物是 `AirControl-Server-macOS-…` ✓）、
#   `aircontrol-daemon-*.zip`（**上一代的整套名字** ✓）。
#
# ## 判据怎么定的（**这一条很关键** ✗✓）
#
# **不去猜"哪些模式是废的"** ✗ —— 历史名字的过滤是**有意留着的** ✓
# （比如"丢掉 macOS 的 zip"那条 ✓），照"匹配不上就报"会**一堆误报** ✓，
# 而**会误报的守卫等于没有守卫** ✗（人就不看了 ✓）。
#
# ⇒ 反过来问 ✓：**我们真要发的那几个产物，有没有模式认得出它？**
#   —— 每个平台一条断言 ✓，认不出就红 ✓。
#   macOS 那次正是"**一条都没有**" ✗ ⇒ 这条守卫当时就会红 ✓。
#
# ## ⚠️ 匹配用**真的 `case`** ✗✓
#
# 不把 glob "翻译成正则"去比 ✓ —— 那会引入**"测的和跑的不是一回事"** ✓，
# 而那正是这条守卫要防的病 ✓。这里直接把模式喂给 `case` ✓，**和发布脚本用的是同一套语义** ✓。
# ## ⚠️ 它的边界（**说清楚，别高估它** ✗✓）
#
# 它只回答一个问题：**"有没有模式认得出这个产物名"** ✓。
# **不回答**"那条 arm 里有没有真的把字段赋上" ✗ —— 实测自测时踩到过：
# 把 `*-[Ss]ilicon-*` 改回 `*-silicon-*`（**arm 内部的架构判定坏了** ✗），
# 守卫**仍然是绿的** ✓ —— 因为**模式本身还匹配得上** ✓，坏的是里面的 `d_arch` 判断 ✓。
# ⇒ 那一类（arm 内部的逻辑）得靠**别的手段** ✓：端到端的发布 dry-run ＋ 断言 ✓
#   （本仓已经有：`publish-public.sh` 里那三条"有 X 产物就必须有 X 字段"✓）。
# ⇒ 这条守卫专管**模式与产物名脱节** ✓ —— 而那一族已经咬过**六次** ✗✓。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

PUB="scripts/publish-public.sh"
[ -f "$PUB" ] || { echo "❌ 找不到 $PUB ✗" >&2; exit 2; }

# ── 真产物名 ────────────────────────────────────────────────────────────────
#
# 来源：`pack-daemon.sh` 的命名规则（macOS / Linux / Windows ✓）
#      ＋ Gradle 出来的 APK 名（`AirControl-Client-Android-v<版本>.apk` ✓）。
# ⚠️ **版本号用占位** ✓ —— 模式里本来就不该绑死某个版本号 ✓。
NAMES=(
    "AirControl-Client-Android-v0.2.4.apk"
    "AirControl-Server-Linux-x64-v0.2.4.zip"
    "AirControl-Server-macOS-Apple-Silicon-v0.2.4.dmg"
    "AirControl-Server-macOS-Apple-Silicon-v0.2.4.zip"
    "AirControl-Server-Windows-x64-v0.2.4.msi"
)

# ── 从发布脚本里抠出"按产物名匹配"的模式 ────────────────────────────────────
#
# 只看 `write_latest_json()` 里那段 `case` ✓ —— 各平台的字段就是从那儿来的 ✓
#（`latest.json` 少了哪一条，用户就少一条直链 ✓）。
# ⚠️⚠️ **`case` 的模式有两种写法** ✗✓ —— 我第一版只抠了 `AirControl*` 那种 ✓，
#   漏了 `*` 开头的（**而 Windows 的 msi 正是靠 `*.msi)` 收的** ✓）
#   ⇒ 于是守卫**报了个假警报** ✗（说"没有模式认得出 msi" ✗），
#   害我又去加了一条**重复分支**（`case` 取第一个匹配 ⇒ 那条是死代码 ✗）。
#   ⇒ 教训：**守卫报红时，先怀疑守卫自己** ✗✓ —— 它和被测代码一样会错 ✓。
PATTERNS="$(awk '/^write_latest_json\(\) \{/,/^\}/' "$PUB" \
    | grep -oE '^[[:space:]]+[^#[:space:]][^)]*\)[[:space:]]*$' \
    | sed 's/^[[:space:]]*//; s/[[:space:]]*)$//' || true)"

if [ -z "$PATTERNS" ]; then
    echo "❌ 一条模式都没抠出来 ✗ —— 大概率是 `write_latest_json` 的写法变了 ✓" >&2
    echo "   （这条守卫本身要看清楚：**抠不到 ≠ 没问题** ✗）" >&2
    exit 1
fi

echo "  从 $PUB 抠到 $(printf '%s\n' "$PATTERNS" | grep -c .) 条模式 ✓"
echo

fail=0
for name in "${NAMES[@]}"; do
    hit=""
    while IFS= read -r pat; do
        [ -n "$pat" ] || continue
        # ⚠️ **真的 `case`** ✓（和发布脚本同一套语义 ✓，不是翻译成正则 ✗）
        case "$name" in
            $pat) hit="$pat"; break ;;
        esac
    done <<< "$PATTERNS"

    if [ -n "$hit" ]; then
        printf '  ✅ %-52s ← %s\n' "$name" "$hit"
    else
        printf '  ❌ %-52s ← 【没有任何模式认得出它】✗\n' "$name"
        fail=1
    fi
done

echo
if [ "$fail" = "0" ]; then
    echo "  ✓ 每个真要发的产物都有模式认得出 ✓"
else
    # ⚠️ 别在双引号里用反引号 ✗✓ —— 会被当成**命令替换** ✓
    #   （我第一版就这么写了，跑起来报 `latest.json: command not found` ✓）
    echo "  ❌ 有产物认不出来 —— 也就是说：**它对应的那条 latest.json 字段/过滤/断言会静默失效** ✗" >&2
    echo "     修法：在 $PUB 的 write_latest_json 里补一条能匹配的模式 ✓" >&2
    echo "     ⚠️ 写法上：**别赌大小写** ✗（这一族六次全是它 ✓）——" >&2
    echo "        用字符类（如 \`*-[Ss]ilicon-*\` ✓）或干脆用 \`*<版本>*\` 这种不挑前后缀的 ✓。" >&2
fi
exit "$fail"

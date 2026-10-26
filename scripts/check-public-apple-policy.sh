#!/usr/bin/env bash
#
# **苹果系只走 App Store** —— 公开仓（GitHub / Gitee）里不许出现"下载苹果包"的路 ✓。
#
# ## 这条规矩是谁定的、为什么 ✗✓（2026-10-25 用户 ✓）
#
# 用户原话：「**苹果系只走商店路线。我们本地安装是因为我们是开发者。
# 不允许在 github，gitee 的 release 界面出现苹果系，检查**」✓✓
#
# ## 为什么需要一条守卫 ✗
#
# 发布脚本**已经**会把文件名带 `macOS` 的产物扔掉 ✓
# （`publish-public.sh` 里那段 `AIRCONTROL_KEEP_MACOS` 注释 ✓），
# **但"下载指引"是另一条路** ✗✓：
#   · `dist/public-repo/install.sh` 在 macOS 上会去 Release 下
#     `aircontrol-daemon-macos-*` ✗ —— 而那个文件**永远不会存在** ✓
#     ⇒ 用户/agent 照着做只会得到"两个源都下载失败" ✓（看起来像我们漏发了 ✓）；
#   · `docs/install-server.md` 与 `aircontrol-skill.md` 里**列着** macOS 的 zip 文件名 ✗
#     ⇒ 等于公开承诺"这儿有苹果包" ✓✓。
# 2026-10-25 实测：这三处**同时**存在 ✓（见下面这条守卫第一次跑的输出 ✓）。
#
# ## 判据（离线、确定 ✓）
#
# ```
# ① dist/public-repo 下（除历史文件外）不许出现**苹果产物的下载名**：
#      aircontrol-daemon-macos* ／ AirControl-Server-macOS* ／ macos-min<数字>*
#      ／ releases/download/…macos…（大小写不敏感 ✓）
# ② install.sh 的 Darwin 分支**必须拒绝**，且要指向 Mac App Store ✓
#    （`Darwin) OS=macos` 这种"接着往下装"的写法 ✗）
# ③ latest.json 里不许有 macos / dmg 的下载项 ✓
# ④ README 的 macOS 那行**必须**给 App Store 链接 ✓
# ```
#
# ⚠️ **不是"全仓禁言 macOS"** ✗✓：运行时提示（`brew install tmux` ✓、屏幕录制权限 ✓、
#    `ipconfig getifaddr en0` ✓）**全都要留** ✓ —— 它们是在讲"装好之后怎么用"，
#    不是"去哪儿下苹果包" ✓。`CHANGELOG.md`（历史记录 ✓）与 `THIRD-PARTY.json`
#    （tmux 的许可与平台清单 ✓）也**不扫** ✓ —— 前者是历史、后者是合规信息 ✓。
#
# 用法：
#   bash scripts/check-public-apple-policy.sh
#   bash scripts/check-public-apple-policy.sh --self-test   # 判据自测（种一个违例，必须红 ✓）
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2
PUB="dist/public-repo"

# 出现这些形状，就等于公开承诺"有苹果包可下" ✓（都带足够特征，不会误报运行时提示 ✓）
BAD_PATTERNS=(
    'aircontrol-daemon-macos'
    'AirControl-Server-macOS'
    'macos-min[0-9]'
    'releases/download/[^ )"'"'"']*macos'
)

scan() {   # scan <目录> ⇒ 把违例打到 stdout，返回命中条数 ✓
    local dir="$1" hits=0 f
    while IFS= read -r f; do
        local rel="${f#"$dir"/}"
        case "$rel" in
            CHANGELOG.md|THIRD-PARTY.json) continue ;;   # 历史 / 合规清单 ✓
        esac
        local p
        for p in "${BAD_PATTERNS[@]}"; do
            local m
            m="$(grep -inE -m1 "$p" "$f" 2>/dev/null)" || true
            if [ -n "$m" ]; then
                echo "  ❌ ${rel}：$m"
                hits=$((hits + 1))
            fi
        done
    done < <(find "$dir" -type f \( -name '*.md' -o -name '*.sh' -o -name '*.json' \) | sort)
    return "$hits"
}

if [ "${1:-}" = "--self-test" ]; then
    T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
    mkdir -p "$T/pub"
    printf '到 releases 下 aircontrol-daemon-macos-min11-arm64-1.0.0.zip\n' > "$T/pub/violation.md"
    out="$(scan "$T/pub")"; rc=$?
    if [ "$rc" -eq 0 ]; then
        echo "❌ 自测失败：种了违例，扫描竟然没报 ✗（这条守卫的眼睛是瞎的）" >&2
        exit 1
    fi
    echo "  ✓ 自测：种了违例会报（命中 ${rc} 条 ✓）"
    printf '运行时提示：brew install tmux ／ 屏幕录制权限\n' > "$T/pub/ok.md"
    mkdir -p "$T/ok"
    mv "$T/pub/ok.md" "$T/ok/"
    rm -f "$T/pub/violation.md"
    out="$(scan "$T/ok")"; rc=$?
    if [ "$rc" -ne 0 ]; then
        echo "❌ 自测失败：正常运行时提示被判违规 ✗（假红比不报更糟）" >&2
        echo "$out"
        exit 1
    fi
    echo "  ✓ 自测：运行时提示不误报 ✓"
    echo "✅ 判据自测通过 ✓"
    exit 0
fi

fail=0

# ── ① 下载名 ────────────────────────────────────────────────
echo "── ① 公开仓里没有苹果产物的下载名 ──"
scan "$PUB" || fail=1

# ── ② install.sh 必须挡住 macOS ─────────────────────────────
echo "── ② install.sh 在 macOS 上必须拒绝 ──"
if [ ! -f "$PUB/install.sh" ]; then
    echo "  ❌ 找不到 $PUB/install.sh" >&2; fail=1
else
    if grep -q 'Darwin) OS=macos' "$PUB/install.sh"; then
        echo "  ❌ install.sh 还在 Darwin 上接着装（会去 Release 下苹果包）✗" >&2; fail=1
    else
        echo "  ✓ 没有 Darwin) OS=macos"
    fi
    if grep -q 'Mac App Store' "$PUB/install.sh"; then
        echo "  ✓ 明确指向 Mac App Store"
    else
        echo "  ❌ install.sh 的 macOS 分支没把用户指去 Mac App Store ✗" >&2; fail=1
    fi
fi

# ── ③ latest.json 不许有苹果下载项 ──────────────────────────
echo "── ③ latest.json 没有苹果下载项 ──"
if [ -f "$PUB/latest.json" ]; then
    if grep -qiE '"(macos|dmg|pkg)"|\.dmg|\.pkg' "$PUB/latest.json"; then
        echo "  ❌ latest.json 里出现了苹果下载项：$(grep -inE '"(macos|dmg|pkg)"|\.dmg|\.pkg' "$PUB/latest.json")" >&2
        fail=1
    else
        echo "  ✓ 只有 android / 发布页链接"
    fi
else
    echo "  ❌ 找不到 $PUB/latest.json" >&2; fail=1
fi

# ── ④ README 的 macOS 指向 App Store ────────────────────────
echo "── ④ README 的 macOS 行指向 App Store ──"
if [ -f "$PUB/README.md" ]; then
    if grep -q 'apps.apple.com' "$PUB/README.md"; then
        echo "  ✓ 有 App Store 链接"
    else
        echo "  ❌ README 没给 macOS 用户 App Store 链接 ✗" >&2; fail=1
    fi
else
    echo "  ❌ 找不到 $PUB/README.md" >&2; fail=1
fi

# ── ⑤ 发布脚本要按扩展名兜底（不能只认 `macOS` 这个词）──────
#
# 现场（2026-10-25）：`publish-public.sh` 那时只丢**文件名里带 `macOS`** 的产物 ✗ ——
# 一个叫 `...-Apple-Silicon-v0.2.11.dmg` 的包会**直接漏进 Release** ✓。
# 所以除了"扫公开仓"，还要钉住发布器的**最后一道网**确实有扩展名规则 ✓。
echo "── ⑤ 发布脚本按扩展名兜底 ──"
if grep -qE '\*\.dmg\|\*\.pkg\)' scripts/publish-public.sh 2>/dev/null; then
    echo "  ✓ publish-public.sh 会丢掉 .dmg / .pkg（不管它叫什么名字）"
else
    echo "  ❌ publish-public.sh 没有按扩展名丢 .dmg / .pkg ✗ —— 名字一换就能漏进 Release" >&2
    fail=1
fi

echo
if [ "$fail" -ne 0 ]; then
    echo "❌ 苹果系只走 App Store —— 上面这些是**公开可下载**的苹果指引，删掉/改成 App Store ✗" >&2
    exit 1
fi
echo "✅ 公开仓没有任何苹果系下载指引（macOS / iOS 只指向 App Store）✓"

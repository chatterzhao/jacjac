#!/usr/bin/env bash
#
# 守卫：Gitee「同名附件就跳过」这条判据 —— **`+` 与空格**。
#
# ## 这条守卫守的是一个真实事故（2026-09-29，v0.2.0 补发）
#
# 本地文件叫 `AirControl-macos11+-silicon-0.2.0.dmg` ✓（带 `+` ✓），
# 而 **Gitee 会把附件名里的 `+` 规范化成一个空格** ✗✓ ——
# 它报回来的是 `AirControl-macos11 -silicon-0.2.0.dmg` ✓。
#
# 于是发布脚本里那句"本地名 `grep -Fxq` 比已有名"**永远比不上** ✗
# ⇒ 每次重跑都**再挂一份同名附件** ✓ ⇒ 实测 v0.2.0 的 dmg 在 Gitee 上**有两条**
# （`curl …/releases/tags/v0.2.0` 的 `assets` 里两个一模一样的名字 ✓，2026-09-29 亲眼核过 ✓）。
#
# 而 Gitee **没有附件级删除接口** ✗（`assets` 只有 name / browser_download_url ✓）
# ⇒ 多挂的那份**删不掉** ✓ ⇒ 判据必须在上传**之前**就对 ✓。
#
# ## 这个守卫怎么保证"测的就是跑着的那份"
#
# 判据本体在 `scripts/lib-gitee-assets.sh` ✓，**发布脚本 source 同一份** ✓。
# 守卫直接 source 它、打真函数 ✓；最后一步再检查**接线**（发布脚本确实用这个函数 ✓）——
# 不做这一步的话，把发布脚本里那段改回内联，守卫会照样全绿 ✓。
#
# 全程**不碰网络** ✓：已有附件名由夹具直接给（就是 Gitee 报回来的那个真名字 ✓）。
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

LIB=./scripts/lib-gitee-assets.sh
[ -f "$LIB" ] || { echo "❌ 找不到 $LIB"; exit 1; }
# shellcheck source=lib-gitee-assets.sh
. "$LIB"
command -v gitee_asset_present >/dev/null || { echo "❌ $LIB 里没有 gitee_asset_present"; exit 1; }

fail=0

# want <说明> <期望：present|absent> <已有清单> <本地名>
want() {
    local desc="$1" expect="$2" existing="$3" name="$4"
    if gitee_asset_present "$existing" "$name"; then
        got=present
    else
        got=absent
    fi
    if [ "$got" = "$expect" ]; then
        echo "  ✅ ${desc}"
    else
        echo "❌ ${desc} —— 期望 ${expect}，实际 ${got}"
        fail=1
    fi
}

# ── ① 事故原样：Gitee 报回来的名字是**空格**，本地是 `+` ⇒ 必须判"已有"（跳过）──
# 夹具就是 2026-09-29 从 Gitee API 上抄下来的真名字 ✓（v0.2.0 那两条之一 ✓）。
want 'Gitee 的「空格」与本地「+」认成同一个（v0.2.0 事故原样）' \
    present 'AirControl-macos11 -silicon-0.2.0.dmg' \
            'AirControl-macos11+-silicon-0.2.0.dmg'

# ── ② 真的不在清单里 ⇒ 必须传（不能因为"规范化"就把该传的吞掉）──
want "清单里没有它 ⇒ 该传" \
    absent 'aircontrol-daemon-linux-x64-0.2.0.zip' \
           'AirControl-macos11+-silicon-0.2.0.dmg'

# ── ③ 清单是空的（查询失败 / 新 release）⇒ 必须传 ──
# 「查不到」绝不能当成「都在」✗ —— 本项目在这条上栽过（0.1.57 那次把"没核成"判成"不够"✓）。
want "清单为空（没查到）⇒ 该传，不能当成『都在』" \
    absent '' 'AirControl-macos11+-silicon-0.2.0.dmg'

# ── ④ 整行精确：`…-0.2.0.dmg` 不能匹配上 `…-0.2.0.dmg.sig` ──
# 附件名之间常常只差一个后缀 ✓，拿子串/前缀匹配就会把那一个漏传 ✗。
want "只差后缀的两个名字不许互相匹配（整行精确）" \
    absent 'AirControl-macos11 -silicon-0.2.0.dmg' \
           'AirControl-macos11+-silicon-0.2.0.dmg.sig'
want "同上，反向也不能匹配" \
    absent 'AirControl-macos11 -silicon-0.2.0.dmg.sig' \
           'AirControl-macos11+-silicon-0.2.0.dmg'

# ── ⑤ 多行清单（真实形态：一次取回所有已有附件名）──
want "多行清单里第 3 行命中 ⇒ 跳过" \
    present 'aircontrol-daemon-linux-x64-0.2.0.zip
aircontrol-app-android-min7-0.2.0.apk
AirControl-macos11 -silicon-0.2.0.dmg
SHA-256SUMS' \
    'AirControl-macos11+-silicon-0.2.0.dmg'
want "多行清单里没有 ⇒ 该传" \
    absent 'aircontrol-daemon-linux-x64-0.2.0.zip
SHA-256SUMS' \
    'AirControl-macos11+-silicon-0.2.0.dmg'

# ── ⑥ 接线：发布脚本必须用**这一份**判据（否则守卫测的是死代码）──
PUB=./scripts/publish-public.sh
if grep -q 'scripts/lib-gitee-assets.sh' "$PUB" && grep -q 'gitee_asset_present' "$PUB"; then
    echo "  ✅ publish-public.sh 用的是这一份判据（source + 调用都在）"
else
    echo "❌ publish-public.sh 没有用 $LIB 里的 gitee_asset_present —— 守卫测的不是跑着的那份"
    fail=1
fi

if [ "$fail" != 0 ]; then
    echo
    echo "Gitee 附件名判据不过 —— 别发版（重传的附件在 Gitee 上删不掉）。" >&2
    exit 1
fi
echo
echo "Gitee 附件名判据全过（7 条行为用例 ＋ 1 条接线）。"

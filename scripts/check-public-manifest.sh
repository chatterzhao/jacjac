#!/usr/bin/env bash
#
# 守卫：公开仓的 latest.json 不许把机型门槛（minOs）写成空串。
#
# ## 为什么要有它（2026-10-30，0.2.10 的事故）
#
# App 的「检查更新」读这个文件；`releases.android.minOs` 用来判断
# 「这个包这台老设备装不装得上」。0.2.10 发布时，那台机器没装 aapt2 ⇒
# `publish-public.sh` 按"读不到就留空"把一直是 24 的值写成了 `""`（511ab478）。
# 而四天前（28a9705）刚为同一件事修过一次 —— 靠人记着会再犯，所以钉成机器判据。
#
# 用法：
#   scripts/check-public-manifest.sh              # 查 dist/public-repo/latest.json
#   scripts/check-public-manifest.sh <文件>       # 查指定文件
#   scripts/check-public-manifest.sh --selftest   # 验判据本身（正常 / 空值 / 坏 JSON）
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2
export PYTHONIOENCODING="${PYTHONIOENCODING:-utf-8}"

verify() {
    python3 - "$1" <<'PY'
import json
import re
import sys

path = sys.argv[1]
try:
    with open(path, encoding="utf-8") as f:
        data = json.load(f)
except Exception as e:
    print(f"❌ {path} 读不了或不是合法 JSON：{e}")
    sys.exit(1)

fail = 0
for key in ("client", "daemon"):
    if not str(data.get(key, "")).strip():
        print(f"❌ latest.json 缺少 {key} 版本号")
        fail = 1
rel = data.get("releases")
if not isinstance(rel, dict):
    print("❌ latest.json 缺少 releases 对象")
    sys.exit(1)
for key in ("android", "macos", "macosIntel"):
    item = rel.get(key)
    if not isinstance(item, dict):
        continue
    name = str(item.get("file", "")).strip()
    min_os = str(item.get("minOs", "")).strip()
    if not name:
        print(f"❌ releases.{key} 缺 file")
        fail = 1
    elif not re.fullmatch(r"[0-9]+", min_os):
        print(f"❌ releases.{key}.minOs 是 {min_os!r} —— 有包就必须写真实门槛（0.2.10 曾被抹成空）")
        fail = 1
    else:
        print(f"  ✅ releases.{key}: minOs={min_os} file={name}")
sys.exit(1 if fail else 0)
PY
}

if [ "${1:-}" = "--selftest" ]; then
    tmp="$(mktemp -d)"
    trap 'rm -rf "$tmp"' EXIT
    printf '{"client":"0.0.0","daemon":"0.0.0","releases":{"android":{"minOs":"24","file":"x.apk"}}}' > "$tmp/good.json"
    printf '{"client":"0.0.0","daemon":"0.0.0","releases":{"android":{"minOs":"","file":"x.apk"}}}' > "$tmp/empty.json"
    printf 'not json' > "$tmp/broken.json"
    fail=0
    if verify "$tmp/good.json" >/dev/null; then echo "  ✅ 正常清单通过"; else echo "❌ 正常清单被判红"; fail=1; fi
    if verify "$tmp/empty.json" >/dev/null 2>&1; then echo "❌ 空 minOs 被判绿"; fail=1; else echo "  ✅ 空 minOs 被判红"; fi
    if verify "$tmp/broken.json" >/dev/null 2>&1; then echo "❌ 坏 JSON 被判绿"; fail=1; else echo "  ✅ 坏 JSON 被判红"; fi
    exit "$fail"
fi

verify "${1:-dist/public-repo/latest.json}"
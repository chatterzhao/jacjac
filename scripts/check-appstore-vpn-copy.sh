#!/usr/bin/env bash
# App Store Guideline 2.1 的自动检查会把 **VPN / Tailscale / 100.x** 当成
# “App 含 VPN 功能”的证据，而本项目没有 NetworkExtension。
#
# 这条守卫扫两处**用户/审核能看到**的文案：
#   ① App Store 商店描述（docs/appstore-copy-ios.md）
#   ② App 内连接诊断（ConnectDiagnosis.kt）
#
# 只扫这两个文件，不扫 changelog/历史——历史记录不是商店文案。
# 用法：check-appstore-vpn-copy.sh [额外文件…]（额外文件用于自测，正常不带参数）
set -uo pipefail
cd "$(dirname "$0")/.."

if [ "$#" -gt 0 ]; then
    files=("$@")
else
    files=(
        "docs/appstore-copy-ios.md"
        "app/shared/src/commonMain/kotlin/dev/aircontrol/app/page/ConnectDiagnosis.kt"
    )
fi

bad=0
for f in "${files[@]}"; do
    [ -f "$f" ] || { echo "❌ 找不到要检查的文件：$f" >&2; bad=1; continue; }
    hits=$(grep -niE 'tailscale|100\.x|\bvpn\b' "$f" || true)
    if [ -n "$hits" ]; then
        echo "❌ $f 含 App Store 2.1 敏感词（VPN / Tailscale / 100.x）：" >&2
        echo "$hits" >&2
        bad=1
    fi
done

if [ "$bad" -ne 0 ]; then
    echo "" >&2
    echo "改成“你自己已有的组网/远程访问工具”，不要点产品名、不要写 100.x。" >&2
    echo "背景见 docs/appstore-review-2026-10-23.md §4.2。" >&2
    exit 1
fi

echo "✅ App Store 文案不含 VPN / Tailscale / 100.x ✓"

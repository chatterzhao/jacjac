#!/usr/bin/env bash
# ⚠️ **造 Mac App Store 要的 `.pkg`** ✓（2026-10-02 建 ✓）
#
# ## 为什么需要它 ✗✓
#
# 用户要「**收费 9.9 的 macos**」✓ ⇒ **只能走 Mac App Store** ✓。
# 而 **App Store 不收 `.dmg` ／ `.zip`** ✗ —— **只收 `.pkg`** ✓。
# 现在 `scripts/` 里【一个都没用过 `productbuild`** ✗**】✓（实测 ✓）。
#
# ## ⚠️ 两段，分开验（**别混着说"好了"** ✗✓）
#
# ```
# ① 造包   productbuild --component <app> /Applications <out.pkg>
#          ⇒ 【本脚本能自测 ✓】—— 证书到位前就能验 ✓
# ② 签名   --sign "3rd Party Mac Developer Installer: …"
#          ⇒ 【证书到位前一行都验不了 ✗】⇒ 本脚本会【明说没验到】✓
# ```
#
# ## 用法 ✓
#
# ```bash
# # 造一个不签名的包（**只为验流水线通不通** ✓）
# bash scripts/pack-mas-pkg.sh 0.2.5
#
# # 真出上架包（**要那两张证书** ✓）
# bash scripts/pack-mas-pkg.sh 0.2.5 --sign
# ```
#
# ## ⚠️ 证书没到位时会怎样 ✓
#
# `--sign` 时若找不到
# `3rd Party Mac Developer Installer: …` ✓ ⇒ **脚本会红着退出** ✓，
# **不会"静默出个没签名的包"** ✗✓（—— 那个坑 CI 里踩过一次 ✓：
# 缺凭据时静默退回不签名 ✓，结果发出去的包"重建就掉授权" ✓）。
set -uo pipefail

VERSION="${1:-}"
SIGN=0
[ "${2:-}" = "--sign" ] && SIGN=1

if [ -z "$VERSION" ]; then
    echo "用法：bash scripts/pack-mas-pkg.sh <版本号> [--sign]" >&2
    exit 2
fi

cd "$(dirname "$0")/.." || exit 1
OUT_DIR="build/release"
APP_IN="$OUT_DIR/AirControl-Server-macOS-Apple-Silicon-v${VERSION}.app"
APP_STAGE="build/mas-stage/Applications/AirControl Server服务端.app"

echo "════════════════════════════════════════════════════"
echo "  造 Mac App Store 的 .pkg（版本 ${VERSION}）"
echo "════════════════════════════════════════════════════"
echo

# ── ① 找输入的那个 .app
echo "── ① 找输入 ✓ ────────────────────────────────────"
if [ ! -d "$APP_IN" ]; then
    # ⚠️⚠️ **别猜 `.app` 叫什么** ✗✓（**2026-10-02 实测踩到 ✓**）：
    #   原来这里只找 `AirControl-Server-macOS-*.app` ✗ ——
    #   而 jpackage 实际产出的是 **`build/release/AirControl.app`** ✓（**短名** ✓），
    #   于是脚本【永远报"找不到输入"** ✗**】✓。
    #   ⇒ 按可能性逐个找 ✓，**全找不到才报错** ✓。
    for cand in "$OUT_DIR"/AirControl-Server-macOS-*.app "$OUT_DIR"/AirControl.app "$OUT_DIR"/*.app; do
        [ -d "$cand" ] && { APP_IN="$cand"; break; }
    done
fi
if [ -z "${APP_IN:-}" ] || [ ! -d "$APP_IN" ]; then
    echo "  ✗ 找不到 macOS 的 .app ✗" >&2
    echo "    先跑：bash scripts/pack-daemon-jpackage.sh ${VERSION} --type app-image --out $OUT_DIR --slug macos-arm64" >&2
    echo "    （找了：$OUT_DIR/AirControl.app 等）" >&2
    exit 1
fi
echo "  输入: $APP_IN"
echo "  大小: $(du -sh "$APP_IN" | cut -f1)"
echo

# ── ② 摆成 App Store 要的样子
echo "── ② 摆成 /Applications 结构 ✓ ───────────────────"
rm -rf build/mas-stage
mkdir -p "$APP_STAGE"
# ⚠️ 用 ditto ✗ 不用 cp -R ✓：
#   `cp -R` 会【丢掉扩展属性与资源分叉** ✗**】，
#   而签名过的 .app 靠的就是它们 ✓ ⇒ **拷完再签会红** ✗✓。
ditto "$APP_IN" "$APP_STAGE" || { echo "  ✗ ditto 失败 ✗" >&2; exit 1; }
# ⚠️ jpackage 会把 CFBundleVersion 设成 `2.8`（版本号的小数），而 App Store
# 的构建号要求单调递增的整数（0.2.7 已经是 11）。允许调用方显式给构建号；
# 不给就保持 jpackage 原值，不偷偷改。
if [ -n "${AIRCONTROL_MAS_BUILD:-}" ]; then
    plutil -replace CFBundleVersion -string "${AIRCONTROL_MAS_BUILD}" "$APP_STAGE/Contents/Info.plist" || {
        echo "  ✗ 改 CFBundleVersion 失败 ✗" >&2; exit 1; }
    echo "  ✓ CFBundleVersion = ${AIRCONTROL_MAS_BUILD}（App Store 构建号）"
fi
echo "  ✓ $(du -sh build/mas-stage | cut -f1)"
echo

# ── ②.5 ★★ 修成「沙箱里真能跑」的样子 ＋ 嵌描述文件（2026-10-02 加 ✓✓）
#
# ⚠️⚠️ **这一步是【血的教训** ✗✓**】**：2026-10-02 提交审核的那个包**装上就闪退** ✗ ——
#   而它**通过了 Apple 的静态校验** ✓（签名、权利、架构全对 ✓）。
#   四个坑**只有把沙箱版真的启动一次才现形** ✓，全在 `fix-mas-app.sh` 里修 ✓：
#     · JVM 起不来（缺 allow-jit） · JDK 硬依赖 Homebrew（10 个库）
#     · GUI 起不了服务进程（jspawnhelper 缺 inherit） · JNA 解包被 Gatekeeper 拦
#
# ⚠️⚠️ **顺序死规矩** ✗✓（踩过三次 ✓）：
#   ```
#   ① 先嵌描述文件  →  ② 再由内向外签名（fix-mas-app.sh 最后一步）
#   ```
#   **反过来做**（签完再嵌）⇒ 签名当场作废 ✓ ⇒ Apple 报
#   `App sandbox not enabled`（而权利明明在 ✓）。
echo "── ②.5 修包（沙箱可运行性）＋ 嵌描述文件 ✓ ───────"
#   描述文件：环境变量优先 → 仓库 assets/mac/ → 常见临时位置
PROF="${MAS_PROFILE:-}"
for cand in "$PROF" "assets/mac/mas.provisionprofile" /tmp/ac-signing/mas.provisionprofile; do
    [ -n "$cand" ] && [ -f "$cand" ] && { PROF="$cand"; break; }
done
if [ -n "${PROF:-}" ] && [ -f "$PROF" ]; then
    cp "$PROF" "$APP_STAGE/Contents/embedded.provisionprofile"
    echo "  ✓ 已嵌描述文件：$PROF"
else
    echo "  ⚠️ 没找到描述文件 ✗ —— App Store 装上去会因"没有可用描述文件"被 AMFI 杀 ✓" >&2
    echo "     拿一个：asc profiles download --id <ID> --output assets/mac/mas.provisionprofile" >&2
fi
#   ★ 修复 ＋ 签名（**它必须是"改包"的最后一步** ✓）
bash scripts/fix-mas-app.sh "$APP_STAGE" || { echo "  ✗ fix-mas-app.sh 失败 ✗" >&2; exit 1; }
echo

# ── ③ 造包
echo "── ③ 造 .pkg ✓ ───────────────────────────────────"
PKG_OUT="$OUT_DIR/AirControl-Server-macOS-v${VERSION}.pkg"
PKG_ARGS=(--component "$APP_STAGE" /Applications --identifier "com.aircontrol.server.mac.zhaoyu" --version "$VERSION")

if [ "$SIGN" = "1" ]; then
    IDENT="$(security find-identity -v 2>/dev/null \
        | sed -n 's/.*"\(3rd Party Mac Developer Installer: [^"]*\)".*/\1/p' | head -1)"
    if [ -z "$IDENT" ]; then
        echo "  ✗ 【找不到签名身份】✗ —— 要的是：" >&2
        echo "      3rd Party Mac Developer Installer: <你的名字> (N2566Z4264)" >&2
        echo "    现在手上只有：" >&2
        security find-identity -v 2>/dev/null | grep -aE "Developer ID|Apple Distribution" | sed 's/^/      /' >&2
        echo "    ⇒ 去 Xcode → Settings → Accounts → Manage Certificates… → + 建它 ✓" >&2
        echo "    ⚠️ 【不出没签名的包】✗✓ —— 那正是 CI 踩过的坑 ✓" >&2
        exit 1
    fi
    echo "  身份: $IDENT"
    PKG_ARGS+=(--sign "$IDENT")
else
    echo "  ⚠️ 没加 --sign ✓ ⇒ 【这是个测试包，传不进 App Store】✗"
fi

if productbuild "${PKG_ARGS[@]}" "$PKG_OUT" 2>&1 | tail -6 | sed 's/^/  /'; then
    :
else
    echo "  ✗ productbuild 失败 ✗" >&2
    exit 1
fi

if [ ! -f "$PKG_OUT" ]; then
    echo "  ✗ 没产出 $PKG_OUT ✗" >&2
    exit 1
fi
echo "  ✓ $(basename "$PKG_OUT")  $(du -h "$PKG_OUT" | cut -f1)"
echo

# ── ④ 复核（**真判据 ✓**）
echo "── ④ 复核 ✓ ──────────────────────────────────────"
echo "  ── 里面几个包 ✓（该是 1 个 ✓）──"
pkgutil --payload-files "$PKG_OUT" 2>/dev/null | grep -c "AirControl" | sed 's/^/    含 AirControl 的条目: /'
echo "  ── 签名状态 ✓ ──"
if pkgutil --check-signature "$PKG_OUT" 2>&1 | grep -qa "3rd Party Mac Developer Installer"; then
    echo "    ✅ 签上了 ✓（3rd Party Mac Developer Installer ✓）"
elif pkgutil --check-signature "$PKG_OUT" 2>&1 | grep -qa "no signature"; then
    echo "    ⚠️ 【没签名** ✗**】—— 这只能当测试包 ✓，传 App Store 会被拒 ✗"
else
    pkgutil --check-signature "$PKG_OUT" 2>&1 | head -4 | sed 's/^/    /'
fi
echo
echo "════════════════════════════════════════════════════"
if [ "$SIGN" = "1" ]; then
    echo "  ✅ 出包了 ✓：$PKG_OUT"
    echo "     下一步（**还没验过** ✗）："
    echo "       xcrun altool --upload-app -f \"$PKG_OUT\" -t macos \\"
    echo "            --apiKey <KEY_ID> --apiIssuer <ISSUER_ID>"
else
    echo "  ⚠️ 这是【测试包】✗ —— **流水线通了 ✓，但它传不进 App Store** ✗"
    echo "     等那两张证书到位后，加 --sign 重跑 ✓"
fi
echo "════════════════════════════════════════════════════"

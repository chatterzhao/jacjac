#!/usr/bin/env bash
# ⚠️⚠️ **把一个 `.app` 修成"能在 App Store 沙箱里真跑"的样子** ✗✓（2026-10-02 建 ✓）。
#
# ## 为什么必须有这一步 ✗（**四个 bug，全都是"本地跑得好好的、沙箱里必死"** ✓✓）
#
# 2026-10-02：macOS 版**提交审核之后**才发现它**装上就闪退** ✗✓ ——
# 而下面这四条，**只有把沙箱版真的启动一次才会现形** ✗：
#
# ```
# ① JVM 起不来           崩在 Threads::create_vm → pthread_jit_write_protect_np
#                        缺 com.apple.security.cs.allow-jit
# ② JDK 硬依赖 Homebrew   打进包里的 JVM 链到 /opt/homebrew/opt/{harfbuzz,freetype,
#                        jpeg-turbo,libpng,giflib,little-cms2}/… ⇒ 用户机器上没有
#                        ⇒ dlopen 失败（截图/字体那条路直接废）
# ③ GUI 起不了服务进程    jspawnhelper 缺 com.apple.security.inherit
#                        ⇒ "Failed to exec spawn helper … signal: 5"
# ④ JNA 解包被 Gatekeeper 拦  JNA 把原生库解到临时文件再加载 ⇒ 沙箱里弹
#                        「未打开 … jna*.tmp … 无法验证」⇒ 反复弹、功能废
#                        ⇒ 修法：jna.nounpack=true ＋ 把 libjnidispatch 打进包里
# ```
#
# ## ⚠️⚠️ 三个**顺序**上的坑（都真踩过 ✓）
#
# ```
# 1. 改 Info.plist / 加 JVM 参数 【必须】在签名【之前】✗✓
#    踩过：签完名又 plutil -replace ⇒ 整个签名作废 ⇒
#          Apple 报 "App sandbox not enabled"（而权利明明在 ✓）
# 2. jspawnhelper 【必须】在签 .app 本体【之前】单独签 ✗✓
#    踩过：签完 .app 再回来改它 ⇒ "a sealed resource is missing or invalid"
# 3. 拷进来的 dylib 改过 install_name ⇒ 签名失效 ⇒ 【必须】一起重签 ✗✓
# ```
#
# ## 用法 ✓
#
# ```bash
# bash scripts/fix-mas-app.sh <路径/AirControl.app> [--entitlements <plist>]
# ```
#
# 默认用仓库里的 `assets/mac/mas.entitlements`；没有就用内置的那份 ✓。
set -uo pipefail

APP="${1:-}"
[ -z "$APP" ] || [ ! -d "$APP" ] && { echo "用法：bash scripts/fix-mas-app.sh <路径/AirControl.app>" >&2; exit 2; }

DIST="${DIST_IDENTITY:-Apple Distribution: quan zhao (N2566Z4264)}"
LIBDIR="$APP/Contents/runtime/Contents/Home/lib"
TMP="$(mktemp -d /tmp/ac-fixmas.XXXXXX)"
trap 'rm -rf "$TMP"' EXIT

echo "── ① 权利文件 ─────────────────────────────────"
ENT="$TMP/mas.entitlements"
# ⚠️⚠️ **`application-identifier` 必须【在】上架包里** ✗✓（2026-10-02 自己踩到 ✓）：
#   为了让**本地能跑**（受限权利会让 AMFI 杀进程 ✓），我一度把它去掉了 ✓ ——
#   而**那个包是要传上架的那个** ✗ ⇒ Apple 上传时报：
#     ```
#     90886: the signature ... is missing an application identifier but has an
#            application identifier in the provisioning profile
#     ```
#   ⚠️ 这条**只报 TestFlight** ✓，但**App Store 装上时 AMFI 同样要求两边对得上** ✓
#   ⇒ **别拿"本地跑得起来"当"能上架"** ✓✓。
#   ⇒ 正确分工：**本脚本签【上架版】（带它 ✓）；
#      `check-mas-package.sh` 自己再造一份【去掉它的测试副本】** ✓。
TEAM_ID="${TEAM_ID:-N2566Z4264}"
APP_ID="${APP_ID:-com.aircontrol.server.mac.zhaoyu}"
cat > "$ENT" <<X
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>com.apple.security.app-sandbox</key><true/>
    <key>com.apple.security.network.server</key><true/>
    <key>com.apple.security.network.client</key><true/>
    <key>com.apple.security.files.user-selected.read-write</key><true/>
    <key>com.apple.security.cs.allow-jit</key><true/>
    <key>com.apple.security.cs.allow-unsigned-executable-memory</key><true/>
    <key>com.apple.application-identifier</key><string>${TEAM_ID}.${APP_ID}</string>
    <key>com.apple.developer.team-identifier</key><string>${TEAM_ID}</string>
</dict>
</plist>
X
# jspawnhelper 单独一份（**只要 sandbox + inherit** ✓）
cat > "$TMP/inherit.entitlements" <<'X'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>com.apple.security.app-sandbox</key><true/>
    <key>com.apple.security.inherit</key><true/>
</dict>
</plist>
X
echo "  ✓ 两份权利就绪（本体含 allow-jit ✓；jspawnhelper 含 inherit ✓）"

# ── ②③ 自包含化（★ 抽成共用脚本 ⇒ **源头也调它** ✓✓）
#
# ⚠️⚠️ 这三件事**不该是"MAS 打包末尾补一下"** ✗✓ —— 它们是**这个 .app 本身的缺陷** ✓：
#   最低系统版本 / Homebrew 依赖 / JNA 解包 ✓，**站外 .dmg/.zip 的下载者同样中招** ✓。
#   用户一句话点破的：「**你修复不是改源码？那下次开发后打包又不正常？**」✓✓
#   ⇒ 现在 `pack-daemon-jpackage.sh`（生成 .app 的那一步）**也调它** ✓。
echo "── ②③ 自包含化（共用脚本）✓ ─────────────────────"
bash scripts/bundle-jdk-deps.sh "$APP" || { echo "  ✗ bundle-jdk-deps.sh 失败 ✗" >&2; exit 1; }
echo

echo "── ④ 由内向外签名（★ 顺序不能变）✓ ──────────────"
codesign --remove-signature "$APP" 2>/dev/null
HELPER="$(find "$APP/Contents/runtime" -name jspawnhelper | head -1)"
#  ① 先 jspawnhelper（inherit）
[ -n "$HELPER" ] && codesign --force --sign "$DIST" --entitlements "$TMP/inherit.entitlements" \
    --timestamp --options runtime "$HELPER" 2>/dev/null && echo "  ✓ jspawnhelper（inherit）"
#  ② 再其余 Mach-O（跳过 helper）
N=0
while IFS= read -r f; do
    case "$f" in */jspawnhelper) continue;; esac
    if file "$f" | grep -q "Mach-O"; then
        codesign --force --sign "$DIST" --entitlements "$ENT" --timestamp --options runtime "$f" 2>/dev/null && N=$((N+1))
    fi
done < <(find "$APP/Contents" -type f \( -name "*.dylib" -o -name jspawnhelper -o -perm -u+x \) 2>/dev/null)
echo "  ✓ 其余 $N 个"
#  ③ 最后 .app 本体
codesign --force --sign "$DIST" --entitlements "$ENT" --timestamp --options runtime "$APP" 2>/dev/null

echo "── ⑤ 校验 ──────────────────────────────────────"
# ⚠️⚠️ **判据是【退出码】，不是输出** ✗✓（2026-10-02 连栽两次 ✓）：
#   ① `codesign --verify` **成功时【一个字都不打】` ✓ —— 去 grep "valid on disk" 必然不匹配 ✗
#     （那两行只在 `--verbose` 时才出现 ✓）；
#   ② 它出错时写的是 **stderr** ✗ ⇒ 不重定向也读不到 ✓。
#   ⇒ **就问退出码** ✓，出错时再把输出打出来 ✓。
if codesign --verify --deep --strict "$APP" 2>/tmp/ac-verify.err; then
    echo "  ✅ 签名有效 ✓"
else
    echo "  ❌ 签名校验失败 ✗：" >&2; cat /tmp/ac-verify.err >&2; exit 1
fi
echo
echo "✅ 修完了 ✓ —— 下一步：pack-mas-pkg.sh（它会嵌描述文件并签 .pkg）"
echo "   ⚠️ 之后**别再改包内任何文件** ✗ —— 改了就重跑本脚本 ✓"

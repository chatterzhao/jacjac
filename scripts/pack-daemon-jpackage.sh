#!/usr/bin/env bash
#
# 把Server服务端打成一个**自带运行时**的应用包（jpackage）。
#
# ## 为什么要有它（跟现在的 zip 包有什么不同）
#
# 现在的 zip 包**不自带 Java**：用户得先装 JDK 才能跑。
# 实测踩过这个坑 —— 一台机器上因为没 JRE，包解开了却起不来。
# jpackage 把运行时打进去，于是"解压即用"，代价是体积（实测 ~147M vs ~21M）。
#
# ## 两个必须知道的约束（都踩过）
#
# 1. **jpackage 不接受 `0.x` 开头的版本号**（"The first number in an app-version
#    cannot be zero or negative"）。而我们的版本是 `0.1.52` ——
#    所以这里做一次映射：去掉开头的 `0.` → `1.52`。
#    **产品版本仍是 0.1.52**，只有这个包的元数据用映射后的值。
# 2. jpackage 把 `--input` 里的东西放进 `Contents/app/`，而 daemon 找自带的 tmux
#    是从 **jar 的上一级的上一级**（= `Contents/vendor`）找的
#    （见 TmuxInstaller.bundledTarball）。所以 vendor 要在打包后**手工放到 Contents/vendor**。
#    **放错了不会报错，只会静默地"没有 tmux"** —— 所以下面有一段自检。
#
# ## 各平台的 `--type`（三种都**在 CI 上验过**，不是推断）
#
# | 系统 | type | 验证 |
# |---|---|---|
# | macOS | `dmg` | ✅ 本地挂载验过（vendor 在内）；CI 也过（run 35704057643） |
# | Linux | `deb` | ✅ CI 过（ubuntu-latest，3m39s） |
# | Windows | `msi` | ✅ CI 过（windows-latest，3m54s；runner 自带 WiX） |
#
# CI 上跑的是 `.github/workflows/installer-probe.yml`（按需触发，三平台各打一份）。
# **这个探针是有来历的**：Linux/Windows 我本地验不了，直接写进 release 猜错了会把发版弄红 ——
# 所以先开一个按需的探针让环境回答，它**一次就抓出**我写死的 macOS `.app` 路径。
#
# 产物体积（CI 实测）：macOS dmg 136M / Linux deb 125M / Windows msi 133M
# （那是上传的 artifact，里面还含 app-image 全量；单个安装器本身更小，dmg 本地量是 72M）。
#
# 用法：scripts/pack-daemon-jpackage.sh <版本> [--out <目录>] [--type app-image|dmg|deb|msi|…]
set -euo pipefail

cd "$(dirname "$0")/.." || exit 2

VERSION=""
OUT="build/release-jpackage"
TYPE="app-image"
# 平台标识（如 macos-arm64）。**必须给**，否则四个平台打出来的安装器同名
# （jpackage 只会写 `AirControl-<版本>.dmg`），汇到同一个目录时会**互相覆盖** ——
# 而每个平台自己的 CI job 都是成功的，**所以这个问题在构建期看不出来**。
SLUG=""
while [ $# -gt 0 ]; do
    case "$1" in
        --out)  OUT="${2:?--out 需要路径}"; shift 2 ;;
        --type) TYPE="${2:?--type 需要值}"; shift 2 ;;
        --slug) SLUG="${2:?--slug 需要值}"; shift 2 ;;
        -*) echo "不认识的参数：$1" >&2; exit 2 ;;
        *)  VERSION="$1"; shift ;;
    esac
done
[ -n "$VERSION" ] || { echo "用法：scripts/pack-daemon-jpackage.sh <版本> [--out 目录] [--type app-image|dmg]" >&2; exit 2; }

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
JPACKAGE="$JAVA_HOME/bin/jpackage"

# ── 应用身份（bundle id）───────────────────────────────────────────────────────
#
# ⚠️⚠️ **不给 `--mac-package-identifier` 时，jpackage 拿 `--main-class` 的包名当 bundle id** ✗✓
#   （2026-09-29 查清 ✓）：实测打出来的是 **`dev.aircontrol.daemon`** ✓ ——
#   那是**我们的 Kotlin 包名** ✓，不是我们注册的应用身份 ✗。
#   要发布的身份（用户已订 Apple 开发者 ✓）：
#       macOS → `com.aircontrol.server.mac.zhaoyu` ✓
#       iOS   → `com.aircontrol.client.ios.zhaoyu`   ✓（iOS 端尚未建，见 roadmap Phase E ✓）
#
# ⚠️ **bundle id 不是"改个名字"那么轻** ✗✓ —— 它同时是三样东西：
#   ① **TCC 的记账单位** ✓（`tccutil` 就是按 bundle id 整包重置的 ✓，
#      见 [docs/macos-permissions.md](../docs/macos-permissions.md) ✓）；
#   ② **代码签名 DR 的一半** ✓（`identifier + certificate` ✓）⇒ 换 id = 系统眼里**另一个应用** ✗
#      ⇒ **录屏 / 辅助功能要重新授权一次** ✓（一次性代价 ✓，之后只要证书与 id 不变就稳定 ✓）；
#   ③ `StatusWindow.shouldShow()` 判"我是不是那个打包好的 .app"认的就是它 ✓
#      （见 [daemon/.../desktop/StatusWindow.kt](../daemon/src/main/kotlin/dev/aircontrol/daemon/desktop/StatusWindow.kt) ✓）。
#   ⇒ ③ 那处**必须和这里一致** ✓ —— 漂移了**不报错**，只会"从访达双击**不弹窗**" ✗✓
#     （最难发现的那类 ✗）⇒ 有守卫钉着：`scripts/check-bundle-id-parity.sh` ✓。
#
# ⚠️⚠️ **必须按平台给，不能无条件传** ✗✓（2026-09-29 本机实测 ✓）：
#   jpackage **会拒绝别的平台的选项** —— 在 macOS 上传 `--win-menu` 实测报
#   「错误：选项 [--win-menu] 在此平台上无效」、**退出码 1** ✓。
#   ⇒ 无条件传 `--mac-package-identifier` 的话，**Windows / Linux 那两个 job 会直接红** ✗
#     （同一个脚本三个平台都在跑 ✓：CI installer-probe ✓ + Windows 那台机器 ✓）。
MAC_BUNDLE_ID="${AIRCONTROL_MAC_BUNDLE_ID:-com.aircontrol.server.mac.zhaoyu}"

# 强化运行时要用的 entitlements ✓（理由写在下面 ③.4 ✓；文件本身在 assets/mac/ ✓）
MAC_ENTITLEMENTS="assets/mac/entitlements.plist"

# 签名身份：**真证书（能公证的）→ 自签名 → ad-hoc**，三档 ✓（2026-09-29 加第一档 ✓）
#
# ⚠️⚠️ **只认 `security find-identity -v`（有效身份），不认不带 `-v` 那份** ✗✓
#   （2026-09-29 本机实测 ✓）：不带 `-v` 时它会**连"有证书但没有配对私钥"的那种一起报出来** ✗ ——
#   本机现在正好就有这么一条（`Apple Development: …@qq.com` ✓，私钥不在钥匙串里 ✓）。
#   拿它去签名是**一定失败**的 ✓，而失败点离这里很远 ✗（在几十秒后的 jpackage 里 ✓）。
MAC_SIGN_ID=""
MAC_SIGN_IS_DEV_ID=0
if [ "$(uname -s)" = "Darwin" ] && command -v security >/dev/null 2>&1; then
    MAC_SIGN_ID="${AIRCONTROL_CODESIGN_IDENTITY:-}"
    if [ -z "$MAC_SIGN_ID" ]; then
        # ① 真证书：只有它能过公证 ✓。名字里带 Team ID ✓，jpackage 与 codesign 都认这个全名 ✓。
        MAC_SIGN_ID="$(security find-identity -v -p codesigning 2>/dev/null \
            | sed -n 's/.*"\(Developer ID Application: [^"]*\)".*/\1/p' | head -1)"
    fi
    if [ -z "$MAC_SIGN_ID" ] && security find-identity -v -p codesigning 2>/dev/null \
        | grep -q "AirControl Local"; then
        # ② 自签名：身份**稳定**（DR = identifier ＋ 证书 ✓）⇒ 重建/升级不用重新授权 ✓，
        #    但**过不了公证** ✗（没有 Apple 签发的证书链 ✓）。
        MAC_SIGN_ID="AirControl Local"
    fi
    case "$MAC_SIGN_ID" in
        "Developer ID Application:"*) MAC_SIGN_IS_DEV_ID=1 ;;
    esac
fi

MAC_ARGS=()
case "$(uname -s)" in
    Darwin)
        MAC_ARGS=(--mac-package-identifier "$MAC_BUNDLE_ID")
        # ⚠️⚠️ **真证书时，签名要交给 jpackage 自己做** ✗✓（2026-09-29 ✓）：
        #   公证要求**每一个**可执行文件都用 Developer ID 签 ＋ 开强化运行时 ✓ ——
        #   而 `Contents/runtime/` 里那一堆（`java` / `libjli.dylib` / … ✓）
        #   只有 jpackage **自己**知道该怎么签对 ✓。我们后面那次补签**只签外层** ✓
        #   （因为补签是为了"vendor 拷进去之后重打封条" ✓）⇒ 如果这里不交出去，
        #   嵌套那些就还是 ad-hoc 的 ✗ ⇒ **公证会被拒** ✓，而且理由不会指向这里 ✗。
        if [ "$MAC_SIGN_IS_DEV_ID" = 1 ]; then
            MAC_ARGS+=(--mac-signing-key-user-name "$MAC_SIGN_ID")
            if [ -f "$MAC_ENTITLEMENTS" ]; then
                MAC_ARGS+=(--mac-entitlements "$MAC_ENTITLEMENTS")
            else
                echo "⚠️  找不到 ${MAC_ENTITLEMENTS} ⇒ 强化运行时的 entitlements 不会生效（JVM/JNA 可能起不来 ✗）" >&2
            fi
        fi
        ;;
esac

# ── 图标 ──────────────────────────────────────────────────────────────────────
#
# ⚠️⚠️ **不给 `--icon` 的后果是"装出来的东西没有自己的脸"** ✗✓（2026-09-29 修 ✓）：
#   在那之前**仓库里一个图标资源都没有** ✓（`git ls-files '*.ico' '*.icns'` 是空的 ✓），
#   于是 jpackage 用**它自带的默认图标** ✓ —— 实测这份 msi：
#       Icon 表 = JpARPPRODUCTICON(434176 字节) + icon_696305692(25214 字节)  ← 都是 java 那张 ✗
#       桌面**没有**快捷方式 ✗、开始菜单那个 .lnk 也是默认图标 ✗
#   用户的原话是「**系统图标您帮我生成合适的**」✓ ⇒ 设计在 `scripts/make-icons.py` ✓
#   （一份设计 → `.ico`（Windows）/ `.icns`（macOS）/ `.png`（Linux）✓）。
#
# ⚠️ **产物是入库的** ✓（`assets/icons/` ✓）⇒ 打包**不依赖 Python/Pillow** ✓：
#   这里只是"把已经生成好的那张图交给 jpackage" ✓。想重画才需要跑那个脚本 ✓。
#
# ⚠️ 格式要**按平台**给 ✓（jpackage 在 Windows 上只认 `.ico` ✓、macOS 只认 `.icns` ✓、
#   Linux 认 `.png` ✓）—— 给错了它**不报错**，只是**悄悄用默认图标** ✗✓（最难发现的那类 ✗）。
ICON=""
case "$(uname -s)" in
    Darwin)                ICON="assets/icons/aircontrol.icns" ;;
    MINGW*|MSYS*|CYGWIN*)  ICON="assets/icons/aircontrol.ico" ;;
    *)                     ICON="assets/icons/aircontrol-256.png" ;;
esac
if [ -f "$ICON" ]; then
    ICON_ARGS=(--icon "$ICON")
    echo "==> 图标：${ICON} ✓"
else
    ICON_ARGS=()
    echo "⚠️  找不到图标 ${ICON} ⇒ jpackage 会用**自带默认图标**（装出来没有自己的脸 ✗）。" >&2
    echo "    生成一次：python3 scripts/make-icons.py（要 Pillow，与 scripts/adb-shot.sh 同一个依赖）✓" >&2
fi

# ⚠️⚠️ **平台不匹配时提前说清楚，而不是让它半路炸** ✗✓（2026-09-26 ✓）
#
# jpackage **不能交叉编** ✓（它要拿本机的运行时镜像去打包 ✓）—— 而且各平台的安装器类型也不同 ✓：
# msi 只在 Windows 上打得出来 ✓、dmg 只在 macOS 上 ✓、deb 只在 Linux 上 ✓。
# 以前不问就跑 ✓ → Windows 上要 dmg 会在 jpackage 里绕一大圈才报一句看不懂的错 ✗，
# 看起来像"打包脚本坏了" ✗（其实只是"这台机器打不了那个平台的安装器" ✓）。
#
# ⚠️ 顺序也是刻意的 ✗✓：**先判平台、再判工具** ✓ —— 反过来的话，
# macOS 上要 msi 会先得到一句"找不到 jpackage" ✗，那是**误导** ✓。
case "$TYPE" in
    dmg) [ "$(uname -s)" = "Darwin" ] || { echo "⏭  dmg 只能在 macOS 上打（jpackage 不能交叉编）—— 跳过安装器 ✓"; exit 0; } ;;
    deb) [ "$(uname -s)" = "Linux" ]  || { echo "⏭  deb 只能在 Linux 上打（jpackage 不能交叉编）—— 跳过安装器 ✓"; exit 0; } ;;
    msi) case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) : ;; *) echo "⏭  msi 只能在 Windows 上打（jpackage 不能交叉编）—— 跳过安装器 ✓"; exit 0 ;; esac ;;
esac

[ -x "$JPACKAGE" ] || { echo "❌ 找不到 jpackage：${JPACKAGE}（设 JAVA_HOME 到 JDK 17+）" >&2; exit 1; }

# ⚠️ **Windows 上打 msi 还得有 WiX** ✗✓：jpackage 自己不产 msi ✓ —— 它去调 WiX 的 `candle`/`light` ✓。
# 没装时它报的是一串内部错误 ✓，看着像脚本坏了 ✗。所以**先查、先说、明确是"可跳过的一项"** ✓
#（zip 与 APK 才是主产物 ✓，安装器只是"多一种装法" ✓）。
if [ "$TYPE" = "msi" ] && ! command -v candle >/dev/null 2>&1 && ! command -v light >/dev/null 2>&1; then
    echo "⏭  Windows 上打 msi 需要 WiX Toolset 3（candle / light），这台机器没有 —— 跳过安装器 ✓"
    echo "   想打就装一个：winget install WiXToolset.WiXToolset（或 choco install wixtoolset）✓"
    exit 0
fi

DIST="daemon/build/install/daemon"
[ -d "$DIST/lib" ] || { echo "❌ 没有 $DIST/lib —— 先跑 ./gradlew :daemon:installDist" >&2; exit 1; }

# ⚠️⚠️ **产物比源码旧就【直接失败】** ✗✓（2026-10-03 加 ✓✓ —— 由一次真实事故驱动 ✓）
#
# ## 事故是什么 ✗
#
# 我改了版本号（`bump-version.sh 0.2.7` ✓）之后直接跑本脚本 ✓，
# 而它**只检查 `$DIST/lib` 在不在** ✗ —— 那个目录里还是**改版本号之前**的产物 ✓
# ⇒ ★ 打出来的 `.app` **装的是旧代码** ✗✓：
#   Info.plist 写着 `0.2.7` ✓，而它一跑起来写下的 `~/.aircontrol/service.pid` 是
#   `… 0.2.6` ✗✓（实测 ✓）—— **包自己的版本号和它自报的对不上** ✓。
#   这个包当时**已经传上 App Store 了** ✗。
#
# ## 为什么是"硬失败"而不是"提醒一句" ✗
#
# 提醒会被淹掉 ✓（本仓那条：「**只提醒**的守卫会被当成假红忽略」✓）；
# 而这个错**不会让包跑不起来** ✗ —— 它只是**悄悄用旧代码** ✓，
# 只有等 `service.pid` 或用户来问才现形 ✓ ⇒ 和上面那条 bundle id 自检同一个道理 ✓。
#
# ⚠️ 判据用**源码 mtime 的最大值** ✓（不是某个固定文件 ✓ —— 免得哪天换了文件名就失效 ✗）。
SOURCES_NEWER="$(find daemon/src/main -name '*.kt' -newer "$DIST/lib/daemon.jar" 2>/dev/null | head -3)"
if [ -n "$SOURCES_NEWER" ]; then
    echo "❌ 打包用的产物【比源码旧】✗ —— 先跑 ./gradlew :daemon:installDist" >&2
    echo "   比 daemon.jar 新的源码（前几个 ✓）：" >&2
    echo "$SOURCES_NEWER" | sed 's/^/     /' >&2
    echo "   ⚠️ 不改就会打出一个「plist 是新版本号、代码是旧的」的包 ✗（2026-10-03 真发生过 ✓）" >&2
    exit 1
fi

# ① 版本号映射（jpackage 不接受 0.x）
JPKG_VERSION="$(echo "$VERSION" | sed 's/^0\.//')"
echo "==> 打包 ${VERSION}（jpackage 元数据用 ${JPKG_VERSION}，因为它不接受 0.x 开头）"

# ② 组装 input（jar + vendor）
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/input"
cp "$DIST"/lib/*.jar "$WORK/input/"

# ⚠️⚠️ **原生库也要拷进去** ✗✓（2026-09-25 修，这是个"发给所有人的 dmg 都带着"的 bug ✓）：
# 原来只 `cp lib/*.jar` ✗ → `libaircontrol_capture.dylib` **被漏掉** ✓ → 装出来的 app 里
# **找不到原生采集库** ✗（日志：`原生采集不可用（未找到原生采集库 libaircontrol_capture.dylib）` ✓）→
# 只能降级到 AWT ✓ → 而 AWT 在这类机器上**会挂住** ✗（不报错也不返回 ✓）→ **画面永远出不来** ✗✓。
# 为什么放这儿就对 ✓：`Capturer.NativeLibrary.resolve()` 是按 **classpath 里每个 jar 的同级目录**
# 找它的 ✓（`File(jar).parentFile/libaircontrol_capture.dylib` ✓），而 `--input` 里的东西正好都进
# `Contents/app/` ✓ —— 也就是 jar 的同级 ✓✓。
cp "$DIST"/lib/*.dylib "$WORK/input/" 2>/dev/null || true
cp "$DIST"/lib/*.so    "$WORK/input/" 2>/dev/null || true
cp "$DIST"/lib/*.dll   "$WORK/input/" 2>/dev/null || true

# vendor 从哪来 ✓（2026-09-27 改过 ✓，**这条改动是"Windows 不再发 zip"的前提** ✓）
#
# 改动前：只认"从刚打好的 zip 里掏" ✗ + 一个永远为空的 `$DIST/vendor` ✓。
# ⇒ **一旦 Windows 不再产 zip，安装器就会悄悄地少掉 psmux** ✗✓ ——
#   而它的表现是"装完了说没有 tmux/psmux" ✓（不是报错 ✗），最难查的那一类 ✓。
#   实测确认过 `daemon/build/install/daemon/vendor/` **是空的** ✓（`installDist` 不管 vendor ✓，
#   vendor 是 `pack-daemon.sh` 在**它自己的临时 STAGE** 里拷的 ✓）。
#
# 现在三级：
#   ① `$DIST/vendor`（有人手工放了 / 将来 installDist 会管 ✓）
#   ② 已经打好的 zip 里掏（**CI 与本地旧流程都还有这一步** ✓，保持能用 ✓）
#   ③ **都没有 ⇒ 请 `pack-daemon.sh` 现捎一份** ✓：它是最懂 vendor 的人 ✓
#      （素材 / 缓存 / 下载三条路都在它里面 ✓），我们只要它产出的 `daemon/vendor` ✓，
#      打完就把那个临时 zip 删掉 ✓ —— **用户手上不会多一个 zip** ✓。
VENDOR=""
if [ -d "$DIST/vendor" ]; then
    VENDOR="$DIST/vendor"
    echo "==> vendor 用 ${DIST}/vendor ✓"
fi

if [ -z "$VENDOR" ]; then
    # zip 可能在两处：本地是 build/release/，**CI 里 release.yml 把它放在仓库根目录**。
    for cand in build/release/AirControl-Server-*-v"$VERSION".zip AirControl-Server-*-v"$VERSION".zip; do
        [ -f "$cand" ] || continue
        unzip -q -o "$cand" 'daemon/vendor/*' -d "$WORK/zip" 2>/dev/null && VENDOR="$WORK/zip/daemon/vendor"
        break
    done
    [ -n "$VENDOR" ] && echo "==> vendor 从现成的 zip 里掏 ✓"
fi

if [ -z "$VENDOR" ]; then
    # ③ 都没有 ⇒ **请 `pack-daemon.sh` 现捎一份** ✓。
    #
    # ⚠️ **别指望它产出的那个 zip，我们只要它里面的 vendor** ✓（2026-09-29 改 ✓）：
    #   上一版是"跑一遍 pack-daemon.sh（它会打 zip）→ 从 zip 里掏 → 删 zip" ✗ ——
    #   能work ✓，但**每次打安装器都要白打一遍 zip** ✗（CI 上 Windows 已经不产 zip 了 ✓、
    #   `release.sh` 本地也不产了 ✓ ⇒ 那一步纯粹是浪费 ✓，而它自己还会去下载 tmux/psmux ✓）。
    #   现在改用**同一个脚本的 `--vendor-only`** ✓：它在临时目录里组装 stage、
    #   把 vendor 拷进去就停 ✓（不压缩、不产出 zip ✓），我们再把那个目录拿走 ✓。
    #   ⇒ 一条实现、两种用法 ✓ —— 素材 / 缓存 / 下载那三条路仍然只有它一份 ✓。
    echo "==> 没有现成的 vendor ⇒ 请 pack-daemon.sh 现捎一份（只组装，不打 zip）"
    vt="$(mktemp -d)"
    if bash "$(cd "$(dirname "$0")" && pwd)/pack-daemon.sh" windows-x64 "$VERSION" "$DIST" "$vt" --vendor-only >/dev/null 2>&1 \
       && [ -d "$vt/daemon/vendor" ]; then
        VENDOR="$vt/daemon/vendor"
        echo "==> vendor 已就绪（$(ls "${VENDOR}" 2>/dev/null | tr '\n' ' '))"
    fi
fi

if [ -z "$VENDOR" ]; then
    echo "⚠️  找不到 vendor（自带 tmux / psmux）—— 打出来的包将**不能离线装会话管理**。" >&2
    echo "    手工放一份到 ${DIST}/vendor，或设 AIRCONTROL_PSMUX_ZIP=<下好的 zip>。" >&2
fi

# ⚠️ **必须两段式**：直接 `--type dmg` 时 jpackage 自己先建 app-image 再打包，
# 中间**没有机会把 vendor 放进 Contents/vendor** —— dmg 里的 app **会缺 tmux**，
# 而且不报错（只表现为"没有 tmux"）。所以：先出 app-image → 放 vendor → 再从它出安装包。
echo "==> 第 1 段：app-image（这一步要几十秒）"

# ⚠️ **不是要 app-image 时，中间产物放临时目录** ✓（2026-09-27 改 ✓）：
#   原来一律 `--dest "$OUT"` ✗ ⇒ 产 msi 时，`$OUT` 里除了 msi **还会多一个 154MB 的
#   `AirControl/` 目录** ✓（app-image 的中间产物 ✓）—— 而 `$OUT` 就是**要发出去的产物目录** ✓
#   （`release.sh` 把它直接交给 `publish-public.sh` ✓）⇒ 那个目录会**跟着一起被发布** ✗
#   （一个装好的 exe 目录躺在 Release 附件里 ✓，用户不知道那是什么 ✓）。
#   现在：只要 `--type` 不是 app-image ✓，app-image 就建在临时目录里 ✓，用完即删 ✓。
if [ "$TYPE" = "app-image" ]; then
    STAGE="$OUT"
elif [ -n "${AIRCONTROL_KEEP_APPIMAGE_DIR:-}" ]; then
    # ⚠️⚠️ **2026-10-02 加** ✗✓（**CI 的安全闸要用它 ✓**）：
    #
    # 现场：加了这条之前，CI 那步「安全闸（扫安装器内容）」**必红** ✗ ——
    #   ```
    #   ##[error]找不到 app-image —— 安全闸没东西可扫，不能当它干净
    #   ```
    #   而**安装器明明打出来了** ✓（日志里「✓ 打包安装器」是绿的 ✓）。
    #
    # 为什么 ✗：出 deb/msi 时 app-image 建在临时目录里 ✓（就是上面那条注释说的 ✓），
    #   **用完即删** ✓ ⇒ 闸门去 `build/installer/` 找 `AirControl` 时**那儿什么都没有** ✗。
    #
    # ⚠️ 而**为什么非得扫 app-image 不可** ✗：deb / msi / dmg **都是压缩格式** ✓，
    #   发布脚本那一道**只能扫到未压缩的部分** ✓（见工作流里那段注释 ✓）——
    #   ⇒ **扫 app-image = 把安装器完整扫一遍** ✓，这是**唯一**能扫全的地方 ✓。
    #
    # ⇒ CI 里把 `AIRCONTROL_KEEP_APPIMAGE_DIR` 指到 `build/installer` ✓：
    #   闸门找得到 ✓，而**它不会被当成产物发出去** ✗ ——
    #   上传那步用的是 `build/installer/*.deb`（**通配到文件** ✓），
    #   `publish-public.sh` 也是按后缀收 ✓ ⇒ **那个 154MB 的目录进不去** ✓。
    STAGE="$AIRCONTROL_KEEP_APPIMAGE_DIR"
    mkdir -p "$STAGE"
else
    STAGE="$WORK/appimage"
    mkdir -p "$STAGE"
fi
rm -rf "$STAGE/AirControl.app" "$STAGE/AirControl"

# ⚠️⚠️ **Windows 上【不加】`--win-console`** ✓✓（2026-09-27 用户定的 ✓）：
#    jpackage 在 Windows 上默认把启动器打成 **GUI 子系统**（PE `Subsystem=2` ✓，实测 ✓）。
#    我一度加了 `--win-console` 想让它"双击能看到横幅" ✗ —— 那**方向错了** ✗：
#    用户的原话是「**我们安装后启动的是需要Server服务端，不是终端类型的**」✓✓。
#    `--win-console` 恰恰是把它变成**终端类型** ✗（双击弹一个黑控制台窗口 ✓，
#    关掉窗口 = 停服务 ✓）—— 那是 zip 那条路（`daemon.bat`）的行为 ✓，不是安装包的 ✓。
#    ⇒ 所以这里保持 GUI ✓，缺的那块（**桌面窗口**）由 `StatusWindow` 补 ✓ ——
#      见下面 `StatusWindow.shouldShow()` 的 Windows 分支 ✓。
#
#    ⚠️ 别用"从终端跑有没有输出"当判据 ✗：GUI 子系统**继承了终端的控制台**照样能写 ✓，
#      所以判据只能看 **PE 头** ✓（自检里有这一条 ✓）。
"$JPACKAGE" --type app-image \
    --name AirControl \
    --input "$WORK/input" \
    --main-jar daemon.jar \
    --main-class dev.aircontrol.daemon.MainKt \
    --dest "$STAGE" \
    --app-version "$JPKG_VERSION" \
    "${MAC_ARGS[@]+"${MAC_ARGS[@]}"}" \
    "${ICON_ARGS[@]+"${ICON_ARGS[@]}"}" \
    # ⚠️ **不要再加 `-Dapple.awt.UIElement=true`** ✗（2026-09-23 去掉）：
    #    它在 macOS 上的含义是"**没有 Dock 图标、没有菜单栏、不显示窗口**" ✓ ——
    #    于是从访达双击启动的用户：弹完授权、**屏幕上什么都没有** ✗✓，
    #    再点一次还是没有 ✓（用户实测反馈原话 ✓）。
    #    现在换成：从访达启动时弹一个**状态窗口**（连接码/地址/权限状态 ✓ + 授权后自动重启 ✓），
    #    见 `daemon/desktop/StatusWindow.kt` ✓；从终端启动的人看到的是原来那张字符横幅 ✓，
    #    行为一点不变 ✓（窗口只在 .app 且没有终端时才弹 ✓）。

# ── ★★ 自包含化（2026-10-02 加 ✓✓ —— **用户一句话点破的** ✓）
#
# > 「**你修复不是改源码？那下次开发后打包又不正常？**」
#
# **完全正确** ✗✓ —— 那几件事（最低系统版本 / Homebrew 依赖 / JNA 解包 ✓）
# 一度只被修在**产物**上 ✓ ⇒ **重新 jpackage 一次就全部回退** ✗✓。
# ⇒ 它们是**这个 .app 本身的缺陷** ✓（★ 站外 .dmg/.zip 的下载者同样中招 ✗）
#   ⇒ **必须在【生成它的这一步】修** ✓。
#
# ⚠️ **这一步会改 plist / cfg / dylib ⇒ 原签名全废** ✗✓ ⇒ 后面**必须重签** ✓
#   （macOS 分支下面那两处签名已经在这之后 ✓）。
APP_BUILT="$(find "$STAGE" -maxdepth 1 -name "*.app" -type d 2>/dev/null | head -1)"
if [ -n "$APP_BUILT" ]; then
    echo
    bash scripts/bundle-jdk-deps.sh "$APP_BUILT" || { echo "✗ 自包含化失败 ✗" >&2; exit 1; }

    # ⚠️⚠️⚠️ **改完必须【整包重签】—— 这是公证逼出来的** ✗✓（2026-10-02 ✓✓）
    #
    # 上面那步动了 plist ／ cfg ／ dylib（`install_name_tool` ✓）⇒
    # **jpackage 之前做的那轮签名全部作废** ✗✓。而公证会把归档里**每一个二进制**
    # 都独立扫一遍 ✓，于是报回来是这样一串（**原始日志 ✓**）：
    # ```
    #   error | The binary is not signed with a valid Developer ID certificate.
    #           …/Contents/app/libaircontrol_capture.dylib
    #   error | The signature does not include a secure timestamp.
    #           …/Contents/runtime/Contents/Home/lib/jspawnhelper
    #   error | The executable does not have the hardened runtime enabled.
    #           …/Contents/runtime/Contents/Home/lib/jspawnhelper
    # ```
    # ⚠️ **这坑不是这次才有的** ✗✓：**v0.2.5 的 dmg 当时也是 `Invalid`** ✓
    #   （`notarytool history` 里躺着 ✓）—— 只是一直**没人把那条日志拿出来看** ✓。
    #
    # ⚠️ **顺序死规矩**（与 MAS 那条同源 ✓）：**由内向外** ✗✓ ——
    #   先签嵌套的 ✓，**最后**签 `.app` 本体 ✓。反过来 ⇒ 本体封条当场失效 ✗。
    if [ "$(uname -s)" = "Darwin" ] && [ -n "${MAC_SIGN_ID:-}" ]; then
        echo "==> 自包含化改过包 ⇒ 【整包重签】（由内向外 ✓，公证的硬要求 ✓）"
        RESIGNED=0
        while IFS= read -r f; do
            if file -b "$f" 2>/dev/null | grep -q "Mach-O"; then
                codesign --force --sign "$MAC_SIGN_ID" --options runtime --timestamp "$f" \
                    >/dev/null 2>&1 && RESIGNED=$((RESIGNED + 1))
            fi
        done < <(find "$APP_BUILT/Contents" -type f \( -name "*.dylib" -o -name "jspawnhelper" -o -perm -u+x \) 2>/dev/null)
        codesign --force --sign "$MAC_SIGN_ID" --options runtime --timestamp "$APP_BUILT" >/dev/null 2>&1
        echo "    ✓ 重签了 ${RESIGNED} 个嵌套二进制 ＋ .app 本体"

        # ⚠️⚠️ **这条回读【只提醒，不判死】** ✗✓（2026-10-02 **复现并定到根因** ✓✓）
        #
        # `sign-jar-natives.sh` 里那句「回读会假警报，**根因没定到** ✗」——
        # **根因就是它** ✓：
        # ```
        #   同一份刚签完的 .app：
        #     · 在【脚本里】紧接签名之后查 → 报 5 个「没签上」   ✗ 假警报
        #     · 隔一会儿【另起命令】查同一份 → 一个都不缺          ✓ 真签上了
        # ```
        # ⇒ **`codesign -dvvv` 紧跟签名之后读，会读到滞后/缓存的结果** ✓。
        # ⇒ 那两位同事当年定的「**只提醒，不判死**」是**对的** ✓✓；
        #   我 2026-10-02 一度把它改成**硬失败** ✗ ⇒ **直接把 dmg 打不出来** ✓。
        # ⇒ **该判死的地方是公证** ✓（它用**独立**、非缓存的一遍扫描 ✓）——
        #   别在这儿自造一道会误报的闸 ✗。
        #
        # ⚠️ **另外：管道末尾【不许】挂 `head`** ✗✓（同一天踩到 ✓）：
        #   本脚本是 `set -euo pipefail` ✓ ⇒ `head -5` 读够就关管道 ✓
        #   ⇒ 上游收 **SIGPIPE** ⇒ **整条管道非零** ✗ ⇒ `set -e` **当场退出** ✗✓。
        #   现象极具迷惑性：日志**停在上一行** ✓、这段的提示**一句都没打** ✓，
        #   外面只看到「⚠️ 安装器没打出来」✓ —— 看着像 dmg 坏了 ✗，
        #   **其实是脚本死在这儿** ✓。⇒ 用 `awk 'NR<=5'` ✓（读完不关管道 ✓）。
        BAD="$(find "$APP_BUILT/Contents" -type f \( -name "*.dylib" -o -name "jspawnhelper" -o -perm -u+x \) 2>/dev/null \
              | while read -r f; do
                    file -b "$f" 2>/dev/null | grep -q "Mach-O" || continue
                    codesign -dvvv "$f" 2>&1 | grep -q "Authority=Developer ID Application" || echo "$f"
                done | awk 'NR<=5')"
        if [ -n "$BAD" ]; then
            echo "    ⚠️ 回读没确认（★ 已知会假警报 —— **以公证结果为准** ✗）：" >&2
            echo "$BAD" | sed 's/^/       /' >&2
        else
            echo "    ✓ 回读确认：所有 Mach-O 都是 Developer ID 签名 ✓"
        fi
    fi
fi


# ③ app-image 的目录名与 vendor 位置**各平台不同** —— 这是 CI 探针试出来的。
#
# ⚠️ 我第一版写死了 macOS 的 `.app`，于是 Linux/Windows 上第二段直接失败：
#     Error: App image directory ".../AirControl.app" does not exist
#
# ⚠️⚠️ **2026-09-27 补上 Windows 那一行** ✗✓（实测踩到 ✓）：
#    下面原来只有 macOS 与 `lib/app` 两条 ✗，而 **Windows 的布局是第三条** ✓：
#      实测 jpackage 在 Windows 上把 jar 放在 **`AirControl/app/*.jar`** ✓（不是 `lib/app` ✓）
#      → 两条都不匹配 ⇒ `VENDOR_DIR=""` ⇒ 打出一句"认不出 app-image 的布局" ✓
#      → **psmux 没进包** ✗✓（147M 的 exe 装出来会说"没有 tmux/psmux" ✓，而且不报错 ✓）。
#    实际布局（`TmuxInstaller.bundledTarball` 的判据是 **"jar 的上一级的上一级"** ✓）：
#      macOS   → AirControl.app/Contents/app/*.jar → vendor 放 Contents/vendor ✓
#      Windows → AirControl/app/*.jar              → vendor 放 AirControl/vendor ✓
#      Linux   → AirControl/lib/app/*.jar          → vendor 放 lib/vendor ✓
APP_DIR="$STAGE/AirControl.app"
[ -d "$APP_DIR" ] || APP_DIR="$STAGE/AirControl"

# ⚠️⚠️ **把真实版本号写回 Info.plist** ✗✓（2026-09-29 加 ✓，用户报过 ✓）：
#   用户的原话：「系统信息看不出装的是哪个版本」✓ ——
#   因为 jpackage 把 **`CFBundleVersion` 和 `CFBundleShortVersionString` 都**写成那个
#   "去掉前导 0." 的数字版 ✗（0.2.0 ⇒ `2.0` ✓，0.1.83 ⇒ `1.83` ✓）
#   ⇒ Finder「显示简介」和系统信息里**看不出这是 0.2.0** ✗。
#   按 Apple 的规矩：`CFBundleVersion` **必须是**点分数字 ✓（保持 jpackage 写的值 ✓），
#   而 `CFBundleShortVersionString` **允许** `0.2.0` 这种字符串 ✓ ⇒ 只改后者 ✓。
#   位置很关键：**必须在出 dmg 之前**改 ✓（dmg 是从这个 app-image 打的 ✓）。
if [ -f "$APP_DIR/Contents/Info.plist" ]; then
    PL="$APP_DIR/Contents/Info.plist"
    /usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString $VERSION" "$PL" 2>/dev/null \
        || /usr/libexec/PlistBuddy -c "Add :CFBundleShortVersionString string $VERSION" "$PL" 2>/dev/null
    # Finder 的"简介"那行也带上版本 ✓（`CFBundleGetInfoString` ✓）
    /usr/libexec/PlistBuddy -c "Set :CFBundleGetInfoString AirControl $VERSION" "$PL" 2>/dev/null \
        || /usr/libexec/PlistBuddy -c "Add :CFBundleGetInfoString string AirControl $VERSION" "$PL" 2>/dev/null
    echo "==> 版本元数据：CFBundleShortVersionString=${VERSION}（CFBundleVersion 仍是 $(/usr/libexec/PlistBuddy -c 'Print :CFBundleVersion' "$PL" 2>/dev/null) ✓）"

    # ⚠️⚠️ **构建号可以显式指定** ✗✓（2026-10-03 加 ✓✓ —— 实测驱动 ✓）
    #
    # ## 为什么需要它 ✗
    #
    # jpackage 把 `CFBundleVersion` 按版本号写 ✓（0.2.7 ⇒ `2.7` ✓）⇒
    # ★ **同一个版本号重传时构建号必然撞车** ✗✓ —— App Store 当场拒：
    # ```
    #   90189 (Redundant Binary Upload. You've already uploaded a build with
    #   build number '2.7' for version number '0.2.7'.)
    # ```
    # （2026-10-03 实测 ✓）。而 Apple 只要求它在**同一个版本号内唯一** ✓
    # ⇒ 重传时给一个更大的数就行 ✓。
    #
    # ⚠️ **位置是死的** ✗✓：必须在**签名之前**改 —— 签完再动 plist，封条当场作废 ✓。
    #   （下面几行就是签名那一段 ✓，所以这里正好在它前面 ✓。）
    if [ -n "${AIRCONTROL_MAC_BUILD:-}" ]; then
        /usr/libexec/PlistBuddy -c "Set :CFBundleVersion ${AIRCONTROL_MAC_BUILD}" "$PL" 2>/dev/null \
            || /usr/libexec/PlistBuddy -c "Add :CFBundleVersion string ${AIRCONTROL_MAC_BUILD}" "$PL" 2>/dev/null
        echo "==> CFBundleVersion 显式设为 ${AIRCONTROL_MAC_BUILD}（重传用 ✓，在签名之前 ✓）"
    fi

    # ⚠️⚠️ **回读 bundle id 当场对账，不对就让打包失败** ✗✓（2026-09-29 加 ✓）
    #
    # 为什么值得一条**硬**自检（而不是打印一行让人自己看 ✗）：
    #   `--mac-package-identifier` 万一没生效（拼错 / 哪天被人删掉 / jpackage 改了行为 ✓），
    #   打出来的包**照样能跑、照样能装、照样能发** ✓ —— 只有等到
    #   「**签名 / 公证 / TCC 授权**对不上」那一刻才炸 ✗，而那时人已经在查别的地方了 ✓。
    #   bundle id 是**身份** ✓，身份错了的包不该被发出去 ⇒ 这里**直接失败** ✓
    #   （和上面"补签之后封条必须有效 ✓、否则 exit 1"同一个道理 ✓）。
    #
    # 位置也是刻意的 ✓：跑在**出 dmg / pkg 之前** ✓（第二段是从这个 app-image 打的 ✓）
    #   ⇒ 错了就在第 1 段停住 ✓，不会白打一个几十秒的安装器 ✓。
    got_id="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$PL" 2>/dev/null || true)"
    if [ "$got_id" != "$MAC_BUNDLE_ID" ]; then
        echo "❌ bundle id 不对：期望 ${MAC_BUNDLE_ID}，实际 ${got_id:-（读不到）}" >&2
        echo "   ⇒ 这个包不该发：签名 / 公证 / TCC 都会认在**错误的身份**上 ✗" >&2
        exit 1
    fi
    echo "==> 应用身份：CFBundleIdentifier=${got_id} ✓"
fi
if [ -d "$APP_DIR/Contents/app" ]; then
    VENDOR_DIR="$APP_DIR/Contents/vendor"
elif [ -d "$APP_DIR/lib/app" ]; then
    VENDOR_DIR="$APP_DIR/lib/vendor"
elif [ -d "$APP_DIR/app" ]; then
    VENDOR_DIR="$APP_DIR/vendor"
else
    VENDOR_DIR=""
fi
echo "==> app-image：${APP_DIR}（vendor 目标：${VENDOR_DIR:-未识别}）"

# vendor 必须放到 bundledTarball 找的位置
if [ -n "$VENDOR" ] && [ -n "$VENDOR_DIR" ]; then
    cp -R "$VENDOR" "$VENDOR_DIR"
    echo "==> vendor 已放到 ${VENDOR_DIR}（$(ls "$VENDOR" | grep -c 'tmux-.*\.tar\.gz') 个 tmux 包）"
elif [ -n "$VENDOR" ]; then
    echo "⚠️  认不出 app-image 的布局，vendor 没放进去（离线装 tmux 会不可用）" >&2
fi

# ── ③.4 **补签**：拷完 vendor 之后，封条（seal）必须重打 ✓✓ ──────────────────
#
# ⚠️ jpackage 是**先签名**的 ✓，而我们是**签完之后**才往 `Contents/vendor` 里拷 tmux ✗✓ ——
# 于是封条当场就破了 ✓。2026-09-24 在**发布出去的 0.1.68 dmg** 上实测：
#
#     codesign --verify --deep --strict → a sealed resource is missing or invalid ✗
#         file added: …/Contents/vendor/tmux-3.7c-linux-x86_64.tar.gz ✗
#         file added: …/Contents/vendor/tmux-LICENSES.tar.gz ✗
#
# 后果不是"跑不起来"（本机 macOS 26 上照样能开 ✓ —— 这点得如实说 ✓），而是**在 Gatekeeper
# 严格的环境里会报"AirControl.app 已损坏"** ✗ —— 那句话对用户**毫无可操作性** ✓；
# 而"未识别的开发者"至少还有"右键 → 打开"这条路 ✓✓。**能自救的错误**和**不能自救的错误**不是一回事 ✓。
#
# 所以：拷完 vendor **必须补签一次**（ad-hoc ✓，不需要苹果开发者账号 ✓），并且**当场验封条** ✓。
# 验不过就让打包**失败** ✗ —— 一个"已损坏"的包不该被发出去 ✓。
if [ -n "${APP_DIR:-}" ] && [ -n "${VENDOR_DIR:-}" ] && command -v codesign >/dev/null 2>&1; then
    echo "==> 补签（vendor 拷进去之后，封条要重打 ✓）"
    # ⚠️⚠️ **2026-09-29 ⑤：优先用【自签名证书】签，ad-hoc 只当退路** ✓✓ ——
    # 为什么 ✗：ad-hoc 签名没有证书链 ⇒ TCC 的 DR 退化成 `identifier + **cdhash**` ✗
    # ⇒ **每次重新构建 cdhash 都变** ⇒ 系统眼里"换了个程序" ✗ ⇒
    # 录屏授权**开关还亮着却匹配不上**（实测就是 rc=5：preflight 说已授权、一帧不来 ✓）。
    # 换成一个稳定的自签名身份 ⇒ DR 变成 `identifier + certificate leaf hash` ✓
    # ⇒ **重启不用重授 ✓、重建/升级也不用 ✓**（只要证书与 bundle id 不变 ✓）。
    # 名字可以用 AIRCONTROL_CODESIGN_IDENTITY 覆盖 ✓；没有那张证书就**原样退回 ad-hoc** ✓
    #（不改变今天的默认行为 ✓，只是给"想要稳定授权"的人一条路 ✓）。
    # 身份在上面（`MAC_SIGN_ID`）已经选好了 ✓ —— 那里是**唯一**一处选身份的地方 ✓
    #（补签与 jpackage 必须用**同一个**身份 ✓，否则封条与嵌套签名对不上 ✓）。
    SIGN_ARGS=(--force)
    if [ "$MAC_SIGN_IS_DEV_ID" = 1 ]; then
        # ⚠️⚠️ **真证书这条路：强化运行时 ＋ 时间戳 ＋ entitlements，而且【不加 `--deep`】** ✗✓
        #   · `--options runtime` ＋ `--timestamp` —— **公证的硬要求** ✓（少一条就被拒 ✗）；
        #   · **`--deep` 反而不能加** ✗✓：`Contents/runtime/` 里那些嵌套件，
        #     jpackage 上面已经用 Developer ID 签好了 ✓；`--deep` 会**拿我们这套参数
        #     把它们重签一遍** ✗ —— 而 `--deep` 签名是苹果**明确不建议**的 ✓
        #     （它不保证给每个嵌套件套上正确的 entitlements / 选项 ✓）
        #     ⇒ 典型后果是「公证被拒，而理由指不到点子上」✗（查半天 ✓）。
        SIGN_ARGS+=(--sign "$MAC_SIGN_ID" --options runtime --timestamp)
        if [ -f "$MAC_ENTITLEMENTS" ]; then
            SIGN_ARGS+=(--entitlements "$MAC_ENTITLEMENTS")
        fi
        echo "    签名：${MAC_SIGN_ID}（真证书 ✓ 强化运行时 ＋ 时间戳 ＋ entitlements ✓）"
    else
        sign_id="${MAC_SIGN_ID:--}"
        [ -n "$sign_id" ] || sign_id="-"
        if [ "$sign_id" = "-" ]; then
            echo "    签名：ad-hoc（没找到自签名证书 ⇒ 重建之后 macOS 会认成新程序，录屏授权要重给 ✓）"
        else
            echo "    签名：${sign_id}（自签名 ✓ 重建/升级不用重新授权 ✓）"
        fi
        SIGN_ARGS+=(--deep --sign "$sign_id")
    fi

    # ⚠️⚠️ **jar 【里面】的原生库也得签** ✗✓（**2026-10-02 实测加 ✓**）——
    #   必须**在签 App 之前**做 ✓：App 的封条会把 `Contents/app/*.jar` 的哈希一起封进去 ✓，
    #   改完 jar 再签 App 才是一致的 ✓（反过来 ⇒ 封条立刻失效 ✗）。
    #   为什么非得签 ✗：公证被拒的原始理由就是它 ✓ ——
    #     `jansi-2.4.1.jar/…/Mac/arm64/libjansi.jnilib: The binary is not signed.` ✓
    #   而 `codesign --deep` **穿不进 jar** ✗ ⇒ 只能解开、签、封回去 ✓（见那个脚本的头注 ✓）。
    #   只在【真证书】这条路上做 ✓：ad-hoc 签名不需要公证 ✓，也就不需要它 ✓。
    if [ "$MAC_SIGN_IS_DEV_ID" = 1 ]; then
        echo "==> 签 jar 里的原生库（公证的硬要求 ✓）"
        if ! bash "$(dirname "$0")/sign-jar-natives.sh" "$APP_DIR" "$MAC_SIGN_ID"; then
            echo "❌ jar 里的原生库没签成 —— 公证必被拒 ✗，别往下走" >&2
            exit 1
        fi
    fi

    if codesign "${SIGN_ARGS[@]}" "$APP_DIR" >/dev/null 2>&1; then
        if codesign --verify --deep --strict "$APP_DIR" >/dev/null 2>&1; then
            echo "    ✓ 封条有效（codesign --verify 通过 ✓）"
        else
            echo "❌ 补签之后封条仍无效 —— Gatekeeper 严格的环境里用户会看到"已损坏" ✗（无法自救 ✓）。" >&2
            exit 1
        fi
    else
        echo "❌ 补签失败（codesign 出错）—— 同上，这一版不该发。" >&2
        exit 1
    fi

    # ⚠️⚠️ **回读身份，确认它真是我们要的那个** ✗✓（2026-09-29 加 ✓，有实测依据 ✓）
    #
    # 为什么非要回读不可 ✗：「命令没报错」在这里**一点证明力都没有** ✓✓ —— 本机实测：
    # 给 jpackage 一个**不存在**的证书名，它 **退出码 0 ＋ 输出 0 字节 ＋ 照样吐出一个
    # ad-hoc 签名**的包 ✓✓。也就是说，**静默降级是这个工具的正常行为** ✗，
    # 而后果是"以为签了 Developer ID，其实没有" ⇒ 公证必被拒 ✓（或者更坏：发出去了 ✗）。
    # ⇒ 判据只能落在**产物**上 ✓（和本仓"结论必须来自实测"是同一条 ✓）。
    if [ "$MAC_SIGN_IS_DEV_ID" = 1 ]; then
        dv="$(codesign -dv "$APP_DIR" 2>&1)"
        got_team="$(printf '%s\n' "$dv" | sed -n 's/^TeamIdentifier=//p')"
        if printf '%s\n' "$dv" | grep -q '^Signature=adhoc'; then
            echo "❌ 要的是 Developer ID 签名，产物却是 **ad-hoc** ✗ —— 这一版公证必被拒，不该发。" >&2
            exit 1
        fi
        if [ -z "$got_team" ] || [ "$got_team" = "not set" ]; then
            echo "❌ 产物没有 TeamIdentifier ✗（Developer ID 签名一定带团队 ✓）—— 同上，不该发。" >&2
            exit 1
        fi
        echo "    ✓ 身份回读：TeamIdentifier=${got_team}（Developer ID ✓）"
        # ⚠️ entitlements 也要回读 ✓：本机实测 —— `--mac-entitlements` **不给证书时
        # jpackage 是"接受但静默不写进去"的** ✗✓（退出码 0、回读只有一行 Executable ✓）。
        # 所以只要它出现在参数里，就必须在产物里读得到 ✓。
        if [ -f "$MAC_ENTITLEMENTS" ]; then
            ent="$(codesign -d --entitlements - "$APP_DIR" 2>/dev/null || true)"
            if ! printf '%s' "$ent" | grep -q 'com.apple.security.cs.allow-jit'; then
                echo "❌ entitlements 没写进产物 ✗（强化运行时下 JVM/JNA 会起不来 ✓）—— 不该发。" >&2
                exit 1
            fi
            echo "    ✓ entitlements 回读：三条都在 ✓"
        fi
    fi
fi

# ③.5 安装器形态（dmg/pkg/msi/deb…）从**刚修好的** app-image 出，这样 vendor 一定在里面
if [ "$TYPE" != "app-image" ]; then
    echo "==> 第 2 段：从上面的 app-image 出 ${TYPE}"

    # ⚠️⚠️ **Windows 的 msi 必须加 `--win-per-user-install`** ✓✓（2026-09-27 实测 ✓）：
    #   不加的话 jpackage 产出的那个 msi 是 **`ALLUSERS=1`（机器级安装）** ✓ ——
    #   实测（非提权 shell，静默装）**直接失败** ✗：
    #     `Error 1925. You do not have sufficient privileges to complete this installation
    #      for all users of the machine. Log on as administrator and then retry.`
    #     `MSI_LUA: Installation UI level is silent, no credential elevation is possible`
    #   我又试了强行 `ALLUSERS=""` 降级 ✗ —— 还是失败 ✓，只是换了个说法：
    #     `Error 1303. The installer has insufficient privileges to access this directory:
    #      C:\Program Files\AirControl.` ✓
    #   （因为机器级安装的目标目录就是 `C:\Program Files\AirControl` ✓。）
    #
    #   ⇒ 加 `--win-per-user-install` 之后**装到用户目录、不要管理员** ✓✓，
    #     双击 msi 就能装完 ✓ —— 这对"用户自己从 Release 页下下来装"是**决定性**的 ✓：
    #     我们的用户多半不是管理员 ✓，让他们去提权等于把功能砍掉一半 ✗。
    #     （代价：装的是当前用户 ✓，别的用户看不到 ✓ —— 对"Server服务端装在自己机器上"正合适 ✓。）
    #
    #   ⚠️ 顺带：`--win-menu` 给开始菜单项 ✓（不然装完了在开始菜单里找不到 ✗ ——
    #     "装了个寂寞"是 Windows 用户最直接的差评来源 ✓）。
    WIN_ARGS=()
    case "$(uname -s)" in
        MINGW*|MSYS*|CYGWIN*)
            case "$TYPE" in
                msi|exe)
                    # ⚠️⚠️ **这四个参数缺一个，用户就少一样东西** ✓✓（2026-09-29 补齐 ✓，改前实测 ✓）：
                    #
                    #   `--win-per-user-install`  装到用户目录、**不要管理员** ✓（见下面那段长注释 ✓）
                    #   `--win-menu`              开始菜单项 ✓
                    #   `--win-shortcut`          ★ **桌面快捷方式** ✓✓
                    #   `--win-dir-chooser`       ★ **安装位置可选** ✓✓（而且它是"有没有向导"的开关 ✓，见下）
                    #
                    # ⚠️⚠️ **`--win-dir-chooser` 不只是"加一个选目录的框"** ✗✓（2026-09-29 查清 ✓）：
                    #   不加它时，jpackage 打出来的 msi **一张 UI 表都没有** ✓
                    #   （实测：25 张表里没有 `Dialog` / `Control` / `UIText` ✓）⇒ 双击是
                    #   **全静默安装** ✗ —— 没有向导 ✓、没有进度 ✓、**连"装到哪了"都不说** ✓
                    #   （用户原话：「**安装过程没有选择安装位置**」✓ 就是这个 ✓）。
                    #   加上它就是 WiX 的 `WixUI_InstallDir` 那一套 ✓：欢迎 → **选目录** → 进度 → 完成 ✓。
                    #
                    # ⚠️ 而"装完桌面上没有图标"是**另一件事** ✗：那要 `--win-shortcut` ✓
                    #   （实测改前 `Shortcut` 表只有 1 行、`Directory_` 是 `ProgramMenuFolder` ✓）。
                    WIN_ARGS=(--win-per-user-install --win-menu --win-shortcut --win-dir-chooser)
                    # ⚠️ **元数据必须给** ✓✓（2026-09-27 实测 ✓）：不给 `--vendor` / `--description` 时，
                    #    jpackage 写进去的是 `Manufacturer = 未知` ✓ ⇒ 实测后果有两个，都很难看 ✓：
                    #      ① 开始菜单里那个文件夹叫 **`未知`** ✓（`…\Start Menu\Programs\未知\AirControl.lnk` ✓）
                    #      ② 「应用和功能」里那一列写着 **`Publisher: 未知`** ✓
                    #    —— 用户装完看到的就是"这软件是谁发的都不知道" ✗。
                    #    ⚠️ 注意 `--description` 在这个 JDK 上**不在 `--help` 里但被接受** ✓（实测 ✓）；
                    #      给之前先确认它不是空串 ✓（空的话宁可不传 ✓，免得 jpackage 报错 ✓）。
                    WIN_ARGS+=(--vendor "AirControl")
                    WIN_ARGS+=(--description "AirControl Server服务端：手机连这台电脑的终端 / 画面 / 文件")
                    ;;
            esac
            ;;
    esac

    "$JPACKAGE" --type "$TYPE" \
        --name AirControl \
        --app-image "$APP_DIR" \
        --dest "$OUT" \
        --app-version "$JPKG_VERSION" \
        "${ICON_ARGS[@]+"${ICON_ARGS[@]}"}" \
        "${WIN_ARGS[@]+"${WIN_ARGS[@]}"}"
fi

#   ⚠️ 本机架构（不跟 SLUG 走 ✗）：SLUG 是**调用者给的标签** ✓，而这里要的是"**这份产物跑在什么架构上**" ✓
#      —— jpackage **不能交叉编** ✓，所以后者就是本机 ✓。两个来源分开写，免得哪天 SLUG 传了别的还照抄 ✓。
case "$(uname -m)" in
    arm64|aarch64) ARCH_TAG="arm64" ;;
    x86_64|amd64)  ARCH_TAG="x64"   ;;
    *)             ARCH_TAG="$(uname -m)" ;;
esac

# ③.6 产物改名成**产品版本 + 新命名规范** ✓：
#   · `jpackage` 只会把 `1.52` 写进文件名 ✓，而用户认的是 `0.1.52` ✓（不改名就有两个对不上的版本号 ✓）；
#   · ⚠️⚠️ **命名规范以仓库为准** ✓✓（2026-09-29 用户定 ✓，见那三条 `release:` 提交 ✓）：
#
#         AirControl-<Server|Client>-<系统>-<架构>-v<版本>.<后缀>
#
#     | 产物 | 新名字（就是规范 ✓） |
#     |---|---|
#     | Windows 安装包 | `AirControl-Server-Windows-x64-v<版本>.msi` ✓ |
#     | macOS 安装包   | `AirControl-Server-macOS-Apple-Silicon-v<版本>.dmg` ✓ |
#     | macOS zip      | `AirControl-Server-macOS-Apple-Silicon-v<版本>.zip` ✓ |
#     | Linux zip      | `AirControl-Server-Linux-x64-v<版本>.zip` ✓ |
#     | Android        | `AirControl-Client-Android-v<版本>.apk` ✓ |
#
#     ⚠️ 架构词按规范写成 **`Apple-Silicon` / `Intel` / `x64` / `ARM64`** ✓（`silicon` 要映射 ✓，
#        见 `pack-daemon.sh` 里 `_zip_arch` 那段 —— 实测直接拿 slug 拼会拼出 `macOS-silicon` ✗）。
#     ⚠️ **新名字里没有 `+`** ✓ ⇒ §389 那类「Gitee 把 `+` 变成空格」的坑不再有 ✓
#        （`publish-public.sh` 里那段 `gitee_name()` 对老版本仍然有用 ✓，别删 ✗）。
#     ⚠️ 旧名字（`AirControl-<版本>-x64.msi` / `aircontrol-daemon-macos11+-silicon-…`）**只是历史** ✓ ——
#        已经发出去的 Release 里还是那个名 ✓（用户的下载链接指着它 ✓），但**不许再产出** ✗。
if [ "$TYPE" != "app-image" ]; then
    FINAL_ARTIFACT=""
    for f in "$OUT"/AirControl-"$JPKG_VERSION".*; do
        [ -f "$f" ] || continue
        ext="${f##*.}"
        # ⚠️⚠️ **这里原来是一条 `if [ "$ext" = "msi" ]`，把它删掉了** ✗✓（2026-09-30 由 Windows 这边
        #   实测抓到 ✓）：那条分支把 msi 直接命名成**旧样子** `AirControl-<版本>-<架构>.msi` ✓
        #   ⇒ 下面那段**新命名规范**（`AirControl-Server-Windows-x64-v<版本>.msi` ✓）
        #   **对 msi 是死代码** ✗✓ —— 实测证据：`pack-daemon-jpackage.sh 0.2.3 --type msi`
        #   打出来叫 `AirControl-0.2.3-x64.msi` ✗，删掉它之后才变成
        #   `AirControl-Server-Windows-x64-v0.2.3.msi` ✓✓。
        #
        #   ⚠️ **为什么 macOS 上一直没发现** ✓：那边打的是 dmg（`ext != msi` ✓）⇒ 走新命名 ✓、
        #   看着一切正常 ✓；而 **jpackage 不能交叉编** ⇒ macOS **根本产不出 msi** ✗
        #   ⇒ 这条**只有 Windows 能走的路**从来没人走 ✓（典型的平台独有死代码 ✓）。
        #
        #   删掉之后两条路都对 ✓：给了 `--slug` ⇒ 走下面那个 `elif`（里面本来就认 msi ✓）；
        #   没给 ⇒ 落到最后的 `else`（那里也认 msi ✓，Windows 一律 x64 ✓）。
        if [ -n "$SLUG" ]; then
            # 安装器名跟 zip 一套规矩 ✓：`macos11+-silicon` / `macos11+-intel` ✓（见 pack-daemon.sh 的注释 ✓）
            case "$SLUG" in
                macos-arm64) nice="macos11+-silicon" ;;
                macos-x64)   nice="macos11+-intel"   ;;
                *)           nice="$SLUG" ;;
            esac
            # ⚠️⚠️ **2026-09-29 新命名规范** ✓✓（用户定 ✓）：
            #   `AirControl-<Server|Client>-<系统>-<架构>-v<版本>.<后缀>` ✓
            #   · dmg ⇒ AirControl-Server-macOS-Apple-Silicon-v0.2.3.dmg ✓
            #   · msi ⇒ AirControl-Server-Windows-x64-v0.2.3.msi ✓
            #   （顺带：新名字里**没有 `+`** ⇒ §389 那类"Gitee 把 + 变空格"的坑不再有 ✓）
            case "$ext" in
                msi) os_part="Windows" ;;
                *)   os_part="macOS" ;;
            esac
            if [ "$ext" = "msi" ]; then
                case "$SLUG" in
                    *arm64*|*aarch64*) arch_part="ARM64" ;;
                    *)                 arch_part="x64" ;;
                esac
            else
                case "$nice" in
                    *silicon*|*arm64*|*aarch64*) arch_part="Apple-Silicon" ;;
                    intel|*x86_64*|*x64*)        arch_part="Intel" ;;
                    *)                           arch_part="$nice" ;;
                esac
            fi
            target="$OUT/AirControl-Server-${os_part}-${arch_part}-v${VERSION}.${ext}"
        else
            # 没给架构的那条路（历史上是 msi ✓）：Windows 一律 x64 ✓，其余按 macOS 处理 ✓
            if [ "$ext" = "msi" ]; then
                target="$OUT/AirControl-Server-Windows-x64-v${VERSION}.${ext}"
            else
                target="$OUT/AirControl-Server-macOS-Apple-Silicon-v${VERSION}.${ext}"
            fi
        fi
        mv "$f" "$target"
        # 记下最终产物名 ✓ —— 底下公证那一步要拿**改名之后**的文件去提交 ✓
        #（拿 `$OUT/AirControl-<数字版本>.<后缀>` 去提交会找不到文件 ✓）。
        FINAL_ARTIFACT="$target"
        echo "==> 产物：$(basename "$target")"

        # ⚠️⚠️ **msi 的开始菜单目录名要修** ✓✓（2026-09-27 实测 ✓）：
        #   实测装完是 `…\Start Menu\Programs\未知\AirControl.lnk` ✗ —— 而查 MSI 自己的
        #   `Directory` 表，**那个 `DefaultDir` 字面就是 `未知`** ✓（不是我们写的 ✗，报告出来的 ✓）。
        #   根因：jpackage 只声明 `ProductLanguage=1033`（英文）✓，而 **WiX v3 的本地化字符串
        #   在这台中文 Windows 上取不到** ✓ ⇒ 落成 `未知` ✓。
        #   「只给 `--vendor`」改不掉它 ✗（那改的是 `Manufacturer` ✓，已生效 ✓）。
        #   ⇒ 所以在这一步（**我们本来就在改产物名** ✓）顺手改 MSI 的表 ✓，脚本自己会读回校验 ✓。
        #   pywin32 不在 / 不是 msi ⇒ 脚本打一句"跳过"就过 ✓，**绝不因此让打包失败** ✗。
        case "$target" in
            *.msi)
                # ⚠️ `$REPO_ROOT` 这个变量在本脚本里**不存在** ✗（我第一版顺手写了它 ✓ ——
                #    本脚本只在开头 `cd "$(dirname "$0")/.."` ✓，没有那个变量 ✓）。
                #    按脚本自身位置算绝对路径 ✓，别依赖调用者的当前目录 ✓。
                #
                # ⚠️ **注意它在"改名之后"跑** ✓（`$target` 是新名字 ✓）—— 因为那一步本来就在
                #    改产物名 ✓，而 MSI 表里跟文件名无关 ✓，顺序不影响正确性 ✓，
                #    但**自检要读的是最终那个文件** ✓，所以放这儿顺手 ✓。
                if command -v python3 >/dev/null 2>&1; then
                    _script_dir="$(cd "$(dirname "$0")" && pwd)"
                    python3 "$_script_dir/fix-msi.py" "$target" --menu-name "AirControl" \
                        || echo "    ⚠️ MSI 没修成（不影响安装本身 ✓；见那个脚本的注释 ✓）"
                else
                    # ⚠️ **没有 python3 时要说出来** ✓，别静默 ✗ —— 这份 msi 会带着
                    #    「开始菜单叫未知」+「选不了安装位置」+「记不住位置」发出去 ✓。
                    echo "    ⚠️ 没有 python3 ⇒ MSI 没修（开始菜单会叫「未知」、选不了安装位置 ✓）" >&2
                fi
                ;;
        esac
    done
fi

# ── ③.7 **公证 ＋ 装订**（2026-09-29 加 ✓）────────────────────────────────────
#
# 公证是什么 ✓：把产物交给苹果**验一遍有没有恶意代码** ✓，过了它给一张"票据" ✓；
# 我们再把票据**装订**（staple）进 dmg ✓ —— 于是**用户第一次打开、哪怕机器离线**
# Gatekeeper 也认 ✓✓。不公证的后果是用户看到「无法打开，因为 Apple 无法检查其是否
# 包含恶意软件」✗ —— 那句话对用户**毫无可操作性** ✓（而"未识别的开发者"至少还有
# "右键 → 打开"这条路 ✓）。**能自救的错误和不能自救的错误不是一回事** ✓。
#
# ## 它要求什么（三条，缺一条就被拒 ✗，而理由不一定指得到点子上 ✓）
#   ① 用 **Developer ID Application** 签名 ✓（自签名 / ad-hoc **不可能**过 ✗）；
#   ② **强化运行时**（`codesign --options runtime`）✓；
#   ③ **安全时间戳**（`codesign --timestamp`）✓。
# 后两条已在上面的 ③.4 落实 ✓，而且**回读了产物**才放行 ✓（jpackage 会静默降级 ✗）。
#
# ## 凭据怎么给（**绝不把密码放进仓库** ✓）
#   先把凭据存进钥匙串（**只做一次** ✓，与本脚本无关 ✓）：
#       xcrun notarytool store-credentials AirControlNotary \
#           --apple-id <你的 Apple ID> --team-id <Team ID> --password <App 专用密码>
#   再用环境变量把那个 profile 的名字告诉本脚本 ✓：
#       AIRCONTROL_NOTARY_PROFILE=AirControlNotary scripts/pack-daemon-jpackage.sh …
#
# ⚠️ **没设 profile 时是"跳过"，不是"失败"** ✓ —— 本地打一份自己装的包不该被公证卡住 ✓；
#   但**必须把"这一份没公证"说清楚** ✗✓（**不许静默** ✗：一份没公证的 dmg 发出去，
#   用户看到的是"已损坏" ✓，而发版的人以为一切正常 ✗ —— 这正是本仓最忌讳的那类 ✓）。
#
# ⚠️ **本地公证尚未实测** ✗（如实记 ✓）：2026-11-30 复核 ——
#   本机**已有** `Developer ID Application: quan zhao (N2566Z4264)` 证书 ✓
#   （`security find-identity -v -p codesigning` 可见 ✓），
#   CI 的六个 secret 也齐了 ✓；但**本机钥匙串里没有 notary profile** ✗
#   （GitHub secret 只写不可读 ✗，不能拿来在本机建 profile ✗）
#   ⇒ 本地打包默认跳过公证 ✓。要在本机验，按 `docs/release-credentials.md` §9
#   由持有人用 App 专用密码建一次 profile ✓。
#   真跑起来后必须实测三件 ✓：① `submit` 输出里 **`status: Accepted`** ✓
#   （`notarytool` 在 Invalid 时照样返回 0 ✗，只看退出码会假绿 ✗）；
#   ② `stapler staple` ＋ `stapler validate` 成功 ✓；
#   ③ **在一台没装过它的机器上双击能开** ✓✓（这才是公证真正要买到的东西 ✓）。
NOTARY_PROFILE="${AIRCONTROL_NOTARY_PROFILE:-}"
if [ "$(uname -s)" = "Darwin" ] && [ -n "${FINAL_ARTIFACT:-}" ]; then
    case "$FINAL_ARTIFACT" in
        *.dmg|*.pkg)
            # dmg 本身也要签：jpackage 只签 .app。即使这次不公证，公开下载的 dmg
            # 也应该有 Developer ID 签名（未公证仍会被拦，但至少身份可识别）。
            if [ "${FINAL_ARTIFACT##*.}" = "dmg" ] && [ "$MAC_SIGN_IS_DEV_ID" = 1 ]; then
                if ! codesign --verify --strict "$FINAL_ARTIFACT" >/dev/null 2>&1; then
                    echo "==> 给 dmg 补签名：$(basename "$FINAL_ARTIFACT")"
                    codesign --force --sign "$MAC_SIGN_ID" --timestamp "$FINAL_ARTIFACT" || {
                        echo "❌ dmg 签名失败" >&2; exit 1; }
                fi
            fi
            if [ -z "$NOTARY_PROFILE" ]; then
                echo "⚠️  AIRCONTROL_NOTARY_PROFILE 没设 ⇒ **这一份没公证** ✗"
                echo "    用户第一次打开会被 Gatekeeper 拦（只能右键 → 打开 ✓）。"
                echo "    要公证：先 store-credentials 存凭据，再设这个变量重打 ✓。"
            elif [ "$MAC_SIGN_IS_DEV_ID" != 1 ]; then
                echo "❌ 设了公证 profile，但这**不是 Developer ID 签名** ⇒ 公证必被拒 ✗" >&2
                echo "   先往钥匙串里装一张 Developer ID Application 证书（现在没有 ✓），再重打。" >&2
                exit 1
            else
                # ⚠️ **别指望 `xcrun` 认得 notarytool** ✗✓：本机的 `xcode-select -p` 还指着
                #   `/Library/Developer/CommandLineTools` ✓（实测 ✓），那里**没有** notarytool ✗。
                #   ⇒ 自己按绝对路径找 ✓，找不到就明确报出来 ✓（而不是让用户看一句"命令不存在" ✗）。
                NOTARYTOOL=""
                for cand in \
                    "$(xcode-select -p 2>/dev/null)/usr/bin/notarytool" \
                    /Applications/Xcode.app/Contents/Developer/usr/bin/notarytool
                do
                    if [ -x "$cand" ]; then NOTARYTOOL="$cand"; break; fi
                done
                if [ -z "$NOTARYTOOL" ]; then
                    echo "❌ 找不到 notarytool（公证要它 ✓，它在 Xcode 里）" >&2
                    echo "   · 装 Xcode，或把命令行工具指过去（要管理员密码）：" >&2
                    echo "     sudo xcode-select -s /Applications/Xcode.app/Contents/Developer" >&2
                    exit 1
                fi

                # ⚠️ dmg 本身也要签名：jpackage 只签了 .app，没签外面的 dmg。
                # 0.2.8 实测 `codesign -dv dmg` = "code object is not signed at all"，
                # 若直接拿未签 dmg 去公证，Gatekeeper 仍会报 “no usable signature”。
                if [ "${FINAL_ARTIFACT##*.}" = "dmg" ]; then
                    if ! codesign --verify --strict "$FINAL_ARTIFACT" >/dev/null 2>&1; then
                        echo "==> 给 dmg 补签名：$(basename "$FINAL_ARTIFACT")"
                        codesign --force --sign "$MAC_SIGN_ID" --timestamp "$FINAL_ARTIFACT" || {
                            echo "❌ dmg 签名失败 —— 公证必被拒" >&2; exit 1; }
                    fi
                fi
                echo "==> 公证：$(basename "$FINAL_ARTIFACT")（要等苹果，几分钟到几十分钟 ✓）"
                # ⚠️⚠️ **不能只看 `submit` 的退出码** ✗✓（**2026-10-02 实测栽了 ✓**）：
                #   `notarytool submit --wait` 在结果是 `Invalid` 时**照样返回 0** ✗ ——
                #   它报的是"**提交**这个动作成没成" ✓，不是"**公证**过没过" ✗。
                #   ⇒ 0.2.5 那次打出「✓ 公证通过」✗，而苹果那边是
                #       status: Invalid ／ Archive contains critical validation errors ✓
                #     一路走到"装订失败"才炸 ✗ —— **中间那行假绿最危险** ✗✓。
                #   ⇒ 判据改成**读输出里的 `status:` 那一行** ✓（必须是 `Accepted` ✓）。
                NOTARY_OUT="$("$NOTARYTOOL" submit "$FINAL_ARTIFACT" --keychain-profile "$NOTARY_PROFILE" --wait 2>&1)"
                printf '%s\n' "$NOTARY_OUT" | sed 's/^/    /'
                # 取【最后】一次出现的 status ✓（提交回执里有一次，最终结果里还有一次 ✓）
                NOTARY_STATUS="$(printf '%s\n' "$NOTARY_OUT" | sed -n 's/.*status: *//p' | tail -1 | tr -d '\r')"
                if [ "$NOTARY_STATUS" = "Accepted" ]; then
                    echo "    ✓ 公证通过（status: Accepted ✓）"
                else
                    echo "❌ 公证【没过】—— status: ${NOTARY_STATUS:-（没读到 ✗）}；这一版不该发。" >&2
                    echo "   看苹果给的理由（上面那个 id 就是 Submission ID ✓）：" >&2
                    echo "     notarytool log <id> --keychain-profile ${NOTARY_PROFILE}" >&2
                    echo "   ⚠️ Java 应用最常见的一条（**实测撞过** ✓）：" >&2
                    echo "     · **jar 【里面】的原生库没签** ✗（jansi / JLine 里就带 .jnilib ✗）——" >&2
                    echo "       \`codesign --deep\` **穿不进 jar** ✗ ⇒ 要把 jar 解开、签、再封回去 ✓。" >&2
                    exit 1
                fi

                # stapler 与 notarytool 在同一个目录里 ✓（Xcode 的 usr/bin ✓）
                STAPLER="${NOTARYTOOL%notarytool}stapler"
                if [ -x "$STAPLER" ] && "$STAPLER" staple "$FINAL_ARTIFACT" >/dev/null 2>&1; then
                    echo "    ✓ 票据已装订（用户离线第一次打开也认 ✓）"
                    if "$STAPLER" validate "$FINAL_ARTIFACT" >/dev/null 2>&1; then
                        echo "    ✓ 装订校验通过（stapler validate ✓）"
                    else
                        echo "❌ 装订校验没过（stapler validate ✗）—— 不该发。" >&2
                        exit 1
                    fi
                else
                    echo "❌ 装订失败（或找不到 stapler ✗）—— 公证过了但**没装订** ⇒ 离线首开照样被拦 ✗" >&2
                    exit 1
                fi
            fi
            ;;
        *)
            echo "ℹ️  不公证 ${FINAL_ARTIFACT##*.} 这种产物（提交给苹果的是 dmg / pkg 那类分发件 ✓）"
            ;;
    esac
fi

# ④ **自检：位置放错了不会报错，只会静默地"没有 tmux / 没有 psmux"** —— 所以这里必须验
if [ -d "$APP_DIR" ]; then
    echo "==> 自检（app-image 在 ${APP_DIR}）"
    # ⚠️⚠️ **2026-10-02 补上 Linux 那条** ✗✓（**v0.2.5 发版实测踩到** ✓）：
    #   上面那段注释（③）早就写清了**三种布局** ✓ —— 而这里只认了**两种** ✗：
    #     macOS   → `Contents/runtime` ✓
    #     Windows → `runtime` ✓
    #     Linux   → **`lib/runtime`** ✗← 漏的就是它
    #   ⇒ Linux 上打 deb 时**第二段刚起步就退出** ✗，日志只有一句
    #     「❌ 没有自带运行时」✓，而**它明明有**（164M ✓、tmux 也在 ✓）。
    #   ⚠️ 教训与 ③ 那次一字不差 ✓：**枚举布局的地方，改一处就要把三处都数一遍** ✗✓。
    if [ -d "$APP_DIR/Contents/runtime" ] || [ -d "$APP_DIR/runtime" ] || [ -d "$APP_DIR/lib/runtime" ]; then
        echo "    ✓ 自带运行时在"
    else
        echo "    ❌ 没有自带运行时" >&2
    fi
    # ⚠️ **Windows 那份捎的是 psmux 的 zip，不是 tmux 的 tar.gz** ✗✓（2026-09-27 修 ✓）：
    #    原来只数 `tmux-*.tar.gz` ✓ ⇒ Windows 上**明明放对了也照报"没找到"** ✗
    #    （实测：修好布局之后，"放对了"与"那句红字"会同时出现 ✓ —— 那种自检比没有还坏 ✗）。
    if [ -n "$VENDOR_DIR" ] && [ -d "$VENDOR_DIR" ]; then
        # ⚠️⚠️ **`ls` 匹配不到文件 ⇒ 整条管道失败 ⇒ `set -e` 把脚本带走** ✗✓（2026-09-27 实测 ✓，踩了两次 ✓）：
        #   第一次写成 `tmux_n="$(ls … | wc -l | tr -d ' ')"` ✗ ⇒ Windows 上（本来就没有 tmux 包 ✓）
        #   脚本**在自检中途退出、退出码 2** ✓，而且只打了一半自检（"✓ 自带运行时在"之后戛然而止 ✓），
        #   看着像"打包脚本坏了" ✗ —— 其实是自检自己 ✗。
        #   第二次我加了 `2>/dev/null` ✗ —— **没用** ✓：失败的不是 stderr 有没有输出，
        #   而是 `ls` 的**退出码** ✓，而 `set -o pipefail` 让它在管道里**照样决定整条的成败** ✓✓。
        #   ⇒ 真正的修法是 `|| true` 收尾 ✓（计数在"没有匹配"时本来就该是 0 ✓）。
        tmux_n="$(ls "$VENDOR_DIR"/tmux-*.tar.gz 2>/dev/null | wc -l | tr -d ' ' || true)"
        psmux_n="$(ls "$VENDOR_DIR"/psmux-*.zip    2>/dev/null | wc -l | tr -d ' ' || true)"
        if [ "${tmux_n:-0}" -gt 0 ]; then
            echo "    ✓ 自带 tmux 在 ${VENDOR_DIR}（${tmux_n} 个包）"
        fi
        if [ "${psmux_n:-0}" -gt 0 ]; then
            echo "    ✓ 自带 psmux 在 ${VENDOR_DIR}（${psmux_n} 个包）"
        fi
        if [ "${tmux_n:-0}" = 0 ] && [ "${psmux_n:-0}" = 0 ]; then
            echo "    ⚠️  vendor 目录在（${VENDOR_DIR}）但里面没有 tmux/psmux 包（离线装会用不了）" >&2
        fi
    else
        echo "    ⚠️  没找到 vendor 目录（离线装 tmux / psmux 会不可用）" >&2
    fi

    # ⚠️ **Windows：这里只报"是不是终端类型"，不当成败判据** ✓✓（2026-09-27 改 ✓）。
    #
    #   我第一版把它写成"Subsystem=2 ⇒ ❌ 加 --win-console" ✗ —— 那是把**方向搞反了** ✗：
    #   用户的原话是「安装后启动的**需要Server服务端，不是终端类型**」✓✓ ⇒
    #   **GUI（Subsystem=2）正是要的那个** ✓，加 `--win-console` 反而是错的方向 ✗。
    #   这一条自检真正该防的是"**我以为它是 GUI，结果它是控制台**" ✗（那才是双击弹黑框 ✓）⇒
    #   所以两种都只是**如实报出来** ✓，让人一眼看到装出来的是哪种 ✓。
    if [ -f "$APP_DIR/AirControl.exe" ]; then
        if command -v python3 >/dev/null 2>&1; then
            subsys="$(python3 - "$APP_DIR/AirControl.exe" <<'PY'
import struct, sys
b = open(sys.argv[1], "rb").read()
off = struct.unpack_from("<I", b, 0x3C)[0]
print(struct.unpack_from("<H", b, off + 24 + 68)[0])
PY
)"
            case "$subsys" in
                2) echo "    ✓ AirControl.exe 是桌面程序（PE Subsystem=2：双击不弹控制台，界面由状态窗口给）" ;;
                3) echo "    ℹ️  AirControl.exe 是控制台程序（PE Subsystem=3：双击会弹一个黑窗口）" ;;
                *) echo "    ⚠️  认不出 AirControl.exe 的子系统（读到 ${subsys}）" >&2 ;;
            esac
        else
            echo "    （没有 python3，跳过启动器子系统自检）"
        fi
    fi
    du -sh "$APP_DIR" 2>/dev/null | awk '{print "    体积：" $1}'
fi
echo "==> 完成：$OUT"

# ⚠️⚠️ **给产物写一份"我是哪条线编的"** ✗✓（2026-09-30 加 ✓）
#
# ## 为什么 ✗✓
#
# AGENTS.md 里有条硬规矩：**产物只从 `main` 打** ✓ ——
# 四个平台的包**必须来自同一份 main** ✓（不然"同一个版本"其实是四份不同的代码 ✓）。
#
# ⚠️ **而这条规矩【原来没有任何守卫】** ✗✓：打包脚本不认分支 ✓、
# 守卫也只看"新不新" ✓ ⇒ **在平台线上打出来的 dmg 和从 main 打的长得一模一样** ✗✓，
# **靠人记着** ✗ —— 而本仓自己那句话是：「**靠人记着删一定会忘，所以它必须自动**」✓。
#
# ⇒ 这里做两件事 ✓：
#   1. **把分支/提交记进 `build-info.txt`** ✓（和产物放在一起 ✓）⇒ 谁都能查 ✓；
#   2. **不在 main 上就【大声说】** ✓（不是硬拦 ✗ —— 日常开发也要打产物来验 ✓，
#      硬拦会把日常流程堵死 ✗；**但"这是不是一份能发布的产物"必须一眼看见** ✓）。
BRANCH="$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo '?')"
COMMIT="$(git rev-parse --short HEAD 2>/dev/null || echo '?')"
DIRTY="$(git status --porcelain 2>/dev/null | wc -l | tr -d ' ')"
{
    echo "分支:   $BRANCH"
    echo "提交:   $COMMIT"
    echo "未提交: $DIRTY 个文件"
    echo "时间:   $(date '+%Y-%m-%d %H:%M:%S')"
    echo "版本:   $VERSION"
    echo
    if [ "$BRANCH" = "main" ]; then
        echo "✅ 从 main 打的 —— 这份【可以发布】✓"
    else
        echo "⚠️⚠️ 【不是从 main 打的】—— 这份【只能用来验】，不能发布 ✗"
        echo "    （AGENTS.md：产物只从 main 打；四个平台的包必须来自同一份 main）"
    fi
} > "$OUT/build-info.txt" 2>/dev/null || true

if [ "$BRANCH" = "main" ]; then
    echo "  ✅ 产物来源：main @ ${COMMIT}（可发布 ✓）"
else
    echo "  ⚠️⚠️ 产物来源：${BRANCH} @ ${COMMIT} —— 【不是 main，这份不能发布】✗"
    echo "      （发布请走：develop → release/<x.y> → main → 再从 main 打 ✓）"
fi

# ⚠️⚠️ **收尾自检：给安全闸留的那份 app-image 还在不在** ✗✓（2026-10-02 加 ✓）
#
# 为什么要有它 ✗：CI 里那道「安全闸（扫安装器内容）」**红过一次** ✓，报的是
#   `##[error]找不到 app-image —— 安全闸没东西可扫，不能当它干净` ✓，
#   **而上面「✓ 打包安装器」是绿的** ✓ —— 说明**安装器打出来了** ✓、
#   只是**闸门去 `build/installer/` 找 `AirControl` 时那儿空了** ✗。
#
# ⚠️ 我先是加了 `AIRCONTROL_KEEP_APPIMAGE_DIR` 让它留在那儿 ✓，
#   **然后又红了一次** ✗✓ ⇒ 说明**光"建在那儿"不够** ✓ ——
#   要么 jpackage 出 deb 时**把源 app-image 挪走了** ✓，要么**别的东西删了它** ✓。
# ⇒ **别再猜** ✗：这里**当场回读一次并打出来** ✓ ——
#   下次 CI 的日志里会直接写着"还在 / 没了" ✓，一眼就知道是谁干的 ✓。
#
# ⚠️ 用 `[ -d ]` 而不是 `ls` ✗（本仓栽过：`ls` 有一个参数不存在就非 0 ✓，
#   配上 `set -e` ⇒ **整步被杀** ✓，反而看不到后面那句 ✓）。
if [ -n "${AIRCONTROL_KEEP_APPIMAGE_DIR:-}" ]; then
    echo "==> 收尾自检：给安全闸留的 app-image"
    _keep_app=""
    for cand in "$AIRCONTROL_KEEP_APPIMAGE_DIR/AirControl.app" "$AIRCONTROL_KEEP_APPIMAGE_DIR/AirControl"; do
        if [ -d "$cand" ]; then _keep_app="$cand"; break; fi
    done
    if [ -n "$_keep_app" ]; then
        echo "    ✓ 还在：${_keep_app}"
        echo "      （安全闸应该扫得到它 ✓）"
    else
        echo "    ❌ 【没了】✗ —— 安全闸接下来一定会红 ✓" >&2
        echo "       它本该在：${AIRCONTROL_KEEP_APPIMAGE_DIR}/AirControl（Linux/Windows）" >&2
        echo "       或        ：${AIRCONTROL_KEEP_APPIMAGE_DIR}/AirControl.app（macOS）" >&2
        echo "       ⇒ 现在那个目录里实际是：" >&2
        # ⚠️ 别用 `ls | head` ✗（SIGPIPE + pipefail 的经典坑 ✓，本仓记着 ✓）
        for _f in "$AIRCONTROL_KEEP_APPIMAGE_DIR"/*; do
            [ -e "$_f" ] && echo "         · $(basename "$_f")" >&2
        done
    fi
fi

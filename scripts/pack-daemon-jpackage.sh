#!/usr/bin/env bash
#
# 把执行端打成一个**自带运行时**的应用包（jpackage）。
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
else
    STAGE="$WORK/appimage"
    mkdir -p "$STAGE"
fi
rm -rf "$STAGE/AirControl.app" "$STAGE/AirControl"

# ⚠️⚠️ **Windows 上【不加】`--win-console`** ✓✓（2026-09-27 用户定的 ✓）：
#    jpackage 在 Windows 上默认把启动器打成 **GUI 子系统**（PE `Subsystem=2` ✓，实测 ✓）。
#    我一度加了 `--win-console` 想让它"双击能看到横幅" ✗ —— 那**方向错了** ✗：
#    用户的原话是「**我们安装后启动的是需要桌面端，不是终端类型的**」✓✓。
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
    "${ICON_ARGS[@]+"${ICON_ARGS[@]}"}" \
    # ⚠️ **不要再加 `-Dapple.awt.UIElement=true`** ✗（2026-09-23 去掉）：
    #    它在 macOS 上的含义是"**没有 Dock 图标、没有菜单栏、不显示窗口**" ✓ ——
    #    于是从访达双击启动的用户：弹完授权、**屏幕上什么都没有** ✗✓，
    #    再点一次还是没有 ✓（用户实测反馈原话 ✓）。
    #    现在换成：从访达启动时弹一个**状态窗口**（连接码/地址/权限状态 ✓ + 授权后自动重启 ✓），
    #    见 `daemon/desktop/StatusWindow.kt` ✓；从终端启动的人看到的是原来那张字符横幅 ✓，
    #    行为一点不变 ✓（窗口只在 .app 且没有终端时才弹 ✓）。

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
    sign_id="${AIRCONTROL_CODESIGN_IDENTITY:-}"
    if [ -z "$sign_id" ] && command -v security >/dev/null 2>&1; then
        if security find-identity -v -p codesigning 2>/dev/null | grep -q "AirControl Local"; then
            sign_id="AirControl Local"
        fi
    fi
    [ -n "$sign_id" ] || sign_id="-"
    if [ "$sign_id" = "-" ]; then
        echo "    签名：ad-hoc（没找到自签名证书 ⇒ 重建之后 macOS 会认成新程序，录屏授权要重给 ✓）"
    else
        echo "    签名：${sign_id}（自签名 ✓ 重建/升级不用重新授权 ✓）"
    fi
    if codesign --force --deep --sign "$sign_id" "$APP_DIR" >/dev/null 2>&1; then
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
    #     （代价：装的是当前用户 ✓，别的用户看不到 ✓ —— 对"执行端装在自己机器上"正合适 ✓。）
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
                    WIN_ARGS+=(--description "AirControl 执行端：手机连这台电脑的终端 / 画面 / 文件")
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

# ④ **自检：位置放错了不会报错，只会静默地"没有 tmux / 没有 psmux"** —— 所以这里必须验
if [ -d "$APP_DIR" ]; then
    echo "==> 自检（app-image 在 ${APP_DIR}）"
    if [ -d "$APP_DIR/Contents/runtime" ] || [ -d "$APP_DIR/runtime" ]; then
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
    #   用户的原话是「安装后启动的**需要桌面端，不是终端类型**」✓✓ ⇒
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

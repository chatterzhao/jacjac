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
# 用法：scripts/pack-daemon-jpackage.sh <版本> [--out <目录>] [--type app-image|dmg]
set -euo pipefail

cd "$(dirname "$0")/.." || exit 2

VERSION=""
OUT="build/release-jpackage"
TYPE="app-image"
while [ $# -gt 0 ]; do
    case "$1" in
        --out)  OUT="${2:?--out 需要路径}"; shift 2 ;;
        --type) TYPE="${2:?--type 需要值}"; shift 2 ;;
        -*) echo "不认识的参数：$1" >&2; exit 2 ;;
        *)  VERSION="$1"; shift ;;
    esac
done
[ -n "$VERSION" ] || { echo "用法：scripts/pack-daemon-jpackage.sh <版本> [--out 目录] [--type app-image|dmg]" >&2; exit 2; }

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
JPACKAGE="$JAVA_HOME/bin/jpackage"
[ -x "$JPACKAGE" ] || { echo "❌ 找不到 jpackage：${JPACKAGE}（设 JAVA_HOME 到 JDK 17+）" >&2; exit 1; }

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

# vendor 从哪来：优先用刚打的 zip 里的，其次用工作区里的
VENDOR=""
for cand in build/release/aircontrol-daemon-*-"$VERSION".zip; do
    [ -f "$cand" ] || continue
    unzip -q -o "$cand" 'daemon/vendor/*' -d "$WORK/zip" 2>/dev/null && VENDOR="$WORK/zip/daemon/vendor"
    break
done
if [ -z "$VENDOR" ] && [ -d "$DIST/vendor" ]; then VENDOR="$DIST/vendor"; fi
if [ -z "$VENDOR" ]; then
    echo "⚠️  找不到 vendor（自带 tmux）—— 打出来的包将**不能离线装 tmux**。" >&2
    echo "    先跑 scripts/pack-daemon.sh $VERSION 生成 zip，或放开 daemon/vendor 目录。" >&2
fi

echo "==> jpackage 构建（${TYPE}，这一步要几十秒）"
rm -rf "$OUT/AirControl.app"
"$JPACKAGE" --type "$TYPE" \
    --name AirControl \
    --input "$WORK/input" \
    --main-jar daemon.jar \
    --main-class dev.aircontrol.daemon.MainKt \
    --dest "$OUT" \
    --app-version "$JPKG_VERSION"

# ③ **vendor 必须放到 Contents/vendor** —— 那是 bundledTarball 找的位置
if [ -n "$VENDOR" ]; then
    APP="$OUT/AirControl.app"
    if [ -d "$APP/Contents" ]; then
        cp -R "$VENDOR" "$APP/Contents/vendor"
        echo "==> vendor 已放到 Contents/vendor（$(ls "$VENDOR" | grep -c 'tmux-.*\.tar\.gz') 个 tmux 包）"
    else
        echo "⚠️  $APP 不存在（--type dmg 时产物是 dmg，vendor 已随 app-image 一起打进去）" >&2
    fi
fi

# ④ **自检：位置放错了不会报错，只会静默地"没有 tmux"** —— 所以这里必须验
APP="$OUT/AirControl.app"
if [ -d "$APP/Contents" ]; then
    echo "==> 自检"
    if [ -x "$APP/Contents/MacOS/AirControl" ]; then echo "    ✓ 启动器在"; else echo "    ❌ 没有启动器" >&2; fi
    if [ -d "$APP/Contents/runtime" ]; then echo "    ✓ 自带运行时在"; else echo "    ❌ 没有自带运行时" >&2; fi
    if ls "$APP/Contents/vendor"/tmux-*.tar.gz >/dev/null 2>&1; then echo "    ✓ 自带 tmux 在 Contents/vendor"; else echo "    ⚠️  Contents/vendor 里没有 tmux 包（离线装 tmux 会不可用）" >&2; fi
    du -sh "$APP" | awk '{print "    体积：" $1}'
fi
echo "==> 完成：$OUT"

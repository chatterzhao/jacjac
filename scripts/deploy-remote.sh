#!/usr/bin/env bash
#
# 把某个版本的**Server服务端**铺到一台远端机器并跑起来。
#
# ## 为什么要有它
#
# 之前每次都是我在终端里手敲 ssh 命令 —— 而手敲过的东西会忘、会漏步骤。
# 这个脚本把踩过的坑都固化下来（下面每条注释都对应一次真实翻车）。
#
# ## 用法
#
#   scripts/deploy-remote.sh <版本> [--dir <产物目录>] [--host <ssh别名>] [--port <端口>] [--dry-run]
#
# 默认：产物目录 build/release，主机 ${AIRCONTROL_REMOTE_HOST}（默认 lefi），端口 18080，
# 状态目录远端 ~/.aircontrol（**不动它 —— 永久码与已配对设备都在那里**）。
set -euo pipefail

cd "$(dirname "$0")/.." || exit 2
REPO_ROOT="$PWD"

VERSION=""
ART_DIR="build/release"
HOST="${AIRCONTROL_REMOTE_HOST:-lefi}"
PORT=18080
DRY=0

while [ $# -gt 0 ]; do
    case "$1" in
        --dir)  ART_DIR="${2:?--dir 需要路径}"; shift 2 ;;
        --host) HOST="${2:?--host 需要值}"; shift 2 ;;
        --port) PORT="${2:?--port 需要值}"; shift 2 ;;
        --dry-run) DRY=1; shift ;;
        -*) echo "不认识的参数：$1" >&2; exit 2 ;;
        *)  VERSION="$1"; shift ;;
    esac
done
[ -n "$VERSION" ] || { echo "用法：scripts/deploy-remote.sh <版本> [--dir 目录] [--host 别名] [--port 端口] [--dry-run]" >&2; exit 2; }

# ⚠️⚠️ **产物改名之后这里也得跟着改** ✗✓（2026-09-30 修 ✓）
#   原来找的是 `aircontrol-daemon-linux-x64-<版本>.zip` ✓ —— 那是**旧命名** ✗，
#   而实际叫 `AirControl-Server-Linux-x64-v<版本>.zip` ✗ ⇒ **永远找不到包** ✓
#   （与 `publish-public.sh` 那个"退出码 1"是同一族的漏网之鱼 ✓ ——
#    那次修完扫同类时把这里一起揪出来的 ✓）。
#   ⇒ 一律用 `*<版本>*`：版本号必须出现 ✓，前后跟什么都认 ✓。
#   ⚠️⚠️ **两个坑都得记住** ✗✓（都是实测撞出来的 ✓）：
#     ① **`Linux` 首字母是【大写】** ✓ —— 写成 `*linux*` 一个都匹配不上 ✓
#        （bash 的 glob **区分大小写** ✓，没有"忽略大小写"的开关 ✓）；
#     ② **`Linux` 在【版本号前面】** ✓ —— 实际名是 `AirControl-Server-Linux-x64-v<版本>.zip` ✓，
#        所以模式必须是 `*Linux*<版本>*.zip` ✗ 不是 `*<版本>*Linux*.zip` ✓
#        （我第一版就写反了顺序、又一次"找到 0 个" ✓）。
shopt -s nullglob
_pkgs=("$ART_DIR"/*Linux*"$VERSION"*.zip)
shopt -u nullglob
if [ ${#_pkgs[@]} -eq 0 ]; then
    echo "❌ 在 $ART_DIR 里找不到 Linux 包（*Linux*$VERSION*.zip）✗" >&2
    exit 1
fi
PKG="${_pkgs[0]}"
REMOTE_DIR="/root/aircontrol-$VERSION"
STATE_DIR="/root/.aircontrol"      # 远端的状态目录：**升级时绝不能动它**
JRE_DIR="/root/.aircontrol/jre"    # 那台机器上已有的运行时（以前部署留的）

echo "==> 目标：$HOST:$PORT    版本 $VERSION"
echo "    产物：$PKG"
echo "    装到：$REMOTE_DIR    状态：${STATE_DIR}（不动）"

# ── 预检 ────────────────────────────────────────────────────────────────
[ -f "$PKG" ] || {
    echo "❌ 找不到产物：$PKG" >&2
    # ⚠️ **这台机器可能根本打不出它** ✗✓（2026-09-26 ✓）：`release.sh` 现在
    # 「各平台只在本机打自己那一份」✓ —— Windows 上不会产 linux 包 ✓（要拉 linux 的 tmux ✓）。
    # 所以这里要把"两条路"分开说 ✗✓：本机出不来 → 去 CI 拿 ✓；本机能出 → 先跑 release.sh ✓。
    . "$(cd "$(dirname "$0")" && pwd)/lib-os.sh"
    if ac_is_windows; then
        echo "   这台是 Windows，本机**不打 linux 包**（release.sh 会跳过 ✓）—— 从 CI 的产物里取这一份：" >&2
        echo "     gh release download v$VERSION --repo \${AIRCONTROL_PUBLIC_REPO:-chatterzhao/aircontrol} \\" >&2
        echo "        --pattern '*Linux*.zip' --dir $ART_DIR" >&2
    else
        echo "   先跑 scripts/release.sh $VERSION --dry-run 出包。" >&2
    fi
    exit 1
}

if ! ssh -o ConnectTimeout=8 -o BatchMode=yes "$HOST" true 2>/dev/null; then
    echo "⚠️  连不上 $HOST —— **跳过远端部署**（本机那半不受影响）。" >&2
    echo "    要铺远端就先把 ssh 别名配好，或设 AIRCONTROL_REMOTE_HOST。" >&2
    exit 0
fi

if ! ssh -o ConnectTimeout=8 "$HOST" "test -x $JRE_DIR/bin/java" 2>/dev/null; then
    echo "❌ $HOST 上没有可用的 JRE（$JRE_DIR/bin/java）。" >&2
    echo "   包本身**不自带运行时**；要么装一个，要么把它放到那个路径。" >&2
    exit 1
fi

if [ "$DRY" = "1" ]; then
    echo "==> --dry-run：预检都过了，但没有真的传/起。"
    exit 0
fi

# ── 传包 ────────────────────────────────────────────────────────────────
echo "==> 传包（$(du -h "$PKG" | cut -f1)）"
scp -q "$PKG" "$HOST:/root/" || { echo "❌ 传包失败" >&2; exit 1; }

# ── 解压到**新目录**（不覆盖旧的，出问题还能退回去）────────────────────
ssh "$HOST" "set -e
rm -rf '$REMOTE_DIR' && mkdir -p '$REMOTE_DIR'
cd '$REMOTE_DIR' && unzip -q '/root/$(basename "$PKG")'
echo '    解压完成：'\$(ls daemon/bin/ | tr '\n' ' ')" || { echo "❌ 解压失败" >&2; exit 1; }

# ── 停掉旧的：**按端口占用者杀**，不要 pkill -f ──────────────────────────
#
# ⚠️ 两个真踩过的坑：
# ① `pkill -f "<版本串>"` 会**连我自己这条 ssh 命令行一起匹配**，把自己杀掉 ——
#    表现是"命令没输出"，极难理解。
# ② 旧进程还占着端口时新进程会**绑定失败直接退出**，而它照样打印了横幅 ——
#    所以"起来了"必须以**端口探测**为准，不能看日志。
echo "==> 停掉旧的实例"
ssh "$HOST" "P=\$(ss -lntp 2>/dev/null | grep ':$PORT ' | grep -oE 'pid=[0-9]+' | head -1 | cut -d= -f2)
if [ -n \"\$P\" ]; then kill -9 \"\$P\" 2>/dev/null || true; sleep 3; echo '    已停掉 pid '\$P; else echo '    （端口本来就是空的）'; fi"

# ── 起新的 ──────────────────────────────────────────────────────────────
echo "==> 起新实例"
ssh "$HOST" "export JAVA_HOME='$JRE_DIR'
cd '$REMOTE_DIR/daemon'
nohup ./bin/daemon --ws-port '$PORT' --session aircontrol --home '$STATE_DIR' > /root/aircontrol.log 2>&1 &
sleep 12" || true

# ── 验收：**以端口探测为准** ────────────────────────────────────────────
CODE=$(ssh "$HOST" "curl -s -o /dev/null -w '%{http_code}' --max-time 6 http://127.0.0.1:$PORT/update" 2>/dev/null || echo 000)
if [ "$CODE" != "200" ]; then
    echo "❌ 新实例没起来（HTTP ${CODE}）。它的日志最后几行：" >&2
    ssh "$HOST" "tail -6 /root/aircontrol.log" >&2 || true
    exit 1
fi

echo "✅ 远端在跑：HTTP 200（端口 ${PORT}）"
ssh "$HOST" "grep -oE 'aircontrol://connect[^ ]*' /root/aircontrol.log | head -1" 2>/dev/null | sed 's/^/    连接串（一次性码）：/'
echo "    永久码：$STATE_DIR/perm-code.tsv 未被改动 —— 已配对的设备不受影响。"

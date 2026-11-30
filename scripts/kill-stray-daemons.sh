#!/usr/bin/env bash
# ⚠️ **把跑飞的 Server服务端收掉** ✓（2026-10-02 加 ✓）
#
# ## 为什么会有这个脚本 ✗✓
#
# 用户 2026-10-02 说了一句「**看看是否有 aircontrol 进程泄露，感觉电脑烫得很**」✓。
# 当时逮到 **2 个** ✓；**同一天我自己又留了 2 个** ✗✓（各 24.8% CPU ✓）——
# **⇒ 说明"下次记得关"是靠不住的** ✗，得有个一条命令能收的东西 ✓。
#
# ## 典型的样子 ✓
#
# ```
#   PID  %CPU  COMMAND
# 75505  24.8  java -Dapple.awt.UI… --ws-port 8080 --session aircontrol --apk …apk
# 76720  24.8  java -Dapple.awt.UI… --home /tmp/shot3 --ws-port 18099
# ```
#
# **特征**：`-Dapple.awt.UI…` 开头的那个 java ✓（**那是 Server服务端的界面进程** ✓），
# 而**它爹多半已经死了** ✗（脚本 `trap cleanup EXIT` 杀掉的是 gradle ✓，
# **java 是 gradle 的子进程 ⇒ 变孤儿 ✓ 继续跑 ✓**）。
#
# ## 用法 ✓
#
# ```bash
# bash scripts/kill-stray-daemons.sh              # 先看一眼，不动手
# bash scripts/kill-stray-daemons.sh --kill       # 真收掉
# ```
#
# ⚠️ **它不会碰** ✗：`gradle` 自己的常驻 daemon ✓（那是正常的 ✓、0% CPU ✓）、
# 用户 tmux 里的会话 ✓、以及**任何不带 aircontrol 字样的 java** ✓。
#
# ══════════════════════════════════════════════════════════════════════════════
# ## ⚠️⚠️ 2026-10-02 补：这份原来在 **Windows** 上是**假报平安**的 ✗✓（实测 ✓）
#
# 合并 develop 时在这台 Windows 上实测，原来那条 macOS 的路**三处全坏** ✓，
# 而且**三处的表现一模一样：什么都没有** ✓ —— 于是它照样打印「✅ 没有跑飞的 Server服务端」✓：
#
# ```
#   ps -Ao pid=,%cpu=,etime=,command=   ⇒ ps: unknown option -- A（MSYS 的 ps 不支持这三样 ✓）
#   脚本里那句 `2>/dev/null`             ⇒ 把上面那句错误**吞掉** ✓ ⇒ grep 拿到 0 行 ✓
#   lsof                                ⇒ **根本不存在** ✓ ⇒ 端口那段恒打印「✅ 全空着」✓
# ```
#
# ⇒ **越是有跑飞的进程，它越说"干净"** ✗✓ —— 正是本仓最怕的那一类
#   （同源：roadmap #1071「三种静默变空，都伪装成没什么要清的」✓）。
#
# 判据 ① 在 Windows 上也**匹配不到** ✗：打包好的 Windows 程序**刻意不带** `-Dapple.awt.UIElement` ✓
# （`pack-daemon-jpackage.sh` 里写着为什么 ✗）。Windows 上它长这样 ✓（`DesktopAdmin.serviceCommand` ✓）：
#
# ```
#   AirControl.exe service --home <home> --ws-port <port> …      ← 打包好的（jpackage 启动器 ✓）
#   java -cp … dev.aircontrol.daemon.MainKt service --home … …   ← 开发态（:daemon:run ✓）
# ```
#
# ⇒ 所以现在是**分平台两条路** ✓，共用同一套「打印 → 收掉 → 复查」✓：
#
#   · **macOS / Linux**：还是 `ps` + `lsof` ✓（**行为一个字没改** ✓）
#   · **Windows**：用仓里**现成**的 `scripts/list-processes.ps1` ✓
#     （`pid|ppid|名字|命令行` ✓ —— 不引新依赖 ✓，是踩过三轮"静默变空"才收敛的那个 ✓）
#     ＋ `taskkill` ✓ ＋ `netstat -ano` ✓（替 `lsof` ✓）
#
# ⚠️⚠️ **列不出进程就直说"列不出"** ✗✓ —— 不许再打印 ✅ ✓。
#    这条比"功能"更重要 ✓：一个会说谎的清理脚本，比没有这个脚本更坏 ✗。
# ══════════════════════════════════════════════════════════════════════════════
set -uo pipefail

DO_KILL=0
[ "${1:-}" = "--kill" ] && DO_KILL=1

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
. "$ROOT/scripts/lib-os.sh"

# ⚠️ Windows 上 `taskkill /F /PID …` 的 `/F`、`/PID` 会被 **MSYS 的路径转换**当成路径改掉 ✗✓
#   （2026-10-02 实测：`tasklist /FI "PID eq 4"` 报 `Invalid argument/option - 'D:/…/FI'` ✓）
#   ⇒ 凡是要给 Windows 原生命令传 `/开关` 的，一律走这个前缀 ✓。
ac_win_native() { MSYS_NO_PATHCONV=1 "$@"; }

echo "════════════════════════════════════════════════"
if [ "$DO_KILL" = "1" ]; then
    echo "  收掉跑飞的 Server服务端（--kill ✓）"
else
    echo "  看一眼有没有跑飞的 Server服务端（**不改动** ✓）"
fi
echo "════════════════════════════════════════════════"
echo

# ── ① 取候选进程 ───────────────────────────────────────────────────────────────
# 产出统一格式（每行 4 段，用 `|` 隔开）：pid|cpu|已跑|说明 + 命令行（第 4 段之后全是命令行 ✓）
CAND=""
ENUM_OK=0

if ac_is_windows; then
    PS1="$ROOT/scripts/list-processes.ps1"
    command -v cygpath >/dev/null 2>&1 && PS1="$(cygpath -w "$PS1")"
    if [ ! -f "$ROOT/scripts/list-processes.ps1" ]; then
        echo "❌ 找不到 scripts/list-processes.ps1 —— 没它列不出进程，不敢说'干净' ✗" >&2
        exit 1
    fi
    if ! TABLE="$(powershell -NoProfile -NonInteractive -File "$PS1" 2>&1)"; then
        echo "❌ 列不出进程表（powershell 跑 list-processes.ps1 失败）✗" >&2
        printf '%s\n' "$TABLE" | awk 'NR<=5' | sed 's/^/     /' >&2
        echo "   ⇒ 这是'查不了'，不是'干净' ✗ —— 别当它过了 ✓" >&2
        exit 1
    fi
    # ⚠️ 空表 = 判据不成立 ✗（这台机器上**永远**有进程 ✓）—— 不能拿它当"没有跑飞的" ✓
    if [ -z "$(printf '%s' "$TABLE" | tr -d '[:space:]')" ]; then
        echo "❌ powershell 一张进程都没列出来（正常机器上不可能）⇒ 判据不成立 ✗" >&2
        echo "   ⇒ 这是'查不了'，不是'干净' ✗" >&2
        exit 1
    fi
    ENUM_OK=1

    # 名字 + 命令行 → 说明。判据照**实测**来 ✓（见文件头那两种形态 ✓）
    # ⚠️ **别拿 `:daemon:run` 当判据** ✗✓：那是 **gradle 那条命令行**上的字 ✓，
    #   用它会把 gradle wrapper 也算进来 ✗（收掉它 = 把人家正在跑的构建掐了 ✗）。
    #   认**主类** `dev.aircontrol.daemon.MainKt` 才准 ✓（那是真的服务进程 ✓）。
    while IFS= read -r line; do
        [ -n "$line" ] || continue
        case "$line" in *"|"*) ;; *) continue ;; esac
        pid="${line%%|*}"; rest="${line#*|}"
        rest="${rest#*|}"                       # 丢掉 ppid ✓
        name="${rest%%|*}"; cmd="${rest#*|}"     # 命令行里可能**自己带 `|`** ✓ ⇒ 整段留下 ✓
        [ -n "$pid" ] || continue
        case "$name" in
            AirControl.exe|aircontrol.exe)
                case "$cmd" in
                    *" service "*|*"service"*) who="Server服务端（打包好的 AirControl.exe ✓）" ;;
                    *) who="管理端窗口（打包好的 AirControl.exe，没带 service ✓）" ;;
                esac
                ;;
            java.exe|javaw.exe|java|javaw)
                case "$cmd" in
                    *dev.aircontrol.daemon.MainKt*|*'-Dapple.awt.UIElement'*|*'daemon\build\install'*|*'daemon/build/install'*)
                        who="开发态的 Server服务端（java ＋ MainKt ✓）" ;;
                    *) continue ;;
                esac
                ;;
            *) continue ;;
        esac
        CAND="${CAND}${pid}|-|-|${who}|${cmd}"$'\n'
    done <<EOF
$TABLE
EOF

    # CPU% 与"已跑"：一次 `Win32_PerfFormattedData` 就够 ✓（实测可用 ✓；`Win32_Process` 给不了这两个 ✓）
    # ⚠️ 拿不到就**如实印 `-`** ✓，不编 ✓。
    # ⚠️⚠️ **别用 `${CAND//[$'\n' ]/}` 这种写法** ✗✓（2026-10-05 实测修 ✓✓）
#
# 症状 ✓（用户点出来的 ✓）：「**哪一步重构又开始泄露进程了**」——
# 而这道守卫**本该拦住它** ✓，却一直绿灯 ✓。
#
# 根因 ✓：那个展开在 `CAND` **非空**时会**无限卡住** ✗（我单独复现过 ✓，
#   拿真实的 `CAND` 一跑就死 ✓）。而 `CAND` 空的时候它是瞬时的 ✓
#   ⇒ **干净的时候闸能过、真有泄漏的时候闸卡死** ✗✓ ——
#   最坏的一种失效方式 ✓：**看起来在跑，其实它死了** ✓
#   （用户看不到任何红字 ✓，只会觉得"这道闸有点慢" ✓）。
#
# ⇒ 判"非空"就直接判非空 ✓ —— 本来就不需要去掉空白 ✓
#   （下面 `read` 那个循环自己会用 `[ -n "$row" ] || continue` 跳过空行 ✓）。
if [ -n "$CAND" ]; then
        PERF="$(powershell -NoProfile -NonInteractive -Command \
            'Get-CimInstance Win32_PerfFormattedData_PerfProc_Process | ForEach-Object { "$($_.IDProcess)|$($_.PercentProcessorTime)|$($_.ElapsedTime)" }' 2>/dev/null || true)"
        if [ -n "$PERF" ]; then
            NEW=""
            while IFS= read -r row; do
                [ -n "$row" ] || continue
                rp="${row%%|*}"; rrest="${row#*|}"
                cpu="${rrest%%|*}"; el="${rrest#*|}"
                hit="$(printf '%s\n' "$PERF" | awk -F'|' -v p="$rp" '$1==p {print $2"|"$3; exit}')"
                if [ -n "$hit" ]; then
                    hc="${hit%%|*}"; he="${hit#*|}"
                    # 秒 → H:MM:SS ✓（ps 的 etime 也是这个形 ✓，两边看着一致 ✓）
                    et="$(awk -v s="$he" 'BEGIN{ if (s=="") {print "-"; exit} h=int(s/3600); m=int((s%3600)/60); printf "%d:%02d:%02d", h, m, s%60 }')"
                    row="${rp}|${hc}|${et}|${row#*|*|*|}"
                fi
                NEW="${NEW}${row}"$'\n'
            done <<EOF2
$CAND
EOF2
            CAND="$NEW"
        fi
    fi
else
    # macOS / Linux：先用 ps；沙箱里 ps 会被禁（Operation not permitted）——
    # 那就退回 pgrep -fl（本机能用 ✓）。**判据仍是下面那一份 awk**，一个字不改：
    # 把 pgrep 的 "pid 命令行" 补成 ps 的四列形状（pid cpu etime command），
    # cpu/etime 拿不到就用 "-" 占位（只是给人看的信息 ✓，判据只用 pid 与命令行 ✓）。
    if ! PS_ALL="$(ps -Ao pid=,%cpu=,etime=,command= 2>&1)"; then
        if command -v pgrep >/dev/null 2>&1 && PS_PGREP="$(pgrep -fl '.' 2>/dev/null)" && [ -n "$PS_PGREP" ]; then
            PS_ALL="$(printf '%s\n' "$PS_PGREP" | awk '
                { pid=$1; cmd=""; for(i=2;i<=NF;i++) cmd = (i==2 ? $i : cmd " " $i)
                  printf "%s - - %s\n", pid, cmd }')"
            echo "  ⚠️  ps 在此环境被禁 ⇒ 改用 pgrep -fl 枚举（CPU/运行时长用 - 占位，判据不变 ✓）" >&2
        else
            echo "❌ 这一版 ps 列不出进程、pgrep 也不可用 —— 列不出进程 ✗" >&2
            printf '%s\n' "$PS_ALL" | awk 'NR<=3' | sed 's/^/     /' >&2
            echo "   ⇒ 这是'查不了'，不是'干净' ✗" >&2
            exit 1
        fi
    fi
    ENUM_OK=1
    # ⚠️⚠️ **判据换掉了** ✗✓（2026-10-03 修 ✓✓）—— 原来筛的是命令行里的 `-Dapple.awt.UI` ✗
    #   而那是【代码里 System.setProperty 设的】✓，**根本不在命令行上** ✗✓ ⇒
    #   一道真进程都匹配不到 ✓；**唯一命中的是【工具自己那次调用】** ✗✓ ⇒
    #   变量未绑定 ⇒ 报错 ⇒ 却照样打印「✅ 没有跑飞的」✗✓（假绿 ✓）。
    #   ⇒ 本笔之后：① 按**真的能匹配到真进程**的判据筛 ✓
    #                ② **筛不出来就报红** ✗✓（"没核成 != 没问题" ✓）。
    # ⚠️⚠️ **判据一条 ＋ 解析交给 awk** ✗✓（2026-10-03 重写 ✓✓）
    #
    # ## 为什么要重写（前四次都失败 ✗✓）
    #
    # 原来这条用的是 `printf | grep | while read | case | echo` 那一串 ✗ ——
    # 而它坏在**四处**：① 判据筛的 `-Dapple.awt.UI` 根本不在命令行上 ✗
    # ② `read` 遇空行返回非 0 ⇒ `set -u` 下变量不赋值 ⇒ unbound ✗
    # ③ `ps` 行字段不足时只设前面几个 ⇒ 照样 unbound ✗
    # ④ 而收尾**无论成没成**都打印「✅ 没有跑飞的」✗ ⇒ 假绿 ✓✓
    #
    # ⇒ 我改了四次，**每次都把报错赶到下一行** ✓ —— 说明那段控制流本身就绕 ✓。
    # ⇒ 正解不是再改一次 ✗，而是**换掉解析方式** ✓：让 `awk` 一个人干完 ✓，
    #   没有 `while` / `read` / `case` ⇒ 上面那四个坑**一个都不存在** ✓✓。
    #
    # ## 判据（**只有一条** ✓ —— 本仓那条「同一个问题只能有一份判据」✓）
    #
    # 认**主类** `dev.aircontrol.daemon.MainKt` ✓（Windows 那条分支早就是这条 ✓）。
    # ⚠️ **不认** `:daemon:run` ✗（那是 gradle 命令行上的字 ⇒ 会把人家正在跑的构建算进来 ✓）。
    # ⚠️ **排掉工具自己那次调用** ✗✓（`ps` 里看得见它自己的命令行 ✓）。
    CAND="$(printf '%s\n' "$PS_ALL" | awk '
        $0 ~ /dev\.aircontrol\.daemon\.MainKt/ &&
        $0 !~ /kill-stray-daemons/ && $0 !~ /grep/ && $0 !~ /awk/ {
            cmd = $4; for (i = 5; i <= NF; i++) cmd = cmd " " $i
            printf "%s|%s|%s|%s|%s\n", $1, $2, $3, "Server服务端进程", cmd
        }')"
fi

# ── ② 打印（＋ 要收就收）───────────────────────────────────────────────────────
FOUND=0
if [ -n "$CAND" ]; then
    while IFS= read -r row; do
        [ -n "$row" ] || continue
        pid="${row%%|*}"; rest="${row#*|}"
        cpu="${rest%%|*}"; rest="${rest#*|}"
        et="${rest%%|*}";  rest="${rest#*|}"
        who="${rest%%|*}"; cmd="${rest#*|}"
        FOUND=$((FOUND + 1))
        echo "  ── pid ${pid} ──"
        echo "     CPU   ${cpu}%"
        echo "     已跑  ${et}"
        echo "     是    ${who}"
        # 端口 / home / 会话是最好认的三样 ✓ 单独拎出来 ✓
        printf '%s\n' "$cmd" | grep -aoE '\-\-ws-port [0-9]+' | awk 'NR<=1' | sed 's/^/     /'
        printf '%s\n' "$cmd" | grep -aoE '\-\-home [^ ]+' | awk 'NR<=1' | sed 's/^/     /'
        printf '%s\n' "$cmd" | grep -aoE '\-\-session [^ ]+' | awk 'NR<=1' | sed 's/^/     /'
        # ⚠️ **闸的测试会真起 Server服务端** ✗✓（2026-10-02 实测 ✓）：它们长得**和真的跑飞的一模一样** ✓
        #   —— `java -cp <测试类路径> dev.aircontrol.daemon.MainKt service --home …\test-instance-home` ✓。
        #   判据（`--home` 指向 `test-instance-home` ✓）来自 #1139 那笔"测试不许写进用户真目录"的修 ✓。
        #   ⇒ **标出来** ✓：收掉它 = 把人家正在跑的闸掐了 ✗（默认干跑就是为了这个 ✓）。
        case "$cmd" in
            *test-instance-home*)
                echo "     ⚠️ 这是**闸的测试自己起的** ✗ —— 闸正在跑的时候别收它 ✓"
                echo "        （闸跑完它还在 ⇒ 那就是真跑飞了 ✓ 可以收 ✓）" ;;
        esac

        if [ "$DO_KILL" = "1" ]; then
            if ac_is_windows; then
                ac_win_native taskkill /F /PID "$pid" >/dev/null 2>&1
                # ⚠️⚠️ **taskkill 报成功 ≠ 进程没了** ✗✓（docs/handover-windows.md 记着这个坑 ✓）
                #   ⇒ 一律**自己复查一遍** ✓，别拿它的退出码当结论 ✗。
                sleep 1
                still="$(powershell -NoProfile -NonInteractive -Command \
                    "if (Get-Process -Id ${pid} -ErrorAction SilentlyContinue) { 'yes' } else { 'no' }" 2>/dev/null | tr -d '[:space:]')"
                if [ "$still" = "yes" ]; then
                    echo "     → ⚠️ 杀完还在（pid ${pid}）✗ —— 再看一眼是不是权限不够 ✓"
                else
                    echo "     → 已收掉 ✓（已复查：这个 pid 不在了 ✓）"
                fi
            else
                kill "$pid" 2>/dev/null
                sleep 1
                # kill -0 只查"进程还在不在"，不需要 ps —— 沙箱里 ps 被禁也能复查 ✓
                if kill -0 "$pid" 2>/dev/null; then
                    kill -9 "$pid" 2>/dev/null
                    echo "     → SIGKILL（SIGTERM 没走 ✓）"
                else
                    echo "     → 已退出 ✓"
                fi
            fi
        fi
        echo
    done <<EOF
$CAND
EOF
fi

if [ "$ENUM_OK" != "1" ]; then
    # 走不到这儿（上面两处失败都 exit 1 了 ✓）—— 留着当"以后别改成静默"的钉子 ✓
    echo "❌ 没能列出进程 ⇒ 不敢说'干净' ✗" >&2
    exit 1
fi

if [ "$FOUND" = "0" ]; then
    echo "  ✅ 没有跑飞的 Server服务端 ✓"
else
    echo "  ────────────────────────────────────────────"
    if [ "$DO_KILL" = "1" ]; then
        echo "  收掉 $FOUND 个 ✓ —— 再跑一次复查 ✓"
        echo "     bash scripts/kill-stray-daemons.sh"
    else
        echo "  发现 $FOUND 个 ⚠️ —— 要收掉就加 --kill ✓："
        echo "     bash scripts/kill-stray-daemons.sh --kill"
    fi
fi
echo

# ── ③ 顺手看一眼端口 ✓ —— 卡着的端口比进程更烦 ✓ ───────────────────────────────
# ⚠️ **查不了就说查不了** ✗✓：`lsof` 在 Windows 的 Git Bash 上**不存在** ✓，
#   原来那句 `2>/dev/null` 会让它恒打印「✅ 全空着」✓ —— 假绿 ✓。
echo "  ── 这几个端口还占着吗 ✓ ──"
BUSY=0
PORT_TOOL_OK=0
for p in 8080 18088 18095 18099 18080; do
    who=""
    if ac_is_windows; then
        # `netstat -ano` 的 5 列：协议 本地 对端 状态 pid ✓
        np="$(netstat -ano 2>/dev/null | awk -v pat=":${p}\$" '$2 ~ pat && $4 == "LISTENING" {print $5; exit}')"
        if [ -n "$np" ]; then
            nm="$(printf '%s\n' "$TABLE" | awk -F'|' -v q="$np" '$1==q {print $3; exit}')"
            who="pid ${np}${nm:+（${nm}）}"
        fi
        PORT_TOOL_OK=1
    elif command -v lsof >/dev/null 2>&1; then
        who="$(lsof -nP -iTCP:"$p" -sTCP:LISTEN 2>/dev/null | awk 'NR==2 {print $1" (pid "$2")"}')"
        PORT_TOOL_OK=1
    fi
    if [ -n "$who" ]; then
        echo "     $p  $who"
        BUSY=$((BUSY + 1))
    fi
done
if [ "$PORT_TOOL_OK" != "1" ]; then
    echo "     ⚠️ 没有 lsof ⇒ 这段**没查**（不是'空着' ✗）"
    ac_hint lsof "查哪个进程占着端口" | sed 's/^/     /'
elif [ "$BUSY" = "0" ]; then
    echo "     ✅ 上面这几个端口都空着 ✓"
else
    echo "     ⚠️ 有 $BUSY 个端口还占着（要收就看上面的 pid ✓）"
fi
echo "════════════════════════════════════════════════"

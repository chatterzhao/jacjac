#!/usr/bin/env bash
# ⚠️⚠️ **发版前那四下：现在各是什么状态** ✗✓（2026-10-01 加 ✓）。
#
# ## 为什么要有它 ✗
#
# **那四下【全都要人或要设备** ✗**】** ✓（**配证书 ✗／打 tag ✗／解锁屏 ✗／插手机 ✗**）——
# 而**机器能做的活早就做完了** ✓。
#
# ⚠️ **问题是：人回来的时候，得有人【把"还缺什么"再说一遍** ✗✓**】** ✓ ——
# 而那件事**每轮都靠嘴说** ✗ ⇒ **早晚会漏一条** ✗（**本仓已经为"靠人记着"栽过好几次** ✓：
# 82 个 Release 攒着没人删 ✓、`check-all.sh` 里有条守卫从没跑过 ✓）。
#
# **⇒ 所以把它做成【随时可跑的一屏** ✓**】**：**跑一下，缺什么一目了然** ✓。
#
# ## ⚠️ 它【只报状态，不替你决定** ✗
#
# **它【不会】**：帮你配 secret ✗、替你打 tag ✗、解锁你的屏幕 ✗、插你的手机 ✗。
# **它【只会】** 把"这四件事各自到哪一步了"打出来 ✓ —— **剩下的【还是得你来** ✓。
#
# ⚠️ **退出码恒为 0** ✓ —— **它是【清单 ✓，不是【闸** ✗**】** ✓。
# （**闸是 `check-all.sh`** ✓；**而这份清单里的事【机器做不了** ✗，**用红叉吓人没意义** ✓。）
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 2

echo "════════ 发版前那四下：现在各是什么状态 ════════"
echo

# ── ① 6 个 secret（**本机看不全 ✗** —— `gh` 能问就问 ✓，问不出去就说不知道 ✓）──
echo "── ① 签名与公证那 6 个 secret ──"
# ⚠️ **先把"是没装还是没登录"分开说** ✗✓（2026-10-01 改 ✓）。
#
# 原来只有一句「没有 gh 或没登录」✗ —— **而这两件事【要做的事完全不同** ✓**】**：
# 没装 ⇒ 得先装 ✓；装了没登录 ⇒ `gh auth login` 一条命令 ✓。
# **⚠️ 而我是【对着自己的输出核过一遍】才发现它说不清的** ✓（原话："它说本机问不到 gh，
# 而实际【有 gh】✗" ⇒ 一查：**装了、没登录** ✓ ⇒ **它没说错，只是没说清** ✗）。
if ! command -v gh >/dev/null 2>&1; then
    echo "  ？ 本机【没装 gh】✗ —— 装了才能从这儿问：brew install gh && gh auth login"
    echo "     要的是这六个（也可以直接去仓库 Settings → Secrets 看 ✓）："
    for s in MACOS_CERTIFICATE MACOS_CERTIFICATE_PWD MACOS_KEYCHAIN_PWD \
             MACOS_NOTARY_APPLE_ID MACOS_NOTARY_PASSWORD MACOS_NOTARY_TEAM_ID; do
        echo "       · $s"
    done
elif ! gh auth status >/dev/null 2>&1; then
    echo "  ？ 本机装了 gh，但【没登录】✗ —— 一条命令：gh auth login"
    echo "     要的是这六个（也可以直接去仓库 Settings → Secrets 看 ✓）："
    for s in MACOS_CERTIFICATE MACOS_CERTIFICATE_PWD MACOS_KEYCHAIN_PWD \
             MACOS_NOTARY_APPLE_ID MACOS_NOTARY_PASSWORD MACOS_NOTARY_TEAM_ID; do
        echo "       · $s"
    done
elif true; then
    want="MACOS_CERTIFICATE MACOS_CERTIFICATE_PWD MACOS_KEYCHAIN_PWD MACOS_NOTARY_APPLE_ID MACOS_NOTARY_PASSWORD MACOS_NOTARY_TEAM_ID"
    have="$(gh secret list 2>/dev/null | awk '{print $1}')"
    miss=""
    for s in $want; do
        printf '%s\n' "$have" | grep -qx "$s" || miss="$miss $s"
    done
    if [ -z "$miss" ]; then
        echo "  ✅ 六个都在 ✓（但【是真的吗】还得 CI 真跑一次才知道 ✓）"
    else
        echo "  ⚠️ 还缺：$miss"
        echo "     ⇒ 缺了【也能发】✓ —— CI 那步是纯增量：没配就打个没签名的 ✓"
        echo "     ⇒ 而那样用户装完会遇到「权限重建就掉」 ✗（他会以为 App 坏了 ✗）"
    fi
fi
echo

# ── ② 合 main ＋ 打 tag ──
echo "── ② 合 main ＋ 打 tag ──"
TAG_READY=0
main_sha="$(git rev-parse --short main 2>/dev/null || echo '?')"
# ⚠️ 先确认分支真的存在。原实现分支不存在时 rel_sha='?'、
# `git log main..release/0.2` 也失败 ⇒ wc=0 ⇒ 误报“已经全在 main 里了”，
# 会把“根本没有发布分支”说成“只差 tag”。2026-10-23 实测撞到。
if ! git rev-parse --verify --quiet release/0.2 >/dev/null; then
    echo "  main        ${main_sha}"
    echo "  ❌ 找不到 release/0.2 分支 —— **不能打 tag**"
    echo "     先建/合发布分支：git switch -c release/0.2 main && git merge develop"
    printf "     现有 v0.2.* tag：%s\n" "$(git tag -l 'v0.2.*' | tr '\n' ' ')"
elif true; then
    rel_sha="$(git rev-parse --short release/0.2)"
    printf "  main        %s\n" "$main_sha"
    printf "  release/0.2 %s\n" "$rel_sha"
    behind="$(git log --oneline main..release/0.2 | wc -l | tr -d ' ')"
    if [ "$behind" = "0" ]; then
        TAG_READY=1
        echo "  ✅ release/0.2 已经全在 main 里了 ✓ —— 接下来只剩打 tag ✓"
        echo "     打之前先确认：git tag 里没有同名的 ✓"
        printf "     现有 v0.2.* tag：%s\n" "$(git tag -l 'v0.2.*' | tr '\n' ' ')"
    else
        # ⚠️⚠️ **`${behind}` 必须带花括号** ✗✓ —— 后面紧跟的是全角 `】` ✓，
    # 而 bash 会把它**当成变量名的一部分** ✗ ⇒ `behind】: unbound variable` ✓
    #（**本仓第四次栽在这个坑上** ✓，守卫 `check-shell-cjk-vars.sh` 一次就点名到了这一行 ✓）。
    echo "  ⚠️ main 落后 release/0.2 【${behind}】笔 ✗ —— 要先合过去，再打 tag ✓"
        echo "     合：git checkout main && git merge release/0.2"
    fi
fi
echo "  ⚠️ tag 一推【CI 就真的发出去】✗（四平台：macos-latest / macos-15-intel / ubuntu-latest / windows-latest ✓）"
echo "     ⇒ 所以那一下【该由人来按】✓，这份清单不会替你按 ✗"

# ⚠️⚠️ **代码里的版本号 vs 已发布的 tag** ✗✓（2026-10-01 加 ✓）。
#
# ## 为什么必须机器来查 ✗
#
# 原来这里只有一句「打之前先确认：git tag 里没有同名的」✗ —— **那是让人肉去对** ✓，
# **而人肉对账【正是本仓反复栽跟头的地方** ✗**】** ✓。
#
# ## 它有两种炸法，而且【都不报错** ✗✓
#
# 代码里的版本号（`CLIENT_VERSION` ／ `DAEMON_VERSION`）和 tag 是**两套东西** ✓：
# · **打一个【已存在】的 tag** ✗ ⇒ `git tag` **直接拒绝** ✓ ⇒ **CI 压根不触发** ✗
#   （**看上去"什么都没发生"** ✗）；
# · **打一个新 tag 而【没改代码里的版本号** ✗**】** ⇒ **发出去的 App 自报旧版本** ✗✓ ⇒
#   **用户那边的自动更新会以为"这就是我"** ✗ ⇒ **【永远升不上去** ✗**】** ✓。
#
# ⇒ **两种都不会有任何报错** ✓ —— **只有把两个数摆在一起看，才看得出来** ✓。
CODE_VER="$(grep -rhoE 'const val (CLIENT|DAEMON)_VERSION: String = "[^"]+"' \
    app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol/AirMessage.kt \
    daemon/src/main/kotlin/dev/aircontrol/daemon/protocol/AirMessage.kt 2>/dev/null \
    | grep -oE '"[^"]+"' | tr -d '"' | sort -u | tr '\n' ' ')"
echo "  代码里的版本号：${CODE_VER:-（没读到 ✗）}"
for v in $CODE_VER; do
    if git rev-parse -q --verify "refs/tags/v$v" >/dev/null 2>&1; then
        # ⚠️ **终端输出里【不要写 `**`** ✗✓ —— 那是文档里的强调写法 ✓，
        # 打到终端上会【原样显示成星号** ✗（**我第一版就是这么写的** ✓，自己看着都别扭 ✓）。
        echo "  ⚠️ 而 v$v 这个 tag 【已经存在了】✗（$(git log -1 --format=%cs "v$v" 2>/dev/null) 发布的）"
        echo "     ⇒ 打它会被 git 拒绝 ✗（CI 压根不触发）；打新号而代码不改 ✗ ⇒ 发出去自报 $v ✗"
        echo "     ⇒ 发版前先把两处版本号改成新的 ✓（改完这里就不再报 ✗）"
    else
        echo "  ✅ v$v 还没被用过 ✓ —— 版本号可用 ✓"
        if [ "$TAG_READY" = "1" ]; then
            echo "     ⇒ 发布分支已就绪，可以打 tag ✓"
        else
            echo "  ⏸ 但 release/0.2 还没就绪 ⇒ tag 现在不能打（见 §②）✗"
        fi
    fi
done
echo

# ── ③ 屏幕锁没锁（**iOS 画质切档那条要它** ✓）──
echo "── ③ iOS 画质三档：切到「省流」「流畅」──"
echo "  ⚠️ 需要【屏幕是解锁的】✗ —— 锁屏时采集流取不到帧 ⇒ 服务端不打 @Nfps 统计 ⇒ 验不了"
echo "     动作和坐标【都备好了】✓：省流 (0.306, 0.531) ／ 流畅 (0.443, 0.531)"
echo "     判据：服务端日志里 @8fps（原画）→ @1fps（省流）→ @10fps（流畅）"
echo "  ？ 屏幕现在锁没锁【这份清单查不了】✗（试过四种办法，这台机器上都不管用）"
echo "     ⇒ 你自己看一眼就知道 ✓"
echo

# ── ④ Android 真机 ──
echo "── ④ Android 真机走查 ──"
if command -v adb >/dev/null 2>&1; then
    n="$(adb devices 2>/dev/null | grep -c 'device$' || true)"
    if [ "$n" -gt 0 ]; then
        echo "  ✅ 插着 $n 台 ✓"
        adb devices 2>/dev/null | grep 'device$' | sed 's/^/     /'
    else
        echo "  ⚠️ 没插（adb 认得 0 台）✗"
    fi
else
    echo "  ？ 本机没有 adb ✗"
fi
echo

echo "════════ 机器能做的活，都在 check-all.sh 里守着（现在 25 项）════════"
echo "  跑：bash scripts/check-all.sh"

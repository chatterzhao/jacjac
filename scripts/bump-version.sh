#!/usr/bin/env bash
#
# 一次改好**两处**版本号（app / daemon），并做几道检查。
#
# ⚠️⚠️ **原来是"三处（app / daemon / client）"** ✗✓（2026-09-30 修 ✓）——
#   而 `client/src/main/kotlin/dev/aircontrol/client/protocol/AirMessage.kt`
#   **这个文件已经不存在了** ✗ ⇒ 脚本一跑就死在 `grep: No such file or directory` ✓，
#   **版本号一个都没改** ✗✗ —— 而"改版本号"是发版必经的第一步 ✓（实测撞到 ✓）。
#   ⇒ 顺带加了一句人话检查 ✓：文件不在就**明说哪个文件不在** ✗，
#     而不是甩一句 grep 报错让人猜 ✓（本仓那条"别吞子命令的错误"的同族 ✓）。
#
# 用户 2026-09-28：「**因为产品要发正式版了**」——而版本号一直是**手改三个文件** ✗，
# 漏一处就靠 CI 的一致性检查兜——**而 CI 现在停着** ✗（见 docs/release-formal.md §4-B）。
#
# 用法：
#   scripts/bump-version.sh 1.0.0          # 改成 1.0.0
#   scripts/bump-version.sh 1.0.0-rc1      # 预发布也行（- 后缀）
#   scripts/bump-version.sh --check        # 只看现在三处一致不一致（不改任何东西）
#
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP="$ROOT/app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol/AirMessage.kt"
DAEMON="$ROOT/daemon/src/main/kotlin/dev/aircontrol/daemon/protocol/AirMessage.kt"
# ⚠️ **第三处** ✗✓（2026-10-01 加 ✓）：iOS 的 Info.plist。
#   它【一直不在这个脚本里** ✗**】⇒ **实测停在 `0.2.3`** ✗，而代码已经 `0.2.5` ✓
#   ⇒ 后果是**同一个 App 自报两个版本号** ✗✓（App 里 `CLIENT_VERSION` ✓
#   ÷ 系统读到的 `CFBundleShortVersionString` ✗）—— 典型的「静默不一致」✓。
#   守卫：`scripts/check-version-parity.sh`（已让它三处同时盯 ✓）。
IOS="$ROOT/app/iosApp/iosApp/Info.plist"

for f in "$APP" "$DAEMON" "$IOS"; do
    if [ ! -f "$f" ]; then
        echo "❌ 找不到版本号文件：$f" >&2
        echo "   （路径写死在脚本里 ⇒ 目录挪过就得跟着改 ✓ —— 别只改一半 ✗）" >&2
        exit 1
    fi
done

# ⚠️ **三处的写法不一样** ✗：app/daemon 是 Kotlin 的 `"X.Y.Z"` ✓ ÷ iOS 是 plist 的
# `<string>X.Y.Z</string>` ✗ ⇒ **得两个读法** ✓（拿一个正则硬套会读空 ✗）。
read_version() {  # $1=文件（Kotlin）
    grep -oE '"[0-9]+\.[0-9]+\.[0-9]+([.-][0-9A-Za-z.-]+)?"' "$1" | head -1 | tr -d '"'
}
read_version_ios() {  # $1=文件（plist）
    # ⚠️ 必须盯着那个 key 取 ✗ —— plist 里还有一堆别的 <string> ✓
    grep -A1 '<key>CFBundleShortVersionString</key>' "$1" \
        | grep -oE '[0-9]+\.[0-9]+\.[0-9]+([.-][0-9A-Za-z.-]+)?' | head -1
}

cur_app="$(read_version "$APP")"
cur_daemon="$(read_version "$DAEMON")"
cur_ios="$(read_version_ios "$IOS")"

if [ "${1:-}" = "--check" ] || [ -z "${1:-}" ]; then
    echo "  三处版本号："
    printf "    %-8s %s\n" "app" "$cur_app"
    printf "    %-8s %s\n" "daemon" "$cur_daemon"
    printf "    %-8s %s\n" "iOS" "$cur_ios"
    if [ "$cur_app" = "$cur_daemon" ] && [ "$cur_app" = "$cur_ios" ]; then
        echo "  ✓ 三处一致"
        exit 0
    fi
    echo "  ❌ 三处不一致 —— 改成一致再发版（用：scripts/bump-version.sh <版本号>）" >&2
    exit 1
fi

NEW="$1"
# 与 release.sh 同一条规矩（同一个正则 ✓）：X.Y.Z 可带 -后缀
[[ "$NEW" =~ ^[0-9]+\.[0-9]+\.[0-9]+([.-].+)?$ ]] || {
    echo "版本号要形如 1.0.0（可带 -rc1）：$NEW" >&2; exit 2
}

# ⚠️ **拒绝降级**（手滑写成旧版本 ⇒ 会把已经发出去的东西"改回去" ✗）
# ⚠️⚠️ **rc → 正式版是"转正"，不是降级** ✗✓（2026-09-29 实测踩到）：
#   原来直接拿 `sort -V` 比 ⇒ `0.2.0-rc1` 排在 `0.2.0` **后面** ✗ ⇒
#   于是 `bump-version.sh 0.2.0`（rc 转正那一步 ✓）被自己的守卫**拒了** ✗✗ ——
#   而那一步是发正式版必经的 ✓。⇒ 先剥掉 `-后缀` 再比 **基础版本** ✓：
#     基础版本相同 ⇒ 允许（rc → 正式 ✓，或正式 → 它的 rc ✓，两个方向都合法 ✓）
#     基础版本变小 ⇒ 才是真降级 ✗
base() { printf '%s' "$1" | sed 's/[-+].*$//'; }
_newest() { printf '%s\n%s\n' "$1" "$2" | sort -V | tail -1; }
if [ "$NEW" != "$cur_app" ]; then
    same_base=0
    [ "$(base "$NEW")" = "$(base "$cur_app")" ] && same_base=1
    if [ "$same_base" != 1 ] && [ "$(_newest "$(base "$NEW")" "$(base "$cur_app")")" != "$(base "$NEW")" ]; then
        echo "❌ 新版本 $NEW 比现在的 $cur_app 旧 —— 拒绝（要降级请手改并说明原因）" >&2
        exit 3
    fi
fi

if [ "$NEW" = "$cur_app" ] && [ "$cur_app" = "$cur_daemon" ] && [ "$cur_app" = "$cur_ios" ]; then
    echo "  ✓ 三处已经是 ${NEW}（没有要改的）"
    exit 0
fi

# ⚠️ **这一行是循环头** ✗✓（2026-09-30 修脚本时被我误删过一次 ✓，症状是 `done` 悬空 +
#   只改了 daemon 没改 app ⇒ **两处版本号不一致** ✗✓ —— 而 `--check` 会当场报出来 ✓）。
for f in "$APP" "$DAEMON" "$IOS"; do
    python3 - "$f" "$NEW" <<'PY'
import io, re, sys
path, new = sys.argv[1], sys.argv[2]
s = io.open(path, encoding="utf-8").read()
if path.endswith(".plist"):
    # ⚠️ plist 里【不能按"第一个带引号的版本号"改】✗ —— 值是被 <string> 包着的 ✓，
    #    而且文件里还有一堆别的 <string> ✗ ⇒ **必须连着那个 key 一起匹配** ✓。
    s2, n = re.subn(
        r'(<key>CFBundleShortVersionString</key>\s*<string>)[^<]+(</string>)',
        r'\g<1>%s\g<2>' % new, s, count=1)
else:
    s2, n = re.subn(r'"[0-9]+\.[0-9]+\.[0-9]+([.-][0-9A-Za-z.-]+)?"', '"%s"' % new, s, count=1)
if n != 1:
    print("    ⚠️ %s：没找到版本号常量（改法变了？）" % path, file=sys.stderr)
    sys.exit(1)
io.open(path, "w", encoding="utf-8").write(s2)
print("    ✓ %s" % path.replace("/Users", "~").split("AirControl/")[-1])
PY
done

echo "  下一步：构建 APK（cd app && ./gradlew :androidApp:assembleDebug）"
echo "          然后 scripts/release.sh $NEW --app <APK 路径>"

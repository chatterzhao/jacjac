#!/usr/bin/env bash
#
# 一次改好三处版本号（app / daemon / client），并做几道检查。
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
CLIENT="$ROOT/client/src/main/kotlin/dev/aircontrol/client/protocol/AirMessage.kt"

# 三处各自的常量名不一样（app/client 是 CLIENT_VERSION ✓ ÷ daemon 是 DAEMON_VERSION ✓）
read_version() {  # $1=文件
    grep -oE '"[0-9]+\.[0-9]+\.[0-9]+([.-][0-9A-Za-z.-]+)?"' "$1" | head -1 | tr -d '"'
}

cur_app="$(read_version "$APP")"
cur_daemon="$(read_version "$DAEMON")"
cur_client="$(read_version "$CLIENT")"

if [ "${1:-}" = "--check" ] || [ -z "${1:-}" ]; then
    echo "  三处版本号："
    printf "    %-8s %s\n" "app" "$cur_app"
    printf "    %-8s %s\n" "daemon" "$cur_daemon"
    printf "    %-8s %s\n" "client" "$cur_client"
    if [ "$cur_app" = "$cur_daemon" ] && [ "$cur_app" = "$cur_client" ]; then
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
newest() { printf '%s\n%s\n' "$1" "$2" | sort -V | tail -1; }
if [ "$(newest "$NEW" "$cur_app")" != "$NEW" ] || [ "$NEW" = "$cur_app" ]; then
    if [ "$NEW" != "$cur_app" ]; then
        echo "❌ 新版本 $NEW 比现在的 $cur_app 旧 —— 拒绝（要降级请手改并说明原因）" >&2
        exit 3
    fi
fi

if [ "$NEW" = "$cur_app" ] && [ "$cur_app" = "$cur_daemon" ] && [ "$cur_app" = "$cur_client" ]; then
    echo "  ✓ 三处已经是 ${NEW}（没有要改的）"
    exit 0
fi

for f in "$APP" "$DAEMON" "$CLIENT"; do
    python3 - "$f" "$NEW" <<'PY'
import io, re, sys
path, new = sys.argv[1], sys.argv[2]
s = io.open(path, encoding="utf-8").read()
s2, n = re.subn(r'"[0-9]+\.[0-9]+\.[0-9]+([.-][0-9A-Za-z.-]+)?"', '"%s"' % new, s, count=1)
if n != 1:
    print("    ⚠️ %s：没找到版本号常量（改法变了？）" % path, file=sys.stderr)
    sys.exit(1)
io.open(path, "w", encoding="utf-8").write(s2)
print("    ✓ %s" % path.replace("/Users", "~").split("AirControl/")[-1])
PY
done

echo "  改完三处：$(read_version "$APP") / $(read_version "$DAEMON") / $(read_version "$CLIENT")"
echo "  下一步：构建 APK（cd app && ./gradlew :androidApp:assembleDebug）"
echo "          然后 scripts/release.sh $NEW --app <APK 路径>"

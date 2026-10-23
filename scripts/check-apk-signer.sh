#!/usr/bin/env bash
# APK 签名指纹闸：防止发布时**悄悄换 key**，把老用户的更新链断掉。
#
# 背景见 docs/android-signing.md：0.2.6 起公开 APK 都是这枚 Android Debug
# 证书签的；Android 覆盖安装要求证书一致，客户端 0.2.7+ 也会自己比对。
# ⇒ 发版脚本一旦拿错 APK（换 key / 用了 release 签名 / 被替换），这里当场拦住。
#
# 用法：
#   scripts/check-apk-signer.sh <apk>
#   AIRCONTROL_ALLOW_SIGNER_CHANGE=1 scripts/check-apk-signer.sh <apk>  # 明确接受迁移
#
# 退出码：0=一致（或明确允许更换）；1=不一致；2=没法检查（没 apksigner/没 Java）。
set -euo pipefail

EXPECTED="558bee156a62d1d1060ae70035f03c49fd80c3de9e8057cb0db59445cb853312"
APK="${1:-}"
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
    echo "用法：$0 <apk>" >&2
    exit 2
fi

APKSIGNER=""
if [ -n "${ANDROID_HOME:-}" ]; then
    APKSIGNER="$(ls "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)"
fi
if [ -z "$APKSIGNER" ]; then
    for _base in "${ANDROID_HOME:-}" "$HOME/Library/Android/sdk" "/opt/homebrew/share/android-commandlinetools"; do
        [ -n "$_base" ] || continue
        _candidate="$(ls "$_base"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)"
        if [ -n "$_candidate" ]; then APKSIGNER="$_candidate"; break; fi
    done
fi
if [ -z "$APKSIGNER" ]; then
    APKSIGNER="$(command -v apksigner 2>/dev/null || true)"
fi
if [ -z "$APKSIGNER" ] || [ ! -x "$APKSIGNER" ]; then
    echo "⚠️  找不到 apksigner ⇒ 跳过签名指纹校验（发布前请手动跑 apksigner verify）" >&2
    exit 2
fi
if [ -z "${JAVA_HOME:-}" ]; then
    # macOS 的 /usr/bin/java 只是个 stub；apksigner 必须要真的 JDK。
    JAVA_HOME="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
fi
if [ -z "${JAVA_HOME:-}" ]; then
    for _jh in /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
               /opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home \
               "$HOME/.sdkman/candidates/java/current"; do
        if [ -x "$_jh/bin/java" ]; then JAVA_HOME="$_jh"; break; fi
    done
fi
export JAVA_HOME
if ! command -v java >/dev/null 2>&1 && { [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/java" ]; }; then
    echo "⚠️  apksigner 需要 Java，但 PATH/JAVA_HOME 里都没有 ⇒ 跳过签名指纹校验" >&2
    exit 2
fi

ACTUAL="$("$APKSIGNER" verify --print-certs "$APK" 2>/dev/null \
    | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' \
    | head -1 | tr -d ':' | tr 'A-F' 'a-f' | tr -d '[:space:]')"
if [ -z "$ACTUAL" ]; then
    echo "⚠️  读不出 APK 的签名证书（可能未签名）⇒ 跳过签名指纹校验" >&2
    exit 2
fi
if [ "$ACTUAL" = "$EXPECTED" ]; then
    echo "✅ APK 签名指纹一致：$ACTUAL"
    exit 0
fi

echo "❌ APK 签名证书和既有更新链不一致" >&2
echo "   期望：$EXPECTED" >&2
echo "   实际：$ACTUAL" >&2
echo "   文件：$APK" >&2
echo "   这会断掉老用户的覆盖安装（客户端也会返回 SIGNATURE_MISMATCH）。" >&2
echo "   如果是**有意的密钥迁移**，先读 docs/android-signing.md §3，并显式设置：" >&2
echo "     AIRCONTROL_ALLOW_SIGNER_CHANGE=1 $0 <apk>" >&2
if [ "${AIRCONTROL_ALLOW_SIGNER_CHANGE:-0}" = "1" ]; then
    echo "⚠️  AIRCONTROL_ALLOW_SIGNER_CHANGE=1 ⇒ 已放行（请确认迁移公告已发）" >&2
    exit 0
fi
exit 1

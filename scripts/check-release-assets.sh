#!/usr/bin/env bash
#
# 核对一次发布的附件齐不齐 —— **单独成脚本是为了能被测**。
#
# ## 为什么要有它（真实事故，2026-09-23）
#
# 0.1.57 那次发布：**上传日志里 GitHub 7 个附件全是 ✅**，而脚本最后那步自核
# 打印的是 `❌ GitHub 附件 0/7`，还专门加了一句"别当作成功" ✗ ——
# 一件已经做成的事被判成了失败。
#
# 根因：那段核对把「**查不到**」和「**确实不够**」当成了同一件事 ——
# `gh … || echo 0` 一到网络/API 抽风、或者刚传完还没同步（最终一致性），
# 就理直气壮地报 0 ✗。
#
# 所以这个脚本的核心不是"数附件"，而是**把三种结果分开**，并且用**退出码**表达：
#
# | 退出码 | 意思 | 调用方该做什么 |
# |---|---|---|
# | 0 | 都齐了 | 当成功 |
# | 1 | **确实不够**（查得到，但数量不够） | 当失败，重跑补齐 |
# | 2 | **没核成**（查询连续失败） | **别当失败，也别当成功** —— 人工核一眼 |
#
# 查询本身带重试（默认 3 次、间隔 3 秒）：最终一致性导致的"刚传完看不到"很常见，
# 一次查不到就下结论是不负责任的 ✗。
#
# 用法：
#   scripts/check-release-assets.sh --version 0.1.57 --want 7 [--tag v0.1.57]
#                                   [--repo owner/name] [--gitee owner/name]
# 环境变量：GITEE_ACCESS_TOKEN（不给就跳过 Gitee 那半）
set -uo pipefail
# ⚠️ Windows（Git Bash / MSYS）上 Python 的 stdout 默认是 GBK ✗✓（2026-09-26 实测 ✓）：
# 脚本里带 ✅/❌ 的 print 会抛 UnicodeEncodeError ✓ —— **守卫自己崩了**，
# 看起来像"检查失败" ✗（其实一个检查都没跑 ✓）。钉成 UTF-8 ✓（macOS/Linux 本来就 UTF-8 ✓）。
export PYTHONIOENCODING="${PYTHONIOENCODING:-utf-8}"

VERSION=""
WANT=""
TAG=""
REPO="chatterzhao/aircontrol"
GITEE_REPO="zhaoquan/aircontrol"
RETRIES=3
RETRY_DELAY=3
SKIP_GITEE=0

while [ $# -gt 0 ]; do
    case "$1" in
        --version) VERSION="${2:?--version 需要值}"; shift 2 ;;
        --want)    WANT="${2:?--want 需要值}"; shift 2 ;;
        --tag)     TAG="${2:?--tag 需要值}"; shift 2 ;;
        --repo)    REPO="${2:?--repo 需要值}"; shift 2 ;;
        --gitee)   GITEE_REPO="${2:?--gitee 需要值}"; shift 2 ;;
        --retries) RETRIES="${2:?--retries 需要值}"; shift 2 ;;
        # 显式跳过 Gitee（测试用；也方便只核 GitHub 的场景）——
        # 别用 `--gitee ""` 表达这个意思：空值会被参数检查挡下来，报错还很难懂 ✗
        --no-gitee) SKIP_GITEE=1; shift ;;
        -h|--help) sed -n '2,30p' "$0"; exit 0 ;;
        *) echo "未知参数：$1" >&2; exit 64 ;;
    esac
done

[ -n "$VERSION" ] || { echo "缺 --version" >&2; exit 64; }
[ -n "$WANT" ] || { echo "缺 --want" >&2; exit 64; }
[ -n "$TAG" ] || TAG="v$VERSION"

SHORT=0     # 确实不够
UNKNOWN=0   # 没核成

# 数 GitHub 的附件。**失败要能和 0 区分开** —— 这是整个脚本存在的理由。
count_github() {
    local n=""
    for _ in $(seq 1 "$RETRIES"); do
        if n="$(gh release view "$TAG" --repo "$REPO" --json assets \
                -q "[.assets[] | select((.name | contains(\"$VERSION\")) or (.name == \"SHA-256SUMS\"))] | length" \
                2>/dev/null)" && [ -n "$n" ]; then
            printf '%s' "$n"
            return 0
        fi
        sleep "$RETRY_DELAY"
    done
    return 1
}

if gh_n="$(count_github)"; then
    if [ "$gh_n" -lt "$WANT" ]; then
        echo "  ❌ GitHub 附件 ${gh_n}/${WANT}（查得到，但不够）" >&2
        SHORT=1
    else
        echo "  ✅ GitHub 附件 ${gh_n}/${WANT}"
    fi
else
    echo "  ⚠️  GitHub 附件数**没查到**（查询连续失败 ${RETRIES} 次）—— 这不等于附件不全。" >&2
    echo "      人工核一眼：gh release view $TAG --repo $REPO --json assets -q '.assets[].name'" >&2
    UNKNOWN=1
fi

if [ "$SKIP_GITEE" = "1" ]; then
    echo "  ⚠️  按要求跳过 Gitee 那半（这不等于它没问题）"
elif [ -n "${GITEE_ACCESS_TOKEN:-}" ]; then
    gitee_count() {
        local n=""
        for _ in $(seq 1 "$RETRIES"); do
            n="$(curl -sS -m 25 \
                "https://gitee.com/api/v5/repos/${GITEE_REPO}/releases/tags/${TAG}?access_token=${GITEE_ACCESS_TOKEN}" \
                2>/dev/null | python3 -c "
import sys, json
try:
    d = json.load(sys.stdin)
    names = [a.get('name', '') for a in d.get('assets', [])]
    print(len([x for x in names if sys.argv[1] in x or x == 'SHA-256SUMS']))
except Exception:
    raise SystemExit(1)
" "$VERSION" 2>/dev/null)" && [ -n "$n" ] && { printf '%s' "$n"; return 0; }
            sleep "$RETRY_DELAY"
        done
        return 1
    }
    if gt_n="$(gitee_count)"; then
        if [ "$gt_n" -lt "$WANT" ]; then
            echo "  ❌ Gitee 附件 ${gt_n}/${WANT}（查得到，但不够）" >&2
            SHORT=1
        else
            echo "  ✅ Gitee 附件 ${gt_n}/${WANT}"
        fi
    else
        echo "  ⚠️  Gitee 附件数**没查到**（查询连续失败 ${RETRIES} 次）—— 这不等于附件不全。" >&2
        UNKNOWN=1
    fi
else
    echo "  ⚠️  没有 GITEE_ACCESS_TOKEN，跳过 Gitee 那半（这不等于它没问题）"
fi

if [ "$SHORT" != "0" ]; then
    exit 1
fi
if [ "$UNKNOWN" != "0" ]; then
    # ⚠️ **退出码 2**：不是失败、也不是成功。调用方必须区别对待（见文件头那张表）。
    exit 2
fi
exit 0

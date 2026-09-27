#!/usr/bin/env bash
#
# 清理构建产物，释放 D 盘空间。
#
# 用法：
#   scripts/clean-build.sh          # 清理所有模块的 build/ 目录
#   scripts/clean-build.sh --dry-run # 只列出要删的文件，不删
#
set -euo pipefail

DRY_RUN=0
for arg in "$@"; do
    case "$arg" in
        --dry-run) DRY_RUN=1 ;;
        *) echo "未知参数：$arg" >&2; exit 2 ;;
    esac
done

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"

# 清理所有模块的 build/ 目录
for mod in daemon client term app; do
    BUILD_DIR="$REPO_ROOT/$mod/build"
    if [ -d "$BUILD_DIR" ]; then
        size="$(du -sh "$BUILD_DIR" 2>/dev/null | awk '{print $1}')"
        if [ "$DRY_RUN" = 1 ]; then
            echo "[DRY-RUN] 将删除 $mod/build ($size)"
        else
            echo "删除 $mod/build ($size)..."
            rm -rf "$BUILD_DIR"
        fi
    fi
done

# 清理 build/release 和 build/release-jpackage
for rel in build/release build/release-jpackage; do
    REL_DIR="$REPO_ROOT/$rel"
    if [ -d "$REL_DIR" ]; then
        size="$(du -sh "$REL_DIR" 2>/dev/null | awk '{print $1}')"
        if [ "$DRY_RUN" = 1 ]; then
            echo "[DRY-RUN] 将删除 $rel ($size)"
        else
            echo "删除 $rel ($size)..."
            rm -rf "$REL_DIR"
        fi
    fi
done

# 清理 Gradle 临时文件
GRADLE_TMP="$REPO_ROOT/.gradle"
if [ -d "$GRADLE_TMP" ]; then
    size="$(du -sh "$GRADLE_TMP" 2>/dev/null | awk '{print $1}')"
    if [ "$DRY_RUN" = 1 ]; then
        echo "[DRY-RUN] 将删除 .gradle ($size)"
    else
        echo "删除 .gradle ($size)..."
        rm -rf "$GRADLE_TMP"
    fi
fi

# 清理 .kotlin
KOTLIN="$REPO_ROOT/.kotlin"
if [ -d "$KOTLIN" ]; then
    size="$(du -sh "$KOTLIN" 2>/dev/null | awk '{print $1}')"
    if [ "$DRY_RUN" = 1 ]; then
        echo "[DRY-RUN] 将删除 .kotlin ($size)"
    else
        echo "删除 .kotlin ($size)..."
        rm -rf "$KOTLIN"
    fi
fi

echo "完成。"
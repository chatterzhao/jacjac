#!/usr/bin/env bash
# ⚠️⚠️ **让 jpackage 出来的 `.app` 变成【自包含】的** ✗✓（2026-10-02 建 ✓✓）。
#
# ## 为什么必须在【源头】修 ✗（用户一句话点破的 ✓）
#
# 2026-10-02 我先把这几件事修在了**产物**上（改 `build/release/AirControl.app` ✓）——
# 而用户问了一句：
# > 「**你修复不是改源码？那下次开发后打包又不正常？**」
# **完全正确** ✗✓。改产物只能顶一次 ✓；**重新 jpackage 一次就全部回退** ✗。
#
# ⇒ 那几件事**本来就不该是"打包末尾补一下"** ✓ —— 它们是**这个 .app 本身的缺陷** ✓：
#
# ```
# ① LSMinimumSystemVersion 默认 10.11  ✗  —— 只出 arm64 时 Apple 要求 ≥ 12.0
# ② 运行时硬依赖 Homebrew 的 10 个库    ✗  —— 用户机器上没有 ⇒ 那部分功能直接废
#                                            （★ 站外 .dmg/.zip 的下载者同样中招 ✗）
# ③ JNA 默认把原生库解到临时文件        ✗  —— 沙箱里被 Gatekeeper 拦、反复弹框
# ```
#
# ## 它做什么 ✓（**不签名** ✗ —— 签名是打包流程各自的事 ✓）
#
# ```
# ① Info.plist：LSMinimumSystemVersion = 12.0
# ② 递归找 Homebrew 依赖闭包 → 拷进 Contents/runtime/.../lib → install_name_tool 改成 @loader_path/
# ③ cfg 加 jna.nounpack=true ＋ jna.boot.library.path=$APPDIR/../runtime/Contents/Home/lib
#    ★ 必须 `$APPDIR`（运行时展开 ✓）—— 写绝对路径的话，**包一被搬到别处就失效** ✗✓
# ```
#
# ## 用法 ✓
#
# ```bash
# bash scripts/bundle-jdk-deps.sh <路径/Some.app>
# ```
#
# ⚠️ **改完必须重签** ✗✓（它动了 plist、cfg、dylib ⇒ 原签名全废 ✓）。
#   `pack-daemon-jpackage.sh` 与 `fix-mas-app.sh` 都会在之后重签 ✓。
set -uo pipefail

APP="${1:-}"
[ -z "$APP" ] || [ ! -d "$APP" ] && { echo "用法：bash scripts/bundle-jdk-deps.sh <路径/Some.app>" >&2; exit 2; }

LIBDIR="$APP/Contents/runtime/Contents/Home/lib"
CFG="$(find "$APP/Contents/app" -maxdepth 1 -name "*.cfg" 2>/dev/null | head -1)"

echo "── ① Info.plist：最低系统版本 = 12.0 ✓ ─────────────"
CUR="$(plutil -extract LSMinimumSystemVersion raw "$APP/Contents/Info.plist" 2>/dev/null)"
ARCHS="$(lipo -archs "$APP/Contents/MacOS/"* 2>/dev/null | head -1)"
if [ "$ARCHS" = "arm64" ]; then
    # ⚠️ **只在 arm64-only 时才强制** ✗✓ —— 出了 x86_64 的话 Apple 不要求 12.0 ✓，
    #   硬抬会把本来能装老系统的用户挡在外面 ✗。
    plutil -replace LSMinimumSystemVersion -string "12.0" "$APP/Contents/Info.plist"
    echo "  ✓ ${CUR} → 12.0（架构是 arm64-only ✓）"
else
    echo "  ⏭  架构 ${ARCHS}（非 arm64-only）⇒ 不动它（现值 ${CUR}）✓"
fi

echo "── ② Homebrew 依赖闭包 → 打进包 ✓ ───────────────"
python3 - "$APP" <<'PY'
import subprocess, os, sys, shutil, pathlib
app = pathlib.Path(sys.argv[1])
libdir = app / "Contents/runtime/Contents/Home/lib"
if not libdir.is_dir():
    print("  ⏭  没有 runtime/.../lib（不是 jpackage 包？）—— 跳过"); sys.exit(0)
def hb(p):
    try: out = subprocess.run(["otool","-L",str(p)],capture_output=True,text=True).stdout
    except Exception: return []
    return [l.split("(")[0].strip() for l in out.splitlines()[1:]
            if l.strip().startswith("/opt/homebrew") or l.strip().startswith("/usr/local")]
seen, q = {}, []
for f in list(libdir.glob("*.dylib")) + list(libdir.glob("jspawnhelper")):
    for d in hb(f):
        if d not in seen: seen[d] = None; q.append(d)
while q:                      # ★ 递归：harfbuzz 自己还依赖 glib / graphite2 / pcre2…
    d = q.pop()
    if not os.path.exists(d): continue
    for s in hb(d):
        if s not in seen: seen[s] = None; q.append(s)
# ⚠️ JDK 的 libbrotlidec 用 @rpath/libbrotlicommon.1.dylib，而不是绝对 Homebrew 路径；
# 上面的闭包只扫 /opt/homebrew 绝对引用 ⇒ 会漏掉它 ⇒ libfontmanager 加载失败 ⇒
# 沙箱里“启动成功但采不到画面”（2026-10-23 真机）。
# 这里把这类 @rpath 的常见依赖显式补进来。
for extra in ("/opt/homebrew/lib/libbrotlicommon.1.dylib",):
    if os.path.exists(extra) and not (libdir / os.path.basename(extra)).exists():
        seen[extra] = None
        print(f"  + 补 @rpath 依赖：{os.path.basename(extra)}")
for d in sorted(seen):
    if os.path.exists(d):
        dst = libdir / os.path.basename(d); shutil.copy2(d, dst); os.chmod(dst, 0o755)
print(f"  拷入 {len(seen)} 个库")
n = 0
for f in sorted(libdir.glob("*.dylib")):
    for ref in hb(f):
        if subprocess.run(["install_name_tool","-change",ref,"@loader_path/"+os.path.basename(ref),str(f)],
                          capture_output=True).returncode == 0: n += 1
    if f.name in {os.path.basename(x) for x in seen}:
        subprocess.run(["install_name_tool","-id","@loader_path/"+f.name,str(f)],capture_output=True)
print(f"  改写 {n} 处引用 → @loader_path/")
PY
LEFT="$(find "$APP/Contents" -type f \( -name "*.dylib" -o -perm -u+x \) 2>/dev/null \
        | while read -r f; do otool -L "$f" 2>/dev/null | grep -oE "/(opt/homebrew|usr/local)/[^ ]*"; done | sort -u)"
if [ -n "$LEFT" ]; then echo "  ❌ 还有残留 ✗：" >&2; echo "$LEFT" | sed 's/^/     /' >&2; exit 1
else echo "  ✓ 全树已无 Homebrew 引用"; fi

echo "── ③ JNA 不解包 ✓ ──────────────────────────────"
# ⚠️⚠️ **`$JAR` 必须算成绝对路径再 `cd`** ✗✓（2026-10-02 自己踩到 ✓✓）：
#   第一版写的是 `(cd "$T" && unzip … "$JAR")` ✓ —— 而 `$JAR` 是 `find` 出来的
#   **相对路径** ✓ ⇒ `cd` 之后**解析不到** ✗ ⇒ unzip 静默失败 ✓
#   ⇒ 报「jar 里没找到 aarch64 的 libjnidispatch」✓ → 而**真凶是路径** ✗✓。
#   ⚠️ 本仓 `AGENTS.md` 里**早就记着同一条** ✗✓
#     （「`zip` 写回用相对路径 ⇒ `cd` 之后 `Could not create output file`」✓）——
#     **换个工具、换个脚本，同一个坑照样踩** ✓✓。
JAR="$(find "$APP/Contents/app" -maxdepth 1 -name "jna-*.jar" 2>/dev/null | grep -v platform | head -1)"
[ -n "$JAR" ] && JAR="$(cd "$(dirname "$JAR")" && pwd)/$(basename "$JAR")"   # ★ 绝对化
CFG="$(find "$APP/Contents/app" -maxdepth 1 -name "*.cfg" 2>/dev/null | head -1)"
[ -n "$CFG" ] && CFG="$(cd "$(dirname "$CFG")" && pwd)/$(basename "$CFG")"   # ★ 绝对化
if [ -n "$JAR" ] && [ -f "$JAR" ] && [ -n "$CFG" ]; then
    T="$(mktemp -d)"; (cd "$T" && unzip -o -q "$JAR" "com/sun/jna/darwin-aarch64/libjnidispatch.jnilib" 2>/dev/null)
    SRC="$T/com/sun/jna/darwin-aarch64/libjnidispatch.jnilib"
    if [ -f "$SRC" ]; then
        cp "$SRC" "$LIBDIR/libjnidispatch.dylib"; chmod 755 "$LIBDIR/libjnidispatch.dylib"
        # ⚠️⚠️ **无条件重写**，不能"已有就跳过" ✗✓（2026-10-02 栽过一次 ✓）：
        #   源 .app 里可能已经带着**上一版写的绝对路径** ✓ ⇒ "有就跳过"会把它留下 ✗
        #   ⇒ 包一被搬到别处（冒烟测试解到 /tmp ✓）就失效 ✓✓。
        #   **"幂等"要的是收敛到正确值** ✓，不是"看见就绕开" ✗。
        python3 - "$CFG" <<'PY'
import sys, pathlib
cfg = pathlib.Path(sys.argv[1]); out, added = [], False
for l in cfg.read_text().splitlines():
    if l.startswith("java-options=") and ("jna.nounpack" in l or "jna.boot.library.path" in l):
        continue                                    # 删掉旧的（可能是绝对路径）
    out.append(l)
    if l.strip() == "[JavaOptions]":
        out.append("java-options=-Djna.nounpack=true")
        out.append("java-options=-Djna.boot.library.path=$APPDIR/../runtime/Contents/Home/lib")
        added = True
if not added:
    out += ["[JavaOptions]", "java-options=-Djna.nounpack=true",
            "java-options=-Djna.boot.library.path=$APPDIR/../runtime/Contents/Home/lib"]
cfg.write_text("\n".join(out) + "\n")
PY
        echo "  ✓ libjnidispatch 已打进包 ＋ cfg 用 \$APPDIR 指向它"
    else echo "  ⚠️ jar 里没找到 aarch64 的 libjnidispatch"; fi
    rm -rf "$T"
else echo "  ⏭  没有 jna jar 或 cfg —— 跳过"; fi

echo
echo "✅ 自包含化完成 ✓ —— ⚠️ **接下来必须重签**（plist/cfg/dylib 都动过 ⇒ 原签名已废 ✓）"

#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/fixtures/daemon/bin" "$TMP/fixtures/daemon/lib" "$TMP/tools"
printf '#!/usr/bin/env bash\nexit 0\n' > "$TMP/fixtures/daemon/bin/daemon"
chmod +x "$TMP/fixtures/daemon/bin/daemon"
printf 'test\n' > "$TMP/fixtures/daemon/lib/test.jar"
python3 - "$TMP" <<'PY'
import pathlib, sys, zipfile
root = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(root / 'artifact.zip', 'w') as z:
    for p in sorted((root / 'fixtures').rglob('*')):
        if p.is_file():
            z.write(p, p.relative_to(root / 'fixtures'))
PY

cat > "$TMP/tools/uname" <<'EOF'
#!/usr/bin/env bash
case "$1" in
    -s) echo Linux ;;
    -m) echo x86_64 ;;
    *) /usr/bin/uname "$@" ;;
esac
EOF
cat > "$TMP/tools/java" <<'EOF'
#!/usr/bin/env bash
echo 'openjdk version "17.0.1"' >&2
EOF
cat > "$TMP/tools/tmux" <<'EOF'
#!/usr/bin/env bash
echo 'tmux 3.5'
EOF
cat > "$TMP/tools/curl" <<'EOF'
#!/usr/bin/env bash
set -eu
out=""
url=""
while [ "$#" -gt 0 ]; do
    case "$1" in
        -o) out="$2"; shift 2 ;;
        http*) url="$1"; shift ;;
        *) shift ;;
    esac
done
case "$url" in
    */SHA-256SUMS)
        [ "${INSTALL_TEST_CHECKSUM_MODE:-valid}" != missing ] || exit 22
        cp "$INSTALL_TEST_FIXTURE/SHA-256SUMS" "$out"
        ;;
    */aircontrol-daemon-linux-x64-9.8.7.zip)
        cp "$INSTALL_TEST_FIXTURE/artifact.zip" "$out"
        ;;
    *) exit 22 ;;
esac
EOF
chmod +x "$TMP/tools/"*

export INSTALL_TEST_FIXTURE="$TMP"
export PATH="$TMP/tools:$PATH"
export AIRCONTROL_VERSION=9.8.7
export AIRCONTROL_PREFIX="$TMP/prefix"
export AIRCONTROL_PORT=18080
export AIRCONTROL_SESSION=install-integrity-test

fail=0
run_case() {
    local name="$1" mode="$2" expected="$3" checksum="$4"
    rm -rf "$AIRCONTROL_PREFIX"
    mkdir -p "$AIRCONTROL_PREFIX/bin" "$AIRCONTROL_PREFIX/lib"
    printf 'old\n' > "$AIRCONTROL_PREFIX/bin/daemon"
    printf 'old\n' > "$AIRCONTROL_PREFIX/lib/old.jar"
    printf '%s\n' "$checksum" > "$INSTALL_TEST_FIXTURE/SHA-256SUMS"
    export INSTALL_TEST_CHECKSUM_MODE="$mode"
    local rc=0
    bash dist/public-repo/install.sh > "$TMP/$name.log" 2>&1 || rc=$?
    if [ "$expected" = success ]; then
        [ "$rc" -eq 0 ] && [ -x "$AIRCONTROL_PREFIX/bin/daemon" ] && \
            [ -f "$AIRCONTROL_PREFIX/lib/test.jar" ] || {
            echo "  ❌ ${name}：完整校验后应安装成功（rc=${rc}）"
            cat "$TMP/$name.log"
            fail=1
            return
        }
    else
        [ "$rc" -ne 0 ] && [ "$(cat "$AIRCONTROL_PREFIX/bin/daemon")" = old ] && \
            [ "$(cat "$AIRCONTROL_PREFIX/lib/old.jar")" = old ] && \
            [ ! -e "$AIRCONTROL_PREFIX/lib/test.jar" ] || {
            echo "  ❌ ${name}：校验不可用时应中止且保留旧安装（rc=${rc}）"
            cat "$TMP/$name.log"
            fail=1
            return
        }
    fi
    echo "  ✅ $name"
}

hash="$(python3 -c 'import hashlib,sys; print(hashlib.sha256(open(sys.argv[1],"rb").read()).hexdigest())' "$TMP/artifact.zip")"
entry="$hash  aircontrol-daemon-linux-x64-9.8.7.zip"
run_case valid-checksum valid success "$entry"
run_case relative-path-checksum valid success "$hash  ./aircontrol-daemon-linux-x64-9.8.7.zip"
upper_hash="$(printf '%s' "$hash" | tr '[:lower:]' '[:upper:]')"
run_case uppercase-checksum valid success "$upper_hash  aircontrol-daemon-linux-x64-9.8.7.zip"
# 同一产物重复列出**相同哈希**是合法的（发布侧可能同时写裸名与 ./ 前缀），不能误杀；
# 只有哈希冲突才拒绝。这两条对应 install.sh 修复后的判据。
run_case duplicate-same-checksum valid success "$entry
$hash  ./aircontrol-daemon-linux-x64-9.8.7.zip"
run_case duplicate-conflicting-checksum valid failure "$entry
0000000000000000000000000000000000000000000000000000000000000000  aircontrol-daemon-linux-x64-9.8.7.zip"
run_case checksum-mismatch valid failure "0000000000000000000000000000000000000000000000000000000000000000  aircontrol-daemon-linux-x64-9.8.7.zip"
run_case checksum-download-failed missing failure "$entry"
run_case artifact-not-listed valid failure "$hash  another-artifact.zip"
run_case malformed-checksum valid failure 'not-a-sha256  aircontrol-daemon-linux-x64-9.8.7.zip'

if [ "$fail" -eq 0 ]; then
    echo '安装完整性判据自测通过：校验成功才安装，失败保留旧版本。'
fi
exit "$fail"

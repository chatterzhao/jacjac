#!/usr/bin/env bash
#
# 检查"平台回调 → Kuikly"这条纪律：桥里**不许**存 Kuikly 回调再在 deliver 里调它。
#
# 为什么要有这个检查：这条坑踩过三次（选图、扫码、深链），每次都是应用直接崩，
# 而崩的写法看起来完全无害。规矩见 docs/kuikly-thread-discipline.md。
#
# 判据：`deliver` 函数体里出现「调用一个存下来的回调」＝反模式。
# 正确的形状是「只把结果放进槽」，由 Kuikly 侧自己轮询取。
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

fail=0
checked=0

for f in $(grep -rl "object .*Bridge" app/shared/src/commonMain/kotlin 2>/dev/null); do
    grep -q "fun deliver" "$f" || continue
    checked=$((checked + 1))
    rel="${f#./}"

    # 特征 ①：桥里存了一个**函数型字段**（`launcher` 例外 —— 它是从 Kuikly 侧
    # 调用来"发起"平台动作的，方向相反，不是反模式）。
    stored="$(grep -nE '^ *(private )?var [A-Za-z_]+ *: *\(\(.*\) *-> *Unit\)?\??' "$f" \
        | grep -v 'var launcher' || true)"
    if [ -n "$stored" ]; then
        echo "❌ $rel 存了一个 Kuikly 回调字段：" >&2
        printf '%s\n' "$stored" | sed 's/^/     /' >&2
        echo "   → 平台侧只该把结果**放进槽**，不该持有回调。见 docs/kuikly-thread-discipline.md" >&2
        fail=1
    fi

    # 特征 ②：`deliver` 里调用了存下来的回调 —— 形式可能是 `cb(x)`、
    # 也可能是 `cb?.invoke(x)` / `cb.invoke(x)`（我第一版只查了前者，漏了后者）。
    body="$(awk '/fun deliver/{f=1} f{print} f&&/^    }$/{exit}' "$f")"
    if printf '%s' "$body" \
        | grep -qE '\b(callback|pending|onResult|listener|cb)\b *(\?|!)?\.?(invoke)? *\('; then
        echo "❌ $rel 的 deliver 里调用了存下来的回调：" >&2
        printf '%s\n' "$body" | grep -nE '\b(callback|pending|onResult|listener|cb)\b *(\?|!)?\.?(invoke)? *\(' | sed 's/^/     /' >&2
        echo "   → 那会从平台回调那条栈上进入 Kuikly（主线程），必崩。见 docs/kuikly-thread-discipline.md" >&2
        fail=1
    fi
done

# 已知例外：DeepLink 走的是后台线程投递 + 冷启动排队，形状像但不是反模式，
# 所以上面扫的是 `object *Bridge`（DeepLink 不是 *Bridge）。
if [ "$checked" -eq 0 ]; then
    echo "⚠️  一个桥都没扫到 —— 检查本身可能失效了（路径变了？）" >&2
    exit 2
fi

if [ "$fail" -eq 0 ]; then
    echo "✅ 桥的线程纪律检查通过（扫了 $checked 个桥）"
fi
exit "$fail"

package dev.aircontrol.app.util

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 一次性剥离转义（`/ws` 终端面板的快照用 ✓）。
 *
 * ## 为什么要补这个文件
 *
 * 这段代码**一直在仓库里、一直没测试** ✗ —— 而 2026-09-30 把转义"字母表"收成一份时，
 * 发现它**漏了 `* + #` 三个设计符** ✗✓：`CHARSET` 原来只认 `ESC (` 和 `ESC )` ✓。
 * 也就是说 **`ESC # 8`（屏幕对齐测试 ✓）这类序列会被漏成正文** ✓ ——
 * 和 iOS 那边那个"孤零零的 `B`"（`ESC ( B` ✓）是**同一个病** ✓。
 *
 * ⇒ 一个没有测试的共享函数，会**悄悄漂移** ✓。这个文件就是它的判据 ✓。
 */
class AnsiTest {

    @Test
    fun 吃掉CSI颜色序列() {
        assertEquals("绿红", stripAnsi("\u001B[1;32m绿\u001B[0m\u001B[1;31m红\u001B[0m"))
    }

    @Test
    fun 吃掉OSC标题序列() {
        assertEquals("正文", stripAnsi("\u001B]0;标题\u0007正文"))
        // ST（ESC \）结尾的那种也要吃掉 ✓
        assertEquals("正文", stripAnsi("\u001B]0;标题\u001B\\正文"))
    }

    /**
     * ⚠️⚠️ **三字节设计符一个都不能漏** ✗✓ —— 这就是 2026-09-30 修掉的那个 bug ✓。
     *
     * `ESC ( B`（选 ASCII 字符集）漏掉的话，屏幕上会多一个**孤零零的 `B`** ✓
     *（iOS 那边实测撞到过 ✓）。
     */
    @Test
    fun 三字节设计符全都要吃掉() {
        for (intro in listOf('(', ')', '*', '+', '#')) {
            assertEquals("", stripAnsi("\u001B${intro}B"),
                "ESC $intro B 应当整个被吃掉（少一个引导字符就会漏出 B ✓）")
            assertEquals("正文", stripAnsi("\u001B${intro}B正文"))
        }
        // 字母表本身也要对得上 ✓（两边共用这一份 ✓，改一处两端一起变 ✓）
        assertEquals("()*+#", ESC_DESIGNATOR_INTROS)
    }

    @Test
    fun 回车与不可见控制字符一并去掉() {
        assertEquals("一二", stripAnsi("一\r二"))
        assertEquals("提示：", stripAnsi("\u0007提示："))
        assertEquals("结尾", stripAnsi("结尾\u007F"))
    }

    @Test
    fun 普通文本原样保留() {
        val s = "zaoyu@Mac AirControl-dev % echo \"你好\""
        assertEquals(s, stripAnsi(s))
    }

    /** ⚠️ 说明**分工**：流式的字节不能用它 ✗（跨帧劈开的序列会被漏掉 ✓）—— 那是 `TerminalBuffer` 的活 ✓。 */
    @Test
    fun 它不适合流式输入_跨帧劈开就漏() {
        assertEquals("A[1", stripAnsi("A\u001B[1"), "整串里 ESC[1 没有终结符 ⇒ 剥不掉 ⇒ 这正是不该用在流上的原因")
    }
}

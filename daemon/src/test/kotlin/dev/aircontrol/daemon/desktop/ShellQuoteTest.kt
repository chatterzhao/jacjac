package dev.aircontrol.daemon.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ⚠️⚠️ **`shellQuoteForTest` 的用例** ✗✓（2026-10-01 加 ✓）。
 *
 * ## 为什么它非有不可 ✗
 *
 * 这个函数拼出来的那串字，会被丢给 **`osascript` 去执行** ✓ ——
 * 而它包的东西里，**会话名是【用户起的** ✗**】** ✓。
 *
 * 也就是说 ✓：**这不是"格式化一下"** ✗，**这是"把不可信的字放进一条会执行的命令里"** ✗✓。
 * 拼错一个字符 = **命令注入** ✓，而这条路上**没有第二道防线** ✓。
 *
 * ## 规矩只有一条 ✓
 *
 * > **单引号里，除了单引号本身，什么都不特殊 ✓。**
 *
 * 所以只要把 `'` 换成 `'\''`（**闭合 ✓ · 放一个转义的 ✓ · 重新打开 ✓**），
 * 里面**别的一律原样** ✓ —— `$` / 反引号 / `;` / 换行 **全都变成普通字符** ✓✓。
 *
 * ⇒ 下面这几条**各自钉死一个"如果写错了会中招"的例子** ✓，
 * 而不是只钉"看起来对不对" ✗（那是本仓吃过的亏 ✓）。
 */
class ShellQuoteTest {

    @Test
    fun `普通字原样包起来`() {
        assertEquals("'work-1'", shellQuoteForTest("work-1"))
    }

    @Test
    fun `空串也能安全地包起来`() {
        // 空串是合法的 ✓（比如某个变量没取到 ✓）—— 包成 `''` 就还是"一个空参数" ✓，
        // 而不是"参数没了" ✗（那会让后面的参数**往前挪一位** ✗✓）。
        assertEquals("''", shellQuoteForTest(""))
    }

    @Test
    fun `里面的单引号被闭合再打开`() {
        // `it's` ⇒ `'it'\''s'`
        assertEquals("'it'\\''s'", shellQuoteForTest("it's"))
    }

    @Test
    fun `命令替换被关在单引号里`() {
        // ⚠️ **这条就是注入** ✗✓：不包起来的话，`$(…)` 会被真的执行 ✓。
        val evil = "\$(rm -rf ~)"
        val quoted = shellQuoteForTest(evil)
        assertEquals("'\$(rm -rf ~)'", quoted)
        // 里面那个 `$` **必须原样** ✓ —— 一旦被"转义"成 `\$` ✓，
        // 在单引号里反而变成**字面的反斜杠 + $** ✗✓（那是另一个 bug ✓）。
        assertTrue(quoted.contains("\$"), "美元号必须原样留在单引号里 ✓")
        assertTrue(!quoted.contains("\\\$"), "不该出现反斜杠加美元号 —— 单引号里它不特殊 ✓")
    }

    @Test
    fun `反引号也出不去`() {
        assertEquals("'`whoami`'", shellQuoteForTest("`whoami`"))
    }

    @Test
    fun `分号也出不去`() {
        assertEquals("'; rm -rf /'", shellQuoteForTest("; rm -rf /"))
    }

    @Test
    fun `换行也出不去`() {
        // 换行在单引号里就是普通字符 ✓ —— 它**不会**把命令断成两条 ✓。
        assertEquals("'a\nb'", shellQuoteForTest("a\nb"))
    }

    @Test
    fun `全是单引号也不会漏出去`() {
        // 最坏情况 ✓：每一个字符都是引号 ✓。
        // 每个 `'` 都变成 `'\''` ⇒ 中间那四段 `\'` 都是"反斜杠 + 引号" ✓，
        // 而它们**都在单引号里面** ✓ ⇒ 一个都没漏 ✓。
        val all = "'''"
        val quoted = shellQuoteForTest(all)
        assertEquals("''\\'''\\'''\\'''", quoted)
        // 判据：**去掉成对的单引号之后，不该剩任何"裸露的" $ 或反引号** ✓ ——
        // 这条用例里本来就没有 ✓，所以直接钉住上面那个精确值 ✓。
    }

    @Test
    fun `中文和空格原样通过`() {
        // 会话名可能是中文 ✓（用户真的会这么起 ✓）—— 单引号里它照样是普通字符 ✓。
        assertEquals("'我的 会话'", shellQuoteForTest("我的 会话"))
    }
}

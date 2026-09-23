package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * `@` 文件补全的字符串边界。
 *
 * 这些用例守的是"补全出来的路径对不对" —— 错了在手机上只是"AI 说找不到文件" ✗，
 * 靠手点很难覆盖（`@` 在中间、后面带空格、多个 `@`、路径本身带空格）。
 */
class FileMentionTest {

    // ── 什么时候该弹候选 ────────────────────────────────────────────────────

    @Test
    fun `普通情况下取到 at 后面的查询`() {
        assertEquals("Code", FileMention.atQuery("看看 @Code"))
        assertEquals("Code", FileMention.atQuery("@Code"))
        assertEquals("a/b", FileMention.atQuery("改一下 @a/b"))
    }

    /** 刚打下 `@`：查询是空串（**不是 null**）—— 界面据此知道"用户正在补全"。 */
    @Test
    fun `刚打下 at 时查询是空串`() {
        assertEquals("", FileMention.atQuery("看看 @"))
        assertEquals("", FileMention.atQuery("@"))
    }

    @Test
    fun `没有 at 就不补全`() {
        assertNull(FileMention.atQuery("看看 Code"))
        assertNull(FileMention.atQuery(""))
    }

    /**
     * `@` 后面已经有空格 = 那个 `@` 已经写完了，不该再弹候选。
     * （不判这条的话，用户打完 `@a.kt 然后` 时候选还挂在那儿挡住输入框 ✗）
     */
    @Test
    fun `at 后面有空格就不再补全`() {
        assertNull(FileMention.atQuery("@Code 然后呢"))
        assertNull(FileMention.atQuery("@a/b c"))
    }

    /**
     * `@` 前面紧挨着字母/数字 → 那是邮箱（`a@b.com`），不是补全。
     * 不判这条的话，用户打邮箱时会莫名弹出一堆文件名 ✗。
     */
    @Test
    fun `紧跟在字母数字后面的 at 不算补全`() {
        assertNull(FileMention.atQuery("user@example"))
        assertNull(FileMention.atQuery("a1@x"))
    }

    /** 用户可能先写了别的，又回头补一个 —— 认**最后**那个。 */
    @Test
    fun `多个 at 时认最后一个`() {
        assertEquals("New", FileMention.atQuery("@Old 然后 @New"))
    }

    // ── 选中之后怎么替换 ────────────────────────────────────────────────────

    /**
     * ⚠️ **`@` 必须留着** —— 它是 AI CLI 的「引用这个文件」语法。
     * 第一版我把 `@` 吃掉了（`@Code` → `daemon/Main.kt`），那样 AI 只会把它当成
     * 一句普通的话：文件不会被读进去，而用户以为自己指了那个文件 ✗（界面上完全看不出来）。
     */
    @Test
    fun `选中候选会换成 at 加路径`() {
        assertEquals(
            "看看 @daemon/src/Main.kt",
            FileMention.replaceAtQuery("看看 @Code", "daemon/src/Main.kt"),
        )
        assertEquals("@daemon/src/Main.kt", FileMention.replaceAtQuery("@Code", "daemon/src/Main.kt"))
    }

    /** 只换**最后**那一段，前面用户写的字一个都不能动。 */
    @Test
    fun `替换只动最后那段`() {
        assertEquals(
            "@Old 然后 @daemon/Main.kt",
            FileMention.replaceAtQuery("@Old 然后 @New", "daemon/Main.kt"),
        )
    }

    /**
     * 路径含空格：**原样插入、不发明转义**（CLI 各自怎么转义没实测过）。
     * 这条用例把当前行为钉住 —— 哪天实测清楚了，改这里、改文档，一起改。
     */
    @Test
    fun `路径里有空格时原样插入`() {
        assertEquals(
            "看看 @My Documents/a.kt",
            FileMention.replaceAtQuery("看看 @My", "My Documents/a.kt"),
        )
    }

    /** 找不到 `@xx`（调用方晚了一拍）→ **原样返回**，绝不把用户写的字吃掉。 */
    @Test
    fun `没有 at 时替换原样返回`() {
        assertEquals("看看 Code", FileMention.replaceAtQuery("看看 Code", "a.kt"))
        assertEquals("@Code 然后", FileMention.replaceAtQuery("@Code 然后", "a.kt"))
    }
}

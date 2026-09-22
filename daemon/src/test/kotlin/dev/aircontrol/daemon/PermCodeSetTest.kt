package dev.aircontrol.daemon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 用**指定的**永久码，以及"换进程之后还认得它"这条性质。
 *
 * 为什么要专门测后者：用户的需求是"装新版本后永久码还能用"。
 * 而新版本 = **新进程读同一份文件** —— 所以这条性质可以在这里**确定性地**测，
 * 不必每次都真去装一遍新版本。
 */
class PermCodeSetTest {

    private fun dir() = java.nio.file.Files.createTempDirectory("perm-set").toFile().apply { deleteOnExit() }

    @Test
    fun `设成指定的码之后，校验认得它`() {
        val p = PermCode(dir().toPath())
        p.set("aB3xY9")
        assertTrue(p.verify("aB3xY9"), "刚设的码就该认得")
        assertFalse(p.verify("aB3xY8"), "差一位不能认")
        assertFalse(p.verify("aB3xY"), "长度不对不能认")
    }

    @Test
    fun `换一个进程读同一份文件，仍然认得那个码（这就是换版本后还能用的性质）`() {
        val d = dir().toPath()
        PermCode(d).set("aB3xY9")
        // 新实例 = 新进程读同一份文件；升级换的只是二进制，状态目录不变
        val reopened = PermCode(d)
        assertTrue(reopened.exists, "文件在，就该认为已设置")
        assertTrue(reopened.verify("aB3xY9"), "换进程之后必须仍然认这个码")
    }

    @Test
    fun `落盘的是哈希而不是明文`() {
        val d = dir().toPath()
        PermCode(d).set("aB3xY9")
        val raw = java.io.File(d.toFile(), "perm-code.tsv").readText()
        assertFalse(raw.contains("aB3xY9"), "明文不能落盘：$raw")
        assertEquals(43, raw.trim().length, "存的应当是 SHA-256 的 Base64URL：$raw")
    }

    @Test
    fun `长度或字符不合规要明确拒绝，而且不能改动已有的码`() {
        val p = PermCode(dir().toPath())
        p.set("aB3xY9")
        assertTrue(runCatching { p.set("abc") }.isFailure, "3 位必须被拒")
        assertTrue(runCatching { p.set("aB3xY!") }.isFailure, "字母表之外的字符必须被拒")
        // ⚠️ 断言的是"原来的码没被改动"，不是"没有码" ——
        // `PermCode` 的 init 是 load()，而 load() **没有就生成一个**：
        // 所以任何时刻它都是"有码"的。被拒时必须原样保留旧码。
        assertTrue(p.verify("aB3xY9"), "被拒之后原来的码必须还有效")
    }

    @Test
    fun `新实例启动时会自带一个永久码（load 的"没有就生成"）`() {
        // 这条是查代码时发现的事实，值得钉住：**用户不需要主动去开永久码**，
        // 它第一次启动就有，明文在那一刻打印一次；之后只能靠 --rotate 重获。
        val p = PermCode(dir().toPath())
        assertTrue(p.exists, "新实例应当自带一个永久码")
    }

    @Test
    fun `clear 之后不再认它`() {
        val d = dir().toPath()
        val p = PermCode(d)
        p.set("aB3xY9")
        p.clear()
        assertFalse(p.exists)
        assertFalse(PermCode(d).verify("aB3xY9"), "删掉之后新进程也不该认")
    }
}

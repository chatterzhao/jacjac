package dev.aircontrol.daemon

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 永久码的测试。
 *
 * 重点是**安全属性**，不是"函数返回值对不对"：
 * 明文不落盘、删除后旧的立刻失效、长度不对直接拒。
 */
class PermCodeTest {

    private val dirs = mutableListOf<Path>()

    private fun freshHome(): Path {
        val d = Files.createTempDirectory("aircontrol-perm")
        dirs.add(d)
        return d
    }

    @AfterTest
    fun cleanup() {
        dirs.forEach { runCatching { it.toFile().deleteRecursively() } }
    }

    @Test
    fun `首次启动生成 6 位数字`() {
        val p = PermCode(freshHome())
        assertTrue(p.display.length == 6, "应为 6 位，实际 '${p.display}'")
        assertTrue(p.display.all { it.isDigit() }, "应全是数字：'${p.display}'")
    }

    @Test
    fun `明文不落盘——文件里只有哈希`() {
        val home = freshHome()
        val p = PermCode(home)
        val stored = Files.readString(home.resolve("perm-code.tsv")).trim()
        assertFalse(
            stored.contains(p.display),
            "文件里出现了明文码！存的是：$stored",
        )
        // 6 位码的 SHA-256 经过 Base64 是 43 个字符
        assertTrue(stored.length in 40..50, "哈希长度异常：${stored.length}")
    }

    @Test
    fun `校验只认当前码——长度不对直接拒`() {
        val p = PermCode(freshHome())
        assertTrue(p.verify(p.display))
        assertFalse(p.verify(""))
        assertFalse(p.verify("12345"))       // 少一位
        assertFalse(p.verify("1234567"))     // 多一位
        assertFalse(p.verify("abcdef"))      // 非数字
    }

    @Test
    fun `删除后旧的立刻作废、新的能用`() {
        val p = PermCode(freshHome())
        val old = p.display
        val fresh = p.rotate()
        assertNotEquals(old, fresh, "换新应该得到不同的码")
        assertFalse(p.verify(old), "旧的必须立刻失效——这正是「用户删除」的语义")
        assertTrue(p.verify(fresh))
    }

    @Test
    fun `重启后旧的仍然有效，但明文不再显示`() {
        val home = freshHome()
        val first = PermCode(home)
        val code = first.display

        // 模拟重启：同一个 home 重新构造
        val second = PermCode(home)
        assertEquals("", second.display, "重启后拿不到明文（只存了哈希，这是对的）")
        assertTrue(second.verify(code), "重启不该让原本的永久码失效")
        assertTrue(second.exists)
    }

    @Test
    fun `文件权限是 0600`() {
        val home = freshHome()
        PermCode(home)
        val perms = runCatching {
            Files.getPosixFilePermissions(home.resolve("perm-code.tsv"))
        }.getOrNull() ?: return   // 非 POSIX 平台跳过
        assertTrue(
            perms.none { it.name in setOf("GROUP_READ", "OTHERS_READ", "GROUP_WRITE", "OTHERS_WRITE") },
            "只有本人可读写，实际：$perms",
        )
    }
}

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
    fun `首次启动生成 6 位、且落在字母表内`() {
        val p = PermCode(freshHome())
        assertTrue(p.display.length == 6, "应为 6 位，实际 '${p.display}'")
        assertTrue(
            p.display.all { it in PermCode.ALPHABET },
            "有字符不在字母表里：'${p.display}'",
        )
    }

    @Test
    fun `字母表够大——纯数字只有 100 万，这里要五个数量级以上`() {
        // 这条是**安全断言**，不是格式断言。
        // 第一版做成 6 位纯数字（10^6 = 100 万）——空间太小，
        // 局域网里几小时能枚举完。改字母表就是为了把这个数字做大。
        assertTrue(
            PermCode.SPACE > 10_000_000_000L,
            "空间只有 ${PermCode.SPACE}，太小了",
        )
        // 顺带钉住：字母表里不能有容易看错的字符——码是要肉眼抄的
        for (bad in listOf('0', 'O', 'o', '1', 'l', 'I')) {
            assertFalse(bad in PermCode.ALPHABET, "'$bad' 容易看错，不该在字母表里")
        }
    }

    @Test
    fun `字母表里不能有 URL 或 shell 里危险的字符`() {
        // 这条是**工程约束**，不是密码学约束。
        // 实测踩到：生成的第一个码是 `y#vj!!`，而 `#` 是 URL 片段分隔符、
        // `!` 在 shell 里是历史展开——这种码根本没法通过连接串传过去。
        for (bad in listOf('#', '!', '&', '?', '/', '\\', ' ', '\'', '"', '`', '$', ';', '|', '<', '>', '*', '(', ')', '[')) {
            assertFalse(bad in PermCode.ALPHABET, "'$bad' 在 URL/shell 里危险，不该在字母表里")
        }
    }

    @Test
    fun `大小写敏感——大小写算不同的码`() {
        val p = PermCode(freshHome())
        val lower = p.display.lowercase()
        if (lower != p.display) {
            assertFalse(p.verify(lower), "小写形式不该通过（码区分大小写）")
        }
    }

    @Test
    fun `多次生成不重复——随机源没被写死`() {
        val p = PermCode(freshHome())
        val seen = mutableSetOf(p.display)
        repeat(20) { seen.add(p.rotate()) }
        assertTrue(seen.size >= 19, "21 次里重复太多：${seen.size} 个不同值")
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
        assertFalse(p.verify("!!!!!!"))      // 全是不在字母表里的字符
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

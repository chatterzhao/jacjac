package dev.aircontrol.daemon.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [SessionOwners] 的判据 ✓（2026-10-03 加 ✓✓）。
 *
 * 为什么要有它 ✗：用户早就定了那条「**一个连接设备，可以创建无数终端会话**」✓，
 * 而这个文件负责记「**哪个会话是哪台设备建的**」✓ ——
 * 没有它，「连接设备」页就只能把所有会话平铺 ✓（界面现在那句实话：
 * 「终端是【整台服务器】的，**还没按设备分** ✗」✓）。
 */
class SessionOwnersTest {

    private fun tmp() = java.nio.file.Files.createTempDirectory("ac-owners")

    @Test
    fun `记一句、读回来——会话名和设备id都对得上`() {
        val home = tmp()
        try {
            SessionOwners.remember(home, "work-1", "dev-A")
            assertEquals(mapOf("work-1" to "dev-A"), SessionOwners.read(home))
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `一台设备可以建【无数】个会话——这正是用户定的那条`() {
        val home = tmp()
        try {
            repeat(5) { i -> SessionOwners.remember(home, "s-$i", "dev-A") }
            val m = SessionOwners.read(home)
            assertEquals(5, m.size, "五条都该记下：$m")
            assertTrue(m.values.all { it == "dev-A" }, "都算同一台设备：$m")
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `多台设备——各记各的，互不覆盖`() {
        val home = tmp()
        try {
            SessionOwners.remember(home, "a-1", "dev-A")
            SessionOwners.remember(home, "b-1", "dev-B")
            assertEquals(mapOf("a-1" to "dev-A", "b-1" to "dev-B"), SessionOwners.read(home))
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `同一个会话重复记——【覆盖】而不是追加`() {
        val home = tmp()
        try {
            SessionOwners.remember(home, "s", "dev-A")
            SessionOwners.remember(home, "s", "dev-B")
            assertEquals(mapOf("s" to "dev-B"), SessionOwners.read(home), "该覆盖 ✓")
            // ⚠️ 文件里也只该有【一行】✗ —— 追加的话会长出一堆重复 ✓
            val lines = SessionOwners.file(home).readLines().filter { it.isNotBlank() }
            assertEquals(1, lines.size, "文件里只该有一行：$lines")
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `forget 能忘掉一个，别的照旧`() {
        val home = tmp()
        try {
            SessionOwners.remember(home, "a", "dev-A")
            SessionOwners.remember(home, "b", "dev-B")
            SessionOwners.forget(home, "a")
            assertEquals(mapOf("b" to "dev-B"), SessionOwners.read(home))
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `设备id空着——记成"未知设备"，而不是丢掉这一条`() {
        val home = tmp()
        try {
            SessionOwners.remember(home, "s", "")
            assertEquals(mapOf("s" to SessionOwners.UNKNOWN), SessionOwners.read(home))
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `没有这个文件——读出来是【空表】，不是抛异常`() {
        val home = tmp()
        try {
            assertEquals(emptyMap(), SessionOwners.read(home))
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `坏行（没有制表符、空行）——跳过，不炸`() {
        val home = tmp()
        try {
            SessionOwners.file(home).writeText(
                "good\tdev-A\n" +
                    "没有制表符的一行\n" +
                    "\n" +
                    "\t只有id没有名字\n" +
                    "只有名字没有id\t\n",
                Charsets.UTF_8,
            )
            assertEquals(mapOf("good" to "dev-A"), SessionOwners.read(home), "只留合法那行 ✓")
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `会话名里带空格——照样认得（分隔符是制表符，不是空格）`() {
        val home = tmp()
        try {
            SessionOwners.remember(home, "my work 1", "dev A")
            assertEquals(mapOf("my work 1" to "dev A"), SessionOwners.read(home))
        } finally {
            home.toFile().deleteRecursively()
        }
    }
}

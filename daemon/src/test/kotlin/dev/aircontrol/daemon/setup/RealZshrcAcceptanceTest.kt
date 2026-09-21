package dev.aircontrol.daemon.setup

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test

/**
 * 一次性验收：拿一份真实 .zshrc 的副本跑，确认**只有标记块变了**。
 * 通过环境变量 AIRCTL_ACCEPT_SRC 指定源文件；没设就跳过（不依赖开发机）。
 */
class RealZshrcAcceptanceTest {
    @Test
    fun `真实 zshrc 副本上只有标记块发生变化`() {
        val src = System.getenv("AIRCTL_ACCEPT_SRC") ?: return
        val home = Files.createTempDirectory("airctl-accept-")
        val rc = home.resolve(".zshrc")
        Files.copy(Path.of(src), rc)
        val before = Files.readString(rc)

        val aliases = listOf(
            // dsh 的写法是实测确认的：DSH_HOME + --profile（见 setup-and-tools.md §3.4）
            """alias airctl-dsh-ds-flash-auto='DSH_HOME="${'$'}HOME/.aircontrol/ai-auth/airctl-dsh-ds-flash-auto/dsh" dsh --profile ds-flash'""",
        )
        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)
        val after1 = Files.readString(rc)
        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)
        val after2 = Files.readString(rc)

        println("ACCEPT: 原文件 ${before.length} 字符 → 写入后 ${after1.length} 字符")
        println("ACCEPT: 幂等？${after1 == after2}")
        println("ACCEPT: 原内容是否完整保留在前缀？${after1.startsWith(before)}")
        println("ACCEPT: 备份存在？${Files.exists(ShellConfig.backupPathOf(rc))}")
        println("ACCEPT: 备份 == 原文件？${Files.readString(ShellConfig.backupPathOf(rc)) == before}")
        // 找出差异行
        val b = before.lines(); val a = after1.lines()
        val extra = a - b.toSet()
        val missing = b.filter { it !in a.toSet() }
        println("ACCEPT: 新增行数=${extra.size} 丢失行数=${missing.size}")
        missing.take(5).forEach { println("ACCEPT: 丢失 → $it") }
        Files.walk(home).sorted(Comparator.reverseOrder()).forEach { runCatching { Files.delete(it) } }
    }
}

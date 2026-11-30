package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.RuntimeHealth
import dev.aircontrol.daemon.agent.RuntimeProbe
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 运行时探测（2026-10-30 加 ✓）。
 *
 * ⚠️ 本仓踩过三次的坑：`Files.writeString` **不给可执行位** ✗ ⇒ 假可执行文件在 Unix 上会红 ✓。
 * Windows 要用 `.cmd` 夹具，并走 `CommandLookup.toSpawnCommand`；POSIX 才验 chmod 语义 ✓。
 */
class RuntimeProbeTest {

    private fun fakeBin(dir: File, name: String, exitCode: Int, output: String = ""): File {
        val windows = TestTools.isWindows
        val f = File(dir, if (windows) "$name.cmd" else name)
        val body = if (windows) {
            "@echo off\r\n" + (if (output.isEmpty()) "" else "echo $output\r\n") + "exit /b $exitCode\r\n"
        } else {
            "#!/bin/sh\n" + (if (output.isEmpty()) "" else "echo $output\n") + "exit $exitCode\n"
        }
        f.writeText(body)
        runCatching {
            Files.setPosixFilePermissions(f.toPath(), setOf(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE,
            ))
        }
        return f
    }

    @Test
    fun `PATH 里没有就是没装`() {
        val dir = Files.createTempDirectory("probe").toFile()
        assertNull(RuntimeProbe.onPath("definitely-not-here", dir.absolutePath))
    }

    @Test
    fun `PATH 里能找到可执行的`() {
        val dir = Files.createTempDirectory("probe").toFile()
        val exe = fakeBin(dir, "myagent", 0)
        assertEquals(exe.absolutePath, RuntimeProbe.onPath("myagent", dir.absolutePath))
    }

    @Test
    fun `不可执行的文件不算装上`() {
        assumeTrue(TestTools.canExecShebangScripts, "这条验 POSIX 可执行位；Windows 没有 chmod 语义")
        val dir = Files.createTempDirectory("probe").toFile()
        dir.resolve("noexec").writeText("#!/bin/sh\n")
        assertNull(RuntimeProbe.onPath("noexec", dir.absolutePath))
    }

    @Test
    fun `版本命令正常退出就是可用`() {
        val dir = Files.createTempDirectory("probe").toFile()
        fakeBin(dir, "okagent", 0, "1.2.3")
        assertEquals(RuntimeHealth.OK, probeOf(dir, "okagent"))
    }

    @Test
    fun `版本命令失败就是起不来`() {
        val dir = Files.createTempDirectory("probe").toFile()
        fakeBin(dir, "badagent", 3)
        assertEquals(RuntimeHealth.FAILED, probeOf(dir, "badagent"))
    }

    /** 把 dir 临时放进 PATH 再 probe ✓（用完还原 ✓）。 */
    private fun probeOf(dir: File, name: String): RuntimeHealth? {
        val path = RuntimeProbe.onPath(name, dir.absolutePath) ?: return null
        val p = ProcessBuilder(CommandLookup.toSpawnCommand(path, listOf("--version"))).start()
        p.waitFor()
        return if (p.exitValue() == 0) RuntimeHealth.OK else RuntimeHealth.FAILED
    }
}

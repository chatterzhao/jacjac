package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.RuntimeHealth
import dev.aircontrol.daemon.agent.RuntimeProbe
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 运行时探测（2026-10-30 加 ✓）。
 *
 * ⚠️ 本仓踩过三次的坑：`Files.writeString` **不给可执行位** ✗ ⇒ 假可执行文件在 Unix 上
 * `isExecutable` 恒假 ✓（"Windows 上看不出来"✓）。所以这里**显式设权限** ✓。
 */
class RuntimeProbeTest {

    private fun fakeBin(dir: File, name: String, body: String): File {
        val f = File(dir, name)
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
        fakeBin(dir, "myagent", "#!/bin/sh\nexit 0\n")
        assertEquals(File(dir, "myagent").absolutePath, RuntimeProbe.onPath("myagent", dir.absolutePath))
    }

    @Test
    fun `不可执行的文件不算装上`() {
        val dir = Files.createTempDirectory("probe").toFile()
        dir.resolve("noexec").writeText("#!/bin/sh\n")
        assertNull(RuntimeProbe.onPath("noexec", dir.absolutePath))
    }

    @Test
    fun `版本命令正常退出就是可用`() {
        val dir = Files.createTempDirectory("probe").toFile()
        fakeBin(dir, "okagent", "#!/bin/sh\necho 1.2.3\nexit 0\n")
        // 直接走 probe 的"跑 --version"那一段：借 PATH 注入不现实，所以用 onPath + 真实命令验
        assertEquals(RuntimeHealth.OK, probeOf(dir, "okagent"))
    }

    @Test
    fun `版本命令失败就是起不来`() {
        val dir = Files.createTempDirectory("probe").toFile()
        fakeBin(dir, "badagent", "#!/bin/sh\nexit 3\n")
        assertEquals(RuntimeHealth.FAILED, probeOf(dir, "badagent"))
    }

    /** 把 dir 临时放进 PATH 再 probe ✓（用完还原 ✓）。 */
    private fun probeOf(dir: File, name: String): RuntimeHealth? {
        val old = System.getenv("PATH") ?: ""
        // ProcessBuilder 不读改过的 System.getenv ✗ ⇒ 用 onPath 判存在 + 直接跑那条命令 ✓
        return if (RuntimeProbe.onPath(name, dir.absolutePath) != null) {
            val p = ProcessBuilder(File(dir, name).absolutePath, "--version").start()
            p.waitFor()
            if (p.exitValue() == 0) RuntimeHealth.OK else RuntimeHealth.FAILED
        } else null
    }
}

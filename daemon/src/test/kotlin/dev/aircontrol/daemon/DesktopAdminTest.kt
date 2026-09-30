package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.AdminWindow
import dev.aircontrol.daemon.desktop.ConnectCardFile
import dev.aircontrol.daemon.desktop.DesktopAdmin
import dev.aircontrol.daemon.desktop.ServiceStatus
import dev.aircontrol.daemon.desktop.ServiceStatus.CloseAction
import dev.aircontrol.daemon.desktop.ServiceStatus.Launch
import dev.aircontrol.daemon.desktop.ServiceStatus.PidRecord
import java.io.File
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 桌面Server服务端窗口里**能确定性地测**的那些部分 ✓。
 *
 * 窗口本身（Swing）不在这里测 ✓ —— 那要靠真机截图 ✓（见 roadmap 那一轮的判据 ✓）；
 * 这里钉的是它**脚下**的东西：起服务的命令行 ✓、卡片渲染 ✓、"记住我的选择" ✓、判定映射 ✓。
 */
class DesktopAdminTest {

    /**
     * `Path.of("/h")` 的**字符串形态** ✓✓（2026-09-26 加 ✓）。
     *
     * ⚠️ **不能在断言里直接写 `"/h"`** ✗✓：`serviceCommand` 的 `home` 是 `java.nio.file.Path` ✓，
     * 而 `Path.toString()` 在 **Windows 上就是 `\h`** ✓（`Path` 会把分隔符按本机规矩规范化 ✓）。
     * 手写 `"/h"` 的断言于是只在 POSIX 上成立 ✗ —— 真机实测就是这么红的 ✓
     *（`expected: <[--home, /h]> but was: <[--home, \h]>` ✓）。
     * 让期望值**同样由 `Path` 生成** ✓，两边就永远一致 ✓，而且断言依然很硬 ✓。
     */
    private val H: String = Path.of("/h").toString()

    private fun tempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "ac-admin-test-${System.nanoTime()}").apply { mkdirs() }

    /** ★ 起服务用的命令行：**必须是当前这个 JVM** ✓ —— 换写死 `java` 会在某个安装形态下起来别的版本 ✗。 */
    @Test
    fun `起服务的命令行带着 home 和端口`() {
        val cmd = DesktopAdmin.serviceCommand(
            javaBin = "/opt/jdk/bin/java",
            classpath = "/a/daemon.jar:/b/lib.jar",
            home = Path.of("/tmp/ac-home"),
            port = 8099,
            session = "ac-admin",
            mac = true,
        )
        assertEquals("/opt/jdk/bin/java", cmd.first(), "第一段必须是传进来的 java 可执行文件 ✓")
        // ★ 服务必须**自己**带 UIElement（它不会从Server服务端窗口继承任何 JVM 参数 ✗）——
        // 否则它会自己激活成前台 App，把用户的按键抢走 ✗（表现成"按键没反应" ✗）。
        assertTrue(cmd.contains("-Dapple.awt.UIElement=true"), "macOS 上服务必须带这个标志 ✓：$cmd")
        assertTrue(cmd.contains("-cp") && cmd.contains("/a/daemon.jar:/b/lib.jar"), "classpath 要原样带上 ✓：$cmd")
        assertTrue(cmd.contains("dev.aircontrol.daemon.MainKt"), "入口类要写全 ✓：$cmd")
        assertEquals(listOf("--home", Path.of("/tmp/ac-home").toString()), cmd.drop(cmd.indexOf("--home")).take(2), "home 要传 ✓")
        assertEquals(listOf("--ws-port", "8099"), cmd.drop(cmd.indexOf("--ws-port")).take(2), "端口要传 ✓")
        assertTrue(cmd.contains("--session"), "会话名带了就传 ✓")
    }

    /**
     * ★ **从 .app 里起服务，必须用它自己的启动器** ✓（2026-09-24 实测踩到）：
     * jpackage 的运行时里**没有 `bin/java`** ✗（`Contents/runtime/Contents/Home/` 只有 lib 与 legal ✓），
     * 而 `java.home` 看起来完全正常 ✓ → "用当前 java 再起一个"在 .app 里必然失败 ✓，**而且是静默的** ✗
     *（用户双击 → 窗口出来 → 服务永远起不来 ✓，日志 0 字节 ✓）。
     */
    @Test
    fun `从 app 里起服务用启动器而不是 java`() {
        val cmd = DesktopAdmin.serviceCommand(
            javaBin = "/不存在的/runtime/bin/java",
            classpath = "cp",
            home = Path.of("/h"),
            port = 8080,
            session = null,
            mac = true,
            bundleLauncher = "/Applications/AirControl.app/Contents/MacOS/AirControl",
        )
        assertEquals("/Applications/AirControl.app/Contents/MacOS/AirControl", cmd.first(), "第一段要是启动器 ✓")
        assertTrue(cmd.contains("service"), "必须显式说明「这次跑服务」✓（否则起来的是Server服务端窗口 ✗，会开无穷多窗口 ✗）：$cmd")
        assertFalse(cmd.contains("-cp"), "走启动器时不该再拼 -cp（那是 java 的用法 ✗）：$cmd")
        assertFalse(cmd.contains("/不存在的/runtime/bin/java"), "绝不该用那个不存在的 java ✗：$cmd")
        assertEquals(listOf("--home", H), cmd.drop(cmd.indexOf("--home")).take(2))
    }

    /** 终端/installDist 那条路：还是 java 起，但同样带上 `service` ✓（两条路行为一致 ✓）。 */
    @Test
    fun `普通环境下仍然用 java 起，但也带 service`() {
        val cmd = DesktopAdmin.serviceCommand(
            "/j/bin/java", "cp", Path.of("/h"), port = 8080, session = null, mac = true, bundleLauncher = null,
        )
        assertEquals("/j/bin/java", cmd.first())
        assertTrue(cmd.contains("service"), "也要显式说明这次是服务 ✓：$cmd")
    }

    /**
     * **Windows 打包形态（jpackage app-image / msi）也要认得出来** ✓✓（2026-09-27 补，真机实测逼出来的 ✓）。
     *
     * 改前 `bundleLauncher()` 只认 `.app` ✗ ⇒ 打包好的 Windows 程序里返回 null ✗ ⇒
     * 退回 `JavaExecutable.path()` = `runtime\bin\java.exe` ✓ —— 而**那个文件不存在** ✗
     * （实测列过 `runtime\bin\`：只有 `server\` 与一堆 dll ✓，jpackage 的运行时故意不带头 ✓）
     * ⇒ `CreateProcess error=2, 系统找不到指定的文件` ✓ ⇒ 界面出来了、**服务永远起不来** ✗✓。
     *
     * 判据是 **`jpackage.app-path`** ✓ —— 那是 jpackage 的启动器**自己会设**的系统属性 ✓，
     * 指向 `…/AirControl/AirControl.exe` ✓（和 macOS 那条用 `ProcessHandle` 是同一个用意 ✓）。
     */
    @Test
    fun `从 Windows 打包的 exe 里起服务也用启动器（不是 runtime 里那个不存在的 java）`() {
        val exe = java.nio.file.Files.createTempFile("AirControl", ".exe")
        java.nio.file.Files.writeString(exe, "fake launcher")
        val cmd = DesktopAdmin.serviceCommand(
            javaBin = """C:\AirControl\runtime\bin\java.exe""",
            classpath = "cp",
            home = Path.of("/h"),
            port = 18080,
            session = null,
            mac = false,
            bundleLauncher = DesktopAdmin.bundleLauncher(exePath = "", appPath = exe.toAbsolutePath().toString()),
        )
        assertEquals(exe.toAbsolutePath().toString(), cmd.first(), "Windows 打包形态也要用启动器 ✓")
        assertTrue(cmd.contains("service"), "必须显式说明这次跑服务 ✓：$cmd")
        assertFalse(cmd.contains("-cp"), "走启动器时不该再拼 -cp ✗：$cmd")
        assertFalse(
            cmd.any { it.contains("runtime") && it.endsWith("java.exe") },
            "绝不该用 runtime 里那个不存在的 java ✗（真机 error=2 就是它 ✓）：$cmd",
        )
    }

    /** 没有打包痕迹（`jpackage.app-path` 没设 / 指向不存在的文件）⇒ 一律返回 null ✓，别猜 ✗。 */
    @Test
    fun `没有打包痕迹时不认启动器`() {
        assertEquals(null, DesktopAdmin.bundleLauncher(exePath = "", appPath = ""), "空属性 ⇒ null ✓")
        assertEquals(
            null,
            DesktopAdmin.bundleLauncher(exePath = "", appPath = """C:\不存在\AirControl.exe"""),
            "属性指向不存在的文件 ⇒ null ✓（别把一个跑不起来的路径当启动器 ✗）",
        )
        assertEquals(
            null,
            DesktopAdmin.bundleLauncher(exePath = "/usr/bin/java", appPath = ""),
            "普通 java 启动 ⇒ null ✓（走 javaBin 那条路 ✓）",
        )
    }

    @Test
    fun `端口和会话名没给就不传（别传空值 ✗）`() {
        val cmd = DesktopAdmin.serviceCommand("/j/bin/java", "cp", Path.of("/h"), port = null, session = null, mac = true)
        assertFalse(cmd.contains("--ws-port"), "没端口就别写这个旗标 ✗：$cmd")
        assertFalse(cmd.contains("--session"), "没会话名就别写 ✗：$cmd")
        // 非 macOS 就别带苹果专属参数 ✓（Windows 上带它没有意义 ✓）
        val win = DesktopAdmin.serviceCommand("/j/bin/java", "cp", Path.of("/h"), port = 1, session = null, mac = false)
        assertFalse(win.any { it.startsWith("-Dapple.awt") }, "非 macOS 不该带苹果参数 ✗：$win")
        // 断言**整条命令**而不是元素个数 ✓ —— 个数对了、顺序错了照样起不来 ✓
        assertEquals(
            listOf("/j/bin/java", "-Dapple.awt.UIElement=true", "-cp", "cp", "dev.aircontrol.daemon.MainKt", "service", "--home", H),
            cmd,
        )
    }

    @Test
    fun `连接卡渲染：码和每条地址都在，且是人能 cat 的`() {
        val text = ConnectCardFile.render(
            pin = "1234",
            addresses = listOf(
                ConnectCardFile.CardRow("局域网", "192.168.1.5", 8080, "同一个 Wi-Fi 时最快"),
                ConnectCardFile.CardRow("Tailscale", "100.64.0.1", 8080, "任何网络"),
            ),
            expiresAtMs = null,
        )
        assertTrue(text.contains("1234"), "连接码必须在 ✓")
        // ⚠️ 2026-09-25 改（用户要求③ ✓）：主机与端口**分开放** ✓ —— 所以断言从
        // "含 192.168.1.5:8080" 改成"主机和端口**各自都在**，且中间是制表符" ✓。
        assertTrue(text.contains("192.168.1.5\t8080"), "主机与端口要分列 ✓（能用 cat 直接抄 ✓）")
        assertTrue(text.contains("100.64.0.1\t8080"), "第二条也一样 ✓")
        assertTrue(text.contains("局域网") && text.contains("Tailscale"), "标签也要在（用户按它挑 ✓）")
        assertFalse(text.contains("有效期限至"), "没给有效期就不该编一个出来 ✗")
    }

    /** ★ 「记住我的选择」：存了要能读回来；**认不出来就当作没记住** ✓（重新问一次比乱猜好 ✓）。 */
    @Test
    fun `记住我的选择能往返，坏内容当没记住`() {
        val f = File(tempDir(), ServiceStatus.CLOSE_FILE_NAME)
        assertNull(ServiceStatus.readRememberedClose(f), "还没写过 → null（要问 ✓）")
        ServiceStatus.writeRememberedClose(f, CloseAction.QUIT_SERVICE)
        assertEquals(CloseAction.QUIT_SERVICE, ServiceStatus.readRememberedClose(f))
        ServiceStatus.writeRememberedClose(f, CloseAction.CLOSE_WINDOW_ONLY)
        assertEquals(CloseAction.CLOSE_WINDOW_ONLY, ServiceStatus.readRememberedClose(f), "后写的要盖掉先写的 ✓")
        f.writeText("随便什么东西")
        assertNull(ServiceStatus.readRememberedClose(f), "认不出来 → 当作没记住 ✓（问一次比乱猜好 ✓）")
    }

    @Test
    fun `日志尾巴只取最后几行；文件不在就是 null`() {
        val f = File(tempDir(), "service.log")
        assertNull(AdminWindow.tail(f, 5), "文件不在 → null ✓（窗口显示「还没有日志」✓，别假装有 ✗）")
        f.writeText((1..20).joinToString("\n") { "第 $it 行" })
        val tail = AdminWindow.tail(f, 3)!!
        assertTrue(tail.contains("第 20 行"), "要带上最后一行 ✓：$tail")
        assertFalse(tail.contains("第 17 行"), "只留最后 3 行 ✓：$tail")
    }

    /** Server服务端窗口的判定 = [ServiceStatus.decide] ✓（**只有一份判断** ✓，两处各写一份迟早分叉 ✗）。 */
    @Test
    fun `plan 与 decide 完全一致`() {
        val rec = PidRecord(1, 8080, 0, "0.1.67")
        for (alive in listOf(true, false)) {
            for (answers in listOf(true, false)) {
                assertEquals(
                    ServiceStatus.decide(rec, alive, answers),
                    DesktopAdmin.plan(rec, alive, answers),
                    "alive=$alive answers=$answers 时两者必须一致 ✓",
                )
            }
        }
        assertEquals(Launch.START_SERVICE, DesktopAdmin.plan(null, false, false), "没记录 → 起服务 ✓")
    }
}

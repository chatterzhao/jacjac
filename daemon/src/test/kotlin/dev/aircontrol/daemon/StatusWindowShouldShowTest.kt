package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.StatusWindow
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **`StatusWindow.shouldShow()`** —— 钉住"什么时候该弹桌面窗口" ✓✓（2026-09-27 加 ✓）。
 *
 * ## 为什么现在才加（它以前一条测试都没有 ✓）
 *
 * 上一版直接读 `System.getProperty` / `System.getenv` / `System.console()` ✗ ⇒ **注入不进去** ✓
 * ⇒ 谁都写不出测试 ✓。于是它带着一个**整整一年没人发现**的缺陷活着 ✓✓：
 *
 * ```kotlin
 * if (!System.getProperty("os.name").lowercase().contains("mac")) return false   // ✗
 * ```
 *
 * 这一行的后果 ✓（2026-09-27 在真机上看清了 ✓）：
 * jpackage 在 Windows 上打出来的启动器是 **GUI 子系统**（PE `Subsystem=2` ✓，实测 ✓）⇒
 * 双击 `AirControl.exe` 时**本来就没有控制台** ✓，而唯一能补上界面的那条路
 * 又被上面这行挡住 ✗ ⇒ **双击什么都不发生** ✗✓：横幅 / 二维码 / 连接码 / 防火墙提醒
 * 全进虚空 ✓（连"已经有一个Server服务端在跑了（pid=…）"那句拒绝启动的话也看不见 ✓，
 * 实测它 `exitProcess(3)` 退出、屏幕上一片安静 ✓）。
 *
 * 用户的原话是：「**我们安装后启动的是需要Server服务端，不是终端类型的**」✓✓ ——
 * 所以这里钉的不是"实现细节" ✓，而是**这条产品要求** ✓：
 * 双击打包好的程序 = 出界面 ✓；从终端跑 = 还是那张字符横幅 ✓（行为一点不变 ✓）。
 */
class StatusWindowShouldShowTest {

    private fun mac(launcher: String = "", bundle: String = "", terminal: Boolean = false) =
        StatusWindow.shouldShow(
            osName = "Mac OS X",
            launcherPath = launcher,
            bundleId = bundle,
            hasTerminal = terminal,
        )

    private fun win(launcher: String = "", appPath: String = "", terminal: Boolean = false) =
        StatusWindow.shouldShow(
            osName = "Windows 11",
            launcherPath = launcher,
            appPath = appPath,
            hasTerminal = terminal,
        )

    // ── Windows：这就是这轮修的那条 ✓ ─────────────────────────────────────
    @Test
    fun `Windows 双击打包好的 exe（没有终端）要弹窗口`() {
        // 实测形态：jpackage 的启动器会把 java.launcher.path 指到 AirControl.exe
        assertTrue(
            win(launcher = """C:\Users\me\AirControl\AirControl.exe"""),
            "双击打包的 exe 必须出界面 ✗ —— 用户要的就是Server服务端，不是终端 ✓",
        )
        // 另一条等价线索：jpackage 的启动器也会设 jpackage.app-path
        assertTrue(
            win(appPath = """C:\Users\me\AirControl\AirControl.exe"""),
            "jpackage.app-path 指向 AirControl 时也该弹 ✗",
        )
    }

    @Test
    fun `Windows 从终端跑（有终端）不弹窗口`() {
        assertFalse(
            win(launcher = """C:\Users\me\AirControl\AirControl.exe""", terminal = true),
            "从终端跑的人看的还是那张字符横幅 ✓，不该突然弹一个窗 ✗",
        )
    }

    @Test
    fun `Windows 开发机（gradlew installDist，没有打包痕迹）不弹窗口`() {
        assertFalse(win(), "开发/测试/CI 里绝不能弹窗 ✗ —— 会挂在那儿等人点 ✓")
    }

    // ── macOS：原来的行为一点不能变 ✓ ──────────────────────────────────────
    @Test
    fun `macOS 从访达双击 app 要弹窗口`() {
        assertTrue(
            mac(launcher = "/Applications/AirControl.app/Contents/MacOS/AirControl"),
            "macOS 那条路是用户实测反馈逼出来的 ✓，别退化 ✗",
        )
        assertTrue(
            mac(bundle = StatusWindow.MAC_BUNDLE_ID),
            "__CFBundleIdentifier 那条线索也要认 ✓ —— 值本身与打包脚本的 MAC_BUNDLE_ID " +
                "**必须一致** ✓（这里引用常量 ✓，跨文件那条由 check-bundle-id-parity.sh 钉 ✓）",
        )
    }

    @Test
    fun `macOS 别的 app 的 bundle id 不算数`() {
        // ⚠️ **2026-09-29 加** ✓：`__CFBundleIdentifier` 是**环境变量** ✓，会被子进程**继承** ✓
        // ⇒ 在别的 .app（终端模拟器之类 ✓）里起Server服务端时，它带的是**那个 app 的 id** ✗。
        // 这条是防"哪天有人把精确匹配改成 `isNotEmpty()`" ✗ —— 那会让它误判成
        // 「我是打包好的应用」✓，然后在别人的 app 里弹窗 ✗（判据从"身份"退化成"有没有值" ✗）。
        assertFalse(
            mac(bundle = "com.googlecode.iterm2"),
            "别的应用的 bundle id 不能被当成「我是那个打包好的 AirControl」✗",
        )
    }

    @Test
    fun `macOS 从终端跑不弹窗口`() {
        assertFalse(
            mac(launcher = "/Applications/AirControl.app/Contents/MacOS/AirControl", terminal = true),
            "从终端跑的人看字符横幅 ✓",
        )
    }

    @Test
    fun `macOS 开发机不弹窗口`() {
        assertFalse(mac(), "jar 直接跑没有打包痕迹 ⇒ 不弹 ✓")
    }

    // ── 其它平台（Linux 等）：暂不弹 ✓（还没有那边的Server服务端形态 ✓）──────────
    @Test
    fun `其它平台不弹窗口`() {
        assertFalse(
            StatusWindow.shouldShow(osName = "Linux", launcherPath = "/opt/AirControl/AirControl"),
            "Linux 那边还没有打包好的桌面形态 ✓，先不弹 ✓（有的话再按同样方式加一条 ✓）",
        )
    }
}

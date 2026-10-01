package dev.aircontrol.daemon.desktop

import dev.aircontrol.daemon.input.HostInput
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import java.awt.GridLayout
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.WindowConstants

/**
 * macOS 上**从访达双击启动**时那个状态窗口。
 *
 * ## 为什么必须有它（用户实测反馈 ✗）
 *
 * 打包出来的 `AirControl.app` 其实就是Server服务端本体 ✓，而它以前是**完全隐形**的 ✗：
 * 没有窗口、没有 Dock 图标、没有菜单栏 ✓（jpackage 里设了 `apple.awt.UIElement=true` ✗），
 * 所有提示只打在 stdout ✓ —— 从访达启动时那些字**进了系统日志** ✗，用户一个字都看不到 ✓。
 *
 * 于是真实体验是这样的 ✗（用户原话）：
 * 装好 → 双击 → **第一次弹授权**（对 ✓）→ 授权之后**什么都不发生** ✗
 * → 再点一次 → **还是没有界面** ✗ → 只好以为它坏了 ✓。
 *
 * 更要紧的一层 ✓：**TCC 权限（屏幕录制 / 辅助功能）授了之后必须重启进程才生效** ✓ ——
 * 而它既不重启、也不告诉用户要重启 ✗✓，用户就会觉得"我明明授权了，它还是不干活" ✓。
 *
 * ## 这个窗口做什么
 *
 * 1. 把原来只打在终端里的东西**显示出来** ✓：连接码、可用地址；
 * 2. **权限状态实时显示** ✓（缺哪个、为什么缺 ✓），点「去开权限」直接送到那一页 ✓；
 * 3. **权限一给齐就自动重启** ✓✓ —— 这正是用户说的"授权了没有自动重启" ✓；
 *    重启用 `open -n` 重新拉一次自己 ✓（延迟一秒，免得新旧两个抢 8080 端口 ✗）。
 *
 * ⚠️ **只在 .app 里、且没有终端时**才弹 ✓（见 [shouldShow]）—— 命令行跑Server服务端的人
 * 看到的是原来那张字符横幅 ✓，行为一点不变 ✓；测试/CI 里也永远不会弹窗 ✓。
 */
object StatusWindow {

    /**
     * 打包时用的 macOS bundle id —— 与 `scripts/pack-daemon-jpackage.sh` 的
     * `MAC_BUNDLE_ID`（`--mac-package-identifier`）**必须一致** ✓。
     *
     * ⚠️ **这一份是副本，不是源头** ✗✓（脚本在 shell 里，读不到 Kotlin 常量 ✓）——
     * 两边漂移的症状特别难发现 ✓：从访达双击时这里认不出"我是打包好的 .app" ⇒
     * **窗口不弹** ✗（用户看到的是"双击了没反应" ✓），而且**一句错都不报** ✗。
     * ⇒ 有守卫钉着：`scripts/check-bundle-id-parity.sh` ✓。
     *
     * 为什么是**精确匹配**、而不是"非空就算" ✓：`__CFBundleIdentifier` 是**环境变量** ✓，
     * 会被子进程**继承** ✓ ⇒ 在某个 .app（终端模拟器之类 ✓）里起Server服务端时，
     * 它带的是**那个 app 的 id** ✗。只有精确匹配才问得出"我是不是**那个**打包好的应用" ✓。
     */
    const val MAC_BUNDLE_ID = "com.aircontrol.server.mac.zhaoyu"

    /**
     * 该不该弹窗口。
     *
     * 判据是"**我是被打包好的桌面程序、而且不是从终端起的**" ✓ ——
     * 不能用 `System.console() == null` 一条 ✗：测试和 CI 也没有终端 ✓，
     * 那样它们会一起弹窗、挂在里面 ✗✓。
     *
     * ⚠️⚠️ **2026-09-27：Windows 也走这条路** ✓✓（用户定的 ✓，原话：
     * 「**我们安装后启动的是需要Server服务端，不是终端类型的**」✓）。
     *
     * 在这之前这里第一句就是 `if (!os.name.contains("mac")) return false` ✗ ⇒
     * **Windows 上双击 `AirControl.exe` 永远不弹窗** ✗✓ —— 而 jpackage 在 Windows 上
     * 打出来的启动器是 **GUI 子系统**（PE `Subsystem=2` ✓ 实测 ✓）⇒ **双击什么都不发生** ✗：
     * 横幅、二维码、连接码、防火墙提醒**全都进了虚空** ✓（连"已经有一个Server服务端在跑了"那句
     * 拒绝启动的话也看不见 ✓，实测：它 `exitProcess(3)` 退出、屏幕上一片安静 ✓）。
     * 用户看到的就是**"双击了没反应"** ✓ —— 和当年 macOS 那个坑**一模一样** ✓。
     *
     * 判据（Windows）：**是从打包好的 app-image 里起的** ✓ ——
     * `java.launcher.path` 指向 `…/AirControl.exe` ✓，或 `jpackage.app-path` 被设上 ✓
     *（jpackage 的启动器会设它 ✓）。开发时 `./gradlew installDist` 那条路上两者都没有 ✓，
     * 所以开发机不会突然弹窗 ✓（和 macOS 的 `__CFBundleIdentifier` 是同一个用意 ✓）。
     */
    fun shouldShow(
        // ⚠️ 这几个入参只为**能测** ✓（默认值就是原来读的那些环境事实 ✓，
        //    所以调用点一个字都不用改 ✓）。这正是仓里那条规矩的做法 ✓：
        //    "行为改动必须有测试" —— 而直接读 static 的函数**测不了** ✓，
        //    上一版就是因为没法注入、所以一直没测 ✓。
        //
        // ⚠️⚠️ **2026-10-01 更正** ✗✓：这里原来还跟着一句「`shouldShow` 全仓零测试」✓ ——
        //   **那句已经过期了** ✗。现在**有 8 条** ✓：
        //     `daemon/src/test/kotlin/dev/aircontrol/daemon/StatusWindowShouldShowTest.kt`
        //     （**注意包名是 `dev.aircontrol.daemon`** ✓，**不是** `…daemon.desktop` ✗ ——
        //      这个文件在 `desktop/` 目录下 ✓，而测试在上一层 ✓，两边**不同包** ✓）。
        //   ⇒ 留着那句话的坏处不是"不好看"✗：它会让人（包括我 ✓）**以为没测试、于是又写一份** ✗ ——
        //     2026-10-01 就真的**照着它又写了一份重复的** ✓（写完才发现 ✓，已删 ✓）。
        //   ⇒ **注释说"没有"，和注释说"改好了"，是同一种病** ✓：**两边都会让人不去查** ✗。
        osName: String = System.getProperty("os.name").orEmpty(),
        launcherPath: String = System.getProperty("java.launcher.path").orEmpty(),
        appPath: String = System.getProperty("jpackage.app-path").orEmpty(),
        bundleId: String = System.getenv("__CFBundleIdentifier") ?: "",
        hasTerminal: Boolean = System.console() != null,
    ): Boolean {
        val os = osName.lowercase()
        val fromBundle = when {
            os.contains("mac") ->
                bundleId == MAC_BUNDLE_ID ||
                    launcherPath.contains(".app/Contents/MacOS")
            os.contains("win") ->
                launcherPath.contains("AirControl", ignoreCase = true) ||
                    appPath.contains("AirControl", ignoreCase = true)
            else -> false
        }
        return fromBundle && !hasTerminal
    }

    /** [addresses] 是 `(标签, 主机:端口, 备注)` 三元组 ✓（与终端横幅同一份数据 ✓）。 */
    fun show(
        pin: String,
        addresses: List<Triple<String, String, String>>,
        caps: () -> Pair<HostInput.Capability, HostInput.Capability>,
        settingsUrl: String?,
        onOpenSettings: () -> Unit,
    ) {
        SwingUtilities.invokeLater {
            runCatching { build(pin, addresses, caps, settingsUrl, onOpenSettings) }
                .onFailure { println("[daemon] 状态窗口没起来（不影响服务）：${it.message}") }
        }
    }

    private fun build(
        pin: String,
        addresses: List<Triple<String, String, String>>,
        caps: () -> Pair<HostInput.Capability, HostInput.Capability>,
        settingsUrl: String?,
        onOpenSettings: () -> Unit,
    ) {
        val frame = JFrame("AirControl Server服务端")
        frame.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        val root = JPanel(BorderLayout(0, 10))
        root.border = BorderFactory.createEmptyBorder(16, 18, 16, 18)

        val title = JLabel("用手机连这个")
        title.font = title.font.deriveFont(Font.BOLD, 15f)
        root.add(title, BorderLayout.NORTH)

        val mid = JPanel(GridLayout(0, 1, 0, 6))
        val pinLabel = JLabel("连接码  $pin", JLabel.CENTER)
        pinLabel.font = pinLabel.font.deriveFont(Font.BOLD, 30f)
        mid.add(pinLabel)
        mid.add(JLabel("（3 分钟有效，连一次就换；手机扫终端里的二维码也行）", JLabel.CENTER))
        addresses.forEach { (label, host, note) ->
            mid.add(JLabel("$label   $host   —— $note", JLabel.CENTER))
        }
        root.add(mid, BorderLayout.CENTER)

        val bottom = JPanel(GridLayout(0, 1, 0, 8))
        val screenCap = JLabel()
        val axCap = JLabel()
        fun refresh() {
            val (click, text) = caps()
            screenCap.text = if (click.available) "✅ 屏幕控制：已授权" else "⚠️ 屏幕控制：${click.reason}"
            axCap.text = if (text.available) "✅ 文字输入：已授权" else "⚠️ 文字输入：${text.reason}"
        }
        refresh()
        bottom.add(screenCap)
        bottom.add(axCap)

        val buttons = JPanel()
        if (settingsUrl != null) {
            val open = JButton("去开权限")
            open.addActionListener { onOpenSettings() }
            buttons.add(open)
        }
        val restart = JButton("重启Server服务端")
        restart.addActionListener { restartSelf(frame) }
        buttons.add(restart)
        bottom.add(buttons)

        val note = JLabel(
            "<html>授权之后**必须重启才生效** ✓ —— 两条都变绿时我会自动重启 ✓；"
                + "关掉这个窗口不影响服务（它还在后台跑）✓</html>",
        )
        note.foreground = Color.GRAY
        note.font = note.font.deriveFont(11f)
        bottom.add(note)
        root.add(bottom, BorderLayout.SOUTH)

        frame.contentPane = root
        frame.setSize(460, 400)
        frame.setLocationRelativeTo(null)
        frame.isVisible = true

        // 权限一给齐就**自动重启** ✓ —— 用户原话："我授权了，没有自动重启应用" ✗
        var restarted = false
        Timer(1000) {
            refresh()
            val (click, text) = caps()
            if (!restarted && click.available && text.available) {
                restarted = true
                note.text = "<html>权限已给齐 ✓ <b>正在重启Server服务端</b>（权限要重启才生效）…</html>"
                Timer(800) { restartSelf(frame) }.apply { isRepeats = false }.start()
            }
        }.start()
    }

    /**
     * 重新拉一次自己，然后退出。
     *
     * ⚠️ 用 `sh -c 'sleep 1; open -n …'` ✓ —— **不能立刻 open** ✗：
     * 新进程可能赶在旧进程松手之前去绑 8080 ✓，于是它一起来就报"端口被占" ✗✓
     * （这条在别的场景里实测撞过 ✓）。
     */
    private fun restartSelf(frame: JFrame) {
        val exe = ProcessHandle.current().info().command().orElse("")
        val bundle = Regex("^(.*\\.app)/Contents/MacOS/").find(exe)?.groupValues?.get(1)
        if (bundle == null) {
            println("[daemon] 找不到 .app 路径，重启请手动双击一次（exe=$exe）")
            return
        }
        println("[daemon] 权限已给齐，重启自己：$bundle")
        runCatching {
            ProcessBuilder("/bin/sh", "-c", "sleep 1; /usr/bin/open -n " + shellQuote(bundle)).start()
        }
        frame.dispose()
        kotlin.system.exitProcess(0)
    }

    private fun shellQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"
}

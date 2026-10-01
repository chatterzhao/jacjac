package dev.aircontrol.daemon.desktop

import java.io.File
import java.nio.file.Path

/**
 * **桌面Server服务端窗口** —— 用户要的那套语义（原话）：
 *
 * > Server服务端也要有Server服务端，作为Server服务端窗口，退出提示是否退出服务进程还是只关闭管理页面。
 * > 就是启动应用会检查是否有服务进程，有则只启动管理页面，关闭可以关闭服务进程也可以只关页面。
 *
 * ## 一条铁律：**绝不起第二个服务** ✗
 *
 * "有没有服务进程"由 [ServiceStatus] 判 ✓（两段判据：pid 活着 + 端口应答 ✓），
 * 这里只负责按结论办事 ✓：
 *
 * | 结论 | Server服务端窗口做什么 |
 * |---|---|
 * | [ServiceStatus.Launch.ATTACH] | **只开窗口** ✓，连上去当Client客户端 ✓ |
 * | [ServiceStatus.Launch.ATTACH_WAIT] | 也**只开窗口** ✓，但显示"启动中" ✓（别急着重启 ✗） |
 * | [ServiceStatus.Launch.START_SERVICE] | 起一个**独立**的服务进程 ✓ → 等它真的应答 ✓ → 再开窗口 ✓ |
 *
 * ⚠️ **服务必须是独立进程** ✓（`ProcessBuilder` 起 ✓、不继承本进程的生死 ✓）——
 * 用户关掉Server服务端窗口之后服务要**继续跑** ✓，这正是"只关页面"那个选项的意义 ✓。
 * 窗口自己就是服务进程的话，关窗 = 停服务 ✗，那个选项根本无从谈起 ✓。
 *
 * ## 关闭语义
 *
 * 三选一 ✓：退出服务进程 / 只关这个窗口 / 取消 ✓；带"记住我的选择" ✓（存 [ServiceStatus.CLOSE_FILE_NAME] ✓）。
 * 记住之后**不再打扰** ✓ —— 但**每次都能改** ✓（对话框里那个勾随时能取消 ✓）。
 */
object DesktopAdmin {

    /** 起服务进程时把它的输出写哪 —— Server服务端窗口的"日志尾巴"读的是它 ✓。 */
    const val SERVICE_LOG_NAME: String = "service.log"

    /**
     * 服务进程**自己**那份日志（`<home>/service.log` ✓）—— 不管它是**怎么**起的。
     *
     * ⚠️ 这里说的是**两件不同的事** ✗✓（2026-09-26 理清 ✓，用户提的"主面板"✓）：
     *
     * | 谁写的 | 文件 | 什么时候有 |
     * |---|---|---|
     * | **服务自己**（`Main` 一进来就 tee ✓） | `service.log` ✓ | **永远**（终端起 / 面板起 / 服务起 ✓） |
     * | Server服务端窗口给子进程接的 stdout/stderr | `service.child.log` ✓ | 只有面板起的那次 ✓ |
     *
     * 为什么要分开 ✗：以前**只有**面板起的服务才写 `service.log` ✓（面板把子进程的输出重定向到那儿 ✓），
     * 于是"你在终端里跑服务、面板的日志区永远显示还没日志" ✗✓（真机实测 ✓）。
     * 服务自己写之后，`service.log` 对**两种起法都成立** ✓ —— 面板尾巴这才有意义 ✓。
     *
     * 那份 child 日志留着是为了"**服务起来就退了**"这种情况 ✓：
     * 那时它连 tee 都还没装上 ✓，唯一留痕的就是它 ✓（见 [startService] ✓）。
     */
    const val SERVICE_CHILD_LOG_NAME: String = "service.child.log"

    /** Server服务端窗口子进程的输出（`<home>/admin.log` ✓）—— 它起不来时**唯一**的线索 ✓。 */
    const val ADMIN_LOG_NAME: String = "admin.log"

    /** Server服务端窗口该做什么：**直接复用** [ServiceStatus.decide] ✓（判断只有一份 ✓，别在这里再写一遍 ✗）。 */
    fun plan(existing: ServiceStatus.PidRecord?, pidAlive: Boolean, portAnswers: Boolean): ServiceStatus.Launch =
        ServiceStatus.decide(existing, pidAlive, portAnswers)

    /**
     * 起服务进程的**完整命令** ✓（纯函数 ✓，所以能单测 ✓）。
     *
     * 用**当前这个 JVM 自己**去起 ✓（`java.home` + `java.class.path` ✓）——
     * 这样不管用户是怎么装/怎么起的（jpackage 的运行时 ✓、系统的 java ✓、IDE ✓），
     * 起来的都是**同一个版本** ✓；换成写死 `java` 或写死 jar 路径都会在某个安装形态下错 ✗。
     */
    fun serviceCommand(
        javaBin: String,
        classpath: String,
        home: Path,
        port: Int?,
        session: String?,
        mac: Boolean = System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true),
        /** 从 .app 里跑时，用**它自己的启动器**（见 [bundleLauncher]）—— 那时不需要 java/-cp ✓。 */
        bundleLauncher: String? = null,
    ): List<String> = buildList {
        if (bundleLauncher != null) {
            // ⚠️ **jpackage 的运行时里没有 `bin/java`** ✗（2026-09-24 实测：`Contents/runtime/Contents/Home/`
            // 只有 `lib/` 与 `legal/` ✓）—— 所以"用当前这个 java 再起一个"在 .app 里**根本不存在** ✗✓。
            // 而 `java.class.path` 和 `java.home` 都**看起来很正常** ✓ → 失败是**静默**的 ✓：
            // 用户双击 → Server服务端窗口出来 → 服务永远起不来 ✗（日志文件 0 字节 ✓，什么都不说 ✗）。
            // 正确做法：用 .app **自己的启动器**再起一个自己 ✓，并显式说明"这次跑服务" ✓。
            add(bundleLauncher)
            add("service")
            add("--home"); add(home.toString())
            if (port != null) { add("--ws-port"); add(port.toString()) }
            if (session != null) { add("--session"); add(session) }
            return@buildList
        }
        add(javaBin)
        // ⚠️ **服务必须自己带上 `apple.awt.UIElement=true`** ✓ —— 这条是 2026-09-24 这轮才想明白的：
        //
        // 它**不会**从Server服务端窗口继承任何 JVM 参数 ✗（是新起的进程 ✓）。而服务一启动就会初始化 AWT
        // （截图那条路要 `ScreenCapture.warmUp()` ✓），AWT 一初始化，这个 JVM 在 macOS 上就注册成
        // 一个**会自己激活的前台 App** ✗ —— 后果不是"难看"：**按键和打字是送给最前那个 App 的** ✓，
        // 它一抢到前台，用户的按键就打在它身上（一个后台程序，什么都不做 ✓）→ 表现成"按键没反应" ✗✓。
        // 这条坑项目里踩过一次（见 daemon/build.gradle.kts 的注释 ✓），这里是它的**第二个入口** ✓。
        if (mac) add("-Dapple.awt.UIElement=true")
        add("-cp")
        add(classpath)
        add("dev.aircontrol.daemon.MainKt")
        add("service")
        add("--home")
        add(home.toString())
        if (port != null) { add("--ws-port"); add(port.toString()) }
        if (session != null) { add("--session"); add(session) }
    }

    /**
     * 当前进程是不是从**打包好的应用**里起来的 ✓；是的话给出**那个启动器**的路径 ✓。
     *
     * 两套判据（同一件事、两种打包形态 ✓）：
     *
     * * **macOS `.app`** ✓：`…/Xxx.app/Contents/MacOS/…` ✓（和 [StatusWindow.restartSelf] 一致 ✓，
     *   两处用同一套判据 ✓，免得一个认得、另一个不认得 ✓）；
     * * **Windows jpackage app-image / msi** ✓✓（2026-09-27 补 ✓）：那边没有 `.app` 这层壳 ✓，
     *   所以走 `jpackage.app-path` ✓ —— **jpackage 的启动器自己会设这个系统属性** ✓，
     *   指向 `…/AirControl/AirControl.exe` ✓。
     *
     * ⚠️ **补这条之前 Windows 上是坏的** ✗✓（真机实测 ✓）：`bundleLauncher()` 只认 `.app` ⇒
     * 在打包好的 Windows 程序里返回 null ✗ ⇒ 退回 `JavaExecutable.path()` = `runtime\bin\java.exe` ✓
     * —— 而**那个文件根本不存在** ✗（jpackage 的运行时故意不带头 ✓，实测列过 `runtime\bin\`：
     * 只有 `server\` 和一堆 dll ✓）⇒ `CreateProcess error=2, 系统找不到指定的文件` ✓
     * ⇒ 界面出来了、**服务永远起不来** ✗（和当年 macOS 那个坑一模一样 ✓，
     * 见 [serviceCommand] 里那段注释 ✓ —— 连失败方式都一样：静默 ✓）。
     */
    fun bundleLauncher(
        exePath: String = ProcessHandle.current().info().command().orElse(""),
        appPath: String = System.getProperty("jpackage.app-path").orEmpty(),
    ): String? {
        Regex("^(.*\\.app)/Contents/MacOS/[^/]+$").find(exePath)?.value?.let { return it }
        if (appPath.isNotBlank() && java.io.File(appPath).isFile) return appPath
        return null
    }

    /**
     * 当前 JVM 的 java 可执行文件路径 ✓（`java.home` 一定是 JDK/JRE 根 ✓）。
     *
     * ⚠️ **走 [dev.aircontrol.daemon.JavaExecutable]** ✓（2026-09-26 改 ✓）——
     * 这里原来手写着"Windows 就用 java.exe" ✓，而项目里另外还有 6 处手拼 `bin/java` ✗，
     * 于是 Windows 上它们全指向一个**不存在的文件** ✓（详见那个文件的注释 ✓）。
     */
    fun currentJavaBin(): String = dev.aircontrol.daemon.JavaExecutable.path()

    fun serviceLog(home: Path): File = home.resolve(SERVICE_LOG_NAME).toFile()

    /** Server服务端窗口给**子进程**接的那份（只在面板起服务时有意义 ✓，见 [SERVICE_CHILD_LOG_NAME] ✓）。 */
    fun childLog(home: Path): File = home.resolve(SERVICE_CHILD_LOG_NAME).toFile()

    /**
     * 起一个**独立**的服务进程 ✓，输出写进 [childLog] ✓。
     *
     * @return 起来的进程 pid ✓；起不来返回 null ✓（调用方要**说出来** ✓，别静默 ✗）。
     */
    fun startService(home: Path, port: Int?, session: String? = null): Long? = runCatching {
        val log = childLog(home)
        log.parentFile?.mkdirs()
        val cmd = serviceCommand(
            javaBin = currentJavaBin(),
            classpath = System.getProperty("java.class.path"),
            home = home,
            port = port,
            session = session,
            bundleLauncher = bundleLauncher(),
        )
        val proc = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            .start()
        // ⚠️ **必须回头看一眼它还活着没有** ✓（2026-09-24 实测踩到）：
        // 命令写错时 `start()` **照样成功** ✓（进程对象有了、pid 也有了 ✓），孩子一秒后就死 ✗，
        // 而调用方只看 pid 就会以为"起好了" ✗✓ —— 用户那边表现是"双击没反应" ✓。
        // 宁可多等 1.5 秒 ✓，也不要报一个假的成功 ✗。
        Thread.sleep(1_500)
        if (!proc.isAlive) {
            println("[admin] 服务进程起来就退了（exit=${proc.exitValue()}）—— 看 ${log.name} 的尾巴 ✓")
            return@runCatching null
        }
        proc.pid()
    }.onFailure { println("[admin] 起服务进程失败：${it.message}") }.getOrNull()

    /**
     * 起一个**独立的Server服务端窗口进程** ✓（`MainKt admin` ✓）—— 终端里按 `a` 走的就是这条 ✓。
     *
     * ## 为什么不在**服务进程里**直接开窗口 ✗✓（2026-09-26 ✓）
     *
     * ① macOS 上服务带着 `-Dapple.awt.UIElement=true` ✓（故意不让它抢前台 ✓，见 [serviceCommand] ✓）
     *    → 它自己弹的窗口**根本不会正常出现** ✗；
     * ② 就算在 Windows 上能弹出来 ✓，"Server服务端窗口"和"服务"搅在同一个进程里 ✓
     *    就把 [DesktopAdmin] 那条铁律毁了 ✗ —— 关窗口 = 停服务 ✓，而用户要的是"只关页面" ✓。
     *
     * 所以按和 [startService] **完全对称**的方式起 ✓：新进程 ✓、独立生死 ✓、attach 到同一个服务 ✓。
     */
    fun startAdmin(home: Path, port: Int?): Long? = runCatching {
        val cmd = adminCommand(
            javaBin = currentJavaBin(),
            classpath = System.getProperty("java.class.path"),
            home = home,
            port = port,
            bundleLauncher = bundleLauncher(),
        )
        // ⚠️ **输出要留档，不能 DISCARD** ✗✓（2026-09-26 实测后改 ✓）：
        // Server服务端窗口起不来时（无桌面 / 字体 / 布局异常…）它自己会打一行
        // 「Server服务端窗口没起来：…」✓ —— 丢掉就只剩"按了 a 没反应" ✗，那是没法查的 ✓。
        val log = adminLog(home)
        log.parentFile?.mkdirs()
        ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            .start().pid()
    }.onFailure { println("[admin] 起Server服务端窗口失败：${it.message}") }.getOrNull()

    /** Server服务端窗口子进程的输出（起不来时**唯一**的线索 ✓）。 */
    fun adminLog(home: Path): File = home.resolve(ADMIN_LOG_NAME).toFile()

    /** [startAdmin] 用的命令行 ✓（纯函数 ✓，能单测 ✓）。 */
    fun adminCommand(
        javaBin: String,
        classpath: String,
        home: Path,
        port: Int?,
        bundleLauncher: String? = null,
    ): List<String> = buildList {
        if (bundleLauncher != null) {
            // .app 里没有 bin/java ✓，用它自己的启动器 ✓（同 serviceCommand 的理由 ✓）
            add(bundleLauncher)
            add("admin")
        } else {
            add(javaBin)
            add("-cp"); add(classpath)
            add("dev.aircontrol.daemon.MainKt")
            add("admin")
        }
        add("--home"); add(home.toString())
        if (port != null) { add("--ws-port"); add(port.toString()) }
    }

    /**
     * 等服务**真的应答**再开窗口 ✓（最多 [timeoutMs] ✓）。
     *
     * 为什么非要等：不等就开窗口 ✓，用户先看到的是"连不上" ✗ ——
     * 而真实启动要跑自检 + 印连接卡，实测 **~35 秒** ✓。窗口可以早开（显示"启动中" ✓），
     * 但**"启动了没有"这个结论**必须等探测 ✓。
     */
    fun waitForService(port: Int, timeoutMs: Long = 90_000, stepMs: Long = 1_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (ServiceStatus.portAnswers(port)) return true
            Thread.sleep(stepMs)
        }
        return false
    }

    /** 让服务**体面地**退出 ✓（`SIGTERM` ✓）—— 它自己的 shutdown hook 会把记录清掉 ✓。 */
    fun stopService(pid: Long, waitMs: Long = 5_000): Boolean {
        val handle = ProcessHandle.of(pid).orElse(null) ?: return true
        handle.destroy()                       // SIGTERM：给它机会收尾 ✓（记录、tmux、子进程 ✓）
        return runCatching { handle.onExit().get(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS); true }
            .getOrElse {
                handle.destroyForcibly()        // 赖着不走才强杀 ✓
                runCatching { handle.onExit().get(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS); true }.getOrDefault(false)
            }
    }
}

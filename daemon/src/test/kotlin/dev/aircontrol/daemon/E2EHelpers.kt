package dev.aircontrol.daemon

// ⚠️ **从 `DaemonE2ETest.kt` 的 `DaemonE2ETest` 里搬出来的** ✗✓。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`DaemonE2ETest.xxx()` 照样调 ✓）。

import dev.aircontrol.daemon.terminal.TmuxSession
import java.io.File
import io.ktor.websocket.close
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.Base64


    internal fun DaemonE2ETest.startDaemonProcess(port: Int, sessionName: String): Process {
    // ⚠️ **启动器按平台选** ✓✓（2026-09-26 修 ✓）：Gradle 的 `installDist` 会生成
    // **两个**脚本 —— `bin/daemon`（POSIX ✓）与 `bin/daemon.bat`（Windows ✓）。
    // 原来写死前者 ✗ → Windows 上 `canExecute()` 为 false ✓（`.bat` 之外的东西它不认 ✓），
    // 于是这条用例直接报"daemon dist missing" ✗ —— 而产物其实好好地在那儿 ✓。
    val bin = if (System.getProperty("os.name").orEmpty().startsWith("Win")) {
        java.io.File("build/install/daemon/bin/daemon.bat")
    } else {
        java.io.File("build/install/daemon/bin/daemon")
    }
    check(bin.isFile) { "daemon dist missing: ${bin.absolutePath}（先跑 :daemon:installDist）" }
    // 子进程用的是**它自己的** HOME → 会写进用户真实的 ~/.aircontrol/sessions.tsv。
    // 给它一个临时 HOME，测试就不再污染用户档案（实测踩过：档案里塞满测试垃圾）。
    val fakeHome = java.nio.file.Files.createTempDirectory("aircontrol-test-home").toFile()
        .apply { deleteOnExit() }
    daemonHome = fakeHome
    // 预置一台"已配对设备"：Client客户端带令牌直连，**不必再过人工审批门**。
    //
    // 为什么这么做：修复后首次配对必然要人点头（以前空 deviceId 能绕过它，
    // 那正是被修掉的 high 级问题），而独立进程用不了进程内的 TestGate。
    // 走令牌等价于"这台设备以前配对过"——也正是重连测试的真实场景。
    seedPairedDevice(fakeHome)
    seedPairedDevice(java.io.File(System.getProperty("user.home")))
    val logFile = java.io.File.createTempFile("aircontrol-e2e-daemon", ".log")
        .apply { deleteOnExit() }
    val proc = ProcessBuilder(
        bin.absolutePath, "--ws-port", "$port", "--pin", PIN, "--session", sessionName,
    ).redirectErrorStream(true)
        // 每次调用一个**独立的**日志文件：原来固定写 /tmp/aircontrol-reconnect-daemon.log，
        // 全量跑时多个用例互相覆盖，失败之后根本看不出那次到底发生了什么。
        .redirectOutput(logFile)
        // ⚠️ 光设 HOME **不够**：macOS 上 Java 的 `user.home` 取自系统账户信息，
        // 不读 HOME 环境变量（实测：设了 HOME 照样写进真实档案）。
        // 用 JAVA_OPTS 直接压 `-Duser.home` 才管用——生成的启动脚本认这个变量。
        .apply {
            environment()["HOME"] = fakeHome.absolutePath
            environment()["JAVA_OPTS"] = "-Duser.home=${fakeHome.absolutePath}"
        }
        .start()
    val deadline = System.currentTimeMillis() + DAEMON_BOOT_TIMEOUT_MS
    while (System.currentTimeMillis() < deadline) {
        runCatching { java.net.Socket("127.0.0.1", port).close(); return proc }
        // ⚠️ **进程已经死了就直接失败，别等满超时。**
        //
        // 原来只有"等到超时"一条路，于是不管 daemon 是**启动就崩**还是**启动慢**，
        // 报出来都是同一句「did not start listening on 端口」—— 而这句话
        // 对排查毫无帮助（看不到它是为什么崩的）。实测全量跑偶发就是这一条。
        if (!proc.isAlive) {
            proc.destroy()
            error(
                "daemon 进程在开始监听之前就退出了（端口 $port，退出码 ${proc.exitValue()}）。\n" +
                    "它的输出（$logFile）：\n${tailOf(logFile)}",
            )
        }
        Thread.sleep(100)
    }
    proc.destroy()
    error(
        "daemon 在 ${DAEMON_BOOT_TIMEOUT_MS / 1000} 秒内没有开始监听 $port。\n" +
            "它的输出（$logFile）：\n${tailOf(logFile)}",
    )
}


    internal fun DaemonE2ETest.startAutoApprove() {
    val home = daemonHome ?: return
    approver?.interrupt()
    approver = Thread({
        // ⚠️ 实测：这个独立进程的 daemon **并没有**采纳 `-Duser.home`
        // （它的 sessions.tsv 落在了真实 `~/.aircontrol` 里），
        // 所以 approve 也必须往真实 home 写一份，否则永远没人看、只能等超时。
        //
        // 真实 home 那份是**临时文件**：daemon 读到即删，tearDown 里再兜底清一次，
        // 不会在用户目录里留下东西。
        val realHome = java.nio.file.Path.of(System.getProperty("user.home"))
        val dirs = listOf(
            realHome.resolve(".aircontrol"),
            home.toPath().resolve(".aircontrol"),
            home.toPath(),
        )
        dirs.forEach { runCatching { java.nio.file.Files.createDirectories(it) } }
        while (!Thread.currentThread().isInterrupted) {
            dirs.forEach { d ->
                runCatching { java.nio.file.Files.writeString(d.resolve("approve"), "y\n") }
            }
            try {
                Thread.sleep(100)
            } catch (_: InterruptedException) {
                return@Thread
            }
        }
    }, "aircontrol-test-approve").apply { isDaemon = true; start() }
}


    internal fun DaemonE2ETest.sweepBySession(sessionName: String) {
    // ⚠️ `ProcessHandle.allProcesses()` 返回的是 **Java `Stream`** ✗✓（不是 Kotlin 集合 ✓）——
    // 所以这里是 `peek`（不是 `onEach` ✗）、`count()` 回的是 `Long` ✓。
    val swept = runCatching {
        ProcessHandle.allProcesses()
            .filter { p: ProcessHandle ->
                p.info().commandLine().orElse("").contains("--session $sessionName")
            }
            .peek { p: ProcessHandle -> runCatching { p.destroyForcibly() } }
            .count()
    }.getOrDefault(0L)
    if (swept > 0) {
        println("[e2e] 收尾复核：又收掉 $swept 个漏网的 daemon（session=$sessionName）")
    }
}


    internal fun DaemonE2ETest.seedPairedDevice(home: java.io.File) {
    runCatching {
        val dir = home.toPath().resolve(".aircontrol")
        java.nio.file.Files.createDirectories(dir)
        val hash = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(RECONNECT_TOKEN.toByteArray()),
        )
        java.nio.file.Files.writeString(
            dir.resolve("devices.tsv"),
            "$RECONNECT_DEVICE_ID\t$hash\ttest-device\t0\n",
        )
    }
}


    internal fun DaemonE2ETest.killTree(proc: Process, sessionName: String) {
    runCatching { proc.descendants().forEach { d -> runCatching { d.destroy() } } }
    runCatching { proc.destroy() }
    runCatching { proc.waitFor() }
    // 后代退干净之前别急着往下走（端口要真的释放掉 ✓）
    Thread.sleep(300)
    sweepBySession(sessionName)
}


    internal fun DaemonE2ETest.startDaemon(pin: String): Int {
    tmuxSessionName = "aircontrol-e2e-${ProcessHandle.current().pid()}-${sessionCounter.incrementAndGet()}"
    val e = DaemonServer(gate = testGate.gate, port = 0, pin = PinCode(fixed = pin), tmux = TmuxSession(tmuxSessionName), registry = freshRegistry()).start(wait = false)
    engine = e
    return runBlocking { e.resolvedConnectors().first().port }
}

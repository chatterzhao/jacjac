plugins {
    kotlin("jvm")
    kotlin("plugin.serialization") version "2.0.21"
    application
}

dependencies {
    // PoC 阶段最小依赖：WS 服务 + 序列化 + 单测
    implementation("io.ktor:ktor-server-core:2.3.12")
    implementation("io.ktor:ktor-server-websockets:2.3.12")
    implementation("io.ktor:ktor-server-netty:2.3.12")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // PTY：终端管道的正确底座（ADR-9）。EPL-1.0，Linux/macOS/Windows 一套 API
    implementation("org.jetbrains.pty4j:pty4j:0.13.12")
    // 配对二维码（ADR-5）。Apache-2.0；只用编码端
    implementation("com.google.zxing:core:3.5.4")
    // 屏幕采集原生桥（ADR-4/ADR-10）。Apache-2.0；仅用来加载自写的 C ABI shim
    implementation("net.java.dev.jna:jna:5.14.0")
    testImplementation(kotlin("test"))
    // 真实链路 E2E：daemon 起真服务，用 client 的 AirSession 驱动
    testImplementation(project(":client"))
    // 终端模拟器核心：daemon 生产路径**不需要**它（屏幕权威在 tmux，daemon 只搬字节）
    // 只在测试里用来把字节渲染出来核对管道是否通畅
    testImplementation(project(":term"))
    testImplementation("io.ktor:ktor-client-core:2.3.12")
    testImplementation("io.ktor:ktor-client-cio:2.3.12")
    testImplementation("io.ktor:ktor-client-websockets:2.3.12")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.1")
    // 测试里要把生成的二维码**解回来**验证（javase 提供 BufferedImage 桥接）
    testImplementation("com.google.zxing:javase:3.5.4")
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("dev.aircontrol.daemon.MainKt")
    // ⚠️ **`-Dapple.awt.UIElement=true` 不能少**（2026-09-22 真机验到）：
    //
    // 截图那条路要初始化 AWT（`ScreenCapture.warmUp()`），而 AWT 一初始化，这个 JVM
    // 就在 macOS 上注册成一个**会激活自己的前台 App**（`lsappinfo` 里叫 `MainKt`，
    // 菜单栏会切过去）✗ —— 后果不只是"难看"：**按键与打字是送到「最前的那个 App」的**，
    // 它一抢到前台，用户的按键就打在它身上（一个后台程序，什么都不做）→ 表现成"按键没反应" ✗。
    //
    // 加上这个属性之后，它仍然能和窗口服务器打交道（截图正常），但**不会激活自己**：
    // 实测"启动执行端前后，最前的 App 仍是 文本编辑" ✓（不加就是 `MainKt` ✗）。
    applicationDefaultJvmArgs = listOf("-Dapple.awt.UIElement=true")
}

/**
 * macOS 屏幕采集原生 shim（ADR-10）。非 macOS 上跳过——
 * 采集层会自动降级到 AWT Robot，构建不该因此失败。
 */
val nativeOutputDir = layout.buildDirectory.dir("native")

val buildNativeMacos by tasks.registering(Exec::class) {
    group = "build"
    description = "编译 macOS 屏幕采集 shim（ScreenCaptureKit）"
    onlyIf { System.getProperty("os.name").startsWith("Mac") }
    val script = layout.projectDirectory.file("native/build-macos.sh").asFile
    val outDir = nativeOutputDir.get().asFile
    doFirst { outDir.mkdirs() }
    commandLine("bash", script.absolutePath, outDir.absolutePath)
}

// 原生库随发行版一起发到 lib/，采集层按 java.class.path 的同级目录找得到
distributions {
    main {
        contents {
            from(nativeOutputDir) { into("lib") }
        }
    }
}

// ⚠️ 发行包必须**先**把原生库编出来，否则干净构建打出来的 macOS 包里没有
// libaircontrol_capture.dylib，用户拿到手屏幕功能会悄悄降级成慢速的 AWT 方案
// （而且不报错——最难查的那种）。发布脚本与 CI 都只跑 installDist，所以这里必须自己挂上。
tasks.named("installDist") { dependsOn(buildNativeMacos) }

/**
 * 开发工具：抓取 TUI 程序的 PTY 字节流供人工核对。
 * `./gradlew :daemon:ptyCapture -Pcmd=vim -Pout=/tmp/vim.bin`
 */
tasks.register<JavaExec>("ptyCapture") {
    group = "verification"
    description = "抓取一个 TUI 程序的 PTY 字节流（用 tools/xterm-render.mjs 渲染核对）"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.aircontrol.daemon.tools.PtyCaptureKt")
    systemProperty("java.awt.headless", "false")
    doFirst {
        val argv = mutableListOf(
            "--cmd", (project.findProperty("cmd") as String?) ?: "vim",
            "--out", (project.findProperty("out") as String?) ?: "/tmp/aircontrol-pty-capture.bin",
        )
        (project.findProperty("cols") as String?)?.let { argv.addAll(listOf("--cols", it)) }
        (project.findProperty("rows") as String?)?.let { argv.addAll(listOf("--rows", it)) }
        args = argv
    }
}

/**
 * 开发工具：像素通道冒烟（真实采集 → 分块 → JPEG）。
 * `./gradlew :daemon:screenSmoke -PmaxWidth=960 -Pframes=5 -Pout=/tmp/frame.jpg`
 */
tasks.register<JavaExec>("screenSmoke") {
    group = "verification"
    description = "像素通道冒烟：真实采集 → 分块 → JPEG，人工核对"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.aircontrol.daemon.tools.ScreenSmoke")
    systemProperty("java.awt.headless", "false")
    dependsOn(buildNativeMacos)
    doFirst {
        val argv = mutableListOf<String>()
        (project.findProperty("maxWidth") as String?)?.let { argv.addAll(listOf("--max-width", it)) }
        (project.findProperty("frames") as String?)?.let { argv.addAll(listOf("--frames", it)) }
        (project.findProperty("out") as String?)?.let { argv.addAll(listOf("--out", it)) }
        args = argv
    }
}

tasks.test {
    useJUnitPlatform()
    // Gradle 默认给测试 JVM 加 -Djava.awt.headless=true，Robot 截图会失败
    systemProperty("java.awt.headless", "false")
    // 重连用例要以独立进程启动 daemon 发行版
    dependsOn(tasks.installDist)
    // 像素通道的用例要能加载到原生采集库
    dependsOn(buildNativeMacos)

    // ⚠️⚠️ **跑完把测试留下的多路复用器会话清掉** ✗✓（2026-09-26 加 ✓，真机被拖死过 ✓）。
    //
    // 为什么必须清 ✗：**psmux（Windows 上的那份）是"一个会话一个 server 进程"** ✗✓
    // —— 和 tmux 的"一个 server 管所有会话"**不一样** ✓。而我们的 E2E 用例
    // **各自用唯一会话名** ✓（`aircontrol-….e2e-<pid>` ✓、`ac-probe-<nanoTime>` ✓ ……），
    // 于是**每跑一次测试就留下一批 server 进程** ✗✓：
    // 实测一次全量 ≈ 十几个 ✓，跑几轮就是**几十个进程 / 几百 MB** ✓，
    // 加上 `/screen` 的采集循环，机器直接卡死 ✓（用户报的那次：40 个 tmux 进程 ✓）。
    //
    // 为什么放在**测试任务末尾**（而不是每个用例自己清 ✗）：
    // 用例有二十来个类 ✓，逐个加清理必然漏 ✗；而 `doLast` 在所有测试 JVM 都结束**之后**跑 ✓，
    // 一次清干净 ✓、也不会误伤正在跑的用例 ✓。
    //
    // 只清**我们自己的**前缀 ✓ —— 用户自己开的 tmux 会话（`work` / `dev` …）一根汗毛都不动 ✓。
    doLast {
        // ⚠️ **构建脚本里引用不到项目的类** ✗✓（第一版写成 `Tmux.executable()` ✓ → 编译不过 ✓）——
        // 这里只用**文件系统 + 进程**办事 ✓，不碰项目代码 ✓。
        val home = System.getProperty("user.home")
        // ⚠️ **不能写 `java.io.File`** ✗✓：Kotlin DSL 里 `java` 是 **Java 插件那个扩展** ✓
        // → 报 `Unresolved reference: io` ✓（踩过一次 ✓）。用默认导入的 `File` ✓。
        val candidates = listOf(
            File(home, ".aircontrol/bin/tmux.exe"),
            File(home, ".aircontrol/bin/tmux"),
            File("/usr/local/bin/tmux"),
            File("/opt/homebrew/bin/tmux"),
            File("/usr/bin/tmux"),
        )
        val tmux = candidates.firstOrNull { it.canExecute() || it.isFile } ?: run {
            println("[test] 本机没有多路复用器，跳过后置清理")
            return@doLast
        }
        val prefixes = listOf("aircontrol-", "ac-probe-", "sz", "probe")
        fun run(vararg args: String): String = runCatching {
            ProcessBuilder(listOf(tmux.absolutePath) + args)
                .redirectErrorStream(true).start()
                .inputStream.bufferedReader().readText()
        }.getOrDefault("")
        val ours = run("list-sessions", "-F", "#{session_name}")
            .lines().map { it.trim() }.filter { it.isNotEmpty() }
            .filter { name -> prefixes.any { name.startsWith(it) } }
        if (ours.isEmpty()) {
            println("[test] 没有测试留下的会话 ✓")
            return@doLast
        }
        var killed = 0
        ours.forEach { name ->
            if (runCatching {
                    ProcessBuilder(tmux.absolutePath, "kill-session", "-t", name)
                        .redirectErrorStream(true).start().waitFor() == 0
                }.getOrDefault(false)
            ) killed++
        }
        println("[test] 清掉测试留下的会话 $killed/${ours.size} 个（psmux 是一个会话一个 server 进程）")
    }
}

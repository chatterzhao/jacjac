// ⚠️ **这个 import 不能省** ✗✓（2026-10-03 实测踩到 ✓）：脚本里 `java` 这个名字
//   **被 Gradle 的 `java` 扩展遮蔽了** ✗ ⇒ 直接写 `java.time.Duration.ofMinutes(20)`
//   会报 `Unresolved reference: time` ✓（看着像"没有这个类" ✗，其实是**名字被占了** ✓）。
//   ⇒ 只能先 import 进来再用短名 `Duration` ✓。
import java.time.Duration

plugins {
    kotlin("jvm")
    kotlin("plugin.serialization") version "2.0.21"
    application
}

dependencies {
    // ⚠️⚠️ **Netty 必须钉在带安全补丁的版本上** ✗✓（2026-10-23 查证 ✓）：
    //   Ktor 2.3.12 传递进来的是 netty 4.1.111.Final ✓ —— 而 OSV 对它报了
    //   **8 条 codec-http2 / 6 条 handler / 2 条 common** 的已知漏洞
    //  （含 HTTP/2 与 TLS 处理器那几类 DoS / 信息泄露）✓。
    //   Ktor 2.3.13 自己带的也未必是最新 ⇒ **用 BOM 统一钉到 4.1.139.Final**
    //  （OSV 对这个版本 0 条 ✓）。4.1.x 是同一大版本，API 兼容 ✓。
    implementation(platform("io.netty:netty-bom:4.1.139.Final"))

    // PoC 阶段最小依赖：WS 服务 + 序列化 + 单测
    // ⚠️ 2.3.12 有 CVE-2024-49580（HttpCache 响应信息泄露，< 2.3.13）⇒ 升到 2.3.13 ✓
    implementation("io.ktor:ktor-server-core:2.3.13")
    implementation("io.ktor:ktor-server-websockets:2.3.13")
    implementation("io.ktor:ktor-server-netty:2.3.13")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // PTY：终端管道的正确底座（ADR-9）。EPL-1.0，Linux/macOS/Windows 一套 API
    implementation("org.jetbrains.pty4j:pty4j:0.13.13")
    // 配对二维码（ADR-5）。Apache-2.0；只用编码端
    implementation("com.google.zxing:core:3.5.4")
    // 屏幕采集原生桥（ADR-4/ADR-10）。Apache-2.0；仅用来加载自写的 C ABI shim
    implementation("net.java.dev.jna:jna:5.19.1")
    // pty4j 传递的是 jna-platform 5.14.0 —— 和 jna 5.19.1 不是同一个版本，
    // 显式对齐（两者本来就是一个版本线，binary 兼容 ✓）。
    implementation("net.java.dev.jna:jna-platform:5.19.1")
    // ⚠️ **SLF4J 的 no-op provider** ✓✓（2026-09-30 加 ✓）——
    //   `slf4j-api` 是 Ktor/Netty **传递依赖**带进来的 ✓ ⇒ 没有 provider 时它会在**启动时**打三行：
    //     `SLF4J(W): No SLF4J providers were found. / Defaulting to no-operation (NOP) ... / See https://...`
    //   而那三行**混进了用户可见的运行日志** ✗✓（实测在Server服务端窗口的日志框里就能看到 ✓）——
    //   用户看到的是"这东西是不是没配好"✓，而这**跟他的使用毫无关系** ✗。
    //   ⇒ 挂一个 no-op 实现 ✓：警告消失 ✓，而且**不会**和本仓自己的 `[daemon]` 日志重复 ✓。
    //   ⚠️ 版本要跟着 `slf4j-api` 走 ✓（现为 2.0.20 ✓，不一致会另外报警告 ✓）。
    runtimeOnly("org.slf4j:slf4j-nop:2.0.20")
    testImplementation(kotlin("test"))
    // 真实链路 E2E：daemon 起真服务，用 client 的 AirSession 驱动
    testImplementation(project(":client"))
    // 终端模拟器核心：daemon 生产路径**不需要**它（屏幕权威在 tmux，daemon 只搬字节）
    // 只在测试里用来把字节渲染出来核对管道是否通畅
    testImplementation(project(":term"))
    testImplementation(platform("io.netty:netty-bom:4.1.139.Final"))
    testImplementation("io.ktor:ktor-client-core:2.3.13")
    testImplementation("io.ktor:ktor-client-cio:2.3.13")
    testImplementation("io.ktor:ktor-client-websockets:2.3.13")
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
    // 实测"启动Server服务端前后，最前的 App 仍是 文本编辑" ✓（不加就是 `MainKt` ✗）。
    //
    // ⚠️ **不能放在 launcher 的默认 JVM 参数里** ✗✓（2026-10-23 实测）：
    //   那样 `daemon admin` 也会继承它 ⇒ 窗口进程被标成 UIElement ⇒
    //   主面板创建成功但**永远不显示**（AUV window.list 里只看得到浮窗）。
    //   .app 启动器本来就不带它；服务路径在 `Main.kt` 里、AWT 加载前自己设。
    //   ⇒ 这里保持空，把决定权交给启动路径。
    applicationDefaultJvmArgs = emptyList()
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

    // ⚠️⚠️ **给测试任务一个上限时间** ✗✓（2026-10-03 加 ✓，被真机逮到 ✓）。
    //
    // ## 现场 ✗（2026-10-03 实测 ✓）
    //
    // 跑全量套件时：**590 条用例全跑完**（`590 tests completed, 7 failed, 7 skipped` ✓），
    // 而**测试 JVM 就是不退出** ✗ —— CPU **冻结在 0%** ✓、日志三分钟不动 ✓、
    // 桌面上还留着测试起的几个 `admin` 窗口 ✓（其中一个正是"**等人点**"的模态框 ✗）。
    // ⇒ 整个闸**卡在那儿** ✓（最后是手动掐掉 worker 才继续的 ✓）。
    // ⚠️ **根因没查到** ✗：不是"测试里自己建了 Swing 窗口"（**没有** ✓）、
    //    也不是"子进程继承了 stdout"（那两处 `ProcessBuilder` 都 `redirectOutput(appendTo(log))` ✓）。
    //    ⇒ 这是**待复核** ✗，别当已经查清 ✓。
    //
    // ## 为什么必须有上限 ✗✓（本仓自己的老账 ✓）
    //
    // 这个任务已经用 `finalizedBy` 挂了"跑完清多进程"那一步 ✓ ——
    // 可是**卡住的测试根本不算"跑完"** ✗ ⇒ `finalizedBy` **永远不执行** ✗✓
    // ⇒ 留下的 admin 窗口 / tmux 会话 / 8080 全都没人收 ✓
    //（正是 roadmap #1070 那条「收尾挂在 `doLast` 上 ⇒ 失败时不执行」的**同族** ✓）。
    // ⇒ 加一个**上限**：到点就掐 ✓ ⇒ 任务**变成失败**，而不是永远挂着 ✓
    //   ⇒ `finalizedBy` 那一步**照样会跑** ✓✓（**有界，收尾才有机会执行** ✓）。
    //
    // ⚠️⚠️ **35 分钟**（2026-10-03 从 20 分钟放宽 ✓ —— **实测被掐到过** ✗✓）：
    //   量出来的：全量 `:daemon:test` 实测 **21 分 39 秒** ✗（123 个类 ✓；最慢的几个 E2E：
    //   DaemonE2ETest 151 秒 ／ AcpWiringE2ETest 134 秒 ／ FileReadE2ETest 107 秒 ✓）
    //   ⇒ **20 分钟必然误掐** ✓：那次任务被中断 ✓（`finalizedBy` 收尾虽然跑了 ✓，
    //     但看门狗守卫仍报了 4 个进程 ✗ —— 其中还混着 Gradle 自己的 worker ✓，守卫已收紧 ✓）。
    //   ⇒ 35 分钟 = "正常 21~22 分钟跑得完 ✓ ＋ 真卡死仍然能触发" ✓。
    //   ⚠️ 换台更慢的机器，要调就调这一个数 ✓。
    timeout.set(Duration.ofMinutes(35))
    // Gradle 默认给测试 JVM 加 -Djava.awt.headless=true，Robot 截图会失败
    systemProperty("java.awt.headless", "false")

    // ⚠️⚠️ **测试 JVM 的实例目录默认指到临时目录** ✗✓（2026-10-02 加 ✓，Windows 上逮到的 ✓）。
    //
    // ## 为什么 ✗
    //
    // `InstanceHome` 默认是 `~/.aircontrol`（用户真实那个 ✓），只有**命令行 `--home`**
    // 或用例自己调 `InstanceHome.set(...)` 才改得动 ✗ —— 而**只有 `AcpWiringE2ETest`
    // 记得调** ✓，其余起 `DaemonServer` 的用例都没设 ✓ ⇒ 它们写的是**用户的真状态** ✗✓。
    //
    // 实测（2026-10-02 ✓）：两个跑了**一个多小时**的测试 worker 占着 8080 ✗，而用户
    // `~/.aircontrol` 里的 `service.pid` / `admin.pid` / `connect.txt`
    // **被写成了那两个测试进程的 pid** ✗✓ —— 用户双击图标时，管理端会"粘"到
    // **一个测试里的假执行端**上去 ✗，真机上怎么连都不对 ✓。
    //
    // ## 为什么放在**测试任务**这一层（不是逐个用例 set ✗）
    //
    // 和下面那段"跑完清多路复用器会话"**是同一个道理** ✓：用例有二十来个类 ✓，
    // **逐个加必然漏** ✗；而这里是所有测试 JVM 的**共同入口** ✓ ⇒ 一处兜住 ✓。
    // `InstanceHome` 认这个系统属性（见它 `defaultInstanceHome` 的注释 ✓）
    // ⇒ **忘了隔离的用例也碰不到用户的真状态** ✓✓。
    systemProperty(
        "aircontrol.home",
        layout.buildDirectory.dir("test-instance-home").get().asFile.absolutePath,
    )
    // ⚠️⚠️ **测试里不许起真桌面窗口** ✗✓（2026-10-03 加 ✓✓ —— 用户点名"不该弹窗就弹窗了"✓）
    //
    // 实测（截图拍到 ✓）：跑一次全量 ⇒ 桌面上真的冒出 "AirControl Server服务端窗口"
    // ＋ 一个模态框（"有设备想接进来…"✓），而它们是**测试起的**✓
    // ⇒ 攒到 12 个进程 / 68% CPU / 2 GB ✗（用户："电脑卡死"✓），
    //   而且那个框在【等一个永远不来的点击】⇒ 测试还更慢 ✗。
    //
    // ⇒ 这个开关让 `PairingGate.askViaWindowOrFile` **直接走文件信令那条路** ✓
    //   （它名字里本来就有 OrFile ✓，而那条路用例点得动 ✓）。
    // ⚠️ 要真测"起窗口"的用例，自己 `System.clearProperty("aircontrol.testMode")` ✓。
    systemProperty("aircontrol.testMode", "true")
    // ⚠️⚠️ **测试用【私有的 tmux server】** ✗✓（2026-10-03 加 ✓✓）
    // 不设它 ⇒ 测试和用户共用默认 server ✗ ⇒ 测试里的 kill-session 可能杀到用户正在干活的会话 ✓。
    // ⇒ 私有 server（`tmux -L aircontrol-test` ✓）＋ 测试侧统一走 `TestTmux` ✓。
    // ⚠️ 收尾（cleanupMuxSessions）也要**连私有 server 一起清** ✗（否则只是把残留搬了个地方 ✓）。
    systemProperty("aircontrol.tmuxSocket", "aircontrol-test")
    // ⚠️⚠️ **环境变量也要设** ✗✓（2026-10-03 加 ✓✓ —— 这是"最后一步"的关键 ✓）
    //
    // 实测：有些用例会起**真实的 daemon 子进程**（`DaemonE2ETest` 就是"真起、再杀"✓），
    // 而 ★【`-D` 系统属性不会被子进程继承】✗ ⇒ 子进程用【默认 server】✗
    //   ⇒ 用户真实的 tmux 里就多出几条 ✓（实测：`aircontrol-reconnect-*` 等 4 条 ✓）。
    // ⇒ ★ 环境变量**会被子进程继承** ✓✓ ⇒ 子进程也走私有 server ✓。
    environment("AIRCONTROL_TMUX_SOCKET", "aircontrol-test")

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
    //
    // ⚠️⚠️ **收尾必须是 `finalizedBy` 指向的独立任务，不能是这里的 `doLast`** ✗✓
    //（2026-09-27 修 ✓，这一条是**量出来**的 ✓）。
    //
    // 为什么 ✗：`doLast` **只在任务成功之后才跑** ✓ —— 测试**一失败**（哪怕只红一条 ✓）
    // `> Task :daemon:test FAILED` 一打出来 ✓，那段清理**一个字都不会执行** ✗✓。
    // 实测就是这么中的：一次全量里红了 4 条 ✓ → 清理没跑 ✗ → `mux=5`、
    // 挂在它们下面的子进程 **28 个** ✓✓ 一个都没少（而日志上看起来"清理那块代码明明写了" ✓）。
    // `finalizedBy` 则**无论任务成败都会跑** ✓ —— 失败的时候恰恰**最需要**它 ✓
    //（失败的那次留下最多半开的东西 ✓）。
    //
    // ⚠️ 任务定义写在**这个块外面** ✓（文件末尾 ✓）：`finalizedBy` 只接任务引用 ✓，
    // 把长定义塞进参数里既不好读 ✓，任务名也容易注册不上 ✓（实测踩过 ✓）。
    finalizedBy("cleanupMuxSessions")
}

/**
 * 清掉测试留下的多路复用器会话**及其进程树** ✓✓（2026-09-27 ✓）。
 *
 * 定义成独立任务、由 `tasks.test` 用 `finalizedBy` 挂上 ✓ —— 见那边 KDoc 里"为什么不能是
 * `doLast`"的实测经过 ✓（一句话：**测试失败时 `doLast` 不跑**，而失败那次留下的东西最多 ✓）。
 *
 * 也可以单独跑 ✓：`./gradlew :daemon:cleanupMuxSessions` ✓ —— 排障时很有用 ✓
 *（比如上一轮跑崩了、进程还挂在那儿 ✓）。
 */
tasks.register("cleanupMuxSessions") {
    group = "verification"
    description = "清掉测试留下的多路复用器会话与其进程树（测试失败时也要跑）"
    doLast {
            // ⚠️ **构建脚本里引用不到项目的类** ✗✓（第一版写成 `Tmux.executable()` ✓ → 编译不过 ✓）——
            // 这里只用**文件系统 + 进程**办事 ✓，不碰项目代码 ✓。
            val home = System.getProperty("user.home")
            // ⚠️ **不能写 `java.io.File`** ✗✓：Kotlin DSL 里 `java` 是 **Java 插件那个扩展** ✓
            // → 报 `Unresolved reference: io` ✓（踩过一次 ✓）。用默认导入的 `File` ✓。
            val candidates = listOf(
                // ⚠️ **`psmux.exe` 必须排在前面** ✗✓（2026-09-27 补 ✓）：托管目录里的主名
                // 已经从 `tmux.exe` 改成 `psmux.exe` 了（见 `Tmux.managedName` ✓）——
                // 只在**老机器**上才还有 `tmux.exe` ✓。漏了它的话，全新安装的机器上
                // 这段清理会**找不到可执行文件** → 打印"本机没有多路复用器" ✓ → **一个会话都不清** ✗✓，
                // 而且看起来像"没什么要清的" ✓（正是最不该有的那种静默 ✗）。
                File(home, ".aircontrol/bin/psmux.exe"),
                File(home, ".aircontrol/bin/pmux.exe"),
                File(home, ".aircontrol/bin/tmux.exe"),
                File(home, ".aircontrol/bin/tmux"),
                File("/usr/local/bin/tmux"),
                File("/opt/homebrew/bin/tmux"),
                File("/usr/bin/tmux"),
            )
            // ⚠️ **托管目录那份也认** ✗✓（见上面 candidates 的注释 ✓）；PATH 上的那份也认 ✓，
            // 因为"用户自己 winget 装了 psmux"是很常见的情况 ✓（这台机器就是这样 ✓）。
            //
            // ⚠️ 这里用"算出 null 就早退"而不是从 lambda 里 `return@doLast` ✗✓：
            // 外面的 `?: run { … }` 是非局部返回 ✓，标签指到底是谁**很容易写错** ✓
            //（而且这一层套了 `register {}` → `doLast {}` 两层 ✓，标签只会更难读 ✗）。
            val tmux = candidates.firstOrNull { it.canExecute() || it.isFile }
            if (tmux == null) {
                println("[test] 本机没有多路复用器，跳过后置清理")
                return@doLast
            }
        // ⚠️ **前缀必须覆盖测试真正用到的每一个** ✗✓（2026-09-27 补 `airctl-` ✓）：
        // 实测漏了一个 —— `TmuxSessionConfigTest` 用的是 `airctl-cfg-<pid>-<nano>` ✓，
        // 它**一个前缀都不匹配** ✗ → 那个会话连同它里面的 shell **永远清不掉** ✓。
        // 要加前缀之前，先去测试目录里把所有会话名捞一遍 ✓（`sessionName = "…"` ✓），
        // 别凭印象 ✗ —— `airctl-` 是 AirControl 自己的命名空间 ✓（见 `AiProfile.PREFIX` ✓），
        // 拿它当前缀不会误伤用户自己起的会话名 ✓（`work` / `dev` 那种 ✓）。
        val prefixes = listOf("aircontrol-", "airctl-", "ac-probe-", "sz", "probe")
        fun run(vararg args: String): String = runCatching {
            ProcessBuilder(listOf(tmux.absolutePath) + args)
                .redirectErrorStream(true).start()
                .inputStream.bufferedReader().readText()
        }.getOrDefault("")
        val ours = run("list-sessions", "-F", "#{session_name}")
            .lines().map { it.trim() }.filter { it.isNotEmpty() }
            .filter { name -> prefixes.any { name.startsWith(it) } }

        // ⚠️⚠️ **必须顺带杀掉会话里的进程树** ✗✓（2026-09-27 实测量出来的 ✓）——
        // 这一步原来只有 `kill-session` ✗，而实测：**`kill-session` 不收会话里跑着的 shell** ✗✓
        //（真机对照：会话里起一个带标记的长命 shell ✓ → `kill-session` ✓ → **那个 shell 还活着** ✗）。
        //
        // 后果攒起来很凶 ✗：一次全量跑完实测留下 **27 个孤儿子进程** ✓
        //（15 个 `conhost` + 10 个 `powershell` + 2 个嵌套 psmux ✓），
        // 而**会话本身已经被"清掉了"** ✓ —— 于是日志上看起来干净 ✓✓、
        // 进程表里却越积越多 ✗（这正是"跑测试不断创建进程不处理" ✓）。
        //
        // 用 PowerShell 的 `Get-CimInstance` 拿进程表 ✓（构建脚本里够用 ✓，不引新依赖 ✓）。
        //
        // ⚠️⚠️ **只用"能安全穿过两层解释器"的那一小撮语法** ✗✓（2026-09-27 连踩两次才收敛 ✓）：
        // 这段脚本要穿过 **Kotlin 字符串 → `powershell -Command`** 两层 ✓，实测两个坑：
        //
        // ① **不能出现 `$`** ✗ —— `"$($_.ProcessId)"` 那种，PowerShell 收到的是**字面**
        //    `\$_.ProcessId` ✓ → 报 *"The term '\$_.ProcessId' is not recognized"* ✓
        //    → **输出为空** ✓ → "一个进程都没找到" ✓✓（而我读到的现象只是"没什么要清的" ✗）。
        // ② **不能出现内层引号** ✗ —— `-Filter "Name='psmux.exe' or …"` 里那对引号
        //    **会在传给 PowerShell 之前就被剥掉** ✓ → 报
        //    *"Get-CimInstance : A positional parameter cannot be found that accepts argument 'or'"* ✓✓
        //    —— 也就是**连过滤条件都不成立** ✓。
        //
        // 所以这里的规矩是 ✓：**Python 式的"最小语法"** ——
        // 只用 `%`（ForEach-Object 的别名 ✓）、`$_`（PowerShell 自己的循环变量 ✓，**不是 Kotlin 模板** ✓）、
        // 字符串字面量、`-join` ✓；**不带任何参数过滤器** ✓、**不嵌引号** ✓。
        // 需要"只挑某几个进程"这种判断，一律**拿回 Kotlin 里做** ✓（那边想怎么写都行 ✓）。
        // ⚠️⚠️ **走 `-File` + 仓库里的脚本，不要用 `-Command` + 字符串拼接** ✗✓
        //（2026-09-27 连踩三轮才收敛 ✓，三种死法都记在 `scripts/list-processes.ps1` 的文件头 ✓）。
        //
        // 一句话 ✗：拼出来的那段脚本要穿过 **Kotlin 字符串 → `powershell -Command`** 两层 ✓，
        // `$` / 内层引号 / 管道引号**三种都会被打坏** ✓，而且**三种的表现都是"输出为空"** ✓ ——
        // 也就是"看起来没什么要清的" ✓（这一整轮的病根就是这个 ✗）。
        // `-File` **没有内层引号这回事** ✓：PowerShell 直接读文件执行 ✓，管道随便写 ✓。
        // ⚠️⚠️ **非 Windows 上【整段跳过】** ✗✓（2026-10-03 修 ✓✓ —— **这是本轮的根因** ✓）
        //
        // ## 这段为什么在 macOS 上【一直是空转的】✗✓
        //
        // 它的输入是 `scripts/list-processes.ps1` ✓，而那个脚本要 **`powershell`** ✓ ——
        // macOS 上**没有** ✗ ⇒ `ProcessBuilder("powershell", …).start()` **抛异常** ✗ ⇒
        // 被 `runCatching{}.getOrDefault("")` **吞掉** ✗ ⇒ `procOutput = ""` ✓ ⇒
        // **`procRows` 是一张空表** ✗✓ ⇒ 下面无论 filter 怎么写，`orphanDaemons` 永远是空的 ✓✓。
        //
        // 实测（2026-10-03 ✓）：跑一次全量 `:daemon:test` ⇒ 留下 **12 个** MainKt ✗
        //（合计 **56% CPU ＋ 1.9 GB RSS** ✓），而这条收尾报「0 棵 / 0 个」✗✓ ——
        // 日志上看起来"清理那块代码明明跑了" ✓（本仓记过**同一个形状**的坑 ✓）。
        //
        // ## 改法：**只留一份判据** ✗✓（本仓那条「同一个问题只能有一份判据 ✗；两份实现必然漂 ✓」）
        //
        // 这个任务里**本来就有**一条调用 `scripts/kill-stray-daemons.sh --kill` 的 ✓，
        // 而那个工具**实测是好的** ✓（EXIT=0、0 秒、判据只有一条"认主类 MainKt" ✓，
        // 还有 `scripts/test-kill-stray-daemons.sh` 给它自己兜着 ✓）。
        // ⇒ 非 Windows 上：**跳过这段自己扫进程的** ✗，交给那个工具 ✓✓。
        // ⚠️ Windows 上照旧走这段（那边的 `powershell` 表是好的 ✓），
        //   而**两边都会**再走一次工具那条 ✓（多余的保险不亏 ✓）。
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) {
            println(
                "[test] 非 Windows ⇒ 跳过这份 PowerShell 进程表（Windows 专用 ✗）；" +
                    "收尾交给 scripts/kill-stray-daemons.sh ✓",
            )
            return@doLast
        }

        val procScript = rootProject.file("scripts/list-processes.ps1")
        if (!procScript.isFile) {
            println("[test] ⚠️ 找不到 ${procScript.path} —— 跳过后置清理（进程会留下）")
            return@doLast
        }
        val procOutput = runCatching {
            ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-File", procScript.absolutePath)
                .redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        }.getOrDefault("")

        // ⭐ **一次拿全表** ✓：`pid|ppid|名字|命令行` ✓ —— 后面父子关系、找服务器、
        // 找 warm server **全都靠这一份** ✓（别每个用途各查一次 ✗：查一次几百毫秒 ✓）。
        val procRows = procOutput.lines().mapNotNull { line ->
            val p = line.trim().split('|')
            if (p.size < 3) return@mapNotNull null
            val pid = p[0].toIntOrNull() ?: return@mapNotNull null
            val ppid = p[1].toIntOrNull() ?: return@mapNotNull null
            // 命令行自己可能含 `|` ✓ → 剩下的全部拼回去 ✓（别只取 p[3] ✗）
            Triple(pid, ppid, p[2] to p.drop(3).joinToString("|"))
        }

        // pid -> ppid 全表（只取一次，别在循环里反复问 ✗）
        val pairs = procRows.map { it.first to it.second }

        fun descendants(rootPid: Int): List<Int> {
            val out = mutableListOf<Int>()
            var frontier = listOf(rootPid)
            var guard = 0
            while (frontier.isNotEmpty() && guard++ < 12) {
                val next = pairs.filter { frontier.contains(it.second) }.map { it.first }
                out += next
                frontier = next
            }
            return out
        }

        fun killPid(pid: Int) {
            runCatching { ProcessBuilder("taskkill", "/F", "/PID", pid.toString()).start().waitFor() }
        }

        // 先杀后代、再杀根 ✓（反过来根先没了，就不好确认还有谁属于它 ✗）。
        fun killTree(rootPid: Int): Int {
            val kids = descendants(rootPid)
            kids.forEach { killPid(it) }
            killPid(rootPid)
            return kids.size
        }

        // **按会话名找服务器进程** ✓：psmux 一个会话一个 server ✓，
        // 命令行里就有 `server -s <名字>` ✓ —— 所以"会话已经没了、进程还在"那种也能认出来 ✓✓
        //（前面那 27 个正是这种状态 ✓）。
        //
        // ⚠️⚠️ **`__warm__` 必须单独算一类** ✗✓（2026-09-27 量出来补的 ✓）：
        // 第一版只按**测试会话名前缀**匹配 ✓ → 实测清完还剩 `mux=1`、**挂着 5 个 shell** ✗✓ ——
        // 那个是 psmux 自己的**预热服务器**（`server -s __warm__` ✓）。
        // 它**不叫** `probe-…` / `aircontrol-…` ✓，所以前缀永远匹配不到 ✗，
        // 而**它才是那 27 个孤儿里的大头** ✓✓（每个 warm server 牵着 5~6 个子进程 ✓，
        // psmux 又有个已知的"spawn 之间没锁"竞态会攒出好几个 ✓ —— 见 `process_analysis.md` ✓）。
        //
        // 杀它是安全的 ✓：那只是 psmux 的**进程预热缓存** ✓，下次真起会话时会自己重建 ✓
        //（实测：杀完之后 `list-sessions` 正常 ✓、再开会话也正常 ✓）。
        // 不杀它的代价则是**每一轮测试都多留 5~6 个进程** ✓，跑几轮就把机器拖住 ✓
        //（这正是"跑测试不断创建进程不处理"的来源 ✓）。
        // ⚠️ 这里**不再单独查一次进程表** ✓ —— 复用上面那份 [procRows] ✓：
        // 原来那条命令带了 `-Filter "Name='psmux.exe' or …"` ✓，而那对内层引号
        // **会在传给 PowerShell 之前就被剥掉** ✓ → 报
        // *"Get-CimInstance : A positional parameter cannot be found that accepts argument 'or'"* ✓✓
        // —— 于是**一个服务器都找不到** ✓，而日志只说"没什么要清的" ✓（同一个病根第三次 ✗）。
        // 现在过滤全在 Kotlin 里做 ✓（想怎么写都行 ✓，不用跟解释器打架 ✓）。
        val serverPids = procRows.mapNotNull { (pid, _, pair) ->
            val (name, cmd) = pair
            if (!name.matches(Regex("^(psmux|pmux|tmux)\\.exe$", RegexOption.IGNORE_CASE))) return@mapNotNull null
            // 会话名就是 `server -s` 后面那个词 ✓（路径里就算有空格也不影响 ✓，
            // 因为我们找的是 `-s ` 之后到下一个空格为止 ✓）。
            val session = cmd.substringAfter("server -s ", "").substringBefore(' ').trim()
            val isOurs = session.isNotEmpty() && prefixes.any { session.startsWith(it) }
            val isWarm = session == "__warm__"
            if (isOurs || isWarm) pid else null
        }.distinct()

        var trees = 0
        var kidsTotal = 0
        serverPids.forEach { pid ->
            val n = killTree(pid)
            if (n > 0) {
                kidsTotal += n
                trees++
            }
        }

        // ⭐⭐ **收掉"测试起的Server服务端"孤儿** ✓✓（2026-09-27 加 ✓，实测复现过 ✓）。
        //
        // 为什么会有这种东西 ✗：`DaemonE2ETest` 会以**独立进程**启动发行版 ✓
        //（`daemon.bat --ws-port … --pin … --session …` ✓），它自己**有** `killTree` ✓ ——
        // 但那只在用例**正常收尾**时跑得到 ✓。**测试 JVM 一旦被硬杀**（改到一半 Ctrl-C ✓、
        // 构建被中断 ✓、机器卡住 ✓），`@AfterTest` 根本不会执行 ✗ → 那个Server服务端**变成孤儿** ✓✓：
        // 还在监听一个端口 ✓、还占着几百 MB ✓，而**没有任何人知道它在那儿** ✓
        //（实测抓到一个 `--ws-port 52792 --session aircontrol-reconnect-1508` 的 java ✓，
        //  测试结束后很久还活着 ✓）。
        //
        // 怎么认出它 ✓：它启动时被显式塞了 **`-Duser.home=<临时目录>`** ✓、
        // 那个临时目录的名字是 `Files.createTempDirectory("aircontrol-test-home")` ✓ ——
        // 于是命令行里**必然**有 `aircontrol-test-home` ✓✓（实测：命令行 3867 字符 ✓，
        // 这个标记在里面 ✓）。**身份判据只有这一个** ✓ —— 窄到不会误伤用户自己跑的Server服务端 ✓
        //（用户那台是 `-Duser.home=C:\Users\<他>` ✓，不带这个标记 ✓）。
        val orphanDaemons = procRows
            // 只看 java 那两个名字 ✓（Server服务端就是 java 起的 ✓）——
            // 解构成 `(name, _)`：用不到的 `cmd` 别声明 ✗（Kotlin 会报
            // "Variable 'cmd' is never used" ✓，这种警告留着会把真的警告淹掉 ✓）。
            .filter { (_, _, pair) ->
                val (name, _) = pair
                // ⚠️⚠️ **`java` 也要认** ✗✓（2026-10-03 修 ✓✓）——
                //   原来只有 `java.exe` / `javaw.exe` ✗，那是 **Windows 的进程名** ✓；
                //   macOS / Linux 上叫 **`java`** ✓ ⇒ ★ 在 macOS 上这里**一个都匹配不到** ✗✓，
                //   于是这条收尾**整条都是死的** ✓（实测：跑完全量测试，12 个进程一个没少 ✓）。
                name.equals("java.exe", ignoreCase = true) ||
                    name.equals("javaw.exe", ignoreCase = true) ||
                    name.equals("java", ignoreCase = true)
            }
            // 身份判据：`--home` 指向**测试的临时目录** ✓（见上面长注释 ✓）
            //
            // ⚠️⚠️ **标记不止一个** ✗✓（2026-10-03 修 ✓✓ —— 原来只认 `aircontrol-test-home` ✓，
            //   而实测现在【三套名字同时在用】✓）：
            //     · `aircontrol-test-home` —— 那条重连用例显式塞的 `-Duser.home=<临时目录>` ✓（Windows ✓）
            //     · `test-instance-home`  —— gradle 给**所有**测试 JVM 设的默认 InstanceHome ✓
            //       （`daemon/build.gradle.kts` 上面那句 systemProperty ✓）
            //     · `acp-e2e…` ／ `aircontrol-askfile…` ／ `aircontrol-askttl…` ／ `junit…`
            //       —— 各 E2E 用例自己的 sandbox ✓（`Files.createTempDirectory(…)` ✓）
            //   ⇒ 只认一个 ⇒ 剩下的**全漏** ✗✓（实测那 12 个：三个 test-instance-home ✓
            //      ＋ 两个 acp-e2e ✓ ＋ 一个 junit ✓ ＋ 两个 askfile/askttl ✓）。
            //
            // ⚠️ 顺带要求命令行里**有 `--home`** ✗✓：这些标记单独出现（比如某个无关的 java ✓）
            //   不该被杀 ✓ —— 我们的服务端**一定**带 `--home` ✓（见 Main.kt ✓）。
            .filter { (_, _, pair) ->
                val cmd = pair.second
                cmd.contains("--home") &&
                    TEST_HOME_MARKERS.any { m -> cmd.contains(m) }
            }
            .map { it.first }
        var orphans = 0
        orphanDaemons.forEach { pid ->
            killTree(pid)
            orphans++
        }

        if (ours.isEmpty() && serverPids.isEmpty() && orphanDaemons.isEmpty()) {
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
        println(
            "[test] 清掉测试留下的会话 $killed/${ours.size} 个（psmux 是一个会话一个 server 进程）" +
                "；另收掉服务器进程树 $trees 棵 / 后代 $kidsTotal 个" +
                "；孤儿Server服务端 $orphans 个" +
                "（⚠️ `kill-session` **不收会话里的 shell** —— 所以必须自己杀树 ✓；" +
                "⚠️ 测试 JVM 被硬杀时它起的Server服务端会活下来 ✓ —— 所以这里按 " +
                "`aircontrol-test-home` 标记收 ✓）",
        )
    }
}


// ══════════════════════════════════════════════════════════════════════════════
// **再挂一段收尾：把测试起的 `admin` 窗口进程也收掉** ✓✓（2026-10-03 加 ✓，用户点名两次 ✓）
//
// ## 现场（用户原话的意思 ✓）
//
// > 怎么回事，怎么会重复启动那么多服务端，进程泄露了。
//
// 实测（2026-10-03 ✓）：跑一次全量 `:daemon:test`，留下 **3 个 `admin` 窗口** ✗ ——
// 它们的 home 落在**测试临时目录**（`…/daemon/build/test-instance-home` ／
// `…/aircontrol-askfile…` ／ `…/aircontrol-askttl…` ✓）⇒ **测试 JVM 结束了，那些窗口照样活着** ✓
// （每个 ~190 MB ＋ **483~634 CPU-秒** ✗ —— 这台机器只有 4 个逻辑核 ✓，攒几个就"什么都慢" ✓）。
//
// ## 为什么上面那个 `cleanupMuxSessions` 盖不住它 ✗
//
// 那个任务清的是 **tmux/psmux 会话** ✓；而这些是**独立的窗口进程**（`MainKt admin` ✓），
// 跟会话没关系 ✓ ⇒ 会话清干净了，窗口照样活着 ✓✓。
//
// ## 为什么复用 `scripts/kill-stray-daemons.sh` 而不是自己扫进程 ✗✓
//
// 本仓那条老规矩：「**扫进程表是平台相关的，而且认错了会杀错人**」✓✓。
// 那把工具已经**只认两种东西** ✓：**我们自己的进程**（`MainKt` ✓）＋ **home 落在测试/临时目录**
// ✓ —— 用户自己那份服务端（home 是 `~/.aircontrol` ✓）和**别人的程序**都不碰 ✓。
// 配套还有 `scripts/check-leaked-test-daemons.sh`（同一条判据的"照妖镜"版 ✓，已接进 `check-all.sh` ✓）。
// ⚠️ **`isIgnoreExitValue = true`**：清理失败**不该让测试任务再多红一次** ✗（它本来就已经在收尾了 ✓）。
// ══════════════════════════════════════════════════════════════════════════════
/**
 * **测试临时 home 的标记** ✓✓（2026-10-03 加 ✓ —— 见 `cleanupMuxSessions` 里的长注释 ✓）。
 *
 * ⚠️ 为什么是【一张表】而不是一个词 ✗✓：实测现在**三套名字同时在用** ✓ ——
 * 只认一个 ⇒ 剩下的**全漏** ✗（那正是"跑了收尾却报 0 个"的原因 ✓）。
 * ⚠️ 加新用例时若又用了新目录名 ⇒ **记得往这里加** ✗✓（或者用 `Files.createTempDirectory("aircontrol-…")` ✓）。
 */
val TEST_HOME_MARKERS = listOf(
    "aircontrol-test-home",
    "test-instance-home",
    "acp-e2e",
    "aircontrol-askfile",
    "aircontrol-askttl",
    "junit",
)

tasks.named("cleanupMuxSessions") {
    doLast {
        // ⚠️⚠️ **私有的测试 tmux server 也要收** ✗✓（2026-10-03 加 ✓✓ —— 有实测量着 ✓）
        //
        // 测试现在跑在 `tmux -L aircontrol-test` 上 ✓（见 `TestTmux` ✓）——
        // ★ 而那只是把残留【从一个 server 搬到另一个】✗：
        //   实测一次全量后，那个私有 server 里攒了 **17 条**会话，没人清 ✓✓。
        // ⇒ 所以这里补一刀 ✓（`kill-server` 一次收干净 ✓；没有这个 server 时它会失败 ✓，
        //   所以 `isIgnoreExitValue = true` ✓）。
        runCatching {
            exec {
                commandLine("tmux", "-L", "aircontrol-test", "kill-server")
                isIgnoreExitValue = true
            }
        }
        runCatching {
            exec {
                commandLine("bash", "scripts/kill-stray-daemons.sh", "--kill")
                workingDir = rootProject.projectDir
                isIgnoreExitValue = true
            }
        }
    }
}

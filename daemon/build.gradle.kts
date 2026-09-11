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
}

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

tasks.test {
    useJUnitPlatform()
    // Gradle 默认给测试 JVM 加 -Djava.awt.headless=true，Robot 截图会失败
    systemProperty("java.awt.headless", "false")
    // 重连用例要以独立进程启动 daemon 发行版
    dependsOn(tasks.installDist)
}

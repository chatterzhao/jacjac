/**
 * 终端模拟器核心（vendored）。
 *
 * 源码来自 Termux `terminal-emulator` 模块，**Apache-2.0**（见 vendor/…/README.md）。
 * 它是纯 Java 的 VT 模拟器：把 PTY 的字节流执行成字符网格。
 *
 * 为什么要一份独立的共享源码目录：**同一份核心要跑在两端**——
 * - 执行端 daemon（JVM）：维护权威屏幕状态，用于重连重绘与脏行差量推送
 * - 控制端 App（Android）：渲染手机屏幕
 * 见 docs/terminal-pipe-design.md §6.6。
 */
plugins {
    kotlin("jvm")
}

// 共享源码：vendored 的原样代码 + 我们的兼容层（Android 构建也挂这两份）
sourceSets {
    main {
        java.srcDir("../vendor/termux-terminal-emulator/java")
        java.srcDir("../vendor/termux-terminal-emulator/compat/java")
        // JVM 专用垫片（android.util.Base64）；Android 用系统真类，不挂这里
        java.srcDir("src/jvmShim/java")
    }
}

dependencies {
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(17)
}

tasks.test {
    useJUnitPlatform()
}

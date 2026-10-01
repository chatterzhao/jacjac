/**
 * 终端模拟器核心（vendored）。
 *
 * 源码来自 Termux `terminal-emulator` 模块，**Apache-2.0**（见 vendor/…/README.md）。
 * 它是纯 Java 的 VT 模拟器：把 PTY 的字节流执行成字符网格。
 *
 * 主使用者是**Client客户端 App**（把字节渲染成手机屏幕）。
 * daemon 在生产路径上**不用它**——屏幕的权威在 tmux，daemon 只搬字节；
 * 它只在测试里被用来核对管道（见 docs/terminal-pipe-design.md §5.1 职责边界）。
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

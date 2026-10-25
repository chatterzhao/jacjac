buildscript {
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/public")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://mirrors.tencent.com/nexus/repository/maven-tencent/")
        google()
        mavenCentral()
    }
    dependencies {
        // Kuikly 插件不在 plugin portal，走 buildscript classpath
        classpath("com.tencent.kuikly-open:core-gradle-plugin:2.29.2-2.1.21")
    }
}

plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.library")
    id("com.google.devtools.ksp")
}

apply(plugin = "com.tencent.kuikly-open.kuikly")

val kuiklyVersion = "2.29.2-2.1.21"

kotlin {
    androidTarget()

    // ── iOS 目标 ✓（2026-09-30 加 ✓，roadmap Phase E 那条 `iOS Client客户端 ⬜` 的第一块 ✓）──
    //
    // ⚠️ **只声明这两个** ✗✓（刻意不声明 `iosX64` ✓）：`iosX64` 是**Intel Mac 的模拟器** ✓，
    //   而参考项目的 Podfile 里也写着 `EXCLUDED_ARCHS[sdk=iphonesimulator*] = 'i386 x86_64'` ✓
    //   ⇒ 这台是 Apple Silicon ✓，模拟器只需要 `iosSimulatorArm64` ✓。
    //   **多声明一个就多一份编译时间** ✓（Kotlin/Native 没有增量编译那么快 ✗），
    //   等真要在 Intel Mac 上开发时再加 ✓（那时 `iosX64()` 一行就够 ✓）。
    //
    // `iosArm64` ＝ 真机 ✓；`iosSimulatorArm64` ＝ 这台机器上的模拟器 ✓。
    iosArm64()
    iosSimulatorArm64()

    // ⭐ **给两个 iOS target 各生成一个 framework** ✓✓（2026-09-30 加 ✓）——
    // 这是"iOS 能在模拟器里跑起来"的**前提** ✓：Swift 那边总得有个东西可 `import` ✓。
    //
    // ⚠️ `isStatic = true`（静态框架 ✓）：Kotlin/Native 的**动态**框架还要额外处理
    //   "怎么把 .framework 嵌进 app 包、怎么跟着一起签名" ✓，静态的省掉一整摊事 ✓；
    //   本项目只有一个 framework ✓，不存在多框架重复符号那条顾虑 ✓。
    //
    // ⚠️ `baseName = "Shared"` ✓：Swift 里就是 `import Shared` ✓ ——
    //   **这个名字定了就别改** ✗（Xcode 工程的链接配置跟着它走 ✓，改了要两边一起改 ✓）。
    //
    // ⚠️ 这里再写一次 `iosArm64()` / `iosSimulatorArm64()` 是**故意的** ✓：
    //   KMP 里重复声明同一个 target 是幂等的（拿到的是同一个 ✓），
    //   而这样写能让"目标 + 它的产物"挨在一起 ✓（官方样板就是这个写法 ✓）。
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation("com.tencent.kuikly-open:core:$kuiklyVersion")
                implementation("com.tencent.kuikly-open:core-annotations:$kuiklyVersion")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
                // ⚠️ 3.2.3 是**仍兼容 Kotlin 2.1.21** 的最新线 ✓（2026-10-23 查证）：
                //   3.3+ 的 stdlib 已是 2.2.21、3.6.0 是 2.3.21 ⇒ 想再升要先升 Kotlin + Kuikly。
                implementation("io.ktor:ktor-client-core:3.2.3")
                implementation("io.ktor:ktor-client-websockets:3.2.3")
            }
        }
        // 测试源集。**这套合并规则值得钉住**：它在 daemon 与 app 里**各有一份**
        //（`AcpClient.appendOrReplace` / `DeviceSession.mergeAcpEvent`），
        // 两份悄悄漂移过一次，表现是"界面条数对不上原始条数"（161 vs 140 那次疑问）。
        val commonTest by getting {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        // Android 单元测试（JVM 上跑）：用来验 UDP 扫描器这种"真 socket"逻辑
        val androidUnitTest by getting {
            dependencies {
                implementation(kotlin("test"))
                // ⭐ **一个真的 WebSocket Server服务端** ✓✓（2026-10-25 加 ✓，只给测试 ✓）——
                //   为了验 `/screen` 通道的「**补要能力状态**」✓（`ScreenChannelCapabilityRetryTest` ✓）。
                //   为什么非得有个真 Server ✗：那条逻辑的输入是"**服务端 attach 那一帧丢了**"✓，
                //   而这在真机上**没法按需复现** ✓（丢了才丢 ✓）⇒ 只能让测试自己造一个
                //   "**先不发、等它来问再发**"的 Server ✓ —— 那正是丢帧的样子 ✓。
                //   ⚠️ 版本与 client 对齐（3.2.3 ✓）：两代混用在 JVM 上会抢 ktor-io ✗。
                implementation("io.ktor:ktor-server-cio:3.2.3")
                implementation("io.ktor:ktor-server-websockets:3.2.3")
            }
        }
        val androidMain by getting {
            // 终端模拟器核心：与 daemon 侧共用同一份源码（见 docs/terminal-pipe-design.md）
            // — vendored 的 Termux 实现（Apache-2.0）+ 我们的 Kotlin 封装 TerminalScreen。
            // Android 上不需要 JVM 垫片：android.jar 里有真的 Base64 / KeyEvent。
            kotlin.srcDir("../../term/src/main/kotlin")
            dependencies {
                // 用 CIO 而非 OkHttp：OkHttp 引擎不支持 maxFrameSize 切换，
                // 而截图帧是几百 KB 的 base64，超过默认 64KB 上限
                implementation("io.ktor:ktor-client-cio:3.2.3")
                // Kuikly 的 context 线程调度器（postToKuikly 要用；见 KuiklyThread.android.kt）
                implementation("com.tencent.kuikly-open:core-render-android:$kuiklyVersion")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
                // 通知与前台服务（minSdk 24 需要 NotificationCompat 而非 API 26+ 的 Builder）
                implementation("androidx.core:core-ktx:1.13.1")
            }
        }
        // ⚠️ **iOS 不挂 vendored 的终端模拟器** ✗✓：那份 Termux 实现是 **Java** ✓
        //（`vendor/termux-terminal-emulator/java` ✓）—— Kotlin/Native **编不了 Java** ✗。
        // ⇒ iOS 的终端要在**原生侧**另做一套（Swift），这条路记在 docs/terminal-pipe-design.md ✓。
        //   这一轮先把**非终端**的平台层补上 ✓（存储 / 剪贴板 / 打开链接 / 证书固定…✓）。
        //
        // ⚠️⚠️ **`iosMain` 必须自己建** ✗✓（2026-09-30 实测踩到 ✓）：
        //   这里原本写的是 `val iosMain by getting` ✗ ⇒ 构建**当场失败** ✓：
        //       `KotlinSourceSet with name 'iosMain' not found.`
        //   ⇒ 也就是说**默认层级模板在这套组合下没有自动建它** ✓（Kotlin 2.1.21 ＋ Kuikly 插件 ✓）。
        //   参考项目 `references/deepseek-harness-mobile/shared/build.gradle.kts` 里
        //   正是 `by creating` 手建的 ✓✓ —— **原来那不是啰嗦，是必须** ✓。
        //   教训：`by getting` 假设"平台会帮我建好" ✗，而**这个假设要实测** ✓，不能照直觉写 ✓。
        val iosMain by creating {
            dependsOn(commonMain)
            dependencies {
                // ⚠️ **iOS 上只有 Darwin 引擎能用** ✓（CIO 是 JVM 的 ✓、OkHttp 是 Android 的 ✓）。
                //   它同时提供 WebSocket ✓ —— 而截图帧是几百 KB 的 base64 ✓，
                //   所以 `airWebSocketClient` 那边仍然要设 `maxFrameSize` ✓（见 iosMain 那份 ✓）。
                implementation("io.ktor:ktor-client-darwin:3.2.3")
            }
        }
        // 两个 iOS target 都要挂到它上面（不挂的话 actual 找不到 ✓ —— 那会报"缺 actual" ✓）
        val iosArm64Main by getting { dependsOn(iosMain) }
        val iosSimulatorArm64Main by getting { dependsOn(iosMain) }
    }
}

android {
    namespace = "dev.aircontrol.app"
    compileSdk = 36

    // 同一份 vendored 源码（Android 用系统真的 Base64/KeyEvent，不挂 JVM 垫片）
    sourceSets["main"].java.srcDirs(
        "../../vendor/termux-terminal-emulator/java",
        "../../vendor/termux-terminal-emulator/compat/java",
    )

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // KSP 处理器：@Page 页面注册
    //
    // ⚠️ **每个 target 都要单独加一次** ✗✓（2026-09-30 加 iOS ✓）：KSP 是**按 target 生成**的 ✓，
    //   只给 `kspAndroid` 的话，iOS 那边**不会有 `KuiklyCoreEntry`** ✓ ⇒ 表现是
    //   "App 起来了、页面一片空白" ✗（不报错 ✓ —— 本仓最忌讳的那类 ✓）。
    //   照参考项目 `references/deepseek-harness-mobile/shared/build.gradle.kts` 的接法 ✓。
    add("kspAndroid", "com.tencent.kuikly-open:core-ksp:$kuiklyVersion")
    add("kspIosArm64", "com.tencent.kuikly-open:core-ksp:$kuiklyVersion")
    add("kspIosSimulatorArm64", "com.tencent.kuikly-open:core-ksp:$kuiklyVersion")
    add("compileOnly", "com.tencent.kuikly-open:core-ksp:$kuiklyVersion")
}

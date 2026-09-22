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
        classpath("com.tencent.kuikly-open:core-gradle-plugin:2.24.0-2.1.21")
    }
}

plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.library")
    id("com.google.devtools.ksp")
}

apply(plugin = "com.tencent.kuikly-open.kuikly")

val kuiklyVersion = "2.24.0-2.1.21"

kotlin {
    androidTarget()

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation("com.tencent.kuikly-open:core:$kuiklyVersion")
                implementation("com.tencent.kuikly-open:core-annotations:$kuiklyVersion")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
                implementation("io.ktor:ktor-client-core:3.0.3")
                implementation("io.ktor:ktor-client-websockets:3.0.3")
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
        val androidMain by getting {
            // 终端模拟器核心：与 daemon 侧共用同一份源码（见 docs/terminal-pipe-design.md）
            // — vendored 的 Termux 实现（Apache-2.0）+ 我们的 Kotlin 封装 TerminalScreen。
            // Android 上不需要 JVM 垫片：android.jar 里有真的 Base64 / KeyEvent。
            kotlin.srcDir("../../term/src/main/kotlin")
            dependencies {
                // 用 CIO 而非 OkHttp：OkHttp 引擎不支持 maxFrameSize 切换，
                // 而截图帧是几百 KB 的 base64，超过默认 64KB 上限
                implementation("io.ktor:ktor-client-cio:3.0.3")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
                // 通知与前台服务（minSdk 24 需要 NotificationCompat 而非 API 26+ 的 Builder）
                implementation("androidx.core:core-ktx:1.13.1")
            }
        }
    }
}

android {
    namespace = "dev.aircontrol.app"
    compileSdk = 34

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
    add("kspAndroid", "com.tencent.kuikly-open:core-ksp:$kuiklyVersion")
    add("compileOnly", "com.tencent.kuikly-open:core-ksp:$kuiklyVersion")
}

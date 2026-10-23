plugins {
    id("com.android.application")
    kotlin("android")
}

/**
 * 版本号的**唯一源头**：`shared` 模块里的 `CLIENT_VERSION`。
 *
 * 为什么不各写各的：写两处就一定会漂——已经漂过一次了（见 defaultConfig 的注释）。
 * 这里直接读源码，代价是一个正则，换来的是"再也对不上"这件事在结构上不可能发生。
 */
val aircontrolVersion: String = run {
    val src = file("../shared/src/commonMain/kotlin/dev/aircontrol/app/protocol/AirMessage.kt")
    check(src.isFile) { "找不到版本源头文件：${src.path}" }
    Regex("""const val CLIENT_VERSION: String = "([^"]+)"""")
        .find(src.readText())
        ?.groupValues?.get(1)
        ?.takeIf { it.isNotBlank() }
        ?: error("${src.path} 里没有 CLIENT_VERSION")
}

/**
 * Android 要求 `versionCode` **单调递增**，否则系统不认这是新版本
 * （原先恒为 1，等于永远不告诉系统"我更新了"）。
 * 由语义化版本折算：主×10000 + 次×100 + 修订。`0.1.5` → `105`，`0.10.0` → `1000`。
 */
val aircontrolVersionCode: Int = aircontrolVersion
    .substringBefore('-')
    .split('.')
    .take(3)
    .mapIndexed { i, part -> (part.toIntOrNull() ?: 0) * intArrayOf(10_000, 100, 1)[i] }
    .sum()

android {
    namespace = "dev.aircontrol.app.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.aircontrol.app"
        minSdk = 24
        targetSdk = 35
        // 版本号**从唯一源头读**——shared 里的 CLIENT_VERSION。
        //
        // 这里曾经写死 `versionName = "0.0.1"`，而 App 内部早就 0.1.x 了。
        // 结果：**安装界面显示 0.0.1、装完打开显示 0.1.5**，用户完全懵
        // （实测被反馈过）。改成从源码解析，**结构上不可能再对不上**。
        versionCode = aircontrolVersionCode
        versionName = aircontrolVersion
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":shared"))
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.tencent.kuikly-open:core-render-android:2.29.2-2.1.21")
    // 终端控件自持 WebSocket，连 daemon 的 /term
    // 同 shared：3.2.3 是 Kotlin 2.1.21 能读的最新 Ktor 线（3.3+ 要 Kotlin 2.2.21）
    implementation("io.ktor:ktor-client-core:3.2.3")
    implementation("io.ktor:ktor-client-cio:3.2.3")
    implementation("io.ktor:ktor-client-websockets:3.2.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    // 扫码配对（ADR-5）。**Apache-2.0**，符合项目的许可红线；
    // Kuikly 官方 18 个模块里没有相机/扫码，只能走平台库。
    // 选它是因为它自带一个现成的扫码 Activity——我们只需要调起它并拿回字符串，
    // 不必自己写 CameraX + 解码。
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}

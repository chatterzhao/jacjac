plugins {
    kotlin("jvm")
    kotlin("plugin.serialization") version "2.0.21"
    application
}

// ⚠️⚠️ **协议只有一份** ✓✓（2026-09-30 收口 ✓）——
//
// 本模块原来自己复制了一份 `protocol/AirMessage.kt` ✓，文件头上还写着
// `// Phase 0 复制自 daemon，Phase 1 抽公共模块` ✓ —— **这就是那个 Phase 1** ✓。
//
// 为什么必须收 ✗✓：实测两份的 `@SerialName` 集合会**各自漂移** ✓
//（2026-09-30：应用侧 47 个、本模块 46 个，差的正是新加的 `awaiting_approval` ✓）——
// 更要命的是**Server服务端的 E2E 测试用的是本模块** ✓ ⇒ 应用侧改协议，**测试根本覆盖不到** ✓✓
//（"测试绿着"和"协议对得上"不是一回事 ✓）。
//
// 做法 ✓：直接**编应用侧那一份** ✓ —— 它的包名与本模块原来用的**完全相同** ✓
//（`dev.aircontrol.app.protocol` ✓），而且**只依赖 kotlinx-serialization** ✓（零 Kuikly ✓），
// 内容上还是原来的**严格超集** ✓ ⇒ 是**替换**，不是"再来一份" ✓。
// ⇒ 从此**不可能再漂** ✓，而且Server服务端 E2E 测的就是**应用真正在用的那份协议** ✓✓。
sourceSets {
    main {
        kotlin.srcDir(rootProject.file("app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol"))
    }
}

dependencies {
    // ⚠️ 同 daemon：Ktor 2.3.12 带 Netty 4.1.111（OSV 一串已知漏洞）⇒ 用 BOM 钉到 4.1.139 ✓
    implementation(platform("io.netty:netty-bom:4.1.139.Final"))

    // PoC 阶段Client客户端共享逻辑仅做协议编码测试，UI 渲染在 WebView 内
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // ⚠️ 2.3.12 有 CVE-2024-49580（HttpCache 响应信息泄露，< 2.3.13）⇒ 升到 2.3.13 ✓
    implementation("io.ktor:ktor-client-core:2.3.13")
    implementation("io.ktor:ktor-client-cio:2.3.13")
    implementation("io.ktor:ktor-client-websockets:2.3.13")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.1")
    // 集成测试内嵌 ktor server 做协议桩
    testImplementation(platform("io.netty:netty-bom:4.1.139.Final"))
    testImplementation("io.ktor:ktor-server-core:2.3.13")
    testImplementation("io.ktor:ktor-server-websockets:2.3.13")
    testImplementation("io.ktor:ktor-server-netty:2.3.13")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.1")
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("dev.aircontrol.client.PocSmokeKt")
}

tasks.test {
    useJUnitPlatform()
}


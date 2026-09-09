plugins {
    kotlin("jvm")
    kotlin("plugin.serialization") version "2.0.21"
    application
}

dependencies {
    // PoC 阶段控制端共享逻辑仅做协议编码测试，UI 渲染在 WebView 内
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("io.ktor:ktor-client-core:2.3.12")
    implementation("io.ktor:ktor-client-cio:2.3.12")
    implementation("io.ktor:ktor-client-websockets:2.3.12")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.1")
    // 集成测试内嵌 ktor server 做协议桩
    testImplementation("io.ktor:ktor-server-core:2.3.12")
    testImplementation("io.ktor:ktor-server-websockets:2.3.12")
    testImplementation("io.ktor:ktor-server-netty:2.3.12")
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

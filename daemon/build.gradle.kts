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
    testImplementation(kotlin("test"))
    // 真实链路 E2E：daemon 起真服务，用 client 的 AirSession 驱动
    testImplementation(project(":client"))
    testImplementation("io.ktor:ktor-client-core:2.3.12")
    testImplementation("io.ktor:ktor-client-cio:2.3.12")
    testImplementation("io.ktor:ktor-client-websockets:2.3.12")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.1")
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("dev.aircontrol.daemon.MainKt")
}

tasks.test {
    useJUnitPlatform()
    // Gradle 默认给测试 JVM 加 -Djava.awt.headless=true，Robot 截图会失败
    systemProperty("java.awt.headless", "false")
    // 重连用例要以独立进程启动 daemon 发行版
    dependsOn(tasks.installDist)
}

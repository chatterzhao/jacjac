plugins {
    kotlin("jvm")
}

dependencies {
    // PoC 阶段控制端共享逻辑仅做协议编码测试，UI 渲染在 WebView 内
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(17)
}

tasks.test {
    useJUnitPlatform()
}

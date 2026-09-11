pluginManagement {
    // 本机代理会劫持 repo.maven.apache.org 的 TLS，直连 JVM 握手失败，统一走国内镜像
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/public")
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/public")
        mavenCentral()
    }
}

rootProject.name = "aircontrol"
include(":daemon")
include(":client")
include(":term")

/**
 * 仓库配置：**国内镜像只给本机用，CI 上不加**。
 *
 * ## 为什么这么分
 *
 * 镜像那几行是给**本机的代理**准备的 —— 它会劫持 `repo.maven.apache.org` /
 * `dl.google.com` 的 TLS，直连握手失败，所以本机必须优先走镜像。
 *
 * 但 CI 上没有那个代理，把镜像排在官方仓库前面**只会多两层不确定性**：
 * 实测 CI 上 `app` 构建因为 KSP 插件解析失败而挂（`com.google.devtools.ksp`
 * 在**所有**列出的仓库里都"找不到"），而**同一个 runner 上根构建是正常的** ——
 * 根构建用的就是官方仓库。
 *
 * 所以：**在 CI 上只用官方仓库**。要强制打开镜像（比如本机没有代理、但想走镜像）
 * 设 `AIRCONTROL_CN_MIRRORS=1`；要强制关掉设 `=0`。
 *
 * ⚠️ 判断表达式在下面**写了两遍**，不是偷懒：Gradle 的 `pluginManagement {}` 是
 * 特殊作用域，在源码里被单独摘出去先求值，**脚本顶层的 val 在里面根本看不到**
 *（实测踩到：`Unresolved reference: useCnMirrors`，编译期就挂）。
 */

pluginManagement {
    // 见文件头的说明：本机（有代理）走镜像，CI 走官方仓库
    val cnMirrors = System.getenv("AIRCONTROL_CN_MIRRORS")?.let { it != "0" }
        ?: (System.getenv("CI") != "true")

    repositories {
        if (cnMirrors) {
            maven("https://maven.aliyun.com/repository/gradle-plugin")
            maven("https://maven.aliyun.com/repository/public")
            maven("https://maven.aliyun.com/repository/google")
            maven("https://mirrors.tencent.com/nexus/repository/maven-tencent/")
        }
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    // 同上（这里其实能读到顶层 val，但两处保持一致更好读）
    val cnMirrors = System.getenv("AIRCONTROL_CN_MIRRORS")?.let { it != "0" }
        ?: (System.getenv("CI") != "true")

    repositories {
        if (cnMirrors) {
            maven("https://maven.aliyun.com/repository/public")
            maven("https://maven.aliyun.com/repository/google")
            maven("https://mirrors.tencent.com/nexus/repository/maven-tencent/")
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "aircontrol-app"
include(":shared")
include(":androidApp")

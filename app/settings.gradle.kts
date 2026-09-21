/**
 * 仓库配置：**插件仓库和依赖仓库要分开对待**。
 *
 * ## pluginManagement —— CI 上不加国内镜像
 *
 * 那几行镜像是给**本机的代理**准备的（它会劫持 `repo.maven.apache.org` /
 * `dl.google.com` 的 TLS）。CI 上没那个代理，把镜像排在官方仓库前面**只会多两层
 * 不确定性**：实测 CI 上 app 构建因为 KSP 插件解析失败而挂
 *（`com.google.devtools.ksp` 在**所有**列出的仓库里都"找不到"），
 * 而同一个 runner 上根构建（只用官方仓库）是正常的。去掉镜像后 KSP 立刻好了。
 *
 * ## dependencyResolutionManagement —— 腾讯镜像**必须留着**
 *
 * 因为 **Kuikly 的包只在腾讯的镜像上有**。实测 `com.tencent.kuikly-open:core`
 * 的 pom：
 *
 *     mirrors.tencent.com/nexus/repository/maven-tencent  → 200
 *     Maven Central / Google Maven / 阿里云                → 404
 *
 * 把它去掉，Android 构建就会挂在
 * `Could not find com.tencent.kuikly-open:core-render-android` —— 实测踩到。
 *
 * 可用 `AIRCONTROL_CN_MIRRORS=1/0` 强制开关插件仓库那部分。
 *
 * ⚠️ 判断表达式在下面**写了两遍**，不是偷懒：Gradle 的 `pluginManagement {}` 是
 * 特殊作用域，会在源码里被单独摘出去先求值，**脚本顶层的 val 在里面看不到**
 *（实测踩到：`Unresolved reference: useCnMirrors`，编译期就挂）。
 */

pluginManagement {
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
    // 同样写一遍（见文件头说明）
    val cnMirrors = System.getenv("AIRCONTROL_CN_MIRRORS")?.let { it != "0" }
        ?: (System.getenv("CI") != "true")

    repositories {
        // ⚠️ 腾讯那个**不能只给本机**：Kuikly 的包只在它上面有（理由见文件头）
        maven("https://mirrors.tencent.com/nexus/repository/maven-tencent/")
        if (cnMirrors) {
            maven("https://maven.aliyun.com/repository/public")
            maven("https://maven.aliyun.com/repository/google")
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "aircontrol-app"
include(":shared")
include(":androidApp")

# Kuikly H5 可行性验证（Phase 0 控制端）

> 上游：[roadmap.md](roadmap.md) Phase 0、[architecture.md](architecture.md) 第 2 节
> 验证时间：2026-09-08，一次性 spike（`/tmp/kuikly-spike`，未入库）

## 1. 结论

**本机（无 Android SDK、无 Xcode）可以构建 Kuikly js-only 模块**——
插件 apply 成功，`kspKotlinJs` + `compileKotlinJs` 均 BUILD SUCCESSFUL。

手机端 App（Android/iOS 目标）仍需要 Android SDK 或真机，本机做不了。
H5 目标可作为**浏览器里的控制端验证载体**：同一套 Kuikly Kotlin DSL 业务代码，
换 host 即可跑手机端。

## 2. 版本选型

| 项 | 值 | 说明 |
|---|---|---|
| Kuikly | `2.24.0-2.1.21` | 腾讯镜像上唯一有真实制品的版本线 |
| Kotlin | `2.1.21` | 必须与 Kuikly 版本后缀一致 |
| 仓库 | `https://mirrors.tencent.com/nexus/repository/maven-tencent/` | `core-render-web` 只在此镜像，Maven Central 没有 |

> ⚠️ 腾讯镜像对**不存在**的路径也会返回 200 的 Nexus 目录页，用 `curl` 判断制品是否存在
> 必须打具体 `.pom`，不能打目录。`2.4.2-2.0.21` 就是这样的假阳性。

## 3. 必需的三处 workaround

1. **Maven 镜像**：本机代理劫持 `repo.maven.apache.org` 的 TLS，
   pluginManagement / dependencyResolutionManagement 必须前置阿里云
   `gradle-plugin` / `public` / `google` 与腾讯镜像。
2. **插件传递依赖 AGP**：`core-gradle-plugin` 依赖
   `com.android.tools.build:gradle:7.4.2`，需能从阿里云 google 镜像取到
   （**不需要**安装 Android SDK）。
3. **`compileOnly` 配置缺失**：插件假设工程里有 Android/Java 的 `compileOnly`
   配置，纯 KMP js 工程必须在 apply 插件**之前**手工建一个。

```kotlin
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
        classpath("com.tencent.kuikly-open:core-gradle-plugin:2.24.0-2.1.21")
    }
}

plugins {
    kotlin("multiplatform")
}

// Kuikly 插件假设工程里有 Android/Java 的 compileOnly 配置；纯 KMP js 工程需手工补
configurations.create("compileOnly")

apply(plugin = "com.tencent.kuikly-open.kuikly")

val kuiklyVersion = "2.24.0-2.1.21"

kotlin {
    js(IR) {
        browser()
        binaries.executable()
    }
    sourceSets {
        val jsMain by getting {
            dependencies {
                implementation("com.tencent.kuikly-open:core:$kuiklyVersion")
                implementation("com.tencent.kuikly-open:core-annotations:$kuiklyVersion")
                implementation("com.tencent.kuikly-open.core-render-web:base:$kuiklyVersion")
                implementation("com.tencent.kuikly-open.core-render-web:h5:$kuiklyVersion")
            }
        }
    }
}
```

> Kotlin 需升到 2.1.21，与主工程当前的 2.0.21 不一致。真要引入 Kuikly 客户端模块，
> 要么全仓升 Kotlin，要么把客户端独立成一个 Gradle 构建。

## 4. H5 入口的官方结构（Tencent-TDS/KuiklyUI `h5App`）

- `index.html` 需 `<div id="root"></div>`，并加载业务包
  （默认 `http://127.0.0.1:8083/nativevue2.js`）与 h5App 包；
- `Main.kt` 用 `KuiklyProcessor` + 一个 `KuiklyRenderViewDelegatorDelegate`
  实现创建 renderView（官方仓库的 `KuiklyRouter` 另带 SPA 路由，可不用）；
- 业务模块用 `webpackTask { outputFileName = "nativevue2.js" }` 出包，
  `binaries.executable()`。

## 5. 未完成（下一步）

1. 写最小 h5App：delegator + `index.html`，`jsBrowserDevelopmentWebpack` 出包；
2. 写 Kuikly 业务页：WebView(xterm.js) + Image(截图) + TextField(输入)；
3. 浏览器里验证（无头浏览器截图）；
4. Phase 0 原始验收口径仍要手机端——需要 Android SDK 或真机。

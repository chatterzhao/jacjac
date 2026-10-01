# Kuikly H5 可行性验证（Phase 0 Client客户端）

> ⛔ **本路径已否决，不是产品路线。** Client客户端走 Android 目标，见 [app-client.md](app-client.md)。
> 本文仅作 spike 存档：记录了当时的环境 workaround 与卡点，供后人查证。
>
> 上游：[roadmap.md](roadmap.md) Phase 0、[architecture.md](architecture.md) 第 2 节
> 验证时间：2026-09-08，一次性 spike（`/tmp/kuikly-spike`，未入库）

## 1. 结论

**本机（无 Android SDK、无 Xcode）可以跑通 Kuikly H5 的构建链路**：

| 里程碑 | 结果 |
|---|---|
| Kuikly 插件 apply（纯 KMP js 工程） | ✅ 无需 Android SDK |
| `compileKotlinJs` | ✅ BUILD SUCCESSFUL |
| `jsBrowserDevelopmentWebpack` | ✅ 产出 `shared.js` 4.6 MiB，含 core / render-web-base / render-web-h5 |
| jsdom 里加载产物 | ✅ `KuiklyProcessor` 初始化，`onCreatePageStart` 触发，`#root` 下建出页面容器 DOM |
| 页面 body 渲染出内容 | ❌ 卡在 H5 host 的 nvi 桥（见第 5 节） |

Client客户端 App（Android/iOS 目标）仍需要 Android SDK 或真机，本机做不了。

## 2. 版本选型

| 项 | 值 | 说明 |
|---|---|---|
| Kuikly | `2.24.0-2.1.21` | 腾讯镜像上唯一有真实制品的版本线 |
| Kotlin | `2.1.21` | 必须与 Kuikly 版本后缀一致 |
| 仓库 | `https://mirrors.tencent.com/nexus/repository/maven-tencent/` | `core-render-web` 只在此镜像，Maven Central 没有 |

> ⚠️ 腾讯镜像对**不存在**的路径也会返回 200 的 Nexus 目录页，用 `curl` 判断制品是否存在
> 必须打具体 `.pom`，不能打目录。`2.4.2-2.0.21` 就是这样被误判的（实际 404）。

## 3. 必需的 workaround

1. **Maven 镜像前置**：本机代理劫持 `repo.maven.apache.org` 的 TLS，
   pluginManagement / dependencyResolutionManagement 前置阿里云
   `gradle-plugin` / `public` / `google` 与腾讯镜像。
2. **插件传递依赖 AGP**：`core-gradle-plugin` 依赖
   `com.android.tools.build:gradle:7.4.2`，需能从阿里云 google 镜像取到
   （**不需要**安装 Android SDK）。
3. **`compileOnly` 配置缺失**：插件假设工程里有 Android/Java 的 `compileOnly`
   配置，纯 KMP js 工程必须在 apply 插件**之前**手工建一个。
4. **Node/Yarn 用系统的**：`nodejs.org` 与 corepack 的 yarn 都拉不动（代理证书），
   改用系统 node/npm（本机 npm registry 已是 npmmirror）：
   `kotlin.js.yarn=false` + `NodeJsRootExtension.download = false`。

```kotlin
// root build.gradle.kts
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsRootExtension
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsRootPlugin
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnPlugin
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnRootExtension

rootProject.plugins.withType(NodeJsRootPlugin::class.java) {
    rootProject.the<NodeJsRootExtension>().download = false
}
rootProject.plugins.withType(YarnPlugin::class.java) {
    rootProject.the<YarnRootExtension>().download = false
}
```

```kotlin
// 业务模块 build.gradle.kts
buildscript {
    repositories { /* 阿里云 gradle-plugin/public/google + 腾讯镜像 + google() */ }
    dependencies { classpath("com.tencent.kuikly-open:core-gradle-plugin:2.24.0-2.1.21") }
}

plugins { kotlin("multiplatform") }

// Kuikly 插件假设工程里有 Android/Java 的 compileOnly 配置；纯 KMP js 工程需手工补
configurations.create("compileOnly")
apply(plugin = "com.tencent.kuikly-open.kuikly")

kotlin {
    js(IR) { browser { webpackTask { outputFileName = "shared.js" } }; binaries.executable() }
    sourceSets {
        val jsMain by getting {
            dependencies {
                implementation("com.tencent.kuikly-open:core:2.24.0-2.1.21")
                implementation("com.tencent.kuikly-open:core-annotations:2.24.0-2.1.21")
                implementation("com.tencent.kuikly-open.core-render-web:base:2.24.0-2.1.21")
                implementation("com.tencent.kuikly-open.core-render-web:h5:2.24.0-2.1.21")
            }
        }
    }
}
```

> Kotlin 需升到 2.1.21，与主工程当前的 2.0.21 不一致。真要引入 Kuikly Client客户端模块，
> 要么全仓升 Kotlin，要么把Client客户端独立成一个 Gradle 构建。

## 4. 已验证的页面骨架

```kotlin
@Page("hello")
internal class HelloPage : Pager() {                 // 注意是 Pager，不是 BasePager
    override fun body(): ViewBuilder = {
        View { attr { size(320f, 200f); backgroundColor(Color.WHITE) }
            Text { attr { text("..."); fontSize(20f); color(Color.BLACK) } }
        }
    }
}
```

H5 host 入口（最小版，参考官方 `h5App`）：

```kotlin
class AirControlDelegator : KuiklyRenderViewDelegatorDelegate {
    private val delegate = KuiklyRenderViewDelegator(this)
    fun attach(containerId: String, pageName: String, pageData: Map<String, Any>, size: SizeI) {
        delegate.onAttach(containerId, pageName, pageData, size)
    }
}

fun main() {
    val d = AirControlDelegator()
    d.attach("root", "hello", emptyMap(), SizeI(window.innerWidth, window.innerHeight))
}
```

`index.html` 需要 `<div id="root"></div>` + `<script src="shared.js"></script>`。

## 5. 卡点：H5 host 的 nvi 桥

jsdom 里加载产物后，`#root` 下只建出 `<div style="position: relative;"></div>`，
页面 body 没渲染。日志：

```text
##### AirControl Kuikly H5 #####
KRPerformanceManager --onRenderContextInitFinish--
registerCallNative error, reason is: TypeError: Cannot read properties of undefined (reading 'tencent')
Uncaught [TypeError: tmp$ret$2.callKotlinMethod is not a function]
```

产物里 `KuiklyRenderContextHandler.init()` 直接调
`window.com.tencent.kuikly.core.nvi.registerCallNative(pageId, ...)`，
而该全局**不在产物里定义**（bundle 只引用、不定义）——需要 H5 host 侧提供
Kuikly 的 nvi 桥。官方 `h5App` 的 `index.html` 另加载 `nativevue2.js` + libpag，
桥可能由其中一个或 `core-render-web/h5` 的非 Kotlin JS 资源提供，**待查**。

## 6. 下一步

1. 找到并引入 Kuikly H5 的 nvi 桥（决定 `window.com.tencent.kuikly.core.nvi` 从哪来）；
2. 页面渲染通后，再做业务页：WebView(xterm.js) + Image(截图) + TextField(输入)；
3. 无头浏览器截图验证；
4. Phase 0 原始验收口径仍要Client客户端——需要 Android SDK 或真机。

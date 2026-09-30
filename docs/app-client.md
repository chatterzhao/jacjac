# Kuikly Client客户端Client客户端（`app/`）

> 上游：[roadmap.md](roadmap.md) Phase 0、[architecture.md](architecture.md) 第 2 节、
> [protocol.md](protocol.md)、[references.md](references.md)
> 实现模式对标 `references/deepseek-harness-mobile`（DSH Mobile）。
>
> ⚠️ **本文第 3 节的「终端用等宽 Text」结论已推翻**：
> 参考项目接的是 RPC 事件流，本来就不是终端；我们承诺的是终端级透明渲染，
> 必须走 PTY + 真终端模拟器。分析见 [terminal-pipe-design.md](terminal-pipe-design.md)。

## 1. 定位

Phase 0 的Client客户端：手机 App 连 daemon，发命令、看终端、看截图。
技术栈 **Kuikly + Kotlin（KMP）**，Client客户端 **Android**。
（`docs/kuikly-h5-feasibility.md` 记录的是被否决的 H5 验证路径，不是产品路线。）

## 2. 结构

```text
app/                          # 独立 Gradle 构建（Kotlin 2.1.21）
├── settings.gradle.kts       # 镜像前置（代理劫持 repo.maven.apache.org 的 TLS）
├── build.gradle.kts          # 插件版本统一在这里
├── gradle.properties
├── local.properties          # sdk.dir=…（不入库）
├── shared/                   # KMP 业务模块（androidTarget）
│   ├── build.gradle.kts      # Kuikly 插件走 buildscript classpath
│   └── src/
│       ├── commonMain/kotlin/dev/aircontrol/app/
│       │   ├── protocol/AirMessage.kt    # 线协议（与 daemon 对齐）
│       │   ├── session/AirSession.kt     # WS 会话（Ktor client）
│       │   └── page/ConsolePage.kt       # @Page("console") 控制台页
│       └── androidMain/kotlin/dev/aircontrol/app/session/Platform.android.kt
└── androidApp/               # 宿主壳：可安装 APK
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/…/KuiklyRenderActivity.kt   # 只做 onAttach(container, pageName)
        └── res/layout/activity_main.xml     # hr_container
```

**为什么独立构建**：主构建（daemon/client）锁在 Kotlin 2.0.21，
Kuikly 2.24.0-2.1.21 要求 Kotlin 2.1.21。两者隔离，互不牵制。

## 3. 关键设计（都来自参考项目）

| 点 | 做法 | 出处 |
|---|---|---|
| 页面 | `@Page("console") class ConsolePage : Pager()`，KSP 自动注册 | 参考项目全部页面 |
| 终端渲染 | 等宽 `Text` 套 `Scroller`，**不用 xterm.js** ⚠️ **已否决，见 [terminal-pipe-design.md](terminal-pipe-design.md)** | `DshWebComponents.kt:180-266` |
| 终端渲染（Android 那一端）⚠️ | **原生 `AirTerminalRenderView`（vendored Termux）** —— **这是决定，不是欠账 ✓**，详见下面第 3.1 节 | `AirTerminalRenderView.kt` |
| 截图 | `Image { attr { src("data:image/png;base64,…") } }` | `ImageAdapterBenchmarks.kt:116` |
| 传输 | 共享层用 Ktor client，平台侧换 engine | `DshSseModule` + `DshSseKtorBackend` |
| 回调 | marshal 回 `Dispatchers.Main` 再改 observable | `KRDshWebSocketModule.kt:37` |
| 状态 | 集中在 `ConsoleCtx`，DSL 里 `val ctx = this.ctx` 取局部引用 | `DshConnectionSetupPage.kt:97` |

### 3.1 ⚠️ Android 的终端用的是 **vendored Termux**（**这是决定，不是欠账** ✓）

**为什么单列一节** ✗✓：这一段**以前只写在 [`architecture.md`](architecture.md) 和
[`terminal-pipe-design.md`](terminal-pipe-design.md) 里** ✓ —— 而那份"跑偏清单"把它列成"待接" ✓
⇒ **读这份入口文档的人会以为它是欠账** ✗。**它是 2026-09 定下的路子：只共有能共有的** ✓
（**重写一个完整终端模拟器是另一笔大账** ✓）。

**已经共有的** ✓（与 iOS 用的是同一份 ✓）：
```
AirTerminalRenderView.kt:196  private val mods = dev.aircontrol.app.terminal.StickyModifiers()  ← 粘滞修饰键 ✓
AirTerminalRenderView.kt:712  AnsiPalette.rgb(value)?.let { return it }                         ← 索引色 ✓（含真彩）
```

**有意没共有的、以及为什么** ✓：
```
:195  com.termux.terminal.KeyHandler 自己那套位 ✓ —— 那是【库的契约】✓，不是我们的逻辑 ✓
      com.termux.terminal.TerminalColors / TextStyle ✓ —— 同上
它有自己的屏幕模型：private val screen = TerminalScreen(cols, rows)；screen.feed(bytes) ✓
```

⚠️ **而这里有个容易想当然的地方** ✗✓：**共有层的 `TerminalBuffer` 和 Android 的 `TerminalScreen`
【不是一回事】** ✓ ——
| | 是什么 | 能干什么 |
|---|---|---|
| 共有层 `TerminalBuffer` | **带样式的滚动文本缓冲**（行式 ✓）| 终端**输出**（含颜色 ✓）|
| Android `TerminalScreen(cols, rows)` | **列 × 行 的整屏模型** | **光标寻址** ✓ ⇒ 才跑得了 vim / htop 那类**全屏程序** ✓ |

⇒ **所以"把 Android 也改成调共有层"不能直接做** ✗✓ —— **硬搬【要么改掉 iOS 的行为 ✗、
要么丢掉 Android 的能力 ✗】**。**两条路都要付代价，得挑一条并写明** ✓（见 `architecture.md:801` ✓）。
**⇒ 在那之前，现状是【有意的】** ✓。

**判据（这条也要记住 ✓）**：`AnsiPalette` 那批单测的**期望值是【算出来的标准值】** ✓ ——
**不是"跑一遍看它输出什么就写什么"** ✗（**后者只能证明"代码没变"，证明不了"代码对"** ✓）。

## 4. 构建与验证

```bash
cd app
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools

./gradlew :shared:compileDebugKotlinAndroid   # 编译
./gradlew :shared:assembleDebug               # 出 AAR
./gradlew :androidApp:assembleDebug           # 出可安装 APK
```

实测（2026-09-09）：

- `compileDebugKotlinAndroid` ✅
- `:shared:assembleDebug` ✅ → `shared-debug.aar`（84K）
- `:androidApp:assembleDebug` ✅ → `androidApp-debug.apk`（5.8M，包名 `dev.aircontrol.app`）
- KSP 生成 `KuiklyCoreEntry.kt`：
  `BridgeManager.registerPageRouter("console") { dev.aircontrol.app.page.ConsolePage() }`
- dex 抽查：`ConsolePage` 已打进 `classes4.dex` / `classes5.dex`

**模拟器实测（2026-09-09，emulator-5554 / android-34 arm64）**：

- 连接：`10.0.2.2:8080` + PIN → 状态「已连接」，终端显示真实 tmux 提示符
- 命令回显：输入 `echo hello-from-emulator` → 终端显示
  `hello-from-emulator`（真 tmux 执行）
- 截图：点「截图」→ 手机显示 daemon 所在 Mac 的真实桌面截图

联调中修掉的坑（都记在上面的设计里）：Kuikly UI 线程≠主线程、
OkHttp 不支持 maxFrameSize（换 CIO）、Android 9+ 禁 ws:// 明文、
默认图片适配器不认 base64。

**未验证**：运行时行为——本机没有真机也没有模拟器（磁盘装不下系统镜像）。
要跑起来需要：一台 Android 真机（`adb install`）或一台能装模拟器镜像的机器。

## 5. 环境前置

| 依赖 | 位置/说明 |
|---|---|
| JDK 17 | `/opt/homebrew/opt/openjdk@17/…`（`JAVA_HOME` 默认未设） |
| Android SDK | `/opt/homebrew/share/android-commandlinetools`（brew cask `android-commandlinetools` + sdkmanager 装 platform-tools / platforms;android-34 / build-tools;34.0.0） |
| Kuikly 制品 | 腾讯镜像 `mirrors.tencent.com/nexus/repository/maven-tencent/` |
| Kuikly 插件 | 不在 plugin portal，走 `buildscript classpath` |

> Kuikly 插件会传递依赖 AGP，但**不需要**在 plugin portal 里找它；
> `settings.gradle.kts` 的阿里云 google 镜像足够。

## 6. 下一步

1. **真机验证**：`adb install androidApp-debug.apk`，把主机改成 daemon 所在机器的
   Tailscale IP（模拟器用 `10.0.2.2`）；
2. Phase 1 再把 WS 换成自定义 `Module` + 原生实现（若需要原生桥能力），
   并把明文 `ws://` 收紧为 `wss://`。

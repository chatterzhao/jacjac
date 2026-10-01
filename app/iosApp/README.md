# `app/iosApp` —— iOS Client客户端宿主

**状态（2026-09-30 晚）**：🎉 **模拟器里端到端跑通了** ✓✓ ——
**连接 ⇒ 配对 ⇒ 进控制台 ⇒ 活终端（真远端 shell 输出 ＋ 中文 ＋ 颜色）⇒ 输入工具条 ⇒ 通知权限 ⇒ 画面视图**
全部**拿到过截图证据** ✓（详见下面「已经验过什么」那节 ✓）。
⚠️ **还没验的** ✗：**真机没跑过** ✗；**画面视图在"真有桌面"时的内容** ✓（模拟器这条链路上，
Server服务端如实报了"没有图形界面"✓ —— 那本身是设计 ✓，但"有桌面时画面对不对"还没看过 ✗）。
⚠️ **发布** ✗：**App Store 分发卡在 Apple 开发者账号** ✓（`bundle id = com.aircontrol.client.ios.zhaoyu` ✓ 已坐实 ✓）。

## 🧭 怎么驱动它（**操作配方 —— 这些是十几轮换来的，别再重新踩** ✗✓）

**这台机器没有 `Simulator.app`** ✗（Xcode 27 里没有 ✓）⇒ `simctl` ＋ `XCUITest` 是唯一的路 ✓。

### 一条命令跑起来（**四步，缺一不可** ✗）

```bash
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer   # ⚠️ 不设它连 simctl 都找不到 ✗（踩过两次 ✓）
U=<模拟器 UDID>                                                     # 例：iPhone 17 Pro

# ① 起一个【自己的】Server服务端（别动用户那个 8080 ✓）；它起得慢，要死等到 200 ✓
java -cp daemon/build/install/daemon/lib/* dev.aircontrol.daemon.MainKt \
     service --home /tmp/ac-ios --ws-port 18088 --pin 7788 &
until [ "$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:18088/update)" = "200" ]; do sleep 1; done

# ② 播种一条连接历史（⚠️ 光有 history **不会自动连** ✓ —— 自动连要 token，token 只有配对过才有 ✓）
xcrun simctl terminate "$U" com.aircontrol.client.ios.zhaoyu
bash scripts/seed-ios-connection.sh "$U" 127.0.0.1 18088 7788

# ③ ⚠️⚠️ **必须重启模拟器** ✗✓ —— 光"应用没跑"不够 ✓，`cfprefsd` 还缓存着旧值 ✓（实测 ✓）
xcrun simctl shutdown "$U"; sleep 3; xcrun simctl boot "$U"

# ④ 批准循环（Server服务端要 y 才放行 ✓）＋ 跑测试 ✓
(for i in $(seq 1 400); do echo y > /tmp/ac-ios/approve; sleep 1; done &)
cd app/iosApp && xcodebuild test -project iosApp.xcodeproj -scheme iosAppUITests \
    -destination "id=$U" -only-testing:iosAppUITests/AirControlUITests/<测试名>
```

**⚠️ 三个最容易卡住的点** ✗✓：

| 坑 | 症状 | 解药 |
|---|---|---|
| **`DEVELOPER_DIR` 没设** ✗ | `xcrun: unable to find utility "simctl"` | 每条命令前 export ✓ |
| **`cfprefsd` 缓存** ✗ | **plist 明明写对了，界面上还是旧值** ✗ | **`simctl shutdown` ＋ `boot`** ✓ |
| **Server服务端起得慢** ✗ | `curl` 是 `000` 就跑测试 ⇒ **白等** ✗ | **死等到 `200` 再跑** ✓（它要等屏幕采集预热那次 20 秒超时 ✓，实测 30~100 秒 ✓）|

### ⚠️⚠️ 跑完**必须**顺手看一眼崩溃报告（**这是用户提醒我才补上的** ✗✓）

**`** TEST SUCCEEDED **` 只说明断言过了** ✓ —— **它【不说明】进程没崩过** ✗✓
（**崩在收尾阶段就不算失败** ✗）。实测：某天 `~/Library/Logs/DiagnosticReports/` 里
堆了 **12+ 份 `iosApp` 崩溃** ✓，而测试**一路全绿** ✓ —— 屏幕上甚至攒了四个「意外退出」框 ✗。

```bash
ls -t ~/Library/Logs/DiagnosticReports/*.ips | head -5     # 跑完就看这一眼 ✓
```
**有新的就看栈顶那几帧** ✓（`.ips` 第一行是 JSON 头、第二行起是主体 ✓，
`threads` 里 `triggered: true` 那个就是出事线程 ✓）—— **分得清是"我们的代码"还是"XCTest／UIKit 的基础设施"** ✓。

⚠️ **而且别忘了看屏幕** ✗✓：这台机器**没有 `Simulator.app`** ✓，但**系统级的「意外退出」框照样会弹** ✓
—— 它在 `UserNotificationCenter` 里 ✓，按钮是「忽略」／「报告…」✓（**点左边那个** ✗）。
（**我做 UI 自动化做得太顺手，一度忘了屏幕是有的** ✗。）

### 看结果：**截图在 `xcresult` 里，要主动导出来** ✓

```bash
R=$(ls -dt ~/Library/Developer/Xcode/DerivedData/*/Logs/Test/*.xcresult | head -1)
xcrun xcresulttool export attachments --path "$R" --output-path /tmp/att
# ⇒ /tmp/att/manifest.json 把「导出文件名」和「附件名」对起来 ✓（附件名是测试里起的，别丢 ✓）
```

**⚠️ 测试"通过"不等于"事情做成了"** ✗✓ —— 自绘界面读不到元素 ✓（`app.buttons.count == 0` ✓），
所以各条测试的判据多半只是"**不许崩**"✓ ⇒ **一定要点开它附的截图看** ✓
（**实测踩过**：`testEnterConsoleAfterConnect` **通过了**，可截图里**根本没到控制台** ✗✓）。

### 点屏：**只能按归一化坐标，而且有两层坑** ✗✓

1. **坐标和它所在的"屏"是绑在一起的** ✗✓ —— **量在哪一屏，就在哪一屏点** ✓，
   中间**别再滚** ✗（实测：滚回去之后同一个坐标落到输入框上了 ✓）；
2. **自绘界面的"展开/收起"多半有动画** ✓，**"点完等两秒"等于闭着眼睛点** ✗✓
   —— **等久一点**（实测 6 秒够 ✓）**或者等连续两张截图一致** ✓；
3. ⚠️ **能走"设 true"的入口就别点"开关"** ✗✓ ——
   **实测教训**：为了开控制面板，我在顶栏那个「控制/收起」开关上耗了六轮 ✗，
   **而源码里明明有两条直接 `controlsOpen = true` 的入口** ✓
   （`ConsolePage.kt:6450` 的「打开控制面板」✓、`:7337` 设备行的绿色「控制」✓）。
   ⇒ **"点了没反应"时，先回源码找非开关的入口** ✓。

## 🔑 本机唯一的"点屏"能力：XCUITest（2026-09-30 ✓✓）

**问题** ✗：这台机器上**没有 `Simulator.app`** ✗（Xcode 27 里没有 ✓，
`DeviceHub.app` 实测 `window count = 0` ✓）⇒ "用鼠标点模拟器"这条路**不存在** ✗。
而验收 iOS Client客户端**恰恰要人点两下** ✗（连接要点「重新连接」✓、系统确认要点「打开」✓）。

**解法** ✓✓：**XCUITest** —— 它在模拟器**内部**发触摸事件 ✓，**不需要任何窗口** ✓。

### 怎么加进去的

⚠️ **不要手改 `project.pbxproj`** ✗✓ —— 它是 **`gen-project.rb` 生成**的 ✓
（那个脚本开头就写着"工程配置改了要改脚本，别去 Xcode 里点"✓）。所以：

1. `gen-project.rb` 里加 `project.new_target(:ui_test_bundle, "iosAppUITests", …)` ✓
   ＋ `add_dependency(app)` ＋ `TEST_TARGET_NAME` / `CODE_SIGNING_ALLOWED=NO` ✓；
2. **⚠️ 还要建 scheme** ✗✓（踩过）：`new_target` 只建**目标** ✓，
   而 `xcodebuild test -scheme …` 要 **scheme** ✓ —— 只加目标时 `-list` 里
   只有 `iosApp` 一个 ✗，测试**静默跑不起来** ✓。用 `Xcodeproj::XCScheme` 补 ✓；
3. 测试源码在 `iosAppUITests/AirControlUITests.swift` ✓；
4. `ruby gen-project.rb` 重新生成 ✓。

### 怎么跑

```bash
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer \
xcodebuild test -project iosApp.xcodeproj -scheme iosAppUITests \
  -destination "platform=iOS Simulator,id=<UDID>" CODE_SIGNING_ALLOWED=NO
```

⚠️ `DEVELOPER_DIR=…` 是必须的 ✗✓ —— 本机 `xcode-select` 指的是 CommandLineTools ✓
（见 `docs/user-machine-issues.md` ✓），直接 `xcodebuild` 会报
"requires Xcode" ✓。**不用 sudo** ✓。

### ⚠️ 点按必须用【归一化坐标】，不能用元素 ✗✓

整个界面是 **Kuikly 自绘**的 ✓（一块画布 ＋ 绘制指令 ✓）⇒ 元素树里
**没有** UIButton/UILabel ✗（测试里断言了 `app.buttons.count == 0` ✓ ——
这条断言本身就是"我们知道自己在面对什么"✓）。⇒ 只能：

```swift
app.coordinate(withNormalizedOffset: CGVector(dx: 0.53, dy: 0.19)).tap()
```

坐标从 `xcrun simctl io … screenshot` 量 ✓（每个坐标旁边都写了它是哪个控件 ✓）。

**实测** ✓✓：两条用例都过 ✓（`testAppLaunchesAndRenders` 16.2s ✓、
`testTapReconnectShowsWaitingForServer` 18.5s ✓）—— **iOS 从此可以自动化验收** ✓。

### 🎉 用它验到的**真结果**（2026-09-30 ✓✓✓）

**iOS Client客户端的全链路，第一次被端到端验通** ✓✓ —— 而且**全程自动化** ✓：

```
[daemon] ⚠️ 有设备想接进来：「iPhone (iOS)」（来自 localhost）
[daemon] 已告知「iPhone (iOS)」：正在等 Server服务端确认（已发出 ✓）
[daemon] 已授权设备「iPhone (iOS)」（iOSTestD…）
[daemon] /term attach（80x24）
```

⇒ **点「重新连接」 → 连上 → 停在"等 Server服务端同意" → 批准 → 终端挂上** ✓✓
—— 一次性钉住了三件事 ✓：**深链/连接可用** ✓、**READY 不再谎报已连接** ✓、
**永久码也要确认** ✓（批准之前 `已授权` 一直是 0 ✓）。

### ⚠️ 两个踩过的坑（都记下来 ✓）

1. **坐标必须现量** ✗✓：第一版我按**别处**的截图估成 `(0.53, 0.19)` ✓ ——
   **实测点空了**（Server服务端一条日志都没有 ✓）。按当前截图量成 `(0.615, 0.128)` 才中 ✓。
   ⇒ **每次改布局都要重量** ✓。
2. **批准要在测试【跑的时候】给** ✗✓：UI 测试跑完会**把应用杀掉** ✓ ⇒
   待批随之作废 ✓（实测：测试结束后再写 `approve`，`已授权` 一直是 0 ✗）。
   ⇒ 正确做法是**先把批准循环挂上**（后台每秒写一次 ✓），再跑测试 ✓。
3. ⚠️ 给用例加"连上之后截图"那一版**没跑成** ✗ —— 报的是
   `PhaseScriptExecution failed`（**构建阶段**抢 Gradle 锁 ✓，不是用例挂 ✗），**可重试** ✓。

## 在 iOS 上**已经验过**什么（2026-09-30 ✓）

⚠️ 分清"验过"和"没验" ✗ —— 下面每一条都有判据 ✓：

| 验过的 ✓ | 判据 |
|---|---|
| 构建 | `** BUILD SUCCEEDED **` ✓ |
| 安装 | `simctl install` 成功、主屏上有图标 ✓ |
| **启动并渲染真界面** | 截图里是 AirControl 的 `未连接` / `还没有任何连接配置` / `[去设置连接 →]` ✓ |
| **稳定运行** | 多次启动均无新崩溃报告 ✓ |
| **读 `NSUserDefaults`** | 往 `history` 键里种一条配置 ✓ ⇒ 重启后界面**列了出来** ✓✓（`ConnHistory.ios.kt` 真的工作 ✓） |
| **Kuikly 列表渲染 ＋ 每行按钮** | 截图里是 `🟡 127.0.0.1:18091 ···· [填新码][修改][删除]` ✓ |
| **状态机判断** | 它自己给出 `连接码已失效，请修改后连接` ✓（因为我种的 `fp` 是空的 ✓） |

## 🔴 2026-09-30 第二轮：种了**真令牌**之后 —— 它会去连，然后**崩在线程断言上** ✗

**怎么试的** ✓：上一条里界面说「连接码已失效」✓ —— 查代码发现那是 `needsNewCode()`
**看到"没有设备令牌 ＋ pin 是 4 位码"就该有的判断** ✓（`ConnHistory.kt` 的 KDoc 里写着这个场景 ✓）。
⇒ 于是换成正路 ✓：先让一个真Client客户端跟Server服务端配一次对 ✓、从Server服务端 `devices.tsv` 里取出**真令牌** ✓、
再把它写进模拟器的 `token:127.0.0.1:18090` ✓ ⇒ **这次它真的去连了** ✓（然后崩了 ✓）。

**崩溃（栈很干净 ✓）**：
```
+[KuiklyRenderThreadManager assertContextQueue]        ← 断言：不在 context queue 上 ✗
  ← -[KuiklyRenderCore p_initContextHandlerWithContextCode…]
  ← -[KuiklyRenderFrameworkContextHandler callNativeMethodId:…]
  ← kfun:KuiklyCoreEntry.Delegate#callNative(…)
  ← kfun:…NativeBridge#toNative(…)
  ← kfun:…BridgeManager#setTime…（setTimer）
```

**⚠️⚠️ 这条最值钱的地方：两个平台的线程规矩是【反的】** ✗✓
· `docs/kuikly-thread-discipline.md` 写的是 **Android** 的规矩 ✓：
  「**绝对不要在 Android 主线程上调用任何 Kuikly API**」✓（它的 `callNative` 里有 `assert(!isMainThread())` ✓）；
· 而 **iOS** 这个断言要求的是**必须在 context queue 上** ✗✓ —— **正好相反** ✓✓。
⇒ 照 Android 那条规矩（"放槽 + 轮询" ✓）写 iOS，**方向是对的** ✓（别在任意线程碰 Kuikly ✓）；
  但**落到哪个线程**要按 iOS 的来 ✓：Kuikly 的页面逻辑在 **context queue** 上 ✓。
### 🔴 2026-09-30 第三轮：把那个断言的**判据本身**读出来了 —— 我试的那一改方向是反的 ✗

**先说我试错的那一下** ✗✓（留着，省得下次再试 ✓）：
我猜"崩是因为 `fetchContextCodeWithPageName:` 里**同步**回调 ✓ ⇒ 整条初始化跑在 Kuikly 调我们时那条线程上" ✗，
于是改成 `dispatch_async(dispatch_get_main_queue(), ^{ callback(@"Shared", nil); })` ✓ ——
**结果照崩不误** ✗✓。**已撤回** ✓（`KuiklyRenderViewController.m` 里原地留着这段经过 ✓）。

**然后去读了断言的真身** ✓✓：
```objc
// KuiklyRenderThreadManager.m
+ (BOOL)isContextQueue {
    return gContextThread != nil && NSThread.currentThread == gContextThread;
}
+ (void)assertContextQueue { assert([KuiklyRenderThreadManager isContextQueue]); }
```
**⇒ `gContextThread` 是 Kuikly 【自己起的一条线程】** ✗✓（`+[KuiklyRenderThreadManager p_contextThreadMain]` ✓）——
**既不是主线程，也不是随便哪条后台线程** ✗✗。⇒ 切主队列只是"从一条错的线程换到另一条错的线程" ✓，当然没用 ✓。

**⇒ 与 Android 那条规矩正好相反** ✗✓：
| | 规矩 |
|---|---|
| Android（`docs/kuikly-thread-discipline.md` ✓） | 「**绝对不要**在主线程上调用任何 Kuikly API」✓（`assert(!isMainThread())` ✓） |
| iOS（本轮读出来的 ✓） | **必须在 Kuikly 那条 context 线程上** ✗✓ |

## ✅ 2026-09-30 第三十七轮：**回到发布本身 —— 用户第 3 条（术语统一）做完了** ✓✓

架构那条线走完之后，重心挪回**用户真机反馈** ✓。先做**第 3 条：术语统一** ✓
（PC 侧 = **`server 端`**〔显示名「Server服务端」〕；移动侧 = **Client客户端**〔「Client客户端」〕✓）。

**做法（关键是顺序 ✗✓）** ✓：

1. **先护住已经统一的叫法** ✓ —— 用占位符把 `Server服务端`／`Client客户端` 换掉 ✓，
   否则"`Client客户端` → `client 端`"会把 `Client客户端` **毁成 `Clientclient 端`** ✗✓；
2. **注释行**：整行替换 ✓；
3. **代码行**：**只动双引号字符串字面量里的** ✓ —— 绝不碰标识符与协议键 ✓；
4. **改完复查** ✓ ＋ **看 diff** ✓（确认没有"像协议键的字符串"被误伤 ✓）。

**结果** ✓：注释 **150 行** ＋ 用户可见字符串 **1 处** ✓ ⇒ 复查 **0 残留** ✓。
那处界面文案改成**显示名** ✓（`"还没连过任何 Server服务端。…"` ✓ ——
用户可见的地方就该是「Server服务端」✓，不是小写的术语 ✓）。

**判据** ✓：`167 条单测 0 失败` ✓、`APK 6.4M` ✓。

## ⚠️ 2026-09-30 第三十六轮：**我自己又造了一个重复 —— 教训记下来** ✓✓

纠偏过程中我新建了 `ScreenGeometry`（"归一化坐标的纯数学"）✗，还配了测试 ✗ ——
结果发现 **`shared/…/view/ScreenTap.kt` 早就在那儿** ✗✓：同一个算法、同一条"点在黑边上不发"、
连理由都写着；**Android 一直在用**，**它自己也有单测**。

**⇒ 根因一句话：我没先找。**

> **"这段逻辑该共有"是对的，但"该共有"不等于"该我新建"** ——
> 很可能是"**早就共有了，只是没人接**"（这次正是如此）。

**已删掉我那份** ✓（含重复的测试 ✓），iOS 改为调 `ScreenTap` ✓ ⇒ 单测 `163 → 161`（少的正是重复的那两条 ✓），构建通过 ✓。

**⇒ 规矩**：新建任何"共有物"之前，**先按关键词全仓搜一遍**（`ScreenTap`/`normaliz`/`ansi`/`Modifier`…）——
搜到了就**接上去**，搜不到再建。

⚠️ 顺带一个**待核实**：`ConsolePage.kt` 里有个 `stripAnsi`（给 `/ws` 终端面板用的）——
它与我新建的 `TerminalBuffer` 是什么关系，下一轮核实，别又留下两份。

## ✅ 2026-09-30 第三十五轮：**轮到 Android —— 它的拆帧也改调共有层了** ✓✓

`AirScreenRenderView.kt` 里那份 `parse()`（`ByteBuffer.wrap(bytes,0,4).int` ＋ `JSONObject` ✓）
**和共有的 `ScreenProtocol.parse` 是同一件事** ✓ ⇒ 已删掉，改调共有层 ✓。

**绘制留在原生** ✓ —— `BitmapFactory` ＋ `Canvas` 那是它该干的 ✓（"把像素画出来" ✓）。

**判据** ✓：`163 条单测 0 失败` ✓、`APK 6.4M` ✓。

⚠️ **行数只少了 1 行**（1232 → 1231 ✓）—— 如实说明 ✓：这次的价值**不是"少写代码"** ✗，
而是**一个协议只剩一份真相** ✓（注释反而写多了 ✓）。**别拿行数当成绩** ✗。
⚠️ 顺带对齐了一件事 ✓：**0 块帧 = 心跳** ✓ —— 共有解析器给它**空列表** ✓，
Android 那边现在"什么都不画但**绝不断流**" ✓（"看一会儿就断"那类反馈的一半就在这 ✓）。

### ⚠️ 一处**口径要改**的地方（查证之后 ✓）

原本说要"把终端 ANSI 渲染模型也收进共有层" ✗ —— 查证发现：
**Android 用的 Termux 是一个库** ✓（`com.termux.terminal` ✓，连键掩码都是它的 ✓），
**不是我们手写的重复实现** ✗ ⇒ 把它换成"共有的手写实现"是**功能倒退** ✗（它有颜色/光标/备用屏 ✓）。

⇒ 正确口径 ✓：**共有层管连接/字节流/转义/按键** ✓（**已做到** ✓）；
**"终端模拟器"是库选型** ✓ —— iOS 若要那些能力，应当**也选一个库**，而不是在原生视图里再手写一套 ✓。
（已写进 `docs/architecture.md` 的 ADR-11 ✓。）

## ✅✅ 2026-09-30 第三十四轮：**iOS 原生视图彻底"干净"了 —— 两个视图里都没有 socket** ✓✓✓

新建 **`shared/commonMain/…/terminal/TerminalChannel.kt`** ✓ —— 与 `ScreenChannel` 同一个模式 ✓：

| | 之前 ✗ | 现在 ✓ |
|---|---|---|
| `/term` 的连接 | `AirTerminal.m` 自己开 `NSURLSessionWebSocketTask` | **`TerminalChannel`（Kotlin ＋ Ktor）** |
| URL / 凭据 / 重连 | 视图里手写 | 全在共有层 |
| 发按键字节 | 视图直接 `sendMessage:` | `[_channel sendBytes:]` |

**`grep NSURLSession AirTerminal.m` ⇒ 0** ✓✓（与上一轮的 `AirScreen` 一样 ✓）。

**实测判据** ✓✓：往 tmux 打一条 —— 应用里显示
```
echo "终端的连接也搬进共有层了 ✓"
终端的连接也搬进共有层了 ✓
```

### ⇒ iOS 原生视图的最终形态

`AirScreen.m` / `AirTerminal.m` 里现在**没有 socket ✗、没有协议解析 ✗、没有状态机 ✗** ——
只剩**把像素画出来** ＋ **把事件收上来** ✓，正是官方 `expand-native-ui.md` 给原生 View 的定位 ✓。

⚠️ 记一个小瑕疵 ✓（两个通道都有 ✓）：凭据从"一次性码"换成"令牌"时会**短暂连两次** ✓
（旧通道 `disconnect` 与新通道 `connect` 有一点竞态 ✓）—— 功能无碍，值得收一下 ✓。

## ✅ 2026-09-30 第三十三轮：**终端的显示逻辑也搬进共有层** ✓✓✓

这一轮把 `AirTerminal.m` 里**自己写的那一整套**删掉了 ✗ ——
转义剥离 ✓、行缓冲 ✓、回车覆写 ✓，还有一条**我漏掉的**：

> ⚠️ **UTF-8 也要跨帧** ✗✓ —— 终端的字节流里，**一个汉字可能被 WebSocket 分帧劈开** ✓。
> 原来 iOS 是**每一帧各自解码** ✗ ⇒ 劈开就是**乱码** ✓（这一条一直没修 ✓）。

现在全在 **`shared/commonMain/…/terminal/TerminalBuffer.kt`** ✓（字节进、文本出 ✓，零平台类型 ✓），
配 **9 条单测**钉住四个踩过的坑 ✓（`147 → 156 条，失败 0` ✓）：
**转义跨帧** ✓、**三字节设计符 `ESC ( B`** ✓、**UTF-8 跨帧** ✓、**回车＝回到行首（不是清空）** ✓。

**实测判据** ✓✓：往 tmux 打一条中文 —— 应用里显示
```
echo "终端缓冲已搬进共有层 ✓ 中文测试"
终端缓冲已搬进共有层 ✓ 中文测试
```
**中文完好、`✓` 在、没有多余的 `B`、没有乱码** ✓✓。而 `grep StripANSI AirTerminal.m ⇒ 0` ✓。

## ✅ 2026-09-30 第三十二轮：**连接也搬进共有层了 —— iOS 里再也没有 socket** ✓✓✓

上一轮搬的是"解析" ✓，这一轮搬的是**连接本身** ✓✓：

| | 之前 ✗ | 现在 ✓ |
|---|---|---|
| `/screen` 的连接 | `AirScreen.m` 自己开 `NSURLSessionWebSocketTask` | **`ScreenChannel`（Kotlin ＋ Ktor）** ✓ |
| URL 拼接 / 凭据 / 重连 | 视图里手写 | 全在 `ScreenChannel` ✓ |
| 发输入 | 视图直接 `sendMessage:` | `[_channel sendInputJson:]` ✓ |

**`grep NSURLSession AirScreen.m` ⇒ 0** ✓✓ —— 视图里**一行 socket 代码都不剩** ✓。
它现在只剩：**把帧画出来** ＋ **把手指事件收上来** ✓ —— 正是官方文档给原生 View 的定位 ✓。

**桥的形状**（顺手记下来 ✓，以后照这个写 ✓）：**Kotlin 的 lambda 会被映射成 ObjC `block`** ✓✓：
```objc
_channel = [[SharedScreenChannel alloc]
    initWithHost:… port:… pin:… deviceId:… token:… maxWidth:1280 maxFps:5 quality:@"normal"
         onFrame:^(SharedScreenProtocolFrame *f) { [self p_onSharedFrame:f]; }
    onCapability:^(NSString *json) { … }
        onStatus:^(SharedScreenChannelScreenChannelStatus *st) { … }];
[_channel connect];
```
⚠️ 两个 block 的线程规矩 ✗✓：它们在**共有层的协程线程**上被调 ✓ ⇒
里面**只做数据转换**（`KotlinByteArray` ⇒ `NSData` ✓）然后**跳回主线程**再碰 UIKit ✓。

**实测判据** ✓✓：改完之后**画面照常**（Mac 桌面、Dock、菜单栏、终端窗口都在 ✓）——
**整条 `/screen` 连接换成共有层，画面没坏** ✓。

⚠️ 一个小瑕疵，记着 ✓：凭据从"一次性码"换成"令牌"时，会**短暂连两次** ✓
（旧通道 `disconnect` 与新通道 `connect` 有一点竞态 ✓）—— 功能无碍 ✓，但值得收一下 ✓。

## ✅ 2026-09-30 第三十一轮：**拽回来了，而且验过了** ✓✓

### 先把官方文档读了（用户要求 ✓）

Kuikly 的文档就在源码树里（`docs/DevGuide/` ✓），关键三篇：

| 文档 | 说的是什么 | 对本项目的含义 |
|---|---|---|
| `expand-native-ui.md` ✓ | 扩展原生 View ＝ **把原生 UI 组件暴露给 Kuikly**（`viewName`/`Attr`/`Event`/方法） | 原生 View **不是**放协议与逻辑的地方 ✗ |
| `expand-native-api.md` ✓ | 平台能力走 **`Module`** 机制 | 那是给"**只有平台能做**"的事（日志/扫码/加密）|
| `network.md` ✓ | Kuikly 自己有 `NetworkModule` | 而我们更直接用 **Ktor**（多平台 ✓，`/ws` 早已证明 ✓）|

**⇒ 结论**：**逻辑/协议/连接 ＝ 普通 Kotlin 写在 `commonMain`（不需要 Module）** ✓；
**原生侧只做"画"和"收事件"** ✓。

### 还发现：仓库里**早就有这条 ADR** ✗✓

`docs/architecture.md` 的 **ADR-7** 白纸黑字写着 ✓：
> 重连状态机（世代号、请求取消、就绪顺序）**放 KMP 共享层**，三个平台同一套补齐顺序

**⇒ 我这几轮的做法违反了它** ✗ —— 现在补的正是这条 ✓。
（已把它展开成 **ADR-11**：判据、`Module` 的适用边界、迁移进度表 ✓。）

### 这一轮真接上了什么 ✓

| 部分 | 之前 ✗ | 现在 ✓ |
|---|---|---|
| `/screen` **帧解析**（大端 ＋ JSON 头 ＋ 块） | `AirScreen.m` 手写一份 | **调 `SharedScreenProtocol`** ✓ |
| **输入消息**（click/scroll/move） | 手写 JSON 字面量 | **调 `SharedScreenInputMessages`** ✓ |
| **归一化几何**（等比铺满 ＋ 黑边判定） | 手写数学 | **调 `SharedScreenGeometry`** ✓ |
| `NSData` ⇄ Kotlin `ByteArray` | —— | **只此一份**（`KotlinBytes.h/.m` ✓）|

**实测判据** ✓✓：改完之后**画面照常**（Mac 桌面、Dock、菜单栏都在 ✓）——
**帧解析这条链换成共有层，画面没坏** ✓。

⚠️ 两个踩到的坑，都记在这 ✓：
· 纯 ObjC 文件要 `@import Shared;` 才看得见 Kotlin 类 ✓（不导入会**连带**把后面的变量也报成未声明 ✗，看着像两个错 ✓）；
· 构建要用**具体模拟器**作 destination ✗✓ —— 用 `generic/platform=iOS Simulator` 会**同时编 x86_64** ✓，
  而 Kotlin 目标只有 `iosArm64` ＋ `iosSimulatorArm64` ✓ ⇒ 链接必失败 ✓（之前没暴露是因为 ObjC 还没引用 Kotlin 符号 ✓）。

### ⏳ 还没接完（诚实记录 ✓）

`/screen` 的**连接**（仍是 `NSURLSession` ✓，共有层的 `ScreenChannel` 已写好待用 ✓）、
`AirTerminal` 的转义/行缓冲/修饰键 ✓、**Android 侧两份** ✓、终端 ANSI 渲染模型 ✓。

## ⚠️ 2026-09-30 第三十轮：**架构纠偏 —— 能共用的逻辑必须共用**（用户指出 ✓）

用户指出 ✓：**"我们用的是 Kuikly 跨平台框架 —— 哪些该共有、哪些该分平台，能共用的必须共用，
不能脱离 Kuikly 的理念。"** —— **这个批评是对的** ✗✓。

### 我这几轮确实跑偏了 ✗

翻了一下自己写的 iOS 原生视图 ✓，发现**一大批本该共有的东西被我写成了 iOS 专属** ✗：

| 逻辑 | 我写在哪 ✗ | 本该在哪 ✓ |
|---|---|---|
| `/screen` 帧解析（大端长度 ＋ JSON 头 ＋ 块 ✓） | `AirScreen.m` ✗ | **commonMain** |
| 输入消息（`click`/`scroll`/`move` ✓） | `AirScreen.m` ✗ | **commonMain** |
| 归一化几何（等比铺满 ＋ 黑边 ✓） | `AirScreen.m` ✗ | **commonMain** |
| 粘滞修饰键状态机 ✓ | `AirTerminal.m` ✗ | **commonMain** |
| `Ctrl+字母 ⇒ 控制字符` 的映射 ✓ | `AirTerminal.m` ✗ | **commonMain** |
| 终端行缓冲 / 回车覆写 / 转义剥离 ✓ | `AirTerminal.m` ✗ | **commonMain** |

**⇒ 而且 Android 那边每一份都有对应的实现** ✗✓ —— 于是变成**一个协议、三份实现**
（Server服务端一份 ✓、Android 一份 ✓、iOS 一份 ✓）✗。
后果不是"多写代码" ✗，而是**同一件事有两个真相** ✓：一边修的边界，另一边**照旧错** ✓ ——
**这正是"两边表现不一样"那类反馈的温床** ✓。

### 架构上的规矩（记下来 ✓）

· **Kuikly 的理念**：**页面/状态/逻辑在 commonMain** ✓；**只有"把像素画出来"和"把手指/键盘收上来"分平台** ✓。
· **Ktor 本来就是多平台的** ✓✓ —— 本仓的 `/ws` 会话（`AirSession` 963 行 ✓）**早就跑在 commonMain** ✓，
  它**已经证明了** iOS 上这条路是通的 ✓ ⇒ `/term`、`/screen` 的**连接**同样**可以也应该**共有 ✓✓
  （现在两边各写一遍 ✗）。
· **判据** ✓：一段代码如果**不含 UIKit / Android View 类型** ✓，那它就**不该**待在原生视图里 ✗。

### 本轮做了什么（第一步 ✓）

建了 **`shared/src/commonMain/…/screen/ScreenProtocol.kt`** ✓ —— 把**平台无关的那一半**收进去：
`ScreenProtocol`（帧解析 ✓，与Server服务端 `pack()` 逐字一致 ✓）、
`ScreenInputMessages`（三种输入消息 ✓）、`StickyModifiers`（状态机 ✓）、
`ScreenGeometry`（归一化 ＋ 黑边判定 ✓）。

**单测** ✓：`ScreenProtocolTest` **10 条** ✓ —— 全绿 ✓（`137 → 147 条，失败 0` ✓）。
钉住的正是**最容易各写各的**地方 ✓：**大端** ✗（按小端读长度会变成天文数字 ✓）、
**0 块帧是心跳不是坏帧** ✓（踩过的坑 ✓）、**归一化基准是"画面实际显示的矩形"** ✗（拿整个控件算会整体偏移 ✓）。

**并且确认了"两边都能用"这条路是通的** ✓✓ —— 链接出来的 ObjC 头里有：
```objc
@interface SharedScreenProtocol : SharedBase
+ (instancetype)screenProtocol;
- (SharedScreenProtocolFrame *)parseBytes:(SharedKotlinByteArray *)bytes;
@end
SharedScreenGeometry / SharedScreenInputMessages / …Tile/Header/Frame   都可见 ✓
```

### ⚠️ 但**还没接上** —— 这一步不做，等于又多了第三份 ✗

**现在的状态是"建好了共有层，但两边还在用自己那份"** ✗✓ ——
**只有把两边都改成调它 ✓，这次搬迁才算数** ✓。**这是下一步的第一件事** ✓：
① iOS 的 `AirScreen.m`/`AirTerminal.m` 改成调 `SharedScreenProtocol` 等（ObjC 调 Kotlin ✓ 已验证可行 ✓）；
② Android 同样改 ✓（并删掉它那份重复 ✓）；
③ 之后再把 **`/term`、`/screen` 的连接**搬进 commonMain（Ktor ✓ 与 `/ws` 同一套 ✓），
原生视图最终只剩下**画布 ＋ 事件源** ✓。

## 🎉🎉🎉 2026-09-30 第二十九轮：**那个 `B` 修掉了** ✓✓✓ —— 三字节转义

### 真因：`ESC ( B` 是**三字节**的

`ESC ( B` 是"**选 ASCII 字符集**" ✓ —— tmux 在 attach 时**第一件事就是发它** ✓。
而我的剥离器对"其它转义"一律 `i += 2` ✗ ⇒ **吃掉 `ESC (`、把 `B` 留下** ✗✓
⇒ 那个 `B` 就**当成普通文字打了出来** ✓✓ —— **一个孤零零的 `B`，位置正好在开头** ✓，与实测完全吻合 ✓✓。

**修法** ✓：`ESC` 后面跟的是**设计符**（`( ) * + #` ✓）时要**多吃一个字节** ✓；
第三个字节还没到的话，整截留给下一帧 ✓（和上一轮那条跨帧规矩一致 ✓）。

**实测判据** ✓✓：应用里那行现在是 `/opt/homebrew/bin/brew: line 4: …` ✓ ——
与 `tmux capture-pane` 的原文**一字不差** ✓✓，`B` 没了 ✓。

### ⚠️ 顺带发现：上一轮那个"行缓冲"其实是**死代码** ✗✓

查的时候才发现 —— `StripANSI` 里还留着 `\r` ⇒ `\n` 的转换 ✗✓ ⇒
**`\r` 在到达行缓冲之前就被换掉了** ✓ ⇒ 我上一轮加的那段**从来没生效过** ✗。已删掉那句 ✓。

### ⚠️ 然后我把它弄空白了，又修回来（这段值得记 ✓）

删掉转换、把 `\r` 改成"**清空当前行**"之后 ✗ —— **整个终端一片空白** ✓✓。
原因：tmux 用的是 **`\r\n`** ✓ ⇒ `\r` 一清 ✓、紧接着 `\n` 提交的**就是空行** ✓ ⇒ 全空 ✓。

**⇒ 回车不是"清空"，是"光标回到行首"** ✓✓ —— 正确语义是**覆写**：
光标拨回 0 ✓，之后的字**从头盖上去** ✓。
这样 `\r\n` 是"提交整行 ＋ 换行" ✓，而进度条的 `\r` 是"把这行擦了重画" ✓✓。
已按覆写模型重写 ✓（带一个 `_col` 光标列 ✓）。

**⇒ 教训** ✓：**"回到行首"与"清空这一行"是两件事** ✗✓ —— 二者在"后面还跟着换行"时**看不出来** ✓，
只在"回车重写"时才分道扬镳 ✓；而我把它们当成了同一件事 ✓。

## 🟡 2026-09-30 第二十八轮：终端渲染 —— 修了两个真毛病，但那个 `B` **还在** ✗

### 先看现场：截图里那行开头的 `B`

```
B/opt/homebrew/bin/brew: line 4: /tmp/fakebin/INSTALLED: No such file or directory
```

**读代码坐实了机制** ✓✓：转义剥离是**按每一帧**做的 ✗ —— 而一个转义序列
**会被 WebSocket 分帧劈开** ✓ ⇒ 前半被当"没结束的序列"**静默吃掉** ✗、后半
**当成普通文字打出来** ✓✓。`ESC [ 1 B`（光标下移）被劈成 `ESC[1` 与 `B` ✓ ——
**正好就是一个孤零零的 `B`** ✓。

### 修了两处（都是真毛病 ✓）

① **跨帧保留未完成的转义** ✓ —— `StripANSI` 只吃**完整**的序列 ✓，
   读到一半就交回来 ✓，由调用方留着跟下一帧拼 ✓。
② **`\r` 不再当换行** ✗✓ —— 原来是 `\r` ⇒ `\n` ✓ ⇒ `\r\n` 变成**两个换行** ✓（满屏空行 ✓），
   而进度条那种"回车重写同一行"完全错 ✗。改成**行缓冲** ✓：
   未换行的部分单独拿着 ✓，`\r` = 把当前行清掉重写 ✓✓。

### ⚠️ 但那个 `B` **还在** ✗ —— 所以这两处没解释它

**用 tmux 的原文一对，就分得清了** ✓✓：
```
tmux capture-pane -p -t aircontrol | grep opt/homebrew
  → /opt/homebrew/bin/brew: line 4: …          ✓ 源里【没有】B
原始字节： 2f6f 7074 …                            ✓ 就是 '/opt/…'
```
**⇒ `B` 是我的渲染产物** ✗✓ —— 而且**修完还在** ✗ ⇒ **另有别的原因** ✓（不是分帧那一条 ✓）。

### 这一轮真正值钱的是**方法** ✓✓

现在有了**权威对照物** ✓✓：`tmux capture-pane -p` 拿到的就是**应该显示成什么样** ✓。
⇒ 下一轮不用再靠肉眼比 ✗，**直接把应用的渲染结果与它逐字节对照** ✓✓
（把 `_text.text` 打出来跟它 diff ✓）—— 这类"多一个字符"的问题，**对一次就现形** ✓。

### ⚠️ 我自己的失误（这轮第三个）

做整块替换时**顺手删掉了夹在中间的方法** ✗ —— 我的切片从 `p_append` 到 `p_closeSocket` ✓，
而 `p_note:` **正好定义在两者之间** ✗✓ ⇒ 一起没了 ✓（编译器报的是 `no visible @interface … p_note:` ✓）。
⇒ 从 git 取回原文补上 ✓✓。**教训**：整块替换前先看一眼**这块里都有什么** ✗，
别假设"锚点之间只有我要换的东西" ✓。

## 🎉🎉 2026-09-30 第二十七轮：补上**粘滞修饰键**（又一处"界面提供了、iOS 却拒绝" ✗）✓✓

`CTRL / ALT / SHIFT` 那排键**一直摆在界面上** ✓，而我这边原来回的是
**"iOS 版暂不支持"** ✗✓ ⇒ 按了什么都不发生 ✓ —— 与触摸那处**同一种病** ✓。

**照 Android 的状态机逐字实现** ✓（`AirTerminalRenderView.kt` ✓）：
`active`（一次性）＋ `locked`（锁定）两套标志 ✓、`consumeSticky()` 用完即清 ✓、
`notifyModifiers()` 回传页面 ✓。

**应用规则（三种键各有各的规矩 ✗✓，不是简单拼一起）**：
· **Ctrl ＋ 字母 ⇒ 控制字符** ✓（`Ctrl+A`=0x01、`Ctrl+C`=0x03 ✓ —— 终端的根本约定 ✓）；
· **Alt ⇒ 前缀一个 ESC** ✓（终端界的 meta 键 ✓）；
· **Shift ⇒ 不硬改字节** ✓（软键盘本来就会给大写 ✓；硬改会把中文与多字节序列弄坏 ✗）；
· **Shift+Tab ⇒ `ESC [ Z`** ✓（反向制表是**另一个序列** ✓，不是"TAB 加个标志" ✓）。
**接在唯一出口上** ✓（`p_sendBytes` ✓）⇒ `key` 方法与键盘打字**一处接上、两处生效** ✓。

### 实测（不用触摸也能验 ✓✓）

启动时**临时锁定 CTRL** ✓ → 截图 → **`CTRL` 那个键变成蓝色高亮** ✓✓
（其余 `TAB/ALT/SHIFT` 仍是灰的 ✓）⇒ 状态机 → `modifiers` 事件 → 页面高亮，**整条链通了** ✓✓。

### ⚠️ 顺带修掉一个真 bug：属性是"一个一个、顺序不保证"来的

第一次测**没高亮** ✗ —— 因为我在 `p_maybeConnect` 里就锁了 CTRL ✓，
而那一刻 **`modifiers` 回调还没到** ✗（属性顺序不保证 ✓）。
⇒ 改成**回调一到就补发当前状态** ✓✓（与 Android 的 `lastCapability` 重放同一条道理 ✓）——
这同时修好了**视图复用**那条路 ✗✓（复用后会拿到新回调 ✓，不重放就会显示上一轮的状态 ✓）。

### ⚠️ 我自己的一个失误，也记下来

第一版实现**插错了位置** ✗：有一处锚点属于 `AirScreen.m` ✓ ⇒ **静默没生效** ✗ ⇒
类扩展**声明了不存在的方法** ✓（编译通过 ✓）⇒ **运行到就崩** ✓✓
（`unrecognized selector sent to instance` ✓）。
**而线索我其实打印出来了** ✗✓：`grep` 数出的是 **4 而不是 5** ✓ —— **我看到了却没核对** ✗。
⇒ 重做时改成**带断言 ＋ 事后按 `{` 结尾复查实现** ✓✓（声明以 `;` 结尾、实现以 `{` 结尾 ✓ ——
只数名字会把两者混在一起 ✓）。

## 🎉 2026-09-30 第二十六轮：补上触摸输入（界面原来在**撒谎** ✗）＋ 查实一个环境限制

### ① 触摸输入：界面上写着，代码里没有

屏幕页底部一直写着 ✓：
> 点一下 = 点击 · 拖动 = 滚动 · 长按后拖 = 拖拽

—— 而 iOS 这边**一行触摸处理都没有** ✗✓。**界面承诺了就得做到** ✓
（这正是本仓那条"界面不许撒谎"的规矩 ✓）。

**按Server服务端 `Main.kt` 的 `when (type)` 一字不差地实现** ✓（坐标全是 **0..1 归一化** ✓）：
`click{x,y,button}` ✓ / `scroll{x,y,dy}` ✓ / `move{x,y}` ✓。

**⚠️ 两个容易做错的地方，都做了处理** ✓✓：
· **归一化必须相对"画面实际显示的那块矩形"** ✗✓ —— 图像是 `ScaleAspectFit` 的 ✓，
  上下有**黑边** ✓；拿整个 `bounds` 归一化的话，点黑边也会被当成点了画面 ⇒ **坐标整体偏移** ✓。
· **点在黑边上就不发** ✓✓（"宁可不发，也不要在人家桌面上乱点" ✓ ——
  与Server服务端"缺参数就丢掉、不猜坐标"是同一条规矩 ✓）。
· 手势上：长按要**先于**拖动被认出 ✓（`requireGestureRecognizerToFail` ✓），
  否则轻轻一动就被判成滚动 ✓，**永远轮不到拖拽** ✓。

### ② 查实一个环境限制：这台机器**没有 Simulator 界面** ✗

想真点一下验证触摸 ✓ —— 一路查下来：
```
ls /Applications/Xcode.app/Contents/Developer/Applications/*.app     → 空
find /Applications/Xcode.app -maxdepth 4 -name Simulator.app         → 空
```
**⇒ `Simulator.app` 在这台机器上根本不存在** ✗✓（只有**无头**的模拟器设备 ✓，
`xcrun simctl` 能装、能启动、能截图 ✓，但**发不了触摸** ✗）。

**⇒ 这也解释了之前每一次"驱动模拟器界面"的失败** ✓✓
（AppleScript 拿不到进程 ✓、桌面上看不到窗口 ✓ —— 因为**压根没有窗口** ✓）。

**⚠️ 所以这一条的准确说法** ✓：**代码写完、编过了；但触摸这条路【运行时没验到】** ✗ ——
不是"试了不行" ✗，而是**这台机器上没法试** ✓。**要验它得在你自己那台装了 Xcode 界面的机器上** ✓。

## 🎉🎉 2026-09-30 第二十五轮：**Info.plist 两处提交摩擦 ＋ Release 真跑** ✓✓

### ① 出口合规声明（缺了每次上传都被拦 ✗）

`ITSAppUsesNonExemptEncryption` **原来没有** ✗✓ —— 后果是**每次上传**都要人工回答一次
"用了什么加密" ✓，而且 **TestFlight 构建会一直卡在"缺少合规信息"** ✓。
本应用只用 **HTTPS/TLS 这类标准加密** ✓ ⇒ 属于**豁免**范围 ⇒ 按 Apple 的规矩填 **`false`** ✓✓。
**判据** ✓：构建后的 Info.plist 里 `ITSAppUsesNonExemptEncryption => false` ✓。

### ② iPad 方向不全（会被拒 ✗）

工程声明了 `TARGETED_DEVICE_FAMILY = '1,2'`（含 iPad ✓），
而 Apple 的规矩是「**支持 iPad 就必须四个方向都支持**」✓ ——
原来只写了三个 ✗（缺 `PortraitUpsideDown` ✓）⇒ **提交会被拒** ✓✓。
补上完整的 `UISupportedInterfaceOrientations~ipad` ✓（四个方向 ✓）。
⚠️ 另一条路是显式声明 `UIRequiresFullScreen` 并放弃 iPad 分屏 ✓ ——
这里选**补齐四个** ✓，因为 Kuikly 的 flex 布局本来就跟着尺寸走 ✓。
**判据** ✓：`plutil -lint` OK ✓、构建后 Info.plist 里四个方向齐 ✓。

### ③ Release 构建**真跑了一遍**（不只是"能编" ✗✓）

Release 与 Debug 是**两条不同的路径** ✓（Release 关断言、开优化 ✓）——
上一轮只验了"编得过" ✗，这一轮把 **Release 包装进模拟器真跑** ✓✓：
```
02:57:05 <- AcpSync ＋ ListAiProfiles      ← 应用在查询 ✓
02:57:06 /term attach（80x24）             ← ★ 终端连上了 ✓
02:57:15 / <- Ping                         ← 心跳稳 ✓，无崩溃 ✓
```
**⇒ Release 包能跑、能连、终端能用** ✓✓。

## 🎉🎉 2026-09-30 第二十四轮：**转向"发布"，清掉两个会被拒的拦路石** ✓✓

### ① 应用图标（原来**根本没有** ✗✓ —— 提交必被拒 ✓）

查出来的现场 ✓：**没有 `Assets.xcassets`** ✗、`Info.plist` 里也没有图标声明 ✓
⇒ 以"发布"为目标的话，这是**硬拦路石** ✓（App Store 无图标直接拒 ✓）。

**做法** ✓：仓库里本就有现成图源 ✓（`assets/icons/aircontrol.icns` ✓）——
用 `iconutil` 拆开 ✓，取里面的 **`icon_512x512@2x.png` ＝ 1024×1024** ✓✓（正好是 iOS 要的那张 ✓）。

**⚠️ 又一个会被拒的点** ✗✓：那张图**带透明通道** ✓（macOS 图标本来就是圆角透明 ✓）——
而 **App Store 明确不许**（*Invalid App Store Icon … can't be transparent* ✓）。
`sips --deleteProperty hasAlpha` **不起作用** ✗（实测 ✓）⇒ 改用 **JPEG 往返**（JPEG 无 alpha ✓，
最高画质 ✓）压平 ✓✓。

**接进工程** ✓：`gen-project.rb` 里加资源引用 ＋ `ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon` ✓。
⚠️ 资源**必须进 Resources 构建阶段** ✗✓ —— 只 `new_reference` 的话文件在工程里"看得见" ✓
但**不会被打进 app** ✓（这种"看得见却没生效"最容易骗过自己 ✓）。
⚠️ 还踩了一下 ✗：第一版用了 `fd`（那个 `FDFullscreenPopGesture` 子 group ✓）
⇒ 路径拼成 `iosApp/FDFullscreenPopGesture/iosApp/Assets.xcassets` ✗ ⇒ 报
*"None of the input catalogs contained a matching … named AppIcon"* ✓ —— 换成**主 group** 才对 ✓✓。

**判据（两个都实测 ✓✓）**：
```
Assets.car                                  ✓ 257528 字节
Info.plist → CFBundleIcons → AppIcon        ✓（含 CFBundleIcons~ipad ✓）
```
**外加肉眼验证** ✓✓：装到模拟器上，**主屏出现了 `AirControl` 的图标** ✓（iOS 自己做了圆角遮罩 ✓）。

### ② Release 构建（发布必须用 Release ✓）

```
xcodebuild -configuration Release …  →  BUILD SUCCEEDED   ✓✓
```
⚠️ 这条**特别值得单独验** ✗✓：当初选 SPM ≥2.26 的理由就是
「**那版才修了 SPM 接入 release 构建编译错误**」✓ —— 现在**实测过了** ✓✓。

## 🎉🎉🎉🎉 2026-09-30 第二十三轮：**画面出来了 —— Mac 桌面真真切切显示在 iOS 应用里** ✓✓✓✓

**实测截图** ✓✓：**森林壁纸 ✓、左侧 Dock ✓、顶部菜单栏 ✓、一个带真实内容的终端窗口** ✓✓
—— 全都显示在模拟器里的 iOS 应用上 ✓。
顶栏是实时统计（`画面 5fps`✓）、正中那块「画面还没来」**不见了** ✓、
底部输入工具条与映射说明都在 ✓。

**⇒ 上一轮那句 `status` 重复注册，就是最后一格** ✓✓✓。
从"iOS 连不上"一路查到这里 ✓：**根因不在 iOS 渲染器、不在 socket、不在字符串编码** ✗，
而在**页面代码里一个重复的事件注册** ✓ —— 一个纯粹的、共享层的、
**Android 也中招**的 bug ✓✓（已用 `--rerun-tasks` 验过 Android 137/0/0 ✓）。

### iOS Client客户端至此具备

| 能力 | 状态 |
|---|---|
| 连接 / 配对 / 心跳（10 秒一次） | ✅ 实测 |
| **终端**（真远端 shell 输出） | ✅ 实测（截图里有我发的命令 ✓） |
| **画面**（真 Mac 桌面） | ✅ **本轮实测** |
| 输入能力 / 工具条 | ✅ 实测 |

**⚠️ 仍然欠着的** ✗：终端的**完整 ANSI 渲染**（现在只剥转义序列 ✓，无颜色/光标定位/备用屏 ✓）、
粘滞修饰键 ✗、触摸映射 ✗、**真机**没跑过 ✗。

## 🎉🎉🎉 2026-09-30 第二十二轮：**真凶 —— `AirScreen` 把 `status` 注册了两次** ✓✓✓

**ASCII 二分 ＋ 两支诊断，逼出了矛盾** ✓✓：把哨兵换成 `__FIRST_FRAME__` ✓、
并让 `if`/`else` **各写一个可辨识的标记** ✓（`MATCH …` / `NO len=…` ✓）。
结果：**顶栏显示 `__FIRST_…`**（我的串到了 ✓）—— 可**两个标记一个都没出现** ✗✓
⇒ **收到它的，根本不是我改的那个处理器** ✓。

**顺着这条线一查，真凶现形** ✓✓✓：`AirScreen` 块里**注册了两次 `status { }`** ✗
（行号 4993 与 5016 ✓）—— 而在 Kuikly 里，**同一视图注册两次，后一个会顶掉前一个** ✗✓
⇒ **我那个 `FRAME_ARRIVED` 比较根本没机会跑** ✓ ⇒ `screenHasFrame` 永远起不来 ✓✓。

**而第二个是从终端那边复制粘贴过来的** ✗✓：它写的是 `ctx.terminalStatus = it` ✓
＋ 一句 `键盘输入 → 终端` 的焦点逻辑 ✓ —— 它自己的注释都写着
*「通道自己的状态（**终端**已连接/已断开）单独放」* ✓ ⇒ **它本该属于终端视图** ✗，不属于屏幕 ✓。

**至此每一处现象都对上了** ✓✓✓：顶栏是
`TopBarNote.text(focusedPane, screenNote, terminalStatus)` ✓ —— **我的串是从 `terminalStatus` 那条路显出来的** ✓✓
（所以 `screenNote` 一直没变 ✓，而顶栏却能看到它 ✓）。

**修法** ✓：**删掉那个重复的** ✓ —— `AirScreen` 现在**只剩一个 `status`** ✓✓。
**Android 回归** ✓：`--rerun-tasks` 强制重跑 ⇒ **137 条 0 失败 0 跳过** ✓（改的是**共享**代码 ✓）。

**⚠️ 这条很可能就是用户报的第 7 条** ✓✓（「屏幕视图总是连不上：点了能看到画面，过一会又断开」✓）——
而且**Android 上是同一个病** ✗（同一份共享代码、同一个重复注册 ✓）。

**⚠️ 规矩又救场** ✓✓：删代码时我前两次尝试**都被自己的断言拦下** ✗
（第一次行号因撤回诊断而移位 ✗、第二次深度算错 ✗）—— **两次构建都"成功"** ✓，编的却是**没改过的文件** ✓✓。
**断言 ＋ 删前 grep** ✓ 就是为这种时刻准备的 ✓。

## 🟢 2026-09-30 第二十一轮：**我这半边全部排除** ✓✓ —— 播报确实发了、串也对、回调也有

**第一步：先读"到底哪块提示在显示"** ✓✓（比再猜字符串强 ✓）——
`ScreenCenterHint.forScreen` 一共三种 ✓，而界面显示的是**第三种**：
```kotlin
// ③ 通道说是通的，可一帧都没来
if (waitedLongEnough) {                 // = screenWaited && !screenHasFrame
    title = "画面还没来"; body = "Server服务端连着，但一帧都没送过来。"
```
⇒ **`canCapture` 是 true** ✓（否则会显示「画面出不来」✓）、**通道也没报故障** ✓
（否则「屏幕通道没通」✓）⇒ 唯一为假的就是 **`screenHasFrame`** ✗。

**⚠️ 同时纠正我自己一个推理错误** ✗✓：我前几轮拿**顶栏那格**当"`screenNote` 的读数" ✓ ——
**那是错的** ✗：顶栏是 `TopBarNote.text(focusedPane, screenNote, terminalStatus)` **算出来的** ✓，
**不等于** `screenNote` ✓ ⇒ 之前"说明 `else` 分支走了"的判断**没有根据** ✓。

**第二步：打"这句到底有没有被执行"** ✓✓ —— 前几轮我验证的都是"**属性到了**" ✓，
却从没验证过"**回调被调用**" ✗✓（存下来 ≠ 被调用 ✓）。结果一针见血 ✓✓：
```
[AirScreen] 画布块运行（第 1 帧）
[AirScreen] p_fireStatus(发送 '画面已到') 回调有        ← ★★★ 执行了、串对、回调也有
[AirScreen] 画布块运行（第 2 帧）…
```
**⇒ 我这半边**全部排除** ✓✓**：播报**被调用了** ✓、发的是**准确的 `画面已到`** ✓、回调**不是 nil** ✓。

**⚠️ 顺带：规矩又救了一次** ✓✓ —— 第一次加诊断时 python **断言失败**（锚点少写了 markdown 星号 ✗）
⇒ **诊断根本没加上** ✗，而构建照样"成功" ✓；按规矩**先 grep** ✓ 才发现是 0 ✓，重做才对 ✓✓。

**⇒ 下一轮：干净的二分** ✓✓ —— 把哨兵换成**纯 ASCII** ✓（如 `"__SCREEN_FIRST_FRAME__"` ✓）：
好了 ⇒ **中文串在途中变了** ✗；还不行 ⇒ **不在串上** ✓，往 Kuikly 的字典转换那边挖 ✓。
现在**其他可能都被排掉了** ✓ ⇒ 这一步的结论一定是确定的 ✓。

## 🟢 2026-09-30 第二十轮：**把收到的属性全打出来** ✓✓ —— 一举排掉一整支可能 ✓

**做法** ✓✓：不猜"`status` 是不是 nil" ✗（那只能回答一个是非题 ✓），
而是把**每个属性键连同值的类名**都打出来 ✓ —— 一次看清**谁到了、谁是回调、谁是值** ✓：
```
prop: status   (__NSMallocBlock__)      ← ★★★ status 回调**确实到了** ✓✓
prop: input    (__NSMallocBlock__)      ✓
prop: frame    (NSConcreteValue)        ✓
prop: deviceId / host / pin / port / quality / token   (__NSCFString)
prop: maxFps / maxWidth                        (SharedInt)
```
**⇒ 回调**不是 nil** ✗ ⇒ 我那声播报**确实发出去了** ✓✓ —— 而且 `status` 与 `input` **两条都在** ✓。

**⇒ 于是一整支可能被排掉了** ✓✓：**回调接线没问题** ✓（两条通道都通 ✓）。
剩下**唯一**的可能就是：**页面收到的那串字，与 `FRAME_ARRIVED` 对不上** ✗✓。

**⇒ 下一轮做一个干净的二分** ✓✓：把哨兵换成**纯 ASCII** ✓（例如 `"__SCREEN_FIRST_FRAME__"` ✓）——
· 若**好了** ✓ ⇒ 就是**中文串在途中变了** ✗（编码/规范化 ✓）；
· 若**还是不行** ✗ ⇒ 问题不在串上 ✓，得往页面那边再挖 ✓。
**两种结果都长知识** ✓，这就是"一步钉死"该有的样子 ✓。

**⚠️ 方法论（记下来 ✓）**：**"全打出来"比"猜一个"强得多** ✓ ——
猜只能回答是非 ✓；打全了**同时**排掉一整类原因 ✓（这轮一次就排掉了"回调没接上" ✓）。

## 🎉🎉🎉 2026-09-30 第十九轮：**抓到自我抵消的死循环并修掉** ✓✓✓

**一行日志就抓到了** ✓✓（沿用终端那次的招 ✓）：在 `dealloc` 和复用钩子上打日志 ✓ ——
```
02:37:36 收到能力（input）
02:37:44 hrv_prepareForeReuse（被回收进复用池）已收帧 38      ← ★★ 画布被换出树!
```
**⇒ 画布其实【显示过】** ✓✓（收了 38 帧 ✓），然后在 **8.0 秒**被换出去 ✓ ——
与 `FIRST_FRAME_MS` **精确对上** ✓✓。而**只有 `dealloc` 才销毁** ✓ ⇒ 是**进复用池** ✓（不是销毁 ✓）。

**根因是一个自我抵消的死循环** ✓✓：
```
帧到 → 播报画面已到 → screenHasFrame=true → 画布【进树】
     → ref 跑 awaitFirstFrame() → screenHasFrame=false   ✗
     → 等够 FIRST_FRAME_MS → screenWaited=true → 说明块回来
     → 画布【被换出树】                                    ✗✗
```
**画布进树这件事，正是那条标志造成的** ✗ —— 而 `awaitFirstFrame()` 又把它清掉 ✓ ⇒ 必然被自己抵消 ✓。

**修法** ✓✓：`awaitFirstFrame()` **不再清** `screenHasFrame` ✓（初次进入时它本来就是 false ✓，
不需要谁去清 ✓）；只有**「重试接一次」**才清 ✓（那才是"这条连接不算数、从头来"的意思 ✓）。

**实测（判据 ✓✓）**：修完之后
**`hrv_prepareForeReuse` 不再出现** ✓✓ —— 画布**留在树里** ✓；
而且顶栏开始显示**实时画面统计**（`画面 5fps`✓）—— 流是健康的 ✓。

**Android 回归** ✓：`--rerun-tasks` 强制重跑 ⇒ **137 条 0 失败 0 跳过** ✓（改的是**共享**代码 ✓，必须验 ✓）。

**⚠️ 仍未收的最后一格** ✗：正中那块「画面还没来」还没走 ✓ ⇒
**我那条 `status` 播报还没落到页面上** ✗ —— 但**同一条回调机制上的 `input` 是落到了的** ✓✓
（输入工具条出现过 ✓）⇒ 下一轮**照方抓药** ✓：给 `_statusCallback` 打一行日志 ✓，
看它到底是不是 nil ✓（`input` 就是这么一下看清的 ✓）。

## 🎉 2026-09-30 第十八轮：**对照实验证明Server服务端完全健康** ✓✓ —— 断开的责任在 iOS 这边

**做法** ✓（这轮最值的一步 ✓）：不碰模拟器 ✗，直接用**探针**（纯 Kotlin Client客户端 ✓，
`SessionProbe --mode screen` ✓）连**同一条** `/screen` 通道 ✓，跑 45 秒 ✓：
```
45.3s ── 结束：45 秒内 222 帧 / 1274112 字节 = 4.9 帧/秒，最长帧间隔 476ms ──
判据：画面静止时【最长帧间隔】应当 < 7000ms（Client客户端看门狗是 6000ms）
```
**⇒ Server服务端一直好好地推帧** ✓✓（4.9 帧/秒 ✓、最长间隔 476ms ✓）——
而且日志里那句 `/screen detach` **只是探针自己到时收工** ✓，不是Server服务端出问题 ✓。

**⇒ 结论** ✓✓：**Server服务端不是问题** ✓；iOS 那 ~8 秒就断 ✗，**是我这边的 socket 关掉的** ✗✓
（而且**连错误都没报** ✗：既没有 `屏幕断开` ✓、也没有 `对方关闭` ✓ ⇒ 恰恰说明**不是对方关的** ✓✓）。

**⚠️ 方法论（与第十三轮同一条，这次要记住 ✓✓）**：
**能跑的那份实现就是最好的文档** ✓ —— 上一轮读 Android 的 `setProp` 一眼看穿事件机制 ✓；
这轮**探针**就是那条通道的**参照实现** ✓ ⇒ 下一轮直接**对照探针的 socket 处理** ✓。

**⚠️ 顺带记一条容易误判的** ✗✓：Server服务端日志里
`/screen 推送结束：…`（在 `catch` 里 ✓）**从来没出现过** ✓ ⇒ 说明**不是Client客户端断开** ✓；
而 `for (frame in incoming)` 正常结束才会走到 `finally` 里那句 `/screen detach` ✓
—— 这两句的**有无**就是"谁先松手"的判据 ✓。

## 🎉🎉🎉 2026-09-30 第十七轮：**画布不显示的根因找到了** —— `input` 能力通道从来没接 ✓✓✓

**根因** ✓✓：页面用 `ScreenCenterHint.forScreen(canCapture = ctx.screenCanCapture, …)` 决定要不要显示
正中那块「画面还没来」✓ —— 而 **`screenCanCapture` 来自 `AirScreenEvent.input`** ✓
（Server服务端 attach 时推的 `{"type":"input", …}` ✓）。
**iOS 侧这条通道从头到尾没接** ✗✓，而且**更隐蔽的一层** ✗：
那条能力是 **JSON 文本帧** ✓ —— 而我的收帧循环**只处理二进制** ✗✓ ⇒ **能力全被丢掉** ✓✓。
⇒ `screenCanCapture` 保持默认 false ⇒ **说明块被强制显示** ✓ ⇒ **画布永远进不来** ✓✓
—— **这跟收没收到画面毫无关系** ✗（我们收了几十帧，界面照旧 ✗）。

**⚠️ 线索其实一直在屏幕上** ✗✓：页面源码里那句注释写的就是这个症状 ✓ ——
*「实测症状（round 349 复现）：屏幕区底下那行写着「**只能看，点不动 ——**」」* ✓
而**我们前几轮的截图最底下那行，正是它** ✓✓ —— 我看了好几轮都没往那儿看 ✗。

**修了什么** ✓：
① 接住 **`input`** 属性回调 ✓（与 `status` 同一套机制 ✓）；
② 收帧循环**补上文本帧** ✓ → 解析 `{"type":"input"}` → **原样转给页面** ✓
  （⚠️ 刻意**不在这里解释字段** ✗ —— 那些键名的规矩在共享侧 ✓，还有单测钉着 ✓；
   原生侧再解释一遍就是把同一套规矩抄两处 ✓，抄错了就是"界面说点不动、其实点得动" ✓）；
③ `msg == nil`（对方优雅关闭）**当断开** ✓ → 触发重连 ✓；
④ 播报从"只发一次"改成**每 2 秒重播** ✓ —— 因为页面每次**画布进树**都会跑
  `ref { awaitFirstFrame() }` 把标志清零 ✓，而**画布进树正是这条标志造成的** ✗ ⇒ 一次性播报必被自己抵消 ✓。

**实测（判据 ✓✓）**：
```
[AirScreen] 收到能力（input）
```
界面底部**当场变样** ✓✓：出现了输入工具条（`ESC/TAB/CTRL/方向键/↵` ＋ 「打进去」✓）、
输入映射说明（`点一下 = 点击 · 拖动 = 滚动 · 长按后拖 = 拖拽`✓）、
还报出了**对方的前台窗口名**（`前台窗口：Terminal`✓）—— 而**「只能看，点不动」那句不见了** ✓✓。

**⚠️ 仍未收的** ✗：正中那块「画面还没来」还没走 ✓（范围已大大收窄 ✓）。
**下一轮** ✓：看Server服务端那条能力里 `screen.available` 到底是 true 还是 false ✓
（若 false，问题在**Server服务端**那半 ✓；若 true，就是页面 `waitedLongEnough` 那条计时 ✓）。

## 🟢 2026-09-30 第十六轮：诊断**没显示出来**这件事本身就是答案 ✓✓ —— 判断大幅收窄

**先立一条铁证** ✓✓：新代码**确实在应用里** ✓（用认 UTF-16 的搜索数 ✓）：
```
iosApp.debug.dylib:  'NO g'（我刚加的诊断） × 1   ✓
                     '画面已到'（新常量）    × 3   ✓
                     '第一帧'（旧常量）      × 0   ✓✓
```
⇒ **不是"框架没更新"** ✗（我上一轮猜错过一次 ✓）。

**⇒ 而那个双向诊断（`NO g<长度> w<长度> …`）在界面上**根本没出现** ✗✓ —— 这恰恰说明：
**`if (it == FRAME_ARRIVED)` 那一支走到了** ✓✓ —— 因为匹配时**不会改写 `screenNote`** ✓，
顶栏留的是**更早一次的旧值** ✓（`画面已到` ✓）。
**⇒ 也就是说：那个"精确比较永远不成立"的结论，是我**看错了** ✗✓** —— 比较**很可能一直是成立的** ✓。

**⚠️ 那画布为什么还是不显示** ✗ —— 现在线索指向**两条**，都很具体 ✓：
① **页面有个 `ref { ctx.awaitFirstFrame() }`** ✓（注释：*两处用它 —— ① 进屏幕视图时；② 点「重试接一次」* ✓）
   ⇒ **它会把 `screenHasFrame` 重置** ✓。而「说明块 ↔ 画布」是 `vif` **二选一**的 ✓
   ⇒ 画布一进树 ⇒ `ref` 一跑 ⇒ **又归零** ✗✓ —— **这是个自我循环** ✓✓。
② **自动重连根本没触发** ✗✓：Server服务端日志里**只有一次 `/screen attach`** ✓
   ⇒ 说明我那 1.5 秒重连**没跑** ✓ —— 而 `p_receiveLoop` 也**没打 "屏幕断开"** ✗
   ⇒ **socket 没报错** ✓ ⇒ 多半是对方**优雅关闭** ✓：`receiveMessage` 回的是 **`msg=nil, err=nil`** ✗✓，
   而我只在 `err != nil` 时才处理 ✓ ⇒ **空消息被当成"再收一次"** ✓ ⇒ 死循环 ✓✓。

**⇒ 下一轮（很具体）** ✓✓：① `p_receiveLoop` 里把 **`msg == nil` 当关闭**处理 ✓ → 触发重连 ✓；
② 查 `ref`/`awaitFirstFrame` 的时序 ✓ —— 让"重连后的首帧"能把标志**重新点亮** ✓
（我这轮已加了"断开时复位 `_reportedFirstFrame`" ✓，正好配合 ✓）。

## 🟢 2026-09-30 第十五轮：改了断开处理（两个真问题 ✓），但**比较仍不成立** ✗ —— 并纠正了上轮的一个误读

**先纠正我自己的一处误读** ✗✓：上轮我说"任何普通状态都会把 `screenHasFrame` 打回 false" ✓ ——
**读错了** ✗。4993 行那句是**有条件的** ✓：
```kotlin
} else {
    ctx.screenNote = it
    if (it.startsWith("屏幕已连接")) {      // ← 只有这个前缀才重置
        ctx.screenHasFrame = false
        ctx.screenWaited = false
    }
}
```
（只看了 grep 出来的那一行 ✗，没看它上面的 `if` ✓ —— **教训：grep 只能给线索，不能当结论** ✓。）

**但顺手查出两个真问题并修了** ✓✓（都在 `AirScreen.m`）：
· **`_reportedFirstFrame` 从不复位** ✗ ⇒ 一旦断线 ✓，下一条连接即使收到帧 ✓
  也**不会再播报 `画面已到`** ✗ ⇒ 页面的 `screenHasFrame` 永远回不到 true ✓。已改为**断开时复位** ✓。
· **断线时把 `屏幕断开：…` 当状态报给页面** ✗ ⇒ 那条会占用页面的状态通道 ✓（本次实测已确认：
  去掉它之后 `screenHasFrame` 不再被打断 ✓）。已改为**只记日志、不占通道** ✓。
· 另加**意外断开后 1.5 秒自动重连** ✓（终端那边早有这条 ✓，屏幕这边一直没有 ✗）。

**⚠️ 但画面还是没出来** ✗ —— 而且证据是矛盾的 ✓：
`status` 处理器**确实挂在 `AirScreen` 上** ✓（第 4934 行 `AirScreen {` 包着第 4978 行的 `status {` ✓）；
两边的串**都在** ✓（拆开数 ✓：`iosApp.debug.dylib` 里 `画面已到` **UTF-16LE 三处** ✓、
Kotlin 的 `debugFramework` **UTF-16LE 一处** ✓）—— 可比较**就是不成立** ✗（界面仍落 `else` ✓）。
⚠️ 顺带记一个诊断工具的坑 ✗：**`strings` 对中文无效** ✓（Kotlin/Native 存 UTF-16 ✓），
而且**UTF-8 和 UTF-16 的计数要拆开看** ✗✓ —— 我上轮把两者**加在一起**报数 ✓，等于什么都没说明 ✓。

**⇒ 下一轮一步就能钉死** ✓✓：临时把 `else` 分支改成**显示诊断** ✓ ——
`ctx.screenNote = "len=" + it.length + " codes=" + it.take(6).map { it.code }` ✓✓，
截图就能看到**页面到底收到了什么** ✓（长度 + 码点 ✓）—— 是多了空白 ✓、还是根本是别的串 ✓，一目了然 ✓。

## 🟢 2026-09-30 第十四轮：哨兵换成 JSON 安全的串（**已证明编进应用** ✓✓）—— 但页面还是没切过去 ✗

**改了什么** ✓：`AirScreenEvent.FRAME_ARRIVED` 从 `"\u0001第一帧"` → **`"画面已到"`** ✓
（那个控制符**过不了 iOS 的 JSON** ✗，已实测 ✓；长注释写在常量旁边 ✓）。
iOS 侧同步改成同一个串 ✓。

**怎么证明"真的编进去了"** ✓✓ —— 这里有个**工具坑** ✗✓：
**`strings` 对中文是无效的** ✗（Kotlin/Native 用 **UTF-16** 存字符串 ✓，`strings` 只找 ASCII ✓）。
改用**认 UTF-16 的搜索** ✓ 才看见真相 ✓：
```
iosApp.debug.dylib:        {'画面已到': 3}      ← 应用里就是新常量 ✓✓
debugFramework/Shared:      新串=1 旧串=0        ← Debug 产物是新的 ✓
releaseFramework/Shared:    新串=0 旧串=1        ← Release 是旧的（本轮没编它 ✓）
```
⚠️ 顺带搞清一件事 ✓：`Shared` 是**静态框架** ✓（`isStatic = true` ✓）⇒ 它**链进主二进制** ✓，
应用包里**没有** `Frameworks/` 目录 ✓ —— 找它要去 `iosApp.debug.dylib` ✓。

**Android 回归** ✓：`--rerun-tasks` 强制重跑 ⇒ **137 条 0 失败 0 跳过** ✓（改的是共享常量 ✓，必须验 ✓）。

### ⚠️ 但提示块还是没消失 ✗ —— 说明**还有一层**

两边现在都是**同一个普通串** ✓，比较**应当**成立 ✓，可顶栏仍然显示着它 ✓（落 `else` ✓）⇒
**`screenHasFrame` 要么没置上、要么被重置了** ✗。
**下一轮的最强线索** ✓✓：页面里有一条**「重新等一次首帧」** ✓
（`ConsolePage` 的注释：*两处用它 —— ① 进屏幕视图时（`ref`）；② 用户点「重试接一次」* ✓）
⇒ **它会把 `screenHasFrame` 重置** ✓ —— 而我的事件是在**原生视图建好之后**才发的 ✓，
很可能**发在重置之前** ✗ ⇒ 置上又被清掉 ✓。下一轮就查这条时序 ✓。

## 🎉🎉 2026-09-30 第十三轮：**事件机制搞明白了** —— Kuikly 的视图事件不是"发"的，是**当属性传下来的** ✓✓✓

**读 Android 侧一眼看穿** ✓✓：
```kotlin
"status" -> { statusCallback = propValue as KuiklyRenderCallback; true }
"input"  -> { inputCallback  = propValue as KuiklyRenderCallback; true }
…
statusCallback?.invoke(mapOf("text" to text))     // ← 用回调，不是"发事件"
```
**⇒ 页面把一个 `KuiklyRenderCallback` 当【属性】传下来** ✓✓，**键名就是事件名** ✓。
我前两轮一直在"把事件发上去" ✗（`sendWithEvent:` ✓，还试过 `sync:` ✓）—— **那条路根本不通** ✗✗，
而**正路是把回调接住、存起来、调它** ✓。已按这个改了两个视图 ✓。

**改完当场见效** ✓✓✓ —— 页面顶栏出现了 **`第一帧`** ✓✓：
```
[≡] [⋯ 控制] [第一帧…]
```
**⇒ 原生视图 → Kotlin 页面的事件通道，第一次真的通了** ✓✓（这就是那条 `FRAME_ARRIVED` ✓）。

### ⚠️ 但画布还是没切过去 —— 最后一环也定位到了 ✗

页面是**精确字符串比较** ✓：
```kotlin
status {
    if (it == AirScreenEvent.FRAME_ARRIVED) ctx.screenHasFrame = true   // "\u0001第一帧"
    else ctx.screenNote = it                                            // ← 我们落进了这里 ✗
}
```
而 `FRAME_ARRIVED` 的**首字符是个控制符 `\u0001`** ✓（当初故意选的 ✓，见那边的注释 ✓），
**它在传到 iOS 时丢了** ✗ ⇒ 比较不相等 ⇒ 落进 `else` ⇒ 被当普通状态文字显示出来 ✓
（截图顶栏那句 `第一帧` 就是铁证 ✓）。
**⇒ 下一轮一行就能收** ✓：把那个哨兵换成 **JSON 安全**的串 ✓ ——
它定义在**共享侧** ✓，两个平台共用同一个常量 ✓ ⇒ 改了对 Android 也是同一条比较 ✓，不会改坏 ✓。

## 🟢 2026-09-30 第十二轮：**收帧解帧完全正常**（35 帧 ✓✓）—— 卡在「让画布显示出来」那一环 ✗

**上了诊断日志（这轮最值的一步 ✓）** —— 就像终端那次靠一行 `NSLog` 定位到 frame 一样 ✓。
应用侧日志（实测 ✓✓）：
```
[AirScreen] 收到消息 type=0 字节=11953
[AirScreen] 解帧：收到 11953 字节
[AirScreen] 解帧 OK：full=0 1280x832 块数=2      ← 头解开了、块也数出来了 ✓
… 已收帧 35                                     ← 35 帧 ✓✓
```
**⇒ 网络 ✓ 解帧 ✓ 贴图 ✓ 这条链是通的** ✓✓ —— **问题只在"显示"** ✗：
页面那块「画面还没来」不消失 ✓，而它与原生画面是**二选一**的 ✓
（`vif({ !ctx.screenHasFrame })` ✓，原生 View 会盖住 Kuikly ✓）⇒ **画布被提示块压着** ✗。

**试过但无效的** ✗✓（都**已撤回** ✓，不留没验过的改动）：
`sendWithEvent:data:sync:YES` ✓（怀疑无 sync 那个只是排队没冲刷 ✓）—— 对症状**毫无影响** ✗。
⇒ 事件回传这条路**还没打通** ✓，而 Kuikly 的头文件里有**三个**口 ✓：
`sendWithEvent:data:` ✓ / `sendWithEvent:data:sync:` ✓ / **`fireCallbackWithID:data:`** ✓（还没试 ✗）。
**下一轮从这儿接** ✓：先确认「Kuikly 的视图事件到底怎么送达页面」✓ ——
最省事的判据是**拿终端那边同样的事件通道做对照** ✓（它也发 `status` ✓，同样没验过到达 ✗）。

**⚠️ 诊断日志暂时留着** ✓（下一轮还要靠它 ✓），定位完要撤 ✓。

## 🟢 2026-09-30 第十一轮：屏幕视图**真的连上并收到 20 帧真画面** ✓✓ —— 但还**没显示出来** ✗

**先记一次"上轮自己的错"** ✗✓：上轮我把日志查错了文件 ✓（测试Server服务端起了**重复实例** ✓，
新起的报 `端口被占了` ✓，应用实际连的是**上一台** ✓）⇒ 这轮**每一步都先验前提** ✓：
Server服务端数必须为 0 ✓ → 起来后必须**真的在监听** ✓（`lsof` 看到 pid ✓）→ 令牌必须 43 位 ✓。

**拿到硬证据了** ✓✓（Server服务端日志 ✓）：
```
02:10:15 /screen attach 1280x832 @5fps 采集=screencapturekit（1280x832，maxWidth=1280）
02:10:15 /screen 光标自检：(751,531) → 期望 (756,531) → 实测 (756,531)（rc=0）→ 真能注入 ✓
02:10:19 /screen 1280x832 @5fps 画质0.72：20 帧 / 4.2 秒 = 251.6 KB，即 60.0 KB/秒（平均 12882 字节/帧）
02:10:23 /screen detach
```
⇒ **连接 ✓、抓屏 ✓、20 帧真画面推出去了 ✓✓** —— 这是屏幕这条线**第一次走到这么远** ✓。

### 这轮补的一个真缺口 ✓

**`AirScreen` 一条事件都没发过** ✗✓ —— 而页面**切到画布**靠的正是它 ✓：
```kotlin
const val FRAME_ARRIVED = "\u0001第一帧"     // 首字符是控制符，故意的
```
页面里「说明块」和「画面视图」是**二选一**的 ✓（原生 View 会盖住 Kuikly ✓）⇒
**信号不来，画布就永远不显示** ✗✓。已补上（首帧时回传一次 ✓，只发一次 ✓）。
⚠️ 顺带学一条 ✗：**ObjC 不许在字符串字面量里写 `\u0001`** ✓
（`universal character name refers to a control character` ✓）⇒ 得用 `%C` 构造 ✓。

### ⚠️ 但**画面还是没出来** ✗（如实记 ✓）

界面上仍然是「**画面还没来** / 一帧都没送过来」✓，而且**4 秒后就 `/screen detach`** ✗
（两次运行**完全一样** ✓：20 帧 → detach ✓）。
⇒ 两种可能，**都还没排除** ✗：① 帧没到我的视图（socket 4 秒就断了 ✓）；
② 到了但事件没送达页面 ✓。**下一轮**：先给 `AirScreen` 的收帧路径加**可见日志** ✓
（就像终端那次靠一行日志定位到 frame 的问题 ✓ —— **这一步最省时间** ✓）。

## 🟡 2026-09-30 第十轮：把屏幕视图**真跑了一遍**（临时改页签验的 ✓ 已撤回 ✓），抓到三个真 bug

**怎么验的** ✓：`AirScreen` 在「屏幕」页签里 ✓，而页面只创建可见页签的视图 ✓ ⇒
**临时把默认页签翻成「屏幕」** ✓（代码里标了 `TEMPORARY-VERIFY` ✓），验完**已撤回** ✓
（`grep TEMPORARY-VERIFY` 零残留 ✓、默认值回到 `true`/`false` ✓、Android 137/0/0 ✓、iOS 也编过 ✓）。

**验证确实有效** ✓ —— 视图真的被实例化了 ✓，而且它的日志把问题一步步说了出来 ✓：
```
[AirScreen] 连 127.0.0.1:18090/screen（凭据：一次性码）…
[AirScreen] 凭据变了 → 重连
[AirScreen] 连 127.0.0.1:18090/screen（凭据：令牌）…
```

### 抓到的三个真 bug ✓✓

**① URL 里没带 `pin`** ✗ —— 从终端那边抄 URL 时漏了 ✓（Server服务端日志：`拿码=false` ✓）。
**② 凭据后到却不重连** ✗✓ —— Kuikly **一个属性一个属性**地设 ✓，顺序不保证 ✓ ⇒
视图很可能在**令牌还没到**时就先连了一次 ✓，那一连必然被拒 ✓（`deviceId=（空） 带令牌=false` ✓）；
而"连过就不再连" ✗ ⇒ **后面令牌到了也不重连** ✗ ⇒ 屏幕永远是黑的 ✓。
⇒ 照 Android 的 `screenConnectionKey` 补上「**连接身份 ＝ 地址 ＋ 凭据**」✓，
**凭据变了就断开重连** ✓✓（只比 `host:port` 是不够的 ✗ —— 那个 key 根本没变过 ✓）。
**③ 竞态：旧 socket 的取消回调把新 socket 也杀了** ✗✓ ——
换凭据时 `p_close` 旧 socket 再开新的 ✓，而**旧 socket 的取消回调是异步到的** ✓
⇒ 它一到就 `p_close` ✓，而那时 `_ws` 已经是**新** socket 了 ✗ ⇒ **把新连接也取消了** ✗✗
（现场：`连 …（凭据：令牌）` 之后紧跟 `屏幕断开：cancelled` ✓，Server服务端 `/screen attach` **一次都没出现** ✓）。
⇒ 回调里先**认领**："这个 task 还是不是 `_ws`" ✓ —— 不是就直接返回 ✓。
**`AirTerminal` 也加了同样的认领** ✓（它现在能用只是**恰好**在连上之后才换凭据 ✓，迟早会撞 ✓）。

### ⚠️ 还没坐实的（如实记 ✗）

**Server服务端那句 `/screen attach` 我**没抓到** ✗** —— 因为我的测试Server服务端**起了重复实例** ✓
（新起的那个报 `端口被占了` ✓，应用实际连的是**上一台** ✓），日志被我查错了文件 ✓。
⇒ **三个修复都是真的、也都看到了效果**（不再 `cancelled` ✓、凭据重连生效 ✓），
但"**`/screen attach` + 画面上真的出现 Mac 桌面**"这最后一格，**还没拿到证据** ✗。

## 🟡 2026-09-30 第九轮：屏幕视图**写完了、编过了**，但**运行时没验到** ✗

**做了什么** ✓：`AirScreen.m` 从「只接 frame ＋ 回显属性」换成了**真实现** ✓ ——
自持 `NSURLSessionWebSocketTask` 连 `/screen` ✓、按 `ScreenStreamer.pack` 的格式解帧 ✓
（`[4 字节大端 header 长度][JSON header][载荷]` ✓）、把每块 JPEG 贴到 `CGBitmapContext` 上 ✓ 再显示 ✓。

**两条上一轮的教训，这次一次写对了** ✓：
· 接 `frame` 属性 ✓（Kuikly 不自己设 `view.frame` ✗ —— 见第八轮 ✓）；
· 方法签名用 **`hrv_callWithMethod:params:callback:`** ✓（不是 `args:` ✗）。
**另外主动防了一个坑** ✓：CoreGraphics 画布的 **y 轴朝上** ✗（屏幕坐标朝下 ✓）⇒ 贴图时翻了 `h - y - th` ✓，
否则画面会**上下颠倒** ✓（这类错很难一眼看出来 ✓）。
**还接上了一个已有的机制** ✓：**0 块帧要当心跳、不能当坏帧** ✓ ——
那正是**第五轮**给Server服务端加的 `ScreenStreamer.keepAlive` ✓（治「画面静止 ⇒ Client客户端误判断线」✓）。

**⚠️ 但运行时没验到** ✗（如实记 ✓）：
`AirScreen` 在**「屏幕」页签**里 ✓，而 Kuikly 的页面**只创建可见页签的视图** ✓ ⇒
不切到那一页，这个类**一次都不会被实例化** ✓。实测也印证了 ✓：
Server服务端日志里**只有 `/term attach（80x24）`** ✓、**没有 `/screen attach`** ✗，`AirScreen` 一条日志都没有 ✓。
**⇒ 要验它，就得在模拟器里点一下「屏幕」页签** ✗ —— 而从这台机器上驱动模拟器界面**没走通** ✓：
`osascript` 拿不到 Simulator 进程（`-1728` ✓）、窗口也不在前台 ✓；
页签状态**没有持久化** ✗ ⇒ 也没法「种一个进去」✓。
**⚠️ 所以这条的准确说法是：代码写完了、编过了、判据想好了，但【没跑过】** ✗。

## 🎉🎉🎉 2026-09-30 第八轮：**iOS 终端真的显示出来了** ✓✓✓

**屏幕上是真画面** ✓（实测截图 ✓）：
```
[aircontrol] 收到一帧 544 字节
zhaoyu@zhaoyudeMacBook-Air AirControl-dev % echo
"你好，iOS 真终端 $(date +%H:%M:%S)"
你好，iOS 真终端 01:51:11                       ← 我从 Mac 上发的命令 ✓
zhaoyu@zhaoyudeMacBook-Air AirControl-dev %      ← shell 提示符 ✓
```

**上一轮那个"零 frame"，一次读到两个真 bug** ✓✓：

**① `frame` 是**从**属性通道来的** ✗✓ —— Kuikly **不自己设 `view.frame`** ✗：
```objc
// KuiklyRenderLayerHandler.mm
- (void)setRenderViewFrameWithTag:(NSNumber *)tag frame:(CGRect)frame {
    [viewHandler hrv_setPropWithKey:@"frame" propValue:@(frame)];   // ← 当属性发!
}
```
⇒ **视图得自己接** ✓，而且值是 **`NSValue` 包着的 `CGRect`** ✓（要 `CGRectValue` ✓）。
我原来只认 `host/port/deviceId/token/pin`，其余一律 `return` ✗ —— **`frame` 就这么被丢掉了** ✗✓
⇒ 永远是零尺寸 ✓（上一轮 `NSLog` 打出的 `{{0, 0}, {0, 0}}` 就是它 ✓）。
⚠️ `AirScreen` **同一个坑** ✓ —— 一起修了 ✓。

**② 方法入口的签名我也写错了** ✗✓：
正确的是 **`hrv_callWithMethod:params:callback:`** ✓（`params` 是 **JSON 字符串** ✗ 不是字典 ✓），
我写的是 `args:` ✗ —— 那是个**不存在**的签名 ✓ ⇒ **方法根本不会被调用** ✓
（也就是说：`key`/`showKeyboard`/`enterCopyMode` **一次都没生效过** ✓）。

**⚠️ 还没做的（照旧 ✓）**：完整 ANSI 渲染 ✗（现在只剥转义序列 —— 没颜色/光标定位/备用屏 ✓；
截图里那行 `B/opt/homebrew/bin/brew…` 开头多出来的 `B` 就是**剥残的转义序列** ✓）、粘滞修饰键 ✗、
触摸映射 ✗、以及 `AirScreen` 的**真画面**（它现在只是接了 frame ＋ 回显属性 ✓）。

## 🟡 2026-09-30 第七轮：真终端**协议层通了**，但**画不出来**（frame 是零 ✗）

**做到哪一步** ✓：`AirTerminal.m` 从"占位"换成了**真实现** ✓ ——
自持 `NSURLSessionWebSocketTask` 连 `/term` ✓、收字节 → 剥 ANSI → 追加显示 ✓、
`UIKeyInput` 收键盘输入 ✓、`hrv_callWithMethod:` 处理 `key`/`showKeyboard`/`enterCopyMode` ✓、
用 `performOnContextQueueWithTask:` 回传事件 ✓（**不再手工 cinterop** ✗ —— 公共头里就有 ✓）。
**协议层判据（实测 ✓✓）**：Server服务端日志出现
`01:50:22 [daemon] /term attach（80x24）` ✓✓ —— **真终端连上了** ✓，而且断线后会自动重连 ✓
（`/term detach` → 46 秒后又一次 `/term attach（80x24）` ✓）。

**但屏幕上什么都看不见** ✗ —— 连我自己写进视图的**诊断行**都不显示 ✓
⇒ 说明**这个视图根本没被显示** ✓。加了一行 `NSLog` 打 frame ✓，**一次定位** ✓✓：
```
[AirTerminal] layoutSubviews self={{0, 0}, {0, 0}} text={{0, 0}, {0, 0}} hidden=0 alpha=1.00 super=KRView
```
**⇒ frame 是零** ✗✓ —— 它在 Kuikly 的 `KRView` 里 ✓，但**没拿到尺寸** ✗。

**⚠️ 下一轮从这儿接** ✓：Kuikly 的 `KuiklyRenderViewExportProtocol` 里有个**可选**的
`+ (id<KuiklyRenderShadowProtocol>)hrv_createShadow` ✓，而 `KuiklyRenderShadowProtocol` 的 `@required` 里
正是 **`hrv_calculateRenderViewSizeWithConstraintSize:`** ✓ ——
**多半就是"没有 shadow ⇒ Kuikly 算不出尺寸 ⇒ 给零 frame"** ✓（下一步先验这一条 ✓）。
⚠️ 那行 `NSLog` **暂时留着** ✓（它是现在唯一能看见 frame 的手段 ✓），等布局修好了再撤 ✓。

## 🎉🎉🎉 2026-09-30 第六轮：**iOS Client客户端连上了，而且在稳定跑真协议** ✓✓✓

**Server服务端日志（实测 ✓✓）**：
```
01:45:11 已授权设备「iPhone (iOS)」（TW_-rrQX…）      ← 配对拿到令牌 ✓
01:46:50 <- AcpSync                                    ← 应用在查询 ✓
01:46:50 <- ListAiProfiles
01:47:00 <- Ping   01:47:10 <- Ping
01:47:20 <- Ping   01:47:30 <- Ping                    ← 每 10 秒心跳，一路稳 ✓
```
**界面上是完整控制台** ✓：`已连接` ＋ `终端` 页签 ＋ 整条键盘条（`ESC`/`TAB`/`CTRL`/方向键/`历史`/`↵` ✓）✓。

**这一轮补上的两块** ✓：
① **`DeviceSession` 里全部 25 个回调都包了 `onPage1/2/3`** ✓✓（上一轮只包了 5 个 ✓，
   剩下的连接后照样从后台线程碰 Kuikly ⇒ 崩同一个断言 ✓ —— 实测又崩了一次，正是它 ✓）；
② **两个原生视图的 iOS 版** ✓ —— Kuikly 是**按类名反射**找视图的 ✓
   （`KuiklyRenderLayerHandler.mm` 里 `[[KRClassFromString(viewName) alloc] init]` ✓，不符合就 `NSAssert` ✓），
   所以 `AirTerminal` / `AirScreen` **两个都得有** ✗✓ —— 少一个页面就崩 ✓。

### ⚠️⚠️ 但这两个视图现在是**占位实现，不是真终端** ✗

`AirTerminal.m` / `AirScreen.m` 目前只把**收到的属性回显出来** ✓，
目的明确：**让整条链路先跑通** ✓，而**不是**让人以为终端/画面已经能用了 ✗。
· 真终端：Android 侧用的是 vendored 的 **Termux 终端模拟器** ✓，而它**是 Java** ✗ ⇒ iOS 抄不了 ✓，得另做 ✓；
· 真画面：Android 侧是 `AirScreenRenderView`（1232 行 ✓，自持 WebSocket ✓）⇒ iOS 同样要另做 ✓。
**⇒ 下一步的正事就是它们** ✓。

### ⚠️ 顺带记一个我自己又踩的坑 ✗

新写的 `AirTerminal.h` / `AirScreen.h` 里，我**又**写了 `#import <OpenKuiklyIOSRender/…>` ✗✓ ——
就是第 9 轮那个"SPM 下没有这个目录、必然 file not found"的坑 ✓。
⇒ 改成 `@import OpenKuiklyIOSRender;` ✓ 才对 ✓（教训写在 `KuiklyRenderViewController.m` 里 ✓，**这次仍然没先看到** ✗）。

## 🎉🎉 2026-09-30 第五轮：**连上了！线程那味药对症** ✓✓✓

**做了什么** ✓：给"平台侧 → Kuikly"加了一座桥 ✓ ——
`shared/src/commonMain/.../util/KuiklyThread.kt` 里的 **`postToKuikly { … }`** ✓：
· **commonMain**：一句 `expect` ✓；
· **androidMain**：`actual = block()` —— **就是直接跑** ✓✓（Android 后台线程本来就允许 ✓ ⇒ **对 Android 零改动** ✓）；
· **iosMain**：`com_tencent_kuikly_ScheduleContextTask(...)` ✓✓ ——
  用的是 **Kuikly 渲染器自己给的 C 桥** ✓（`core-render-ios/Thread/KuiklyRenderThreadBridge.h` ✓），
  而 `core-cinterop-kuikly` **早就把它导给 Kotlin 了** ✓（在 klib 里能搜到那个符号 ✓）。
  回调是 **C 函数指针**（捕获不了 Kotlin 状态 ✗）⇒ 只能"**平台侧放槽 ＋ 静态回调在 context 线程取槽**" ✓，
  `IsCurrentOnContextThread` 已经在 context 线程上时**直接跑** ✓（不多排一次队 ✓）。
  接线上：`DeviceSession` 里 5 个回调包了 `onPage { … }` ✓。

**结果（实测 ✓✓）**：
```
01:42:04 [daemon] ⚠️ 有设备想接进来：「iPhone (iOS)」（来自 localhost）
```
—— **Server服务端收到连接了** ✓✓，而且应用**没崩在线程断言上** ✓（它自报的设备名也对 ✓）。

**⇒ 下一个崩溃换了种类，而那正说明线程问题解决了** ✓✓：
```
*** Terminating app … reason: '创建View组件失败 ViewName:AirTerminal 找不到对应View实现'
```
**⇒ 它连上了 ✓、要渲染【终端视图】时才崩** ✗ —— 而那个原生视图 **iOS 上还没做** ✓（本来就预期要另做 ✓）。

### ⚠️ 还没做完的（这下很清楚了 ✓）
· **iOS 原生视图（终端 / 画面）** ✗ —— 现在这就是**唯一的拦路石** ✓（Android 侧 2649 行 ✓，Termux 是 Java ✗）；
· `DeviceSession` 里**还有十几个回调没包** `onPage` ✗（`onApprovalRequest` / `onSessions` / `onAcpState` … ✓）——
  它们在连接后也会从后台线程碰 Kuikly ✓ ⇒ **迟早会崩同样的一个断言** ✗（下一轮一并包掉 ✓）。

### 🟢 2026-09-30 第四轮：**完整病因拼出来了** —— 是个系统性问题 ✓✓

**先纠正我上一轮的一个误读** ✗✓：栈里那帧 `p_initContextHandlerWithContextCode` **不是"正在初始化"** ✗ ——
它只是**注册回调的那个函数** ✓（`[_contextHandler registerCallNativeWtihCallback:^{ assert… }]` ✓，
那个 block 定义在它里面 ✓）⇒ **任何** Kotlin→native 调用都会在栈里显示它 ✓。
⇒ 所以"崩在初始化时"是个错觉 ✗，真凶是**连接之后**的某次调用 ✓。

**真凶（读 `DeviceSession.kt` 读出来的 ✓✓）**：会话回调**直接改 Kuikly 的 observable** ✗：
```kotlin
session.onState  = { next, detail -> state = next; status = detail; …; changed() }
session.onOutput = { pane -> terminal = stripAnsi(pane); changed() }
session.onCapabilities = { caps -> capabilities = caps; …; changed() }
```
这些回调跑在 **Ktor/WebSocket 的线程**上 ✓ —— 改 observable 会触发 Kuikly 的更新 ✓ ⇒ 走到 native ✓ ⇒ 断言 ✗。

**⚠️⚠️ 为什么 Android 一路没事、iOS 必崩** ✓✓（这才是根子 ✓）：

| | Kuikly 的断言 | 后台线程改 observable |
|---|---|---|
| **Android** | 只禁**主线程** ✓（`assert(!isMainThread())` ✓） | **允许** ✓ ⇒ 一直没暴露 ✓ |
| **iOS** | 要求**它自己那条 context 线程** ✗ | **崩** ✗✓ |

⇒ **同一份"在 Android 上完全正确"的代码，在 iOS 上是系统性错的** ✗✓。
⚠️ **连它们现有的"桥"也不行** ✗：`updateScope.launch { … setTimeout(pagerId, 0) { … } }` 那种写法
（`ConsolePage` 里好几处 ✓，注释写着"回到主线程再改 observable" ✓）——
`setTimeout` **本身**就是 Kuikly 调用 ✗ ⇒ 在 iOS 上从后台线程调它**照样崩** ✗✓。

**⇒ 下一轮的正路** ✓：Kuikly 自己就给了 API —— `performOnContextQueueWithTask:delay:` ✓
（在 `KuiklyRenderThreadManager.h` 里 ✓）。**要找出的是"哪一段 Kotlin 在别的线程上调了 Kuikly"** ✗
（栈里是 `p_initContextHandler` ← `callNativeMethodId:` ← Kotlin 的 `NativeBridge#toNative` ✓，
所以是**某段 Kotlin** 从非 context 线程发起了回调 ✓ —— 大概率是那次 `setTimer` ✓）。
⚠️ **别再往主线程上搬** ✗ —— 那是这轮已经证伪的方向 ✓。

## ⚠️ **没验到的**（别当成验过了 ✗）

| 没验 ❌ | 说明 |
|---|---|
| **真连上Server服务端** | **会去连了** ✓（种了真令牌之后 ✓），但**崩在线程断言上** ✗ —— 见上面那一节 ✓。Server服务端那边**仍然没收到完整会话** ✗ |
| **TLS 证书固定**（`PinnedClient.ios.kt` ✓） | 上面那条没通，所以它**也没被真正走到** ✗ |
| **原生视图**（终端 / 画面） | **根本没做** ✗ —— Android 侧 2649 行 ✓，且 vendored 的 Termux 是 **Java** ✗，iOS 必须另做 ✓ |
| **真机** | 只在模拟器上跑过 ✓ |

### 顺带记一条：iOS 测试目标现在**链不过** ✗

`./gradlew :shared:iosSimulatorArm64Test` 在 **link** 那一步失败 ✓，只有一个未定义符号：

```
"_com_tencent_kuikly_IsCurrentOnContextThread"
  ← 来自 Kuikly 的 cinterop（libcom.tencent.kuikly-open:core-cinterop-kuikly.a ✓）
```

它是 **Kuikly iOS 渲染器**提供的 ✓（C/ObjC ✓），而 Gradle 侧的测试链接**够不到那个渲染器** ✗
（渲染器在 SPM 那边 ✓）。⚠️ **注意**：**app 本身不受影响** ✓（它通过 SPM 链了渲染器 ✓✓）——
这是**测试目标特有**的问题 ✗。**没解决，如实记** ✓。

## 怎么生成工程

```bash
cd app/iosApp
ruby gen-project.rb                 # 用 xcodeproj gem 生成 iosApp.xcodeproj
```

⚠️ **工程是生成出来的，不是手改的** ✗✓：
要改配置就改 `gen-project.rb` ✓ —— 在 Xcode 里点出来的改动**下次一跑就没了** ✗。
（为什么用生成的：`project.pbxproj` 那种格式"改错一个括号就整个工程打不开、还不说哪儿错" ✗，
而这台机器上恰好有 `xcodeproj` gem ✓ —— 它是 CocoaPods 的底座 ✓。）

## 怎么构建

```bash
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer   # ⚠️ 见下
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
xcodebuild -project iosApp.xcodeproj -scheme iosApp \
  -destination 'generic/platform=iOS Simulator' -configuration Debug build
```

⚠️ **`DEVELOPER_DIR` 必须给** ✗✓：这台机器的 `xcode-select -p` 指向 CommandLineTools ✗
（见 `docs/user-machine-issues.md` 第 2 条 ✓）。工程里的那个构建阶段**自己也 export 了一遍** ✓，
所以 Xcode 图形界面里点构建时不用你操心 ✓；但**命令行**跑的时候最好也带上 ✓。

## 已经过的关（都有判据 ✓）

| # | 事 | 判据 |
|---|---|---|
| 1 | shared 产出 iOS framework | `:shared:linkDebugFrameworkIosSimulatorArm64` BUILD SUCCESSFUL ✓；产物 `Shared.framework`（arm64 / 76 MB / 静态库 ✓） |
| 2 | Kuikly 走 SPM 拉得到 | `xcodebuild -list` 输出 `OpenKuiklyIOSRender: … @ 2.26.0` ✓（**不用 CocoaPods** ✓） |
| 3 | 工程能被 Xcode 解析 | `xcodebuild -list` 列出 target `iosApp` ✓ |
| 4 | 桥接头找得到 ObjC 类 | `HEADER_SEARCH_PATHS` 指了 `$(SRCROOT)/iosApp` ✓ |
| 5 | `FDFullscreenPopGesture` 找得到 | 同上，多指了一条子目录 ✓ |
| 6 | 部署目标合法 | 14.1 → **15.0** ✓（Xcode 27 的下限是 15.0 ✓） |
| 7 | Kuikly 的模块被编出来了 | `DerivedData/…/OpenKuiklyIOSRender.build` ＋ `.modulemap` ＋ `.o` 都在 ✓ |

## 🟢 起不来的真因（已解决 ✓）—— **`-ObjC` 没加，入口类被链接器当死代码丢了**

**⚠️ 先记一次「假设被实测否掉」** ✗✓：我一度认定是**两侧 Kuikly 版本错配**
（Gradle 2.24.0 生成 `SharedKuiklyCoreEntry` ↔ SPM 2.26.0 找 `...KotlinCoreEntry` ✓）。
**升级到 2.28.0 之后类名一个字没变** ✗✓（实测 ✓）⇒ **这个假设是错的** ✓。
（升级本身没白做 ✓：它把版本拉齐到最新 ✓，而且 **Android 137 条单测 0 失败 0 跳过** ✓、
APK 正常 ✓ —— 见 commit ✓。但**它不是这个 bug 的解** ✗。）

### 真因链（每一环都有实测 ✓）

问：那句 `entry未实现该方法，请check下entry文件` 到底在说什么 ✓？
```objc
_coreEntryInstance = [[[entryClassWithFrameworkName:contextCode] alloc] init];
NSAssert([_coreEntryInstance respondsToSelector:@selector(callKotlinMethodMethodId:arg0:…)], @"entry未实现该方法…");
```
⇒ 它**只说明"拿到的实例不响应那个 selector"** ✓ —— 而**对 nil 发消息也恒为 NO** ✗✓
⇒ **"类没找到"和"类找到了但方法不对"会报同一句话** ✗✗（这就是它误导人的地方 ✓）。

**决定性的一步**：直接看**类到底进没进 app 二进制** ✓：
```bash
nm -gU iosApp.app/iosApp.debug.dylib | grep SharedKuiklyCoreEntry
# 什么都搜不到 ✗✓   —— 可它在 Shared.framework 里明明有 ✓
```
⇒ **它在静态框架里 ✓，却没被链进 app** ✗✓。

**为什么** ✓：Kotlin/Native 产出的是**静态**框架 ✓，而 ObjC 的类**只有在被显式引用时**才会被链接器拉进来 ✓
—— 入口类**恰恰没有任何代码引用它** ✗✓：Kuikly 是在运行时 `NSClassFromString(@"SharedKuiklyCoreEntry")` 现找的 ✓
⇒ **链接器看不见这个引用** ⇒ 判它是死代码 ⇒ 丢掉 ✓
⇒ 运行时拿到 **nil** ⇒ 断言炸 ✓。

**解法** ✓：构建设置里加 **`-ObjC`** ✓（`gen-project.rb` 的 `OTHER_LDFLAGS` ✓）——
它的作用就是"**把静态库里所有 ObjC 类和分类都拉进来**" ✓✓，正是"静态库 ＋ 运行时反射"这个组合的标准解药 ✓。
**判据** ✓：`nm` 里从 **0 个符号 → 4 个符号** ✓；启动后 **`entry未实现` 报错 0 次** ✓；截图里看到真界面 ✓✓。

## 附：另一个错误方向（留作记录 ✗）—— 两侧 Kuikly 版本错配

**症状** ✓：构建 ✓、安装 ✓、图标都在主屏上 ✓，**一启动就闪回主屏** ✗。崩溃报告说：

```
*** Terminating app due to uncaught exception 'NSInternalInconsistencyException',
    reason: 'entry未实现该方法，请check下entry文件'
  KuiklyRenderFrameworkContextHandler.m:84
    ← KuiklyRenderCore initWithRootView:contextCode:contextParam:param:
```

**查法（这条链值得记 ✓）**：
① 那句话在 Kuikly 源码里是 `NSAssert([_coreEntryInstance respondsToSelector:@selector(callKotlinMethodMethodId:…)]` ✓
  —— 意思是"**入口实例拿到了 ✓，但它不响应这个方法**" ✗；
② 往上读，实例来自 `entryClassWithFrameworkName:` ✓，它按名字去 `NSClassFromString` ✓，
   找不到就 log 一句 `framework:%@ 名字错误，找不到对应 **KuiklyKotlinCoreEntry**` ✓；
③ 于是去**看我这个框架到底导出了什么类名** ✓（`nm -gU Shared.framework/Shared | grep OBJC_CLASS` ✓）：

```
_OBJC_CLASS_$_SharedKuiklyCoreEntry        ← 我这边生成的 ✓
```

**⇒ 两边差一个词** ✗✓：

| 侧 | 版本 | 类名 |
|---|---|---|
| Gradle 侧（**生成** entry 的那个 ✓） | `2.24.0-2.1.21` | `Shared` + `Kuikly` + `CoreEntry` ✗ |
| SPM 侧（渲染器**要找**的那个 ✓） | `2.26.0` | `Shared` + `Kuikly` + **`Kotlin`** + `CoreEntry` ✗ |

**⇒ 真因：KSP 生成的入口类名在某个版本上改过**（`KuiklyCoreEntry` → `KuiklyKotlinCoreEntry` ✓），
而**本项目两条线用了不同版本** ✗：
Gradle/Maven 侧还停在 **2.24.0** ✓（当初就是为了避开升级 ✓），
SPM 侧按"必须 ≥2.26.0"取了 **2.26.0** ✓ ⇒ **一个用旧名字生成、一个按新名字去找** ✗✓。

⚠️ **这也正是「走 SPM 必须 ≥2.26.0」那条备注背后的真东西** ✓ ——
原来只记着"那版修了 SPM release 构建错误" ✓，**现在知道它还改了入口类名** ✓✓。

### 下一轮的做法（二选一 ✓，推荐前者 ✓）

① **把 Gradle 侧升到 2.28.0-2.1.21** ✓（最新 ✓，前面已经逐个制品核实过 HTTP 200 ✓）
   —— 然后**必须重跑 Android** ✗：137 条单测 ＋ APK 构建都要绿 ✓
   （Kuikly 版本是**全局**的 ✓，升了 Android 那边一起变 ✓，**不能只顾 iOS** ✗）。
② 把 SPM 侧降到 2.24.0 ✗ —— **不可行** ✗：2.24.0 那版 SPM 接进来 release 构建编不过 ✓
   （正是当初定"必须 ≥2.26.0"的原因 ✓）。

⚠️ **升完记得回来验这一条** ✓：`nm -gU Shared.framework/Shared | grep OBJC_CLASS | grep Kuikly`
应当出现 **`SharedKuiklyKotlinCoreEntry`** ✓（带 `Kotlin` ✓）。

## 历史卡点（已解决 ✓，留作记录）

### SPM 与 CocoaPods 在头文件上的那道沟

```
iosApp/KuiklyRenderViewController.m:13:9:
  error: 'OpenKuiklyIOSRender/KuiklyRenderViewControllerBaseDelegator.h' file not found
```

**根因（已查清 ✓）**：`Package.swift` 用的是 `publicHeadersPath: "include"` ✓，
于是 Xcode 生成的是**一张 umbrella modulemap** ✓：

```
module OpenKuiklyIOSRender { umbrella "…/KuiklyUI/core-render-ios/include" }
```

**根本不存在** `OpenKuiklyIOSRender/` 这个目录 ✗ ——
而文件里写的是 `#import <OpenKuiklyIOSRender/某某.h>` ✓，
这种 `<模块/头>` 写法**在模块外是按路径解析的** ✗ ⇒ 必然找不到 ✓。

**为什么样板工程没这问题** ✓：它走 CocoaPods ✓，而 CocoaPods 会把那些头**摆成一个真目录**
（`Pods/Headers/Public/OpenKuiklyIOSRender/…` ✓）⇒ 按路径直接就找到了 ✓。
**换成 SPM 就得自己解决这一层** ✗ —— 这就是"SPM 接 Kuikly"与官方 CocoaPods 文档之间那道**没人写出来的沟** ✓。

**试过但不够的**（省得下一轮重复 ✗）：
· 把 modulemap 所在目录加进 `HEADER_SEARCH_PATHS` ✓ —— **路径确实进去了**（日志里 `-I …/GeneratedModuleMaps-iphonesimulator` ✓），但**仍然不够** ✗（那写法就是按路径找 ✗）；
· 在文件头上加 `@import OpenKuiklyIOSRender;` ✓ —— **它自己成功了** ✓，但**没能让下面那两行解析** ✗。

**下一轮的正解（大概率 ✓）**：把那两行 `#import <OpenKuiklyIOSRender/某某.h>` 改成
`#import "某某.h"` ✓，再把 **umbrella 那个 include 目录**加进 `HEADER_SEARCH_PATHS` ✓
—— 文件**物理上就在那儿** ✓（`core-render-ios/include/KuiklyRenderViewControllerBaseDelegator.h` ✓ 实查过 ✓）。
⚠️ **难点在这儿** ✗：那个目录在 `DerivedData/…/SourcePackages/checkouts/` 下 ✓，
**路径不稳定** ✗ ⇒ 得找一个能引用的变量（`xcodebuild -showBuildSettings` 里翻 ✓），
或者干脆把那几个头 **vendor 进本仓** ✓（只有两个头，但可能连带更多 ✗ —— 要先看清引用链 ✓）。

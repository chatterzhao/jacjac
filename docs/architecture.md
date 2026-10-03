

### 🎯🎯 上一轮漏记的那段：**"点空"的真因是坐标比例错了** ✗✓

> **我看到的预览图是 840×1876，而真图是 1080×2412** ✓
> ⇒ **所有坐标都得乘 1080/840 = 1.2857** ✗✓ —— 而我几轮都直接拿预览里读到的数去点 ✗。

**实测校准** ✓：预览 (280,639) × 1.2857 = **(360,822)** ✓ —— 一点，
`/screen attach` 就从 0 变 1 ✓，截图从 137KB 跳到 **1,002,048 字节** ✓（**画面真的来了** ✓）。

**还有一层** ✗✓：**每一次开关面板，布局都变** ✓ ⇒
同一个「控制」按钮在两种布局里分别在 **(852,156)** 和 **(540,199)** ✓ —— **拿旧坐标点新布局就是点空** ✓。

⚠️ **而这一轮的文档写入就是那次失败的** ✗✓：脚本用 `read_text` 读进来时留下了
**孤立代理字符**（surrogates ✓），写回时 `UnicodeEncodeError` ✓ ⇒
**代码提交和推送都成功了，但这一段没落进文档** ✗ —— **现在补上，读写都带 `surrogateescape`** ✓。

### ✅ 画质三档：**原画 / 省流 / 流畅**（2026-10-01，用户提的 ✓）

**用户的判断和参考实现完全对上** ✓✓ —— `references/rustdesk` 里逐字有这三档：

```rust
// libs/scrap/src/common/codec.rs:894-923
pub const BR_BEST:     f32 = 1.5;    // Quality::Best      ← 原画
pub const BR_BALANCED: f32 = 0.67;   // Quality::Balanced  ← 均衡（我们暂不做）
pub const BR_SPEED:    f32 = 0.5;    // Quality::Low       ← ★ 流畅，他们的用词就是 Speed
```

**② 三档配的帧率是"档次越低、帧率越高"** ✓（`video_qos.rs:468-476` ✓）：
```
>= BR_BEST ⇒ 8/16   ／  >= BR_BALANCED ⇒ 10/20   ／  否则 ⇒ 12/24
```
⇒ **他们省钱靠"每帧更小"，不是"帧更少"** ✓✓ —— **这正是"画质可以差，但不卡"** ✓。

**③ 降的时候先降码率** ✓（`video_qos.rs` 的 `bitrate_first` ✓），注释：
「Fewer frames only save bytes with encoders that size frames for a fixed rate;
bitrate-targeted encoders keep the bitrate, so the bitrate has to come down first.」
⇒ **在"按固定质量编码"的编码器上，降帧率根本不省字节** ✗。

**⚠️ 而我们的机制必须和它不一样** ✗✓：
**我们的画面与输入是两条独立通道** ✓（`/screen` 走帧 ✓、`/ws` 走输入 ✓）⇒
**弱网下大帧会把输入报文堵住** ✓ ⇒ **"操作发不过去"的根因是【单帧太大】** ✓，不是帧数太多 ✓。
而我们是 **JPEG**（**没有码率目标** ✗）⇒ **降"每帧字节"只能靠分辨率 ＋ 画质** ✓。
⇒ **"流畅" = 面积与画质一起降、帧数【不降反升】** ✓✓（**与 `BR_SPEED` 同一个道理** ✓）。

**三档的杠杆**（`ScreenQualityLevel.levers()` ✓，**一处定义、三处引用** ✓）：

| 档 | maxWidth | maxFps | q | 分工 |
|---|---|---|---|---|
| **原画** | 1920 | 8 | high | **不人为限制** ✓ |
| **省流** | 640 | 1 | low | 省**总量** ✓（帧少 ✓） |
| **流畅** | 800 | **10** | low | 省**每一帧** ✓（帧小 ⇒ 不堵输入 ✓；帧还多 ⇒ 不卡 ✓） |

⚠️ **三个值都必须落在服务端认的范围内** ✗✓（`maxWidth ∈ [160,4096]` ✓、`maxFps ∈ [1,30]` ✓、
`q ∈ {low,normal,high}` ✓）—— **越界会被夹掉、界面却还写着那一档的名字** ✗✓ ⇒
`ScreenQualityLevelTest` 里那条**就是钉这个的** ✓（单测 8 条 ✓：含"流畅帧率必须高于省流"✓）。

**界面** ✓：**「画面」与「画质」分两行** ✓（**用户提的** ✓）——
**「画面」= 怎么放进控件** ✓（铺满屏幕／原始尺寸 ✓）；
**「画质」= 发多少数据** ✓（原画／省流／流畅 ✓，**是"单选"不是三个开关** ✓）。
⚠️ **挤一行已经出过一次事** ✗✓：五颗 chip 溢出 ⇒ 最后一颗被切在右边缘、**够不着** ✓。

**迁移** ✓：老的 `FLAG_SCREEN_THRIFT` 是个布尔 ✓ ⇒
**省过流的继续省流** ✓、**没省过的回原画** ✓（**不是"都变省流"** ✗ —— 那会让另一批用户
**什么都没动、画面却变糊** ✓）。**新增 `loadString`/`saveString`** ✓（**一个键存一个值** ✓ ⇒
**"两个开关都是 true"这种非法状态根本表示不出来** ✓）。

### 🎯🎯 用户实测："切画质，画面清晰度没变化" —— 量清了，**是必然的** ✗✓

**用户的观察是对的** ✓，**而链路没问题** ✓ —— 两头都验了：

**① 编码侧（`JpegQualityEffectTest` ✓，2 条）** ✓：
```
原画 1470x956@0.92 ⇒ 732,635 字节
流畅  800x520@0.40 ⇒ 131,391 字节      原画/流畅 = 5.6 倍
省流  640x416@0.40 ⇒  84,410 字节      原画/省流 = 8.7 倍
q 单独看：0.40 ⇒ 84,410 ／ 0.72 ⇒ 102,217 ／ 0.92 ⇒ 139,001（差 65% ✓）
```
⇒ **`q` 与 `maxWidth` 都完全生效** ✓ —— **数据侧真的差了 8.7 倍** ✓。

**② 显示侧（真机截图量出来的 ✓）** ✗✓：
```
画面那块只有【534 个设备像素宽】（1080 宽手机、左右分屏 ✓）
源 1470 → 缩 2.75 倍（超采样 ✓）
源  640 → 仍在超采样 ⇒ 看不出糊 ✗
源  800 → 仍在超采样 ⇒ 看不出糊 ✗
```
⇒ **三档的源分辨率【全都大于】面板的 534 像素** ✓ ⇒ **缩下来一样清楚** ✗✓
⇒ **"看不出变化"是数学上的必然** ✓✓ —— **而"省流"白降了 8.7 倍流量，一点都没让用户看出来** ✗。

**⇒ 判据分两层** ✓（**第一层不够，这是我自己先写错又复算出来的** ✗✓）：
1. **不再超采样**：`源 < 534` ✓ —— ⚠️ **光这一条不够** ✗：480 只放大 1.11 倍 ⇒ **仍然几乎看不出** ✓；
2. **真的看得出软**：`534 ÷ 源 ≥ 1.3` ✓ —— **这才是"看得见"的门槛** ✓。

**⇒ 三档据此改**
| 档 | 原 | 改成 | 放大倍数 | 观感 |
|---|---|---|---|---|
| **原画** | 1920 | 1920 ✓ | 0.36（缩 2.75× ✓）| 最清楚 ✓ |
| **省流** | 640 ✗ | **400** ✓ | **1.34×** | **看得出软** ✓ ＋ 1fps（省总量 ✓）|
| **流畅** | 800 ✗ | **280** ✓ | **1.91×** | **明显糊** ✓ ＋ 10fps（每帧最小、跟手 ✓）|

**✅ 判据** ✓：`ScreenQualityLevelTest` 10 条（新增"省流与流畅要真的看得出软" ✓ ——
**它把 `534` 与 `1.3` 两个数连同【出处】一起钉住** ✓）；全量 **262 条 0 失败** ✓。

⚠️ **还差**：**改完还没在真机上再看一眼** ✗（**新包已装 ✓，但用户正在用手机 ⇒ 没抢** ✓）。

### ⚠️ 一个方法论教训 ✗✓

**"降了参数"不等于"用户看得出来"** ✗✓ ——
我原来只核对了**发出的参数**（服务端日志三条各不相同 ✓，看着挺对 ✓），
**却没核对【它在用户那块屏幕上会变成什么】** ✗✓。
⇒ **凡是"给用户看的东西"，判据得落在【显示之后】** ✓ ——
**这次的 534 与 1.3 就是这么来的** ✓（**量屏幕，不是读配置** ✓）。

## 2026-10-01 🔍 **共有层家底核查 —— 那份"跑偏清单"已经过期了** ✗✓

> **动机** ✓：长期目标里带着一份"已建共有层、尚未接完"的清单 ✓（四条 ✓）。
> ⚠️ **而它是【背景】，代码才是权威** ✗✓ —— 照一份过期的清单干活 =
> **重做一遍已经做完的事** ✗（**这本身就是最贵的一种浪费** ✓）。
> ⇒ **逐条对着代码核了一遍** ✓，结果如下 ✓。

### 核的结果：**四条里三条已经做完，只剩一条** ✗✓

| 目标里的说法 | 核完的真实状态 | 证据 |
|---|---|---|
| ① iOS `AirScreen.m` 帧解析改用 `ScreenProtocol`、连接改用 `ScreenChannel` | ✅ **已接** | `AirScreen.m:493` `onFrame:^(SharedScreenProtocolFrame *f)` ✓；`:569` 注释写着「**共有层已经解好帧了** ✓（大端、JSON 头、块 —— 全在 `ScreenProtocol` ✓）」＋「**这一段原来是**我在这儿手写的 ✗」✓ |
| ② iOS `AirTerminal.m` 的转义/行缓冲/Ctrl 映射/修饰键搬进 commonMain | ✅ **已接** | `AirTerminal.m:12` `SharedTerminalChannel *_channel` ✓、`:22` `SharedTerminalBuffer *_buffer` ✓、`:105` `[SharedTerminalKeys.shared bytesName:mods:…]` ✓ |
| ③ Android 同样改、删掉重复 | ⚠️ **屏幕那半已接** ✓；**终端那半没有** ✗ | 见下 ✓ |
| ④ 终端 ANSI 渲染模型收进共有层 | ✅ **已收**（iOS 侧 ✓）；Android 那半仍靠第三方 ✗ | `TerminalBuffer` / `TerminalStyles` / `AnsiPalette` / `TerminalKeys` 都在 `commonMain` ✓ |

### 共有层现在有什么（14 份，约 2400 行 ✓）

```
screen/   ScreenProtocol 151 ／ ScreenChannel 244 ／ ScreenTap 214 ／ ScreenCursor 113
          ScreenQualityLevel 135 ／ ScreenStatus 48 ／ ScreenTypeText 47
terminal/ TerminalBuffer 297 ／ TerminalStyles 158 ／ TerminalKeys 116
          TerminalChannel 116 ／ AnsiPalette 90
view/     AirScreen 529 ／ AirTerminal 199     ← Kuikly 自定义 View（用类名找原生视图 ✓）
```

### ⚠️ **唯一真剩下的"两个真相"：Android 的终端核心** ✗✓

| | iOS | Android |
|---|---|---|
| 连接 | `TerminalChannel`（共有 ✓） | 同 ✓ |
| 显示缓冲 / 转义剥离 / 行缓冲 | `TerminalBuffer`（共有 ✓） | **`com.termux.terminal`** ✗ |
| 样式 | `TerminalStyles` ＋ `AnsiPalette`（共有 ✓） | `AnsiPalette` ✓ ＋ **`com.termux.terminal.TextStyle`** ✗ |
| 按键 | `TerminalKeys`（共有 ✓） | `StickyModifiers` ✓ ＋ **`com.termux.terminal.KeyHandler`** ✗ |

（证据：`AirTerminalRenderView.kt:14/15/226` 三处 import ✓）

**⇒ 也就是"同一件事两个真相"** ✗✓ —— **而且这一点目标里早就点出来了** ✓（"Android 靠 Termux 一份" ✓）。

⚠️ **但换掉 Termux 不是"搬个文件"** ✗✓：**Termux 给的是一整套 VT 仿真** ✓，
而我们的 `TerminalBuffer` **是照着"管道这头要看什么"写的简化版** ✓ ——
**直接换 = 拿一个更弱的仿真去替一个更强的** ✗ ⇒ **Android 的终端会退步** ✓。
⇒ **要做的话得先回答"我们到底需不需要完整 VT"** ✓（**那是设计决策，不是重构** ✓）。

### ✅ 这一节的实际用处 ✓

1. **下一个会话不会再照过期清单重做 ①②** ✓；
2. **判据留在这儿** ✓：*一段代码若不含 UIKit / Android View 类型，它就不该待在原生视图里* ✓ ——
   **拿它去量剩下的原生文件** ✓（iOS `AirScreen.m` 701 行 ＋ `AirTerminal.m` 380 行 ✓；
   Android `AirScreenRenderView.kt` 1320 行 ＋ `AirTerminalRenderView.kt` 872 行 ✓），
   **量出来的才是真待办** ✓；
3. ⚠️ **而"还有多少行"不等于"还有多少该搬"** ✗✓：**原生那边合法要干的活**
   （**把像素画出来 ＋ 把手势/键盘事件收上来** ✓）**本来就占大头** ✓。

### 🎯🎯🎯 **一个真 bug：iOS 的画质三档从来没生效过** ✗✓（"搬了就必须接上"的活标本）

**怎么抓到的** ✓：跑 iOS 的 UI 测试 ✓（`testScrollToConnectFormAfterFillNewCode` ✓），
在 daemon 日志里看到那条 attach ✓：

```
/screen attach 1280x832 @5fps … maxWidth=1280；画质=0.72（q=normal）
```

⚠️ **而那是【三档之前】的默认值** ✗✓ —— 三档做好之后，任何一档都**不该**发出这组数 ✓。

**排查链** ✓（每一步都留了证据 ✓）：
1. **源码对不对** ✓ ⇒ **对的** ✓（`screenView` 里 `val levers = level.levers()` ✓，
   **attr 路径里没有任何字面量** ✓）；
2. **包新不新** ✓ ⇒ **新的** ✓ —— 用 App 里静态链的 dylib 验的 ✓：
   ```
   iosApp.debug.dylib 里：thrifty 2 处 ✓／smooth 2 处 ✓／screenQuality 8 处 ✓／levers 2 处 ✓
   而【旧】的 screenThrift 0 处 ✓   ← ★ 旧状态名已经没了 ✓
   ```
   （时间也对得上 ✓：源码 21:11 ✓、App 21:31 ✓、当时 21:35 ✓）
3. **⇒ 那就只剩"这一端没接"** ✓ ⇒ **去查 `AirScreen.m` 认哪些 prop** ✓：
   ```
   认：frame/status/input/host/port/deviceId/token/pin/fit/offX/offY
   ✗ 不认：maxWidth ／ maxFps ／ quality        ← ★ 三根画质杠杆，一个都没接
   而建通道时【写死】了：maxWidth:1280 ／ maxFps:5 ／ quality:@"normal"
   ```

**⇒ 真因** ✗✓：**共有层算好了 `levers()` ✓、属性链也发下来了 ✓，
而 iOS 的原生视图【根本不理那三个键】，发的是自己写死的那组** ✓。
（**Android 那侧是认的** ✓ ⇒ **只有 iOS 一直没生效** ✓。）

> **⚠️ 这就是"搬了就必须接上"那条判据说的病** ✗✓：
> **共有层建好了、而这一端还在用自己那份 ⇒ 等于又多了一份** ✓
> —— 而且**多出来的那份是看不见的** ✓（**没有报错、没有日志、界面还照样显示三档** ✓）。

**修法** ✓：`AirScreen.m` 补三个 ivar（**默认值与接上之前逐字一致** ✓：`1280/5/normal` ✓）＋
认三个键 ✓ ＋ 建通道时用真值 ✓；**再加一句 NSLog 把真正发出去的三根杠杆打出来** ✓ ——
**模拟器上没有真机那种顶部状态行** ✓，**而 attach 参数只有服务端日志有** ✓ ⇒
**两端对不上时，得有句话能立刻说明是哪一头的错** ✓。

**✅ 判据** ✓：**iOS 模拟器 Release `BUILD SUCCEEDED`** ✓。
⚠️ **而"运行时真的变了"还没验到** ✗✓ —— 重跑那条 UI 测试时**它没有开屏幕视图** ✓
（`/screen attach` 2 → 2 ✓；那条测试本来只测"连接表单" ✓，开不开屏幕看时序 ✓）⇒
**下一趟只要屏幕视图一开，那句新日志就会把三根杠杆说出来** ✓。

### ⚠️ 这一轮的教训 ✗✓

**"共有层有这份代码"不等于"这一端在用"** ✗✓ ——
我前面几轮都在共有层加东西 ✓，**每轮都跑单测**（260 条全绿 ✓），
**却从没验过"iOS 发出去的到底是什么"** ✗✓。
⇒ **判据要落在【线上真的发了什么】上** ✓ ——
**这次的判据就是 daemon 那句 attach 日志** ✓（**而不是"我写了 levers()"** ✗）。

### 🎯🎯🎯🎯 **画质三档在 iOS 上【真的生效了】—— 根因是【属性顺序】** ✓✓（2026-10-01 实测 ✓）

**先说结论** ✓（**这次是端到端实测过的 ✓，不是"我改了代码"** ✓）：
```
iOS 日志 ：建通道用的画质杠杆：maxWidth=1920 maxFps=8 quality=high   ✓✓（原画档 ✓）
daemon   ：/screen attach 1470x956 @8fps                             ✓✓（真按原画档采 ✓）
```
**改之前** ✗：**iOS 日志是 `maxWidth=1280 maxFps=5 quality=normal`** ✓ ——
**那是硬编码的默认值，不是任何一档** ✓；**daemon 收到的也是 `1280x832 @5fps`** ✗。

### 排查链（每一环都有硬证据 ✓）

1. **先前那个修复（认三个键 ✓）不够** ✗✓ —— 加了 ivar ＋ 认键之后 ✓，
   **日志打出来的仍是默认值** ✓ ⇒ **说明三个键【根本没到】建通道那一刻** ✓。
2. **⇒ 去看属性【到达的顺序】** ✓（**不猜** ✗）—— `ConsolePage.kt` 的 `AirScreen attr { }` 里：
   ```
   host(…)  port(…)  pin(…)  deviceId(…)  token(…)     ← ★ 到这儿原生就把通道建了 ✗
   fit(…)  offX(…)  offY(…)
   maxWidth(…)  maxFps(…)  quality(…)                  ← ★ 来得太晚 ✗
   ```
3. **⇒ 真因** ✓：**原生是"按属性到达的顺序建通道"的** ✓ ——
   `host/port/pin/deviceId/token` 一到齐就 `p_maybeConnect()` ✓，
   **而建通道那一刻读的就是这三根杠杆的当前值** ✓ ⇒ **读到的还是默认值** ✗。

### ⚠️ 为什么【只有 iOS】中招 ✗✓

**Android 那侧恰好是在建通道【之后】才读这三个值** ✓ ⇒ **它一直是对的** ✓；
**而 iOS 是建的时候读** ✗ ⇒ **它一直是错的** ✓。
⇒ **同一份共有层、两端表现不同** ✓ —— **这种最难查** ✗✓：
**你在 Android 上怎么试都是好的** ✓，**而 iOS 上三档全是死的** ✗。

### ✅ 修法：**把顺序摆正** ✓✓（**改在 commonMain，两端一起对** ✓）

把 `val levers = level.levers()` ＋ 三行 `maxWidth/maxFps/quality` **挪到 `host(…)` 之前** ✓。
**一行位置的调整** ✓ —— 而它同时修正了两端 ✓（**这就是"能共用就共用"的价值** ✓✓）。

⚠️ **给后来人的话** ✗✓：**Kuikly 的 `attr { }` 是【有序】的** ✓，
**而"顺序"在这里是有语义的** ✓ —— **凡是原生侧"到齐就动作"的属性，
共有的属性链里就得保证它排在触发条件【之前】** ✓。

### 🎯 **UX 修复 #1：「看不到画面」的原因，原来是在【猜】** ✗✓（2026-10-01 ✓）

**发现它的方式** ✓：**真的去用一遍** ✓（goal 本阶段第一条 ✓）——
在模拟器上打开「屏幕」，界面写着：

> 「有桌面，但看不到画面 —— **Server服务端多半跑在服务或 SSH 会话里** ✓」

**⚠️ 而实测一查** ✓（`ioreg -n Root -d1 -a` ✓）：
```
<key>IOConsoleLocked</key><true/>        ← ★ 是【屏幕锁着】✗
```
**那台机器根本没跑在 SSH 里** ✗ ⇒ **那句话是【没根据的断言】** ✓ ——
**用户会照它去查 SSH** ✓（**什么也查不到** ✓），**而真正该做的只有一件事：解锁** ✓。

#### 根因：**线上只有一个布尔**

```
Capabilities.screenBlank: Boolean        ← 只能说"是不是空白"✗
```
⇒ **客户端拿不到"为什么"** ✓ ⇒ **界面上那句话只能写死** ✓ ⇒ **写死了就只能猜** ✗。

#### ✅ 修法（**三处，全在共用层一侧 ✓**）

1. **daemon**（`ScreenCapture` ✓）：加 `blankReason` ✓ —— 探一次 `IOConsoleLocked` ✓
   （⚠️ **必须带 `-a`（XML）** ✗✓：**纯文本形式里没有这个键** ✓，实测比过 ✓）。
2. **协议**（两份 `Capabilities` ✓）：加 `screenBlankReason: String = ""` ✓
   —— 取值 `""` / `"locked"` / `"no-session"` / **`"unknown"`** ✓。
3. **共有层新文件** `view/ScreenBlankNotice.kt` ✓：**原因 → 说法** ✓
   （**两端同一套** ✓ —— 这正合"能共用就放 commonMain" ✓）。

#### ⚠️ 三条规矩（**都是拿教训换的** ✓）

1. **不知道就说不知道** ✗✓ —— 认不出来时**只报"看不到画面"** ✓，
   **绝不编一个像模像样的原因** ✗（**这一条正是那个教训本身** ✓）；
2. **锁屏时【不许】提 SSH/会话** ✗✓ —— **两件事的解法完全不同** ✓，指错了就是白折腾 ✓；
3. **"下一步做什么"必须给** ✓ —— 只说"看不到"等于没说 ✓。

**✅ 判据** ✓：`ScreenBlankNoticeTest` **6 条** ✓（**共用层单测 262 → 268 ✓，全绿 ✓**）。
⚠️ **而"锁屏那条路"【没能端到端验】** ✗ —— 验它得**把屏幕锁上** ✓，
而那是**用户的操作** ✓ ⇒ **如实记着** ✓，别当验过了 ✓。

#### ⚠️ 一个漂亮的插曲：**判据被自己的文案打回** ✗✓

第一版判据写的是"锁屏时**不许出现** SSH 这个词" ✓ —— 而**它红了** ✓：
我的正文里写着「**跟 SSH / 服务会话【无关】**」✓ —— **那是对的啊** ✓
（**正是在抵消旧文案留下的印象** ✓）。
⇒ **判据禁的应该是"把人往那儿指"✗，不是"出现过这个词"** ✓
⇒ 改成：**`hint`（下一步）一律禁** ✓；**正文若提，必须带「无关」** ✓。
⇒ **测试抓到了我自己的判据写歪了** ✓ —— 这正是"判据要落在真意图上"的一课 ✓。

### ⚠️⚠️ **一次自我打脸：我报的 5 条"不好用"里，4 条站不住** ✗✓（2026-10-01 ✓）

**起因** ✓：goal 这一阶段要我"**真的用一遍**，然后**自己发现**不好用 ✓"。
我照做了 ✓ —— **跑模拟器、截图、一条条看** ✓ —— 然后报了 5 条 ✓。**其中 4 条是错的** ✗✓：

| 我报的 | 真相 | 我怎么错的 |
|---|---|---|
| 锁屏被说成"SSH 会话" | ✅ **真的**（已修 ✓） | —— |
| **抽屉入口藏在键行的 `≡` 里** ✗ | ❌ **是用户 2026-09-27 亲自定的** ✓（"在虚拟键盘上放一个三图标，左上角那个去掉" ✓） | **只看了截图，没读那条注释** ✗ |
| **首屏一大片空白** ✗ | ❌ **早就修过** ✓（`:571` 写着"竖着居中" ✓，我看到的正是修完的样子 ✓） | **只看了截图** ✗ |
| **首屏没有扫码入口** ✗ | ❌ **那个按钮本来就通向扫码** ✓（`:2782`「第一次配 → 默认走扫码」✓） | **只看了截图** ✗ |
| daemon 降级用 AWT Robot | ⏳ 待查（日志里的真信号 ✓） | —— |

> **⇒ 教训（一句话 ✓）：**
> **看截图只能得到【假设】✗；读代码才能得到【结论】✓。**
>
> ⚠️ 而这个坑**特别容易踩** ✓：**截图是"用户的视角"** ✓，看起来最有说服力 ✓ ——
> 但**它只能告诉你"屏幕上是什么"✗，告诉不了你"为什么"✓** ✓。
> 我四条里有三条都是这么栽的 ✓。

**⇒ 落到做法上** ✓：**报"不好用"之前，先去代码里找出【那一行】** ✓ ——
**找得到 ⇒ 是结论 ✓；找不到 ⇒ 还只是假设 ✗**（**那就别写成"发现"** ✗）。

⚠️ **反向也成立** ✓：**这次真正抓到的那三条**（iOS 画质三档不生效 ✓、锁屏被说成 SSH ✓、
`AirScreen` 的 `status` 注册两次 ✓）—— **全都是【先在代码/日志里看到那一行】才敢下结论的** ✓。

### 🎯🎯🎯 **走查立刻见效：状态栏压标题那个问题【又回来了】** ✗✓（2026-10-01 实测 ✓）

**怎么发现的** ✓ —— **换了方法之后第一条就抓到了** ✓：
不再"看几张图凭感觉" ✗，而是**写一条走查测试**（`testWalkthroughFirstRun` ✓）——
**从"刚装好 App"开始一步一停、每步存图** ✓，然后**按顺序读** ✓。

**看 W1／W2 两张，同一个症状** ✓：
```
W1（刚打开）：App 的「未连接」和【系统时钟「23:53」】挤在同一行 ✓
W2（点完主按钮）：「设置 00:55」← 标题和时钟压在一起 ✓；右上角状态栏文字也被压掉一半 ✓
```
⇒ **内容从 y=0 开始画，整个压在 iOS 状态栏底下** ✗ ✓。

#### ⚠️ 而这件事**代码里【早就处理过】** ✗✓ —— 两处都写了 ✓

`ConsolePage.kt:229-251` ✓（**2026-09-30 加的 ✓**）：
```kotlin
// 官方文档 DevGuide/page-data.md:68：safeAreaInsets ＝「被系统界面…遮挡的视图区域」
// ⚠️ 它必须和另外两处【一起】改，缺一不可：
//   · Android KuiklyRenderActivity 要 edge-to-edge
//   · iOS ContentView.swift 要 .ignoresSafeArea()（铺满）
padding(top = 12f + pagerData.safeAreaInsets.top, …)
```
`ContentView.swift:30-46` ✓（**同一天恢复的 ✓**）：
```
// 正解：Kuikly 要的是【原生铺满】＋【页面侧用 pagerData.safeAreaInsets 让开】
// 过程：这里原来是 .ignoresSafeArea() ⇒ 界面压在状态栏上（铁证：「已连接」和时钟「07:54」撞一行）
//       我先去掉它、让原生避开 ⇒ 肉眼看着好了 ✓ —— 但那是权宜之计 ✗
//       查官方文档后恢复 ⇒ 铺满 + 页面让开
```
⇒ **两处都做了 ✓，而症状【还在】** ✗✓ ——
**注释里那句「实测截图里，应用自己的「已连接」和系统时钟「07:54」撞在同一行（铁证）」✓，
和我今天看到的是【一模一样】的** ✓。

#### ⇒ 所以真问题在【更下面一层】✗

**页面那侧代码是对的 ✓，症状说明 `pagerData.safeAreaInsets` 大概率是【0】** ✗ ✓ ——
⚠️ **而"为什么是 0"这次【还没查到那一行】✗** ⇒ **按新规矩，它现在还是【假设】，不是结论** ✓
（**所以这一节只写"症状 + 已排除的地方"，不写"根因"** ✗✓）。

**下一步要查的三处**（**按顺序，查到哪一处才敢下结论** ✓）：
1. **Kuikly 版本** —— 官方 `page-data.md` 那条是不是 **≥ 某个版本**才有 ✓（**本仓钉的是 ≥2.26.0** ✓）；
2. **iOS 宿主有没有把 insets 喂进 `pageData`** ✓（注释说走
   `viewControllerHostWindow` ＋ `currentSafeAreaInsets` ✓ —— **那是框架内部 ✓，得看它到底有没有拿到** ✓）；
3. **`pageViewHeight` 与 insets 的关系** ✓（`:227` 用了 `pagerData.pageViewHeight` ✓ ——
   若它已经是"扣掉安全区之后的高度" ✓，那再加 insets 就会**双重留白** ✗，反之则**压住** ✗）。

⚠️ **这一节的写法本身就是新方法的一部分** ✗✓：
**查到那一行 ⇒ 写"根因"✓；没查到 ⇒ 写"已排除 + 下一步"** ✓ —— **别把假设写成发现** ✗。

### ⚠️⚠️⚠️ **5 条全错 —— 而且第 5 条是我【又看错了】** ✗✓（2026-10-01 ✓）

上一节我写了"我报的 5 条里 4 条站不住" ✓ —— **现在第 5 条也倒了** ✗✓，
**而且倒的方式最值得记** ✓。

**第 5 条是**：「**状态栏压住标题**」✓ —— **我在 W1／W2 两张图上"看见"
App 的「未连接」／「设置」和系统时钟撞在同一行** ✓。

**怎么查的** ✓（**这次没猜 ✗**）：往页面里**临时加一行调试文本** ✓，
把两个数直接**打到屏幕上** ✓（`SAFEAREA-DEBUG top=… bot=… sbh=… h=… w=…` ✓），
跑一遍走查 ✓，**从截图里读出来** ✓：
```
SAFEAREA-DEBUG top=62.0 bot=34.0 sbh=54.0 h=874.0 w=402.0
                ↑ ★ 安全区【有值】✓ —— 不是 0 ✗，padding 一直在生效 ✓
```
**⇒ 而且那张图上，内容明明在时钟【下面】** ✓ —— **`top=62` 就是它让开的距离** ✓。

**⇒ 所以"相撞"是我看错了** ✗✓ —— **缩略图 876px 宽，11px 的字在它上面只有约 3px 高 ✓
⇒【上下两行会被看成同一行】✗** ✓。

#### ⇒ 把两次自我打脸合起来看，结论压倒性

| 我报的渠道 | 条数 | 结果 |
|---|---|---|
| **看截图** | **5** | **5 条全错** ✗（含"我读错了"这一条 ✓） |
| **读代码 / 读日志** | **3** | **3 条全对** ✓（iOS 画质三档 ✗、锁屏被说成 SSH ✓、`status` 注册两次 ✓） |

> **⚠️ 教训要再收紧一格** ✗✓：
> **截图只用来【发现疑点】✗，绝不用来【下结论】✓。**
> **任何"看起来不对"，都必须拿【代码 / 日志 / 量出来的数】去证 ✓；
> 证不出来 ⇒ 不许写成"发现"** ✗。
>
> ⚠️ 而我这一轮**还专门写了走查测试、按顺序读图** ✓ —— **照样看错了** ✗✓。
> ⇒ **说明"认真看图"救不了这件事** ✓：**图的精度不够，而我不知道自己补了多少** ✓
> （**大脑会自动把"看起来差不多"补成"就是那样"** ✗）。

**⇒ 这一节的实际用处** ✓：**下次谁（包括我）说"我看截图发现一个问题"，
第一句就该问：那一行代码/那一条日志在哪** ✓？
**答不上来 ⇒ 那还是个疑点，不是发现** ✓。

### ✅✅ **新方法跑通的第一条闭环：全屏浮层没让开系统界面** ✓✓（2026-10-01 ✓）

#### 怎么找到的（**两条独立证据撞在同一处** ✓）

**证据 A（读代码 ✓）**：全仓搜 `safeAreaInsets` ⇒ **只出现在一处** ✗ —— **根容器的 padding** ✓。
而 `absolutePosition(0f, 0f)` 的**全屏浮层有 8 个** ✗ ⇒ **它们从屏幕最顶上开始画** ✓。

**证据 B（独立裁判 ✓）**：fork 了一个**没参与建设**的评审 ✓（按 skill `design-ux` 的 Rule 0 ✓），
它**单独**报了同一条 ✓：
> **#4 一致性与标准（major）**：App 自己的「设置」与系统时钟「01:21」画在同一行 ✓，
> 右上角露出半个「闭」字 ✓ —— **看起来像渲染错位，会先于任何功能问题被用户注意到** ✓。

⇒ **⚠️ 而我先前"看首屏截图"以为撞了** ✗✓ —— **首屏是【没撞】的** ✓（`top=62` 实测 ✓），
**撞的是【浮层】** ✓ —— **同一个症状，我猜错了地方，而代码和裁判都指向了浮层** ✓。

#### 修法（**判据：内容会不会画到顶上** ✓，不是"是不是浮层" ✗）

⚠️ **8 个浮层里只有 3 个真需要改** ✗✓：**五个是居中弹窗** ✓
（`alignItemsCenter ＋ justifyContentCenter` ✓）⇒ **内容在屏幕中间，状态栏碰不到** ✓
—— **改了反而会让居中偏移** ✗。

新增共有层纯函数 `view/SafeAreaPadding.kt` ✓（**不含 UIKit/Android View ⇒ 它就该待在 commonMain ✓**）：
`around`（四面 ✓）／`topmost`（贴顶 ✓）／`bottomInset`（贴底 ✓）。
三处接上：`settingsOverlay` ✓、`sessionDrawer` ✓（**连它那个算出来的 `Scroller` 高度一起减 ✓**，
否则齿轮行又被顶出去 ✓）、全屏截图右上角的「关闭」✓（**左右也加 ✓ —— 横屏时刘海在侧边** ✓）。

#### ✅ 判据（**改完必须重新渲染** ✓ —— skill 的 verify-outputs 规矩 ✓）

```
【修前】「设置 00:55」← 标题和时钟同一行 ✗；右上角只有半个「闭」✗
【修后】时钟在 y≈70 ✓ ／「设置」在 y≈208 ✓ ／「关闭」【完整】✓
        下面的「连接 Server 服务端」「收起」「新增连接」三个 tab、
        「打开相机扫码」「取消」全部清清楚楚 ✓
```
`SafeAreaPaddingTest` **6 条** ✓（共用层单测 268 → **274** ✓，全绿 ✓）。

⚠️ **顺带发现（未修 ✗）**：改完之后**写死的走查坐标全过期了** ✗（布局整体下移 62 ✓）——
**⇒ 走查脚本里的坐标是"量出来的"✓，一改布局就得重新量 ✓**（**这次记下，下次别再当成 bug** ✗）。

### ✅✅ **新方法跑通的第二条闭环：设置页把主任务淹了（独立评审的 blocker ✓）** ✓✓（2026-10-01 ✓）

#### 独立评审的原话（**这一条【不是我自己看出来的】** ✓）

> **#6 认识优于回忆（blocker）**：屏幕主体是「检查更新 / Gitee / GitHub /
> 连接诊断 / 安全 / 关于」，**没有一个字告诉用户「怎么连上电脑」** ✗。
> **这是本次评审最重的一条** ✓。
>
> 它给的改法 ✓：**连接区吸顶** ✓，**或把「安全」「关于」「连接诊断」折进二级页** ✓
> —— 因为「现在用户只要往下滚一点，屏幕上就全是说明文字，**主任务一个字都不剩**」✗。

#### ⚠️ 为什么这条【我自己发现不了】✗✓

**我先前报的五条全是从截图猜的、五条全错** ✗ ——
**而这一条是"结构性问题"** ✓：**它不是"某个像素不对"✗，是"页面的信息架构错了"** ✓
—— **看一张静态截图，看不出"滚下去会怎样"** ✗✓（**那要真的走一遍、或者有个懂行的人评** ✓）。

⇒ **这就是 Rule 0 的价值** ✓：**建的人会替自己的布局找理由** ✗
（"下面那些也是有用信息啊" ✓），**而独立裁判只看一件事：用户此刻想干的，在不在屏幕上** ✓。

#### 真因（**代码里找到的那一行 ✓**）

```
:8010  Scroller {                    ← ★ 设置页【所有】内容都在这一个滚动区里
:8144    text("新增连接")            ← ★ 主任务，也在里面 ⇒ 一滚就走 ✗
:8382    「检查更新」＋下载链接
:8440    sectionTitle("连接诊断")
:8471    sectionTitle("安全")        ← 纯说明
:8495    sectionTitle("关于")        ← 纯说明
```

#### ✅ 修法（**评审给的两条，我做的第一条治本 ＋ 一行兜底** ✓）

**把「版本 / 连接诊断 / 安全 / 关于」整段（149 行 ✓）折进一个【默认收起】的区块** ✓，
开关那一行**长这样** ✓：
```
更多                                      [展开 ▾]
```
（**⚠️ 开关自己【必须在折叠之外】** ✗✓ —— 本文件踩过**一模一样**的坑 ✓：
上面「Server服务端：未连接」那段的注释写着"注释说在折叠之外、代码却在折叠里面" ✓
⇒ **收起时那条状态完全看不见** ✗，**而收起恰恰是默认状态** ✓
⇒ **开关要是被折进去，就永远展不开了** ✗。）

⚠️ **换标签要用两棵 `vif` 子树** ✗✓，**不能写成 `if (…) "展开" else "收起"`** ✓ ——
实参在**组合那一刻**就算完了 ✓、**没有订阅** ✓（`controlsOpen` 那个坑就是这么踩的 ✓，注释在 `:327` ✓）。

#### ✅ 判据（**改完重新渲染 ✓**）

```
【修前】设置页滚下去 ⇒ 满屏都是「检查更新 / Gitee / GitHub / 连接诊断 / 安全 / 关于」✗
【修后】整页【一屏装下】✓：
        设置 [关闭] ／ 连接 Server 服务端 [收起] ／ 新增连接 ＋ 三个 tab
        ＋ 说明 ＋「打开相机扫码」＋「取消」／「Server服务端：未连接」／「更多 [展开 ▾]」
        截图字节数 318853 → 167557（**小了近一半** ✓ ⇒ 内容真的短了 ✓）
```
⚠️ **顺带修掉一个自己造出来的小毛病** ✗✓：**第一版标签写成
「更多：版本与更新、连接诊断、安全、关于」** ✓ —— **它顶到了右边按钮上** ✗
（**截图里「关于」和「展开」几乎叠在一起** ✓）⇒ **改成「更多」＋ 留 8f 右边距** ✓
（**"改完要看一眼"这条规矩又救了一次** ✓）。

### ⚠️ **走查脚本撞到的工具限制：Kuikly 自绘 ⇒ 填不了字** ✗✓（2026-10-01 实测 ✓）

**想把轨迹走到"填错地址之后它说什么"** ✓（**独立裁判说"第 5、9 条没法判断"正是差这一块** ✓）——
**写了 `app.typeText("192.0.2.1")`** ✓，**结果红了** ✗：
```
Failed to synthesize event: Neither element nor any descendant has keyboard focus
```

**⇒ 这是 Kuikly 自绘的必然结果** ✓：**输入框不是原生 `UITextField`** ✓
⇒ **XCUITest 找不到焦点** ✓ —— **⚠️ 是【工具的限制】，不是 App 的毛病** ✗✓
（本仓早就记着"自绘 ⇒ `uiautomator dump` / XCUITest 看不到节点" ✓）。

**⇒ 所以那一段轨迹只能走到"空表单长什么样"** ✓；
**"填错之后说什么"✗ 得靠【真机手点 ＋ 读 daemon 日志】** ✓ —— **下一轮做** ✓。

⚠️ **顺带一个操作教训** ✗✓：**我 `rm -f /tmp/ios-ui-C*.png` 把上一轮【有用的】那张 C3（IP 表单）删了** ✗ ——
**而它正是裁判要的材料** ✓。**⇒ 走查的产物在【用掉之前】别急着清** ✗（**这跟"别吞错误输出"是同一类毛病** ✓）。

### ✅✅✅ **第 6 条"发现"也倒了 —— 而这次是【量出来的】，不是看出来的** ✗✓（2026-10-01 ✓）

**症状（我以为的）** ✓：**Android 真机上，「设置」和状态栏的时钟挤在一起** ✓、
**右上角「关闭」和电池图标重叠** ✗。

**⚠️ 而这次我没接着猜** ✗✓ —— **把 `SAFEAREA-DEBUG` 那行加回去 ✓，装到真机 ✓，读数字** ✓：

```
（用 python 手写 PNG 解码，逐行数亮像素 ✓ —— 不用 sips ✗）
y = 54.. 87   有内容   ← ★ 状态栏自己的图标 ✓（VPN / 信号 / 电池 ✓）
y = 88..149   【空的】✓
y =150 起     有内容   ← ★ App 的内容 ✓
```

**⇒ ⇒ ⇒ `150 > 87` ⇒ 【不重叠】** ✓✓ ——
**Android 的安全区【是生效的】** ✓（**150px ÷ 3 = 50dp ✓ = 12dp 基准 ＋ 约 38dp 安全区 ✓**）——
**⇒ 而且它的两半确实都做了** ✓（`KuiklyRenderActivity.kt:235 setupImmersiveMode()` ✓ ＋
页面根的 `safeAreaInsets` ✓，注释就在 `:230-232` ✓）。

#### 📊 **方法账（现在可以结账了）**

| 渠道 | 报的条数 | 结果 |
|---|---|---|
| **看截图** | **6** | **6 条全错** ✗ |
| **读代码 / 读日志 / 量像素** | **4** | **4 条全对** ✓ |

> **⇒ 这不是运气问题，是【方法问题】** ✓ —— 而且**这一轮把它证了两遍** ✓
> （**先证"看截图会错"✗，再证"量出来就对"✓**）。

**⚠️ 而"量"这条路本身也踩了两个工具坑** ✗✓：
1. **`sips --cropOffset 0 0` 不是从左上角裁** ✓（**它默认居中裁** ✓ —— 我裁出来的"顶部"其实是页面中部 ✓）；
2. **缩略图 840/1080 ≈ 0.78 倍** ✓ ⇒ **14px 的字只剩 11px** ✓ ⇒ **上下两行会被看成一行** ✗。

**⇒ 所以规矩要写成两步** ✓：
**① 截图只用来【发现疑点】✗；② 要下结论，就用【代码 / 日志 / 逐像素量】✓ ——
而且量的工具自己要先验一遍** ✓（**sips 那次就是"工具没验"✗**）。

### ✅ **第 4 个"搬了没接上"【其实早就修好了】** ✗✓ —— 而"待修"是我自己写的过期笔记（2026-10-01 ✓）

**清单里原来写着** ✗：
> `NotifyBridge` iOS 侧【从未注册】⇒ iOS 上通知权限永远不会被请求。**待修**。

**⇒ 读代码，它是假的** ✓✓：

```
app/shared/src/iosMain/.../scan/QrScan.ios.kt:49-54
    onMainThread {
        val opts = UNAuthorizationOptionAlert or UNAuthorizationOptionSound or
            UNAuthorizationOptionBadge
        UNUserNotificationCenter.currentNotificationCenter()
            .requestAuthorizationWithOptions(opts) { _, _ -> }
    }
```
**落盘它的那次提交** ✓：
```
052dd0cb  fix(ios): 🔴 iOS 的通知从来没请求过授权 —— 就地做实（不再转发给没人注册的 Bridge）
```

#### 而且当时**把机制问题也论证清楚了** ✓（`QrScan.ios.kt:38-43` ✓）

> ⚠️ 为什么**不**改成 Kuikly 的 Module ✗✓：官方文档说得很清楚 ——
> **纯内置类型**（我们这个）**可以直接依赖平台能力** ✓，
> `expect/actual` **本身就是官方列出的机制之一** ✓；
> Module 是给**要动态化**的页面用的 ✓。
> **问题从来不是机制** ✗，而是这个 `actual` **没干活** ✗✓。

**⇒ 这个判断是对的** ✓ —— 判据仍然是那条：**这段代码含 UIKit 吗？**
`requestAuthorizationWithOptions` **含** ✓ ⇒ **它就【该】待在 iosMain ✓**，
**而"什么时候问"（`askNotificationPermissionIfNeeded` ✓）不含任何平台类型 ⇒ 它在 commonMain ✓**。
**分工正是对的** ✓。

#### 那 `NotifyBridge` 还留着，算不算"自创的桥" ✗？

> ⚠️ **2026-10-01 第二版订正** ✗✓ —— **下面原来写的是"不算"✗，那是个跳步 ✗**。
> 当时**只读了代码注释 ✓、没读官方的 `kuikly-architecture` skill ✗**；
> 读了才知道 **skill 第四节【正是拿这座桥点的名 ✓】**。原文保留在底下 ✓，订正在更底下 ✓。

**（原判断，只对了一半 ✗）**：**不算** ✓ —— **它和 `ScanBridge` 是同一个模式 ✓，
而且 Android 上【非这样不可】** ✓：`requestPermissions` **要一个 `Activity`** ✓，
而 Kuikly 页面回调只拿得到 Application context ✗（`QrScan.kt:14-25` 早就写着这条 ✓）。
**⇒ 那是平台限制，不是我们发明的抽象** ✓。

##### 跳在哪 ✗

**「Android 要 `Activity`」是真的 ✓**（这半句没错 ✓）——
**但"所以这座桥是对的"是跳步 ✗**：**约束真实 ✗≠ 机制正确 ✓**。
skill 第四节点名的**正是这座桥 ✓**，**理由不是"`Activity` 不真实"** ✗，而是：

> `object XxxBridge { var launcher: (() -> Unit)? }` ＋ 宿主手动注册 ✗
> **没有 `moduleName` 那种契约** ✗ ⇒ **宿主漏注册就【静默无效】** ✗✓
> （实测：**iOS 侧从未注册** `ScanBridge` / `NotifyBridge` / `ImageBridge`
> ⇒ iOS 上扫码 / 选图 / 通知权限 **全是空操作** ✗）
> **官方的做法：Module** ✓

**⇒ 而"iOS 从未注册"那次【就是这条判据的活证据 ✓】** ——
**同一节里我刚拿它证明了"iOS 那半确实出过事" ✓，转头却说"这座桥不算偏离"✗ —— 自相矛盾 ✓。**

##### 那正确的话该怎么说 ✓

**拆成两件事 ✓**（**原来混成一件了 ✗**）：

| # | 事情 | 结论 |
|---|---|---|
| **①** | **iOS 的通知权限没请求** | ✅ **已修 ✓**（`052dd0cb` ✓，就地做在 `QrScan.ios.kt` ✓） |
| **②** | **`NotifyBridge` 这座桥本身** | ⚠️ **仍欠一笔 ✓ —— 该【拆 ✗】，不是"给 iOS 补注册"✗** |

**① 为什么算修好了 ✓**：`requestAuthorizationWithOptions` **含 UIKit ✓** ⇒
**它就【该】待在 `iosMain` ✓**；而"什么时候问"（`askNotificationPermissionIfNeeded` ✓）
**不含平台类型 ⇒ 在 `commonMain` ✓**。**分工是对的 ✓** ——
而且它**不是** skill 骂的那种"纯转发 ✗"（**平台侧只写一句 `XxxBridge.start()`** ✗）
⇒ **那条偏离它不符合 ✓**。

**② 为什么还欠 ✓**：桥现在只剩 Android 用 ✓，
**而它当初存在的理由（"iOS 也要 `Activity`"）已经不成立 ✓** ⇒
**留着它就是留着一个"漏注册即静默无效"的口子 ✗** ——
**官方归宿是 Module**（`moduleName` 全端一致 ✓，**注册是契约的一部分 ✓**）。

⚠️ **但它现在【只剩 Android 用】** ✓（全仓 `NotifyBridge.ask = …` 只有 `KuiklyRenderActivity.kt:275` 一处 ✓，
`NotifyBridge.ask()` 只有 `QrScan.android.kt:20` 一处 ✓）—— **iOS 那一半已经不走它了** ✓。
⇒ **注释要如实说明"这是 Android 专用"** ✓，别再让下一个人以为"两端都在用、只是 iOS 没注册" ✗。

#### 📊 **这条给"笔记"这件事本身记一笔** ✗

**我从 2026-10-01 起把这条写成"待修"** ✗，**然后自己信了两轮** ✓ ——
**它和"看截图下结论"是同一个病** ✓：**把【记忆】当【证据】** ✗。
**⇒ 规矩再加一条** ✓：**清单里的每一条，动手前先【回代码里验一遍】** ✓ ——
**修好了的要划掉 ✓，没修的要指到具体那几行 ✓。**


## ⚠️⚠️ **想按官方做法搬第一座桥，结果卡在 API 上** ✗✓（2026-10-01 ✓）

### 想干什么 ✓

`kuikly-architecture` 第四节点名了本仓的自创桥 ✓。**全仓一数，是五座** ✗✓：

```
ClipboardBridge ✗   NotifyBridge ✗   ScanBridge ✗   ImageBridge ✗   UploadBridge ✗
createExternalModules：全仓【一次都没用过 ✗】
```

**⇒ 而 skill 第二节把「调用平台 API（通知、相机、相册、钥匙串…）」明文列给 `Module`** ✓ ——
**通知是它自己列出来的那一类 ✓，不是我挑的 ✗。**

⇒ 挑最小的一座（`NotifyBridge` ✓，一次调用、不要返回值 ✓）**照 `kuikly-expand-api` 的
Workflow 搬** ✓：新建 `NotifyModule : Module()` ✓ → 在 `ConsolePage.createExternalModules()`
里注册 ✓ → 调用点改 `acquireModule` ✓。

### 卡在哪 ✗

**编译不过 ✓**，而且是**两头都试过** ✗：

```
e: ConsolePage.kt:4034 Unresolved reference 'acquireModule'
e: ConsolePage.kt:4034 Unresolved reference 'getModule'      ← 换成这个也一样 ✗
```

**⚠️ 而类和方法【确实存在** ✓**】** —— 我从 `core-android` 的 aar 里 `javap` 出来的 ✓：

```java
public class com.tencent.kuikly.core.pager.Pager {
    public <T extends Module> T getModule(String);
    public <T extends Module> T acquireModule(String);
    public final void registerModule(String, IModuleCreator);
    public Map<String, Module> createExternalModules();
}
```

**⇒ 同一个类名 ✓、同一个包 ✓、方法都在 ✓ —— 而 `commonMain` 编译时说【没这两个名字** ✗**】。**

### ⚠️⚠️ **当天晚些又量了一轮，上面那句【我推错了** ✗✓**】**

**写了个一次性探针** ✓（`@Suppress("unused")` 的一个函数 ✓，问完就删 ✓），
把三种写法一次全写出来 ✓，**让编译器说哪个能过** ✓：

```kotlin
internal fun probe(pager: Pager) {
    val a: Module? = pager.acquireModule("KRNotifyModule")   // ✅ 过 ✓
    val b: Module? = pager.getModule("KRNotifyModule")       // ✅ 过 ✓
    val c: Module? = pager.acquireModule<Module>("…")        // ✅ 过 ✓
}
```

**⇒ ⇒ 【`acquireModule` 是能用的 ✓】—— 我上一轮那句"common 制品里没有它们"✗ 【是错的 ✗】。**

**⇒ 那真正卡在哪 ✗？**放进真代码里，报错一步一步在变 ✓：

| 写法 | 结果 |
|---|---|
| `acquireModule<NotifyModule>(NAME)`（裸调 ✓） | ✗ `Unresolved reference` |
| `this.acquireModule<…>(…)` | ✗ `Unresolved reference` |
| `this@ConsolePage.acquireModule<…>(…)` | ✗ `Unresolved label` |
| `val self = this; self.acquireModule<…>(…)` | ✗ `Unresolved reference` |
| `val self: Pager = this; self.acquireModule<…>(…)` | ✗ **`Initializer type mismatch: expected Pager, actual ConsolePage`** |

**⇒ 最后那一行【最要紧** ✓**】**：**全仓只有一个 `Pager`** ✓（`com.tencent.kuikly.core.pager.Pager` ✓），
**而编译器说 `ConsolePage` 与它不兼容** ✗ —— **那是不该发生的** ✓。

**⇒ 所以问题【不在 API 有没有** ✓**、也不在接收者怎么写** ✗**】，
**在【KMP 源集／制品这一层** ✗**】** —— **`ConsolePage` 看得见的那个 `Pager`，
和探针看得见的那个，不是同一个声明** ✓。

### 所以下一步该查什么 ✓（**别再从头摸一遍** ✗）

1. **`ConsolePage` 是 `@Page("console")` ＋ KSP 处理的** ✓ ——
   **KSP 生成的东西会不会让 `Pager` 解析到另一份** ✗（`core-ksp` ✓）？
2. **`core` 那份是 klib** ✓ —— **要用 klib 的工具看它暴露了什么** ✓，
   **不是 `javap`** ✗（**我看的是 `core-android` 那份 ✓**，那只能说明 Android 有 ✓）。
3. **五座桥在那之前【先按原样用着** ✓**】** —— **改一半留一半比不改更糟** ✗
   （**那正是本仓"两条路并存"的老病** ✓）。

### 这意味着什么 ✓

**⇒ 官方的 Module 机制，在本仓这个版本／这套 KMP 配置下，
【不能像 skill 里写的那样从 `commonMain` 直接用 ✗】。**

⚠️ **这条是"没验成"但不是"没收获"** ✓ —— 它把接下来要花的力气**改了方向** ✓：

* ✗ **不要**照着 skill 的示例直接写 `acquireModule` —— 在这套配置下**编译不过** ✓；
* ✅ **要先查清**：是版本问题（2.28.0-2.1.21 ✓）、还是 KMP 的 common 制品本来就只暴露一部分 ✓
  —— **`core` 那份是 klib ✓，得用 klib 的工具看 ✓，不是 `javap`** ✗（**我用 `javap` 看的是 Android 那份 ✓**）；
* ✅ **在那之前**，五座桥**先按原样用着** ✓ ——
  **改一半留一半，比不改更糟** ✗（那正是本仓"两条路并存"的老病 ✓）。

### 这次的账 ✓

**试了、没成、回滚干净 ✓**（`git status` 0 处 ✓）——
**但把"卡在哪个 API、以及它是存在而 common 拿不到"这两件事写下来了 ✓。**
下一个人**不用再从 `javap` 那一遍开始** ✓。

## 🎯🎯🎯 **真相大白：不在 `ConsolePage` 里，在 `ConsoleCtx` 里** ✓✓（2026-10-01 ✓）

### 一句话 ✗

**那五种写法全都不成立，不是因为 API 有问题** ✗，
**是因为【那段代码根本不在 `ConsolePage` 的类体里** ✓**】** ——
**它在 `ConsoleCtx`（`:2061` ✓）这个普通类里 ✓，手里只有一个 `pagerId` 字符串 ✓。**

```
:2061  internal class ConsoleCtx(private val pagerId: String) {
             …
:4035      runCatching { … 取通知模块 … }        ← 调用点在这儿 ✓
```

**⇒ 所以 `this` **从来**就不是那个 `Pager`** ✗✓ —— 五种写法各自怎么挂的，一下就全通了 ✓：

| 写法 | 报错 | 为什么 ✗ |
|---|---|---|
| `acquireModule<NotifyModule>(NAME)` | `Unresolved reference` | `ConsoleCtx` 上没有这个成员 ✓ |
| `this.acquireModule<…>(…)` | `Unresolved reference` | 同上 ✓ |
| `this@ConsolePage.acquireModule<…>(…)` | **`Unresolved label`** | **压根不在那个类里** ✓✓ |
| `val self = this; self.acquireModule(…)` | `Unresolved reference` | `self` 的类型是 `ConsoleCtx` ✓ |
| `val self: Pager = this; self.…` | **`expected Pager, actual ConsoleCtx`** | **这句就是答案** ✓✓✓ |

**⚠️ 最后那一行【当时就写着答案** ✓**】** —— **`actual ConsoleCtx`** ✓ ——
**而我看了一眼"类型不匹配"就跳过去了** ✗✓，**又绕着试了两轮** ✓。
**⇒ 教训** ✓：**编译器给的"actual 是什么"，比"expected 是什么"信息量大得多** ✓ ——
**它直接告诉你【你以为你在哪儿、其实你在哪儿** ✓**】。**

### 探针为什么过 ✗

因为探针写的是 `fun probe(pager: Pager)` ✓ —— **一个显式 `Pager` 形参** ✓，
**调用点就在那个参数上** ✓ ⇒ 成立 ✓。
**⇒ 探针没错 ✓，是我把它的结论用错了地方** ✗。

### ✅ 配方（**下次照做，机械的** ✓）

**已经写到"编译通过"那一步了** ✓（`BUILD SUCCESSFUL` ✓），四步 ✓：

1. **`NotifyModule : Module()`** ✓，`moduleName() = "KRNotifyModule"` ✓，
   `asyncToNativeMethod("askPermission", …)` ✓ —— **放在 `commonMain`** ✓（**这部分原样能过** ✓）；
2. **`ConsolePage.createExternalModules()` 注册它** ✓（原样能过 ✓）；
3. **取模块那一步【放在 `ConsolePage` 的成员里** ✓**】** ——
   **实测能过的形状是【显式 `Pager` 接收者上的调用** ✓**】**：
   ```kotlin
   // not directly available in ConsolePage body either — use a helper taking Pager
   internal fun Pager.notificationModule(): NotifyModule? =
       acquireModule<NotifyModule>(NotifyModule.MODULE_NAME)
   ```
   **而 `ConsoleCtx` 拿不到 Pager** ✗ ⇒ **由页面在 `created()` 里把这个动作【当回调交给它** ✓**】**：
   ```kotlin
   ctx = ConsoleCtx(pagerId, askNotify = { notificationModule()?.askPermission() })
   ```
   **（`ConsoleCtx` 加一个 `askNotify: () -> Unit = {}` 参数 ✓ —— 默认空 ✓，侧路不打断主路 ✓）；**
4. **两端 Native 各实现一个同名的 `KRNotifyModule`** ✓
   （Android 走 `IKuiklyRenderModuleExport` ✓，在宿主里注册 ✓；iOS 类名必须**一致** ✓）。

### ⚠️ 为什么这一轮【没提交** ✗**】

**因为必须【两半一起做** ✓**】**：只做 Kuikly 侧 ＋ Android 侧 ⇒ **模块在 iOS 上取不到** ✗ ⇒
**iOS 的通知权限从"就地做（现在是好的 ✓）"退化成"静默失效"** ✗✓ ——
**那正是这一整件事要治的病** ✓。**⇒ 宁可整段回滚，也不留半截** ✓。

**回滚干净** ✓（`git status` 0 处 ✓）；**上面那个配方是"已经跑通过一次"的** ✓，不是设想 ✓。

## ✅✅✅ **`NotifyBridge` 【拆掉了** ✓✓**】—— 第一座桥搬成了官方 Module（2026-10-01 ✓）

### 结果 ✓

**两端都编译过 ✓**：
```
Android  :shared:compileDebugKotlinAndroid :androidApp:compileDebugKotlin   → BUILD SUCCESSFUL ✓
iOS      xcodebuild build -scheme iosApp -destination "…simulator…"          → ** BUILD SUCCEEDED ** ✓
总闸     bash scripts/check-all.sh                                            → 24 / 24 ✓
```

**四样东西没了 ✓**（KDoc 里那段"原来这条路上有四样东西"✗，现在是历史 ✓）：
```
✗ commonMain  object NotifyBridge { var ask: () -> Unit = {} }
✗ commonMain  expect fun askNotificationPermissionIfNeeded()
✗ androidMain actual { NotifyBridge.ask() }             ← 纯转发
✗ iosMain     actual { 就地 requestAuthorization }       ← 就地做（那是对的，但位置不对）
✗ androidApp  NotifyBridge.ask = { … }                  ← 宿主手动注册
```
**⇒ 换成 ✓**：`NotifyModule : Module()` ✓（commonMain ✓）＋ 两端各一个**同名**实现 ✓
＋ 在 `createExternalModules()` 注册 ✓。

### ⚠️ 搬迁路上撞到的【三个真坑** ✗✓**】—— 都是"照文档写就会踩"的那种 ✓

**① 调用点不在你以为的那个类里** ✗✓
`kuikly-expand-api` 的示例是在页面里 `acquireModule` ✓。**照抄编译不过** ✗。
**真相**：那段代码在 `ConsoleCtx`（普通类 ✓，只有一个 `pagerId` ✓），**`this` 从来不是 `Pager`** ✗。
**⇒ 报错里那句 `expected Pager, actual ConsoleCtx` 就是答案** ✓（我跳过去了两轮 ✓）。
**⇒ 处置**：取模块收进 `fun Pager.notificationModule()` ✓，
由页面在 `created()` 里当**回调**交给 `ConsoleCtx` ✓。

**② Kuikly【自带】一个 `KRNotifyModule`** ✗✓
**四个平台都有** ✓（`core-render-ios/Extension/Modules/KRNotifyModule.m` ✓、
`core-render-android/…/expand/module/KRNotifyModule.kt` ✓…）。
ObjC 的类名是**全局**的 ✗ ⇒ 我那个同名类直接
`error: duplicate interface definition for class 'KRNotifyModule'` ✓。
**⇒ 换成自己的前缀 `AirNotifyModule`** ✓ —— **以后给 Module 起名，先搜一遍 Kuikly 制品** ✓。

**③ iOS 的 Module 是【按类名动态创建** ✓**】**，所以**文件名也要真的编进工程** ✗
—— 工程由 `gen-project.rb` 生成 ✓，**它用的是【显式文件列表** ✗**】**（不是 glob ✓）
⇒ **少写一行，那条能力就静默消失** ✗✓（不是报错 ✓）。已经加进列表并写了理由 ✓。

### ⚠️ 验到哪一步、没验哪一步 ✗

| | |
|---|---|
| ✅ **编译** | **Android ✓ ＋ iOS ✓ 都过** |
| ✅ **名字契约** | 三处（Kuikly `MODULE_NAME` ✓ / Android 注册名 ✓ / iOS **类名** ✓）**已核对一致** ✓ |
| ❌ **运行时** | **没验** ✗ —— 这条能力原来就是"静默失效"的 ✓，**所以必须真的看到系统弹窗才算数** ✗。Android 要真机（现在没接 ✓）、iOS 要在模拟器里走到"第一次连上"那一步 ✓ |

**⇒ 下一件事就是它** ✓：**在能跑的环境里真的连一次，看系统弹不弹通知权限** ✓。

### ✅ 一个【可复用的验法】✗✓：**从二进制里读契约**（2026-10-01 ✓）

**iOS 的 Module 是"按类名动态创建"的** ✓ ⇒ **"文件没编进去"这种错【不报错 ✗、只是静默消失 ✗】**。
编译通过**证明不了**它真的在里面 ✗ —— **得去二进制里看** ✓：

```bash
A=~/Library/Developer/Xcode/DerivedData/iosApp-*/Build/Products/Debug-iphonesimulator/iosApp.app
# ⚠️ 代码【不在】iosApp 那个 40KB 的壳里 ✗ —— Xcode 把它放在 iosApp.debug.dylib ✓
nm "$A/iosApp.debug.dylib" | grep -i AirNotifyModule
```
**实测输出** ✓：
```
000000000000abd0 t -[AirNotifyModule askPermission:]        ← 选择子 ✓
0000000000cc1bb0 S _OBJC_CLASS_$_AirNotifyModule            ← 类 ✓
00000000009130c8 s __OBJC_$_INSTANCE_METHODS_AirNotifyModule
```
**⇒ 一次就核对了【契约的两端** ✓**】**：
* **类名 `AirNotifyModule` ＝ Kuikly 侧 `moduleName()`** ✓；
* **选择子 `askPermission:` ＝ Kuikly 侧 `METHOD_ASK`** ✓。

**⚠️ 它证明什么、不证明什么 ✗**：
| | |
|---|---|
| ✅ **证明** | **类和方法真的在包里** ✓、**名字一字不差** ✓（**"文件忘了编进去"这类错跑不掉** ✓） |
| ❌ **不证明** | **Kuikly 运行时真的按名字把它造出来了** ✗ —— **那要真跑一次才算数** ✗ |

**⇒ 给后面四座桥用** ✓：**搬完先 `nm` 看一眼** ✓，比"编译过了"结实得多 ✓。

## 📊 **五座自创桥：进度 2 / 5**（2026-10-01 ✓）

| # | 桥 | 状态 | 备注 |
|---|---|---|---|
| 1 | `NotifyBridge` | ✅ **已拆** | `1fb2e624` 之前那笔 ✓；`AirNotifyModule` ✓ |
| 2 | `ClipboardBridge` | ✅ **已拆** | `1fb2e624` ✓；`AirClipboardModule` ✓ |
| 3 | `ImageBridge` | ⬜ **待搬** | ⚠️ **三座里【最不诚实** ✗**】的一座 ✓（见下 ✓） |
| 4 | `ScanBridge` | ⬜ 待搬 | ✅ **它是三座里最诚实的** ✓（`hasLauncher()` ＋ `wasLaunched()` ✓） |
| 5 | `UploadBridge` | ⬜ 待搬 | ✅ **也诚实** ✓（拿不到启动器时**明确返回一句错** ✓） |

### 剩下三座的共同难点 ✗：**结果要【异步】回来**

前两座是"发出去就不管"✓（复制一段文本 ✓、要一次权限 ✓）——
**剩下三座都是「拉起平台界面 ⇒ 等用户操作 ⇒ 结果回来」** ✓，多一层 ✓。

⚠️ **而现在的做法是【轮询** ✗**】**（`ConsolePage.kt` 的 `pollPickedImage` ✓：
每 200ms 问一次 `ImageBridge.hasResult()` ✓，最多 `PICK_TIMEOUT_TICKS` 次 ✓）。
### 🛑🛑 **订正（同一天晚些 ✗）：上面那句"可以把轮询删掉"【是错的** ✗✓**】**

**我写下那句之后去读了 `ImagePick.kt` 的 KDoc** ✓ —— **它白纸黑字写着轮询的来历** ✗：

> **⚠️ 这是这一版最关键的一处改动** ✗
> **原来这里是"直接调 Kuikly 侧传进来的回调"** ✗**，于是 Kuikly 的代码跑在
> 【Activity 的结果回调那条调用栈】上** ✓ —— **实测那会【断言失败直接 FATAL** ✗**】**，
> **连 `setTimeout` 都算** ✗**。换成 `onPostResume` 交付【也没用** ✗**】**：
> **Kuikly 的桥 API 要的不是"Android 主线程"** ✗**，是【它自己的调用栈** ✓**】。**
> **⇒ 所以：平台侧只把结果放进一个槽** ✓**，Kuikly 侧用自己的 `setTimeout` 轮询去取** ✓。

**⇒ ⇒ 【轮询不是偷懒 ✗，它是一次 FATAL 崩溃换来的修法 ✓】。**

**⚠️ 而照我上面那句做，就会【把一个 FATAL 崩溃放回来** ✗✓**】。**

**⇒ 所以剩下三座搬之前，有一条【必须先验的** ✗**】**：

> **`asyncToNativeMethod` 的回调，到底跑在【谁的调用栈】上** ✗？
> · 跑在 **Kuikly 自己的栈** ✓ ⇒ 可以直接回调 ✓，轮询才能删 ✓；
> · 跑在 **Activity 结果回调那条栈** ✗ ⇒ **照样 FATAL** ✗，
>   **必须继续"放槽 ＋ 轮询"** ✓（那就只是把桥换成 Module ✓，**别碰轮询** ✗）。

**⚠️ 而这件事【不能靠读文档猜** ✗**】** —— 官方那张表只说"异步 ⇒ **主线程**"✓，
**没说过"谁的调用栈"** ✗。**⇒ 只能真跑一次看** ✓（**在真机上选一张图** ✓）。

**⇒ 在验到之前，剩下三座的正确做法是：只换桥、不碰轮询** ✓。


### ⚠️ 挑哪座先搬 ✓：`ImageBridge` ✗

**理由不是"它最大"✗，是【它最不诚实 ✗】**：

```kotlin
// ImagePick.kt:46
landed = true   // 宿主没注册：当作"这次没选到"，别让调用方一直等
```

**⇒ "宿主没注册"被【当成"用户没选"** ✗**】** ✓ ——
**用户看到的是"什么都没发生"** ✗，而它和"我点了但没选"**长得一模一样** ✗✓。
**这正是本仓反复吃过的那一类亏** ✓（`docs/testing.md` 里记着好几笔 ✓）。

**⇒ 搬它的时候，顺手把这条也治了** ✓：**拿不到模块 ⇒ 明说"这台设备上还没接上选图"** ✓。

### 调用点都在哪儿 ✓（**搬之前先查，这一步省过两轮** ✓）

`ImageBridge` / `UploadBridge` / `ScanBridge` 的调用点**全在 `ConsoleCtx`（`:2086` ✓）里** ✓
—— **`this` 不是 `Pager`** ✗ ⇒ **照前两座的成功形状走** ✓：
**`ConsoleCtx` 收一个回调 ✓，`ConsolePage` 在 `created()` 里把它交进去** ✓
（那里 `this` 就是 `Pager` ✓）。

## ⚠️ **顺带抓到：iOS 那份测试目标【一直编译不过** ✗✓（2026-10-01 ✓）

### 现象 ✓

```bash
$ ./gradlew :shared:allTests
e: TerminalBufferStyleTest.kt:155  Unresolved reference      ← "%02X".format(…)
e: ScreenQualityLevelTest.kt:155   Unresolved reference      ← "%.2f".format(…)
```

**⇒ 两处都是【JVM 专有的 `String.format`** ✗✓**】** ——
`commonTest` 要**编到 iOS** ✓，而 **Kotlin/Native 上根本没有它** ✗。

### ⚠️ 它为什么一直没被发现 ✗

**`scripts/check-all.sh` 里【没有编 iOS 那份测试** ✗**】** ⇒
**24/24 全绿 ✓，而 iOS 测试目标根本编译不过** ✗✓ ——
**又一个「守卫说绿 ≠ 问题没了」** ✓。

### 已修 ✓

**加了 `commonTest/testutil/Formatting.kt`** ✓（`asHex2` / `toHexSpaced` / `asFixed2` ✓），
两处调用点换过去 ✓ —— **两个编译错消掉了** ✓。

### ⚠️ 但【还没修完** ✗✓

**失败点从"编译"推进到了"链接"** ✓：
```
> Task :shared:linkDebugTestIosSimulatorArm64 FAILED
ld: Undefined symbols for architecture arm64
```
**⚠️ 具体是哪个符号【Kotlin 没打出来** ✗**】**（只说了"symbol(s) not found" ✓）——
**那是另一个问题** ✓（iOS 测试二进制缺东西 ✓），
**和本轮那两个 JVM 专有 API 【不是一回事** ✗**】** ⇒ **别把这两件事混着查** ✓。

**⇒ 记在这儿 ✓：下一次动 iOS 测试时，从这里接** ✓（**先让它把缺失的符号打出来** ✓）。

### ✅ **缺失的符号查到了 ✓ —— 而且暴露了一个"以前根本走不到这儿"的事实** ✗✓

```bash
$ ./gradlew :shared:linkDebugTestIosSimulatorArm64 --info | grep -a "Undefined symbol"
Undefined symbols for architecture arm64:
  "_com_tencent_kuikly_IsCurrentOnContextThread", referenced from:
```

**引用点精确到行 ✓**：
```
app/shared/src/iosMain/kotlin/dev/aircontrol/app/util/KuiklyThread.ios.kt:61
    if (com.tencent.kuikly.com_tencent_kuikly_IsCurrentOnContextThread(…))
```

### 为什么链不到 ✓

**那是 Kuikly 渲染框架里的 C 函数** ✓，而它**在 iOS 上是从 Xcode 的 SPM 包来的** ✗
（`app/iosApp/iosApp.xcodeproj` 的 `OpenKuiklyIOSRender` ✓，**不是 Gradle 依赖** ✗）。
**⇒ KMP 那侧的【测试二进制】拿不到它** ✗✓ ——
`app/shared/build.gradle.kts` 里**没有任何指向那个 framework 的 linkerOpts** ✓。

### ⚠️ 而这一条【不是新坏掉的** ✗✓ —— **它以前根本走不到** ✓

**修 `String.format` 之前，iOS 测试目标【编译就挂了** ✗**】⇒
**链接这一步【从来没被执行过** ✗**】** ⇒ **这个问题一直是隐形的** ✓。
**⇒ 我那个修法【把它往前推了一格** ✓**】，它才现形 ✓ —— 这不是回归 ✓，是**揭开** ✓。

### 三条可选修法 ✓（**下一次从这里挑** ✓）

| 路 | 做法 | 代价 |
|---|---|---|
| **① 给测试二进制加 linkerOpts** | 指向 SPM 检出里的 `KuiklyRender` framework ✓（`-F…` ＋ `-framework` ✓） | ✅ 正路 ✓；⚠️ **路径依赖 DerivedData ✗**，得写稳 ✓ |
| **② 让那个调用变"可选"** | 用弱符号 / 运行时查一次再调 ✓ | ❌ **动的是生产代码** ✗（那是线程校验 ✓，不能为了测试削弱它 ✗） |
| **③ 让 iOS 测试不编** | 关掉那个 target 的测试 ✓ | ❌ **正是"用 skip 掩盖根本没跑"** ✗（本仓明文禁止 ✓） |

**⇒ 倾向 ①** ✓ —— 但**那是构建配置的活** ✓，
**要单独一轮 ＋ 单独验** ✓（**别顺手改 `build.gradle.kts`** ✗：iOS 那条线一旦链错，
坏的就不只是测试了 ✗）。

### 🔬 **路 ① 的可行性：查清了，而且【它是脆的** ✗✓

```bash
$ find …/Build/Products -maxdepth 4 -name "*.framework"
  …/Debug-iphonesimulator/Shared.framework          ← KMP 那个（我们自己编的）
$ nm …/Debug-iphonesimulator/OpenKuiklyIOSRender.o | grep IsCurrentOnContextThread
  ✓ 有
$ nm …/Debug-iphonesimulator/iosApp.app/iosApp     | grep IsCurrentOnContextThread
  ✓ 有                                                   ← app 把它链进去了
```

**⇒ 那个符号【只存在于一个 `.o` 里** ✗**】**：
`Build/Products/<配置>-iphonesimulator/OpenKuiklyIOSRender.o` ✓ ——
**它是【Xcode 编 SPM 包时产生的** ✗**】，不是 Gradle 能拿到的东西** ✗。

**⇒ ⇒ 所以"给测试二进制加 linkerOpts"这条路【根本上是脆的** ✗✓**】**：

* **KMP 的测试任务【不依赖 Xcode 构建** ✗**】** ⇒ **那个 `.o` 可能压根不存在** ✓
  （**干净 checkout ＋ 只跑 `./gradlew :shared:allTests` ⇒ 一定不存在** ✗）；
* 它的路径在 `DerivedData/iosApp-<哈希>/…` 里 ✓ —— **哈希会变** ✗。

**⇒ 结论（**这才是有用的那句** ✓**）**：

> **要让 iOS 那份单元测试跑起来，缺的不是"一行 linkerOpts"** ✗ ——
> **是【Kuikly 得提供一个 Gradle 能依赖的 iOS 制品** ✗**】**
> （现在它的 iOS 侧**只有 SPM 源码** ✓，**native 那半是 Xcode 现编的** ✗）。

**⇒ 在那之前，现状是** ✓**：**
* **`check-all.sh` 不编 iOS 测试** ✓ ⇒ **闸门是绿的** ✓；
* **iOS 测试目标【编译不过** ✗**】**（**两个 `String.format` 已修 ✓，卡在链接** ✗）；
* **⚠️ 而这个组合【本身就是个隐患** ✗**】**：**下次有人往 `commonTest` 里加用例** ✓，
  **他会以为它在 iOS 上也跑** ✗ —— **其实一次都没跑过** ✓。

**⇒ 所以【至少在 CI/闸门里把那句"iOS 测试没在跑"打出来** ✓**】**，
**别让它继续当一个沉默的假象** ✗ —— 这一条是本轮真正的产出 ✓。

## 🎉🎉🎉 **2026-10-01：iOS 客户端【真的连上了一台活的服务端** ✓**】** —— 而且两个卡点都是【自己造的** ✗✓

### 证据（可复查 ✓）

**模拟器截图** ✓（`docs/evidence/2026-10-01-ios-连上了.png` ✓）：
```
已连接 · 通用终端              ← 状态行
[通知被关了 —— 智能体卡住时叫不醒你]
[终端画面：zha… / bin… / fil…  ← 是真的终端内容，不是占位图]
[输入工具条：ESC ≡ ⌨ SHIFT ↑ END PGUP / TAB CTRL ALT ← ↓ → 历史 ⏎]
```

**服务端那侧对得上** ✓：
```
[daemon] 已授权设备「拿令牌」（iOSTestD…）✓
devices.tsv: iOSTestDevice0001  efk___MS8FuYmL_…(哈希)  拿令牌  ✓
「通道认证失败」全文只出现过 1 次 —— 是之前那次失败的 ✓，这次没有 ✗
```

### 🎯 **顺带把「`NotifyBridge` 搬成 Module」的【运行时** ✓**】也验了** ✓✓

**截图里正弹着 iOS 的系统通知权限框** ✓：
```
"AirControl" 想给你发送通知   [不允许] [允许]
```
**⚠️ 而【旧的 iOS 就地实现已经被删掉了** ✗**】** ⇒
**现在唯一能弹出这个框的路径【就是那个 Module** ✓**】** ⇒
**「按类名动态创建 ✓ ＋ `askPermission:` 被调用 ✓」【运行时成立** ✓✓**】**
—— 这正是我在 `nm` 那一轮说"**证明不了**"的那一件事 ✓。

### 卡点一 ✗：**路径找错了**（`/screen` vs `/ws` ✓）

**`airpair.py` 一直连的是 `/screen`** ✗ —— **而那是【拿令牌** ✓**】的通道。**
**配对必须走 `/ws`** ✓✓ —— **答案就写在 `Main.kt:979` 的注释里** ✓：

> **永久码在这两个通道上仍然【不算数** ✗**】——它必须先过 `/ws` 的人工点头** ✓。

**⚠️ 我在这上面【来回试了好几轮** ✗】**（换码、等审批、怀疑过期 ✓）——
**而那条注释【一直躺在那儿** ✓**】** ✓。

### 卡点二 ✗：**一直在用【3 分钟就过期】的临时码**

**服务端启动时会打一行【永久连接码** ✓**】**（`[daemon] 永久连接码：aPGeUg` ✓）——
**它不过期** ✓。**而我前几轮读的是 `connect.txt` 里的临时码** ✗（**3 分钟** ✓）。

### ✅ 正确的三步（**以后照这个来** ✓）

```
1. 起服务端，从日志里抄【永久连接码】（不是 connect.txt 里那条临时的 ✗）
2. python3 scripts/airpair.py <host> <port> <永久码>     # 它连的是 /ws ✓
3. echo y > <实例目录>/approve      # 或有人在终端按 y —— 服务端会回 paired + token
```
**然后拿到的 token 种进 App** ✓（`history` ＋ `token:<host>:<port>` ✓，重启模拟器让 `cfprefsd` 忘掉旧值 ✓）。

## 🎯🎯 **iOS UI 测试的一个真问题：有一条【只在"断开"状态下才成立** ✗✓（2026-10-01 ✓）

### 怎么发现的 ✓

**以前跑这套 UI 测试时，模拟器里的 App【没有有效令牌** ✗**】⇒ 它一直停在"连接历史"那一屏 ✓。
这一次【把真令牌种进去了** ✓**】**（见上一节 ✓），**App 一启动就自动连上、直接进控制台** ✓
⇒ **同一条测试立刻红了** ✗✓：

```
Executed 9 tests, with 1 failure
testFillNewCodeOpensEditor  ✗
AirControlUITests.swift:330: XCTAssertEqual(app.state, .runningForeground, "点填新码之后不许崩 ✗")
```

### 为什么 ✗

那条测试点的坐标是 `(0.632, 0.201)` ✓ —— **按"停在连接历史那一屏"量的** ✓
（它自己的注释里写着 ✓）。**而 App 一连上，那一屏【压根不在** ✗**】** ⇒
**那一下点到别的地方去了** ✓ ⇒ **App 不在前台了** ✓。

### ⚠️ 这条最值得记的地方 ✗

**它【一直是绿的** ✓**】—— 绿了整整一轮 ✓ ——
**因为【它从来没有在有连接的情况下跑过** ✗✓**】。**

**⇒ 又一个"守卫说绿 ≠ 问题没了"** ✓：
**它绿的真正含义不是"这个功能好"✗，而是"这台机器上的 App 一直没连上"** ✓。
**⇒ 要让它有意义，得【让它在两种状态下都跑** ✓**】**（断开 ✓ ＋ 连着 ✓）——
**而那正是这一轮之后才做得到的事** ✓（**以前想连也连不上** ✗）。

### 下一步（**别顺手改坐标** ✗）

**它现在的写法是"假设 App 停在哪一屏"** ✗ ——
**而"App 在哪一屏"是【连接状态的函数** ✓**】** ⇒ **改一个坐标只是把假设换个地方** ✗。
**正解是【先把它带到那一屏** ✓**】**（像 `testWalkthroughFirstRun` 那样从头走一遍 ✓），
**而不是赌它一开始就在那儿** ✗。

### ⚠️ **第一次修【没修好** ✗✓ —— 而失败原因【换了个说法** ✓（2026-10-01 ✓）

**我加了一个标准的 `addUIInterruptionMonitor`** ✓（**处理"通知权限"那种系统弹窗** ✓），
**并且用【真令牌 ＋ 活着的服务端** ✓**】重跑了一遍** ✓ —— **还是红** ✗：

```
AirControlUITests.swift:360: XCTAssertEqual(app.state, .runningForeground, …)
```

**⇒ 监视器【没解决它** ✗**】。** （**⚠️ 那一跑的令牌是真的 ✓：43 字符 ✓、服务端全程活着 ✓**）

### 🔍 新线索 ✓：**它是【真的离开了前台** ✗**】**，不是被弹窗挡住 ✓

**⚠️ 而且这次能推得更准一点** ✓：**App 连上之后，`(0.632, 0.201)` 那个位置上是【终端内容** ✓**】** ——
**而终端输出里**很可能有链接 ✓（`docs/` 路径、URL 之类 ✓）。

**⇒ 假设** ✓：**那一下【点到了终端里的一个链接** ✗**】** ⇒ **拉起 Safari** ✗ ⇒ **App 退到后台** ✓
⇒ `runningForeground` 假 ✓ ⇒ 红 ✓。

**⚠️ 这是【假设** ✗**，不是结论** ✓ —— **要证实它，得看那一跑里"点之前"那张截图** ✓
（`0-点击前的真实界面` ✓）。**我没看** ✗ —— **按本仓的规矩，这一条得先量再下结论** ✓。

### 📌 所以正解【仍然是"先导航"** ✓**】，不是"处理弹窗" ✗

**那条测试的写法是"赌 App 停在哪一屏"** ✗ ——
**而"在哪一屏"是【连接状态的函数** ✓**】** ⇒
**赌赢了是巧合 ✓，赌输了是红灯 ✓**（**而它还会把"其实没问题"报成失败** ✗）。

**⇒ 要做的是【先把它带到"连接历史"那一屏** ✓**】** ——
**从控制台回那一屏的路径（≡ 菜单 → 设置 ✓）**我还没量过 ✓ ⇒ **下一轮先量那个** ✓。

### ✅ **真相量出来了 ✓，而且【我的假设是错的** ✗✓（2026-10-01 ✓）

**上一节我猜的是"点到了终端里的链接 ⇒ 拉起 Safari"** ✗ ——
**去看了那一跑里「点之前」那张截图** ✓，**假设【当场被推翻** ✗✓**】**：

```
已连接 · 通用终端              ← 它连着 ✓
[通知被关了 —— 智能体卡住时叫不醒你]
[      去开启通知      ] [知道了]
                          ↑ y≈358/1904 ≈ 0.188
[终端内容：brew 那几行 ✓]
```

**⇒ `(0.632, 0.201)` 换算过去 ≈ y 383** ✓ ⇒ **正好落在【那条黄色横幅上** ✓**】** ——
更准地说 ✓：**落在「去开启通知」上** ✓（它在左边、占大半幅 ✓）。

**⇒ 【那个按钮会打开【系统设置** ✗**】** ⇒ **App 退到后台** ✓ ⇒ `runningForeground` 假 ✓ ⇒ 红 ✓。

**⚠️ 而这才是最要紧的一句** ✓：**那个按钮【做的事完全正确** ✓**】** ——
**是这条测试【闭着眼睛点上去的** ✗**】**。

### ✅ 修法 ✓：**先收掉横幅，再点该点的** ✓

```swift
tap(dx: 0.90, dy: 0.188)   // 「知道了」（收掉横幅；点空也没关系）
sleep(2)
tap(dx: 0.632, dy: 0.201)  // 「填新码」
```
**坐标按图量的 ✓：「知道了」中心 ≈ (788/876, 359/1904) ＝ (0.90, 0.189)** ✓ —— **落点正好 ✓。**

### ✅ 这次的验证是【真的** ✓**】**（**上一次不算 ✗**）

| | |
|---|---|
| **令牌** | **真的 ✓**（43 字符 ✓，不是上次那个"0 字符"✗） |
| **服务端** | **全程活着 ✓** |
| **跑之前那张图** | **`已连接 · 通用终端`** ✓ ⇒ **App 确实在"连着"的状态下跑的** ✓✓ |
| **结果** | **`TEST SUCCEEDED`** ✓ |

**⇒ 也就是说 ✓：这条测试【现在在"App 连着"的状态下也过了** ✓**】** ——
**而它以前【只在断开时过** ✗**】** ✓。

### ⚠️ 但【还没完** ✗✓

**我只跑了这一条 ✓**（`-only-testing:` ✓）——
**另外 8 条【还没在"连着"的状态下跑过** ✗**】** ⇒ **它们里面可能还藏着同一个毛病** ✓。
**⇒ 下一轮：把 9 条【在连着 ＋ 活着** ✓**】的条件下全跑一遍** ✓。

### ✅✅ **9 条 UI 测试【在"连着"的状态下全过** ✓✓**】**（2026-10-01 ✓）

```
服务端：全程活着 ✓        令牌：真的 43 字符 ✓
Executed 9 tests, with 0 failures (0 unexpected) in 353.512 seconds
** TEST SUCCEEDED **
```

**⇒ 整套测试现在【两种状态都过** ✓**】**：
* **App 断开** ✓（以前唯一跑过的状态 ✓）；
* **App 连着** ✓（**这一轮才第一次跑** ✓）。

**⚠️ 而这件事的意义不在于"多跑了一遍"** ✗ ——
**在于【以前那个"全绿"是【有条件的** ✓**】**：
**它绿的含义是【"这台机器上的 App 从来连不上"✗】，而不是"这些功能都好"✓**
（`testFillNewCodeOpensEditor` 就是活证据 ✓：**一连上就红** ✓）。

**⇒ 现在那句"9 条全过"【才第一次是它字面上的意思** ✓**】。**

**⚠️ 还剩一件事没说清** ✗：**这两次跑的是同一批坐标** ✓ ——
**而它们的注释里都写着"坐标是从某张图量的"** ✓。
**⇒ 只要 App 的状态变了、布局跟着变，它们【还会以同样的方式骗人** ✗**】。**
**根治的办法是【每条测试自己把 App 带到它要的那一屏** ✓**】** ——
**那是下一步** ✓（**这一轮只证明了"现在这两种状态下都对"✓，没证明"以后都对"✗**）。

## ✅✅ **iOS 的「屏幕视图」【真的出画面了** ✓✓**】**（2026-10-01 ✓）——
## 顺带把「画质」那条的**口径**对清楚了 ✓

### 证据 ✓（`docs/evidence/2026-10-01-ios-屏幕视图有画面.png` ✓）

那 9 条 UI 测试里有一条（`testTapMappingProbe` ✓）会一路点到「屏幕」✓，
它拍的终态图是这样的 ✓：
```
已连接 · 通用终端   [··· 控制]   ● 画面 8fps · 标准画质
[终端内容]                        [⚠️【真屏幕截图】：macOS 桌面 + 一个 AirControl 窗口]
点一下 = 点击 · 拖动 = 滚动 · 长按后拖 = 拖拽
前台窗口：java —— **键盘（text/key）会注进这里**
点进 Server 服务端的输入框，再在这里打字          [打进去]
```

**⇒ ⇒ 【用户第 7 条「屏幕视图总是连不上（弹「重试接一次」）」—— 现在是【连上并且真的出画面** ✓✓**】】**
（**画面里那个窗口就是 Server服务端自己 ✓，不是占位图 ✓**）。

### ⚠️ 而「画质三档」这条，【口径要先对清楚** ✗✓

**目标里写的是「原画 / 省流 / 流畅」** ✓ —— **而界面上显示的是【「标准画质」** ✗**】** ✓。
**⇒ 【这两个名字对不上** ✗**】** ⇒ **"验没验过"这句话【现在说不准** ✗**】**：

* ✅ **能说的** ✓：**画质档位的【显示】** 在工作 ✓（状态栏那行 `画面 8fps · 标准画质` ✓，
  **它跟着实际参数走 ✓**）；
* ❌ **不能说的** ✗：**"三档能切换、且切换真的生效"** ✓ —— **我没点过那个开关** ✗
  （**它在哪我都还没量** ✗：控制面板里只有「视图/布局/输入」三组 ✓，**没有画质** ✗）。

**⚠️ 而历史上这条是【出过问题的** ✗✓：`AirScreen.m` 曾经**不认那三个键** ✗
（**已修** ✓，见前面的小节 ✓）—— **而"修好了"和"真的生效了"是两件事** ✓。
**⇒ 这一条的正确状态是【待验** ✗**】，不是【已验** ✓**】** ✓。

## 🎯 **一个真 bug（小，但用户看得见）：默认档位下，状态栏那个名字【和开关上任何一档都对不上** ✗✓

### 现象 ✓

**iOS 连着的时候，顶栏写的是** ✓：
```
● 画面 8fps · 标准画质
```
**⚠️ 而「画质」那个开关里【只有三档** ✓**】**（`ConsolePage.kt:1235` ✓）：
```
原画   省流   流畅
```
**⇒ 【「标准画质」这一档【根本不在开关里** ✗✓**】。**

### 证据链（**硬的那一环在 fps 上** ✓）

`ScreenQualityLevel.levers()` ✓：
```
ORIGINAL -> Levers(maxWidth = 1920, maxFps = 8,  quality = "high")   ← ⚠️ maxFps = 8
THRIFTY  -> …帧率压到 1…
SMOOTH   -> …面积降到 800 宽、帧率提到 10…
```
**⇒ 状态栏写的是 `8fps`** ✓ ⇒ **当时跑的【就是 ORIGINAL（原画）** ✓**】**
—— **而它被显示成「标准画质」** ✗**。**

### 为什么会这样 ✓

`screenStatusText(…, levelLabel)` ✓ 那行**确实是"知道就显示真名、不知道才退回"** ✓
（**上一轮那个真 bug 就是靠它修的** ✓：**省流和流畅发的都是 `q=low`✗，
两档在那一行里长得一模一样 ✓**）。

**⚠️ 而调用方读的是【存盘的那个 flag** ✓**】**（`DeviceSession.kt:475` ✓）：
```kotlin
val savedLevel = loadString(FLAG_SCREEN_QUALITY, "")
val levelLabel = savedLevel.takeIf { it.isNotBlank() }?.let { …label() }
```
**⇒ 【用户【没主动选过档】时，这个 flag 是空的** ✗✓**】** ⇒ `levelLabel = null` ✓
⇒ **退回按 `quality` 猜** ✓ ⇒ **猜出来的是「标准画质」** ✗。

**⇒ ⇒ 也就是说：默认状态下，界面【自己都不知道自己在哪一档** ✗**】**
（**它明明在用 `ORIGINAL` 的杠杆** ✓，**却报了个不在档位表里的名字** ✓）。

### 修法（**下一轮** ✓）

**别读"用户存过的那一档"** ✗ —— **读【当前实际在用的那一档** ✓**】**
（`ctx.screenQuality` ✓，它**一定非空** ✓，**因为它就是 `levers()` 的来源** ✓）。
**⚠️ 接线要看** ✓：`DeviceSession` 那边拿不拿得到它 ✓ —— **拿不到就说明这一路上还缺一根线** ✓
（**那本身也是要修的** ✓：**"当前是哪一档"是页面自己的状态 ✓，不该只活在存盘里** ✓）。

### 🔧 修法已落 ✓，但**运行时【还没验到** ✗**】**（2026-10-01 ✓）

```kotlin
private fun loadScreenQuality(): ScreenQualityLevel {
    val saved = loadString(FLAG_SCREEN_QUALITY, "")
    if (saved.isNotBlank()) return ScreenQualityLevel.fromWire(saved)
    val migrated = ScreenQualityLevel.fromLegacyThrift(loadFlag(FLAG_SCREEN_THRIFT))
    runCatching { saveString(FLAG_SCREEN_QUALITY, migrated.wire()) }   // ← 新增：解析出来就写回去
    return migrated
}
```

**⇒ 这样"当前档位"和"存档档位"【不可能分叉** ✓**】** ✓ ——
**那两条返回路径（从没存过 ✓ / 从老布尔迁移 ✓）都会【当场落定** ✓**】。**

**⚠️ 而"运行时验到了没"** ✗**——【没有** ✗**】** ✓：
* **编译过了** ✓；
* **想验它得让【屏幕流开着** ✓**】**（那行字在 `fps <= 0` 时是空的 ✓）；
* **我试了两次** ✗：**第一次只连了终端** ✓（没开屏 ✓）；
  **第二次跑 `testTapMappingProbe`** ✓ —— **而它这一跑【没走到"屏幕"那一屏** ✗】** ✓
  （**终态图还是终端 ✓** —— **那条测试的坐标本来就随状态漂 ✓**，
  **正是前面记的那个毛病 ✓**）。
* **⇒ 所以这一条的正确状态是【已修，运行时待验** ✗**】** ✓ —— **不是"已验证"** ✗。

**⚠️ 而这也【又给前面那条结论加了一个例子** ✓**】**：
**这套 UI 测试的坐标【不可靠** ✗**】** ——
**它这一跑连"要点的那一屏"都没到 ✓，**却依然**报 `passed`** ✓✓
（**因为它只断言"不崩"** ✓）。

## ✅ **「`AirScreen.m` 不认三个键」这条：**两端都对上了 ✓**（2026-10-01 ✓）**

### 怎么验的 ✓（**读两端，而不是去赌 UI 坐标** ✓）

**发出那一侧** ✓（`app/shared/src/commonMain/…/view/AirScreen.kt` ✓）：
```kotlin
:161  fun maxWidth(value: Int): AirScreenAttr { "maxWidth" with value }
:167  fun maxFps(value: Int): AirScreenAttr   { "maxFps" with value }
:179  fun quality(value: String): AirScreenAttr { "quality" with value }
```

**接收那一侧** ✓（`app/iosApp/iosApp/AirScreen.m` ✓）：
```objc
:424  else if ([propKey isEqualToString:@"maxWidth"]) _maxWidth = [propValue intValue];
:425  else if ([propKey isEqualToString:@"maxFps"])   _maxFps   = [propValue intValue];
:426  else if ([propKey isEqualToString:@"quality"])  _quality  = [propValue description];
:524  用页面发下来的值（不再写死 ✓）
```

**⇒ 【三个键的名字两端一字不差 ✓、而且 iOS 那侧【真的在用它们** ✓**】**（不是收下就扔 ✓）
—— **那正是这条账目说的那件事** ✓。

### ⚠️ 而【还没验** ✗**】的是：**值有没有真的流过去** ✓

**也就是：选「原画」时，ObjC 那三个字段是不是 `1920 / 8 / high`** ✓（`ORIGINAL.levers()` ✓）。
**静态核对【证不了这个** ✗**】** —— **它只证明"名字对、代码在"** ✓。

**⚠️ 而这一条本来【有个现成的验法** ✓**】**：`AirScreen.m:516` 自己会打一行 ✓
```objc
NSLog(@"[AirControl] AirScreen 建通道用的画质杠杆：maxWidth=%d maxFps=%d quality=%@ ✓", …);
```
**⇒ 只要【开着屏幕流跑一次 ✓】，日志里就有真答案 ✓。**

**⚠️ 但我试了两条路都【没拿到** ✗**】**：
* **模拟器的 `system.log` 里没有它** ✗ —— **`NSLog` 走的是【统一日志** ✓**】，不在那个文件里 ✓；
* **想用 `simctl launch --console` 抓** ✓——**可那要【先把屏幕流打开** ✗**】**，
  而**打开它就得点** ✓ —— **又回到那套不可靠的坐标上** ✗。

**⇒ 所以这条账目的准确状态是** ✓**：**
**「**iOS 那半【认了并且用上了** ✓**】；**值是否真流过去【待验** ✗**】」** ✓ ——
**不是"已验证"** ✗，**也不是"没修"** ✗。

### 🛑 **试了五条路，`/screen` **一次都没连上** ✗✓ —— 而三条测试【全部报 `passed`** ✗**】**（2026-10-01 ✓）

**为了验"值有没有真的流过去"** ✓（上一节那条待验的 ✓），我试了 ✓：

| 路 | 结果 |
|---|---|
| 模拟器 `system.log` 里找那句 `NSLog` | ✗ **不在那儿**（`NSLog` 走**统一日志** ✓） |
| `xcrun simctl spawn … log stream` ＋ 跑开屏测试 | ✅ **流是通的**（111 行 ✓、62 行含 `AirControl` ✓）—— **但那句没出现** ✗ |
| 服务端日志看 `/screen` attach | ✗ **`/screen` 出现 0 次** ✓（**全是 `/term`** ✓） |
| 再跑两次（它是"时好时坏"✓） | ✗ **3 次全是 0** ✓ |

**⇒ 结论** ✓：**这几次里【屏幕流压根没被打开** ✗**】** ⇒ **那三个杠杆【没有任何一次被发出去** ✗**】**。

### 🎯 **而比"没验到"更值得记的是这一条** ✗✓

**那三次 `testTapMappingProbe` 【全部 `passed`** ✓**】** ——
**而它的名字说的是"探映射"** ✓、**它的截图前缀是"点了「屏幕」之后"** ✓ ——
**可【它连屏幕都没打开** ✗✓**】**。

**为什么还绿** ✓：**它只断言 `app.state == .runningForeground`** ✓（**"没崩"** ✓）——
**"到底点没点到该点的地方"【不在它的判据里** ✗**】**。

**⇒ 这已经是同一个病的【第三个实例** ✗✓**】**：
* `testFillNewCodeOpensEditor` —— **一连上就红** ✗（**已修** ✓）；
* **这套坐标"随状态漂"** ✓（**已记** ✓）；
* **而这一条是反过来的** ✗✓：**它该红的时候【不会红** ✗**】** ——
  **点空了、没打开屏幕、什么都没发生 ✓ ⇒ 照样 `passed`** ✓。

**⚠️ 三条合起来说明一件事** ✓：
**这套 UI 测试的判据【普遍是"不崩"** ✗**】，而不是"做到了它名字说的那件事"** ✓。
**⇒ 它们能挡住崩溃 ✓，但挡不住"什么都没发生"** ✗。
**⇒ 而"什么都没发生"恰恰是本仓历史上最常吃的那类亏** ✓。

**⇒ 这一条记在这儿** ✓：**下次谁要让这些测试真的有用** ✓，
**先给它们各写一条【"做到了"的判据** ✓**】**（**比如"`/screen` 挂上过"✓**），
**而不是只留"没崩"** ✗。

## 🎉🎉🎉 **屏幕流真的挂上来了 ✓✓ —— 而且【画质那条的"值流过去了没"也一起答了** ✓✓（2026-10-01 ✓）

### 怎么破的 ✓：**那条判据【本仓早就写过** ✗✓**】** —— 我绕了一大圈 ✓

**我上一轮"发明"了一个判据** ✓（**"看 daemon 的 `/screen` 有没有出现"** ✓），
**写进 `scripts/check-ios-screen-attach.sh`** ✓ —— **结果发现【它早就写在测试里了** ✗✓**】**：

**真正会点「屏幕」的是 `testScrollToConnectFormAfterFillNewCode`** ✓
（⚠️ **不是 `testTapMappingProbe`** ✗✓ —— **那一条【故意在"连不上"的状态下试坐标** ✓**】**，
**它自己的注释里就写着** ✓）：
> **判据是 daemon 的 `/screen attach` 有没有出现** ✓，
> 出现就说明点对了 ✓，没出现就按 `/tmp/ios-5-controls.png` 修正 ✓。

**⇒ 【它一直没生效，只是因为【没人跑那条测试** ✗**】** ✓。

### ✅ 结果 ✓

```
/screen 出现 23 次 ✓
[daemon] /screen 1470x956 @8fps 画质0.72：20 帧 / 2.8 秒 = 119.7 KB，即 43.2 KB/秒
[daemon] /screen 1470x956 @8fps 画质0.72：20 帧 / 2.8 秒 = 125.7 KB，即 45.2 KB/秒
[daemon] /screen detach
```

### 🎯 **而这一行【顺手把「iOS 画质三档」那条也答了** ✓✓**】**

**`@8fps` 【正是 `ORIGINAL`（原画）的杠杆** ✓**】**（`ScreenQualityLevel.levers()` ✓：
`ORIGINAL -> maxWidth = 1920, maxFps = 8, quality = "high"` ✓）⇒

**⇒ 【Kotlin 发出 ✓ → ObjC 读到 ✓ → 服务端【按它跑** ✓**】】** ——
**那条"值有没有真的流过去"的待验项 ✓，答案是【流过去了** ✓✓**】**。

**⚠️ `1470x956` 是【这块屏幕的真实尺寸** ✓**】**（**服务端自检那行也是这个数** ✓）——
`maxWidth = 1920` **被服务端按实际屏幕夹住了** ✓，**这是对的** ✓（**别推 4K** ✗）。

**⚠️ `画质0.72` 是编码质量** ✓ —— **它跟着 `quality = "high"` 走** ✓。

### ✅ 顺带：**用户第 7 条「屏幕视图总是连不上」—— 现在是通的** ✓✓

**真画面 ✓、43 KB/秒 ✓、`detach` 也干净 ✓**（**收尾没漏** ✓）。

### ⚠️ 而这一轮【我自己的教训** ✗✓**】**

**我花了四五轮去找"为什么 `/screen` 连不上"** ✓ ——
**而答案【一条注释里就写着** ✓**】：
「**它拍到「控制」面板就停了，从来没点过「屏幕」** ✗ ⇒ **`/screen` 永远是 0 条 attach** ✓，
**画质那条修复也就一直验不了** ✓」。

**⇒ 那是【上一轮的我】写下的话** ✓ —— **而我这次没读它** ✗✓。
**⇒ 和第 975 轮那次一模一样** ✓（**那次是 `Main.kt:979` 的注释** ✓）：
**【答案常常已经写在本仓的注释里 ✓，而我没先读 ✗】。**

## ✅✅✅ **那个画质名 bug：【运行时验到了** ✓✓**】**（2026-10-01 ✓）

### 证据 ✓（`docs/evidence/2026-10-01-ios-顶栏写着原画.png` ✓）

```
已连接 · 通用终端   [··· 控制]   ● 画面 8fps · 原画
                                          ↑↑↑↑
```

**修之前** ✓：**这里写的是「标准画质」** ✗（**开关里【没有那一档** ✗**】** ✓）。
**修之后** ✓：**写的是「原画」** ✓ —— **和开关上的字一致** ✓、
**和 `@8fps` 的杠杆也一致** ✓（`ORIGINAL -> maxFps = 8` ✓）。

### ⚠️ 而它【验到的方式值得记** ✓**】**

**这一跑是【把档位存档清掉** ✓**】跑的** ✓（`scripts/check-ios-screen-attach.sh` 里
`d.pop("screen_quality")` ✓）⇒ **走的正是那条"解析 ＋ 落定"的路** ✓✓ ——
**也就是我改的那条** ✓（`resolveScreenQuality` ✓）。

**⇒ 要是没清掉那个 flag** ✗，**走的会是"存档里有值"那条路** ✓ ——
**那条【本来就没坏** ✓**】**（**坏的是"从没存过"那条 ✓**）。
**⇒ 所以"清掉 flag 再跑"【不是凑巧** ✓，是**必须** ✓：**不这样就复现不了那个 bug** ✓。

### 📌 于是那本账【现在可以说全了** ✓**】

| 项 | 状态 |
|---|---|
| **`AirScreen.m` 认三个键** | ✅ **两端名字对上 ＋ 真在用** ✓ |
| **值有没有真的流过去** | ✅ **`@8fps` ＋ `画质0.72` 就是证据** ✓ |
| **顶栏那行报的名字对不对** | ✅ **「原画」** ✓（**修前是「标准画质」** ✗） |
| **屏幕视图连不连得上** | ✅ **23 次 attach ＋ 真画面** ✓ |

## 🚩 **切了 `release/0.2`** ✓ —— 这一阶段的工作【攒够了，进冻结期】（2026-10-01 ✓）

### 依据 ✓

**`CONTRIBUTING.md §3.1` 的里程碑口径** ✓：
> **`develop` 攒够一批 ⇒ 切 `release/0.2` ⇒ 冻结期只进修复、rc 从它打 ⇒
> 验完合回 `main` 和 `develop`，在 `main` 上打 tag ⇒ 发完删掉** ✓。

**切之前先跑了守卫** ✓（`scripts/check-branch-flow.sh` ✓）：
```
main ⊆ develop ✓（develop 另领先 156 个提交）
develop ⊆ line/macos-linux ✓（领先 0 个）
✓ 分支链条完整
```
**⚠️ 而 `line/windows` 落后 `develop` **514** 个提交** ✗ ——
**守卫说"得由那台机 merge 它，不拦这台"** ✓。

### `release/0.2` 现在指向哪儿 ✓

**`4fe53907`** ✓ —— **`develop` 当时的头** ✓，**两个远端都推上去了** ✓。

### ⚠️ 推它的时候【被产物守卫挡了一次** ✗✓**】** —— **挡得对** ✓

```
❌ 交付物不比源码旧（改完源码要重打产物）
❌ 守卫没过 —— 这次 push 被挡下。
```
**⇒ 这是那条【鸡生蛋** ✓**】** ✓：
* **规则说「产物只从 `main` 打」** ✓（`AGENTS.md:43` ✓）；
* **而 `main` 里【还没有这批代码** ✗**】** ⇒ **得先把 `release/0.2` 合进去** ✓；
* **而推 `release/0.2` 又被"产物比源码旧"挡住** ✗。

**⇒ 按流程 ✓：`release/0.2` 这一趟【本来就该带着旧产物过去** ✓**】** ——
**产物是在【合进 `main` 之后** ✓**】才重打的** ✓（**那时 `main` 才定形** ✓）。
**⇒ 所以这里用了那个官方出口** ✓（`AIRCONTROL_SKIP_ARTIFACT_FRESH=1` ✓）——
**用它的理由【不是"懒得重打"** ✗，是**"现在打的产物【注定作废** ✓**"** ✓：
**`main` 还没定** ✓，**从 `release/0.2` 打的包【不能发布** ✗**】** ✓。

### ⏭️ 下一步（**这一条留在这儿 ✓，别丢** ✓）

1. **从 `release/0.2` 打 rc** ✓（macOS `.dmg` ✓ ＋ iOS 归档 ✓ —— **这两样这台机器打得动** ✓）；
2. **验它** ✓（**能验的那几条** ✓：装机跑一遍 ✓、iOS 装模拟器跑一遍 ✓）；
3. **合回 `main` 和 `develop`** ✓，**在 `main` 上打 tag** ✓；
4. **⚠️ 从 `main` 重打产物** ✓ —— **那才是能发布的那份** ✓
   （**现在 `build/*/build-info.txt` 里三份都自己写着「不是从 main 打的」** ✗）；
5. **发完删掉 `release/0.2`** ✓。

**⚠️ 而「四个平台的包必须来自同一份 main」这条** ✗ ——
**Windows 那两个包【这台机器打不了** ✗**】** ✓（**得等 `line/windows` merge 上来** ✓）。
**⇒ 所以本次能发的，是【macOS ＋ iOS 这两个** ✓**】** ✓
—— **而那【正是目标里点名的那两个** ✓（`com.aircontrol.server.mac.zhaoyu` ✓、
`com.aircontrol.client.ios.zhaoyu` ✓）** ✓。

### 📦 **rc 起打** ✓（2026-10-01 ✓，**这份记录写清楚"打到哪儿了"** ✓）

**在 `release/0.2`（`4fe53907` ✓）上** ✓：
* ✅ **总闸 25/25 全过** ✓（**冻结期的基线是绿的** ✓）；
* ✅ **macOS 那份打出来了** ✓：`build/release-jpackage/` ✓，**自带 psmux** ✓，**154M** ✓；
* ⏳ **iOS 归档还在编** ✓（`scripts/pack-ios-archive.sh` ✓）—— **这一轮没等它跑完** ✗。

**⚠️ 而 macOS 那份自己声明了来源** ✓：
```
⚠️⚠️ 产物来源：release/0.2 @ 4fe53907 —— 【不是 main，这份不能发布】✗
    （发布请走：develop → release/<x.y> → main → 再从 main 打 ✓）
```
**⇒ 【这正是它该说的话** ✓**】** ——
**rc 的用处是【验** ✓**】，**不是发** ✗**。**

### 🎯 **而这一轮查清了一件事** ✓：**正式发版【不是在本地打包** ✗**】**

**`scripts/release.sh` 开头就写着** ✓：
```
正式发版   不执行任何文件。打 tag 触发 CI：
           git tag v0.1.x && git push origin v0.1.x
           流程定义在 .github/workflows/release.yml
           —— 它在 CI 上 matrix 构建，可复现、不依赖本机环境，这是正式路径 ✓
```

**而那个 matrix 【四个平台都有** ✓**】** ✓（`.github/workflows/release.yml:112-130` ✓）：
```
macos-latest      → macos-arm64 ✓
macos-15-intel    → macos-x64   ✓（⚠️ macos-13 已在 2025-12-04 下线 ✓）
ubuntu-latest     → linux-x64   ✓
windows-latest    → windows-x64 ✓
```

**⇒ ⇒ 【上一轮我担心的"Windows 两个包这台机器打不了** ✗**】** ——
**那只对【本地打包** ✓**】成立** ✓；**正式路是 CI 打** ✓ ⇒ **不是障碍** ✓。
**⇒ 这也是"能发的只有 macOS ＋ iOS"那句【该收回的地方** ✗✓**】** ✓
（**四个平台 CI 都会打** ✓，**而目标点名的那两个当然在其中** ✓）。

### ✅ **rc 验过了** ✓ —— **包本身能跑，而且【两样要权限的能力都在** ✓**】**（2026-10-01 ✓）

**⚠️ 屏幕锁着** ✗ ⇒ **GUI 开不了** ✓ ⇒ **验的是【包本身** ✓**】**（**不是界面** ✓）。

#### ① 形状对 ✓

```
CFBundleIdentifier           com.aircontrol.server.mac.zhaoyu   ← ⚠️【正是目标里那个】✓✓
CFBundleShortVersionString   0.2.4
CFBundleExecutable           AirControl
```
**⇒ 打包没把 bundle id 弄丢** ✓（**有 `check-bundle-id-parity.sh` 守着** ✓，
**而这一条是【在真产物上复核** ✓**】**）。

#### ② 跑得起来 ✓，而且自检全过 ✓

**直接跑包里的可执行文件** ✓（`AirControl.app/Contents/MacOS/AirControl` ✓）：
```
[daemon] 屏幕自检：采到的是真画面 ✓（1470×956）
[daemon] 屏幕采集预热用了 754ms ✓
[daemon] 注入自检：光标 (612,652) → 期望 (617,652) → 实测 (617,652) → 真能注入 ✓
[daemon] 输入注入：click=true text=true ✓
```
**⇒ 【屏幕采集 ✓ ＋ 输入注入 ✓ 都在** ✓**】** —— **而这两样【正是要 TCC 权限的那两样** ✓**】
⇒ **这个包【拿着权限** ✓**】** ✓。

#### ⚠️ 而签名是 `adhoc` ✗

```
Identifier=com.aircontrol.server.mac.zhaoyu
Signature=adhoc
TeamIdentifier=not set
```
**⇒ 那正是文档里那条的成因** ✓：**「TCC 按【代码身份】记账 ⇒
重启不会掉授权 ✓；掉授权的是【重新构建】✗（adhoc 无证书链 ⇒ 身份退化成 cdhash ✓）」** ✓。
**⚠️ 而【正式路是 CI 打** ✓**】** —— **它签不签、怎么签，得看 `.github/workflows/release.yml` 的凭据那一段** ✓
（**⚠️ 这一轮【没查** ✗**】** —— **别把"本地 rc 是 adhoc"当成"发出去那份也是"** ✗）。

#### ⚠️ 一条【没验到的** ✗**】** ✓

**GUI 那部分（桌面窗口长什么样、终端管理那四个按钮好不好使 ✓）**
—— **锁屏状态下【开不了** ✗**】** ✓。
**⇒ 而它【在源码那一侧已经验过** ✓**】**（`SessionPanelClickTest` ✓ ＋ 整页图 ✓）
—— **"从包里跑起来的样子"是【另一件事** ✓**】，这一轮**没验** ✗。

## 🎯 **查清了「CI 发出去的那份签不签名」** ✓ —— **不签** ✗，**而这条【直接连着用户报过的那个问题** ✓**】**（2026-10-01 ✓）

### 怎么查的 ✓（**上一次我只用了 `grep -c` 一个词就下结论 ✗ —— 这次换八种写法** ✓）

```
codesign 0 ／ notarytool 0 ／ notarize 0 ／ Developer ID 0
security import 0 ／ p12 0 ／ CSC_LINK 0 ／ APPLE_ID 0 ／ sign 0
```
**⇒ `.github/workflows/release.yml`（411 行 ✓）里【一个签名步骤都没有** ✗**】** ✓。

**⚠️ 而这一轮【我先犯过一个错** ✗✓**】** ✓（**记下来** ✓）：
**我读到 `:166 打包（zip）` 就下了结论"CI 发的形状和本地 rc 不一样"** ✗ ——
**而 `:197` 还有一段【打包安装器（自带运行时）** ✓**】** ✓，
**跑的正是【同一个 `pack-daemon-jpackage.sh`** ✓**】** ✓
⇒ **那份【和我的本地 rc 同形** ✓**】** ✓。**⇒ 那句已收回** ✓。

### 而它为什么值得单独记 ✓

**它【直接连着用户报过的一个问题** ✓**】** ✓：
> **「权限多给了却显示"只能看点不动"」** ✗
> —— 根因是 **TCC 按【代码身份】记账** ✓，**adhoc 无证书链 ⇒ 身份退化成 cdhash** ✓
> ⇒ **重建一次就掉一次授权** ✗。

**而本仓自己的结论就写着** ✓：
> **「真实签名（Developer ID）能解决」** ✓

**⇒ 【那条结论【一直没有落到 CI 里** ✗✓**】** ✓ ——
**本地 rc 是 `adhoc`** ✓（`TeamIdentifier=not set` ✓，**实测过** ✓），
**CI 打的那份【连 adhoc 那一步都没有** ✗**】** ✓。

### ⚠️ 所以这条的准确状态是 ✓

**「知道该怎么解（Developer ID ＋ 公证 ✓）✓、本机也有一条能跑的管线 ✓，
但【发出去的那条路上【没接** ✗✓**】」** ✓。

**⇒ 真要发版给用户之前，这条【得先接上** ✓**】** ✓ ——
**否则用户装完会遇到【同一个"权限掉了"** ✗**】** ✓，
**而他会以为是 App 坏了** ✗（**其实是签名身份每次都在变** ✓）。

### ✅ **CI 那步签名【验到了什么、没验到什么** ✓**】**（2026-10-01 ✓）

**⚠️ 本机没有 Developer ID 证书、也没有 notarytool 凭据** ✗（**打包脚本自己的注释里就这么写着** ✓）
⇒ **"签出一份真包"这件事【在这儿验不了** ✗**】** ✓。
**⇒ 但【能验的那部分【真验了** ✓**】** ✓ —— 做法是**把那一步的正文抽出来单独跑** ✓。

#### ① 「没配 secret」那条路 ✓（**"纯增量"那句的证据** ✓）

```bash
env -u MACOS_CERTIFICATE … bash <抽出来的那步>
```
```
ℹ️  没配 MACOS_CERTIFICATE ⇒ 这份不签名（和加这步之前一样 ✓）
ℹ️  公证三件套没配齐 ⇒ 这份不公证
退出码: 0
```
**⇒ `GITHUB_ENV` 【什么都没写** ✓**】** ✓ ⇒ **脚本一个字没改就跑过去了** ✓
⇒ **"secret 没配时行为与之前一模一样"【不是推测，是跑出来的** ✓**】**。

#### ② 「喂了一张证书」那条路 ✓（**自己造一张自签的** ✓）

**`openssl` 造一张带 `codeSigning` 扩展的自签证书** ✓ ⇒ **打包成 p12** ✓ ⇒
**base64 成 secret 的形状** ✓ ⇒ **喂给同一步** ✓：
```
==> 导入 Developer ID 证书
1 identity imported.                    ← ⚠️【base64 → p12 → security import 通了 ✓】
::error::导入成功但没找到 Developer ID Application 身份 —— 证书对不对？
     0 valid identities found
退出码: 1
```
**⇒ 【机械那几步【全通** ✓**】** ✓（**钥匙串建得起来 ✓、p12 解得开 ✓、`security import` 认 ✓**）；
**⇒ 而那道"必须是 Developer ID"的守卫【真的会响、真的会 exit 1** ✓**】** ✓ ——
**它【没有因为"导入成功了"就放过去** ✗✓**】** ✓（**自签的不是 Developer ID** ✓）。

#### ⚠️ 所以这条的准确状态 ✓

| | |
|---|---|
| ✅ **已验** | **没配 ⇒ 一步不动** ✓；**喂证书 ⇒ 机械步骤全通** ✓；**喂错证书 ⇒ 拦住** ✓ |
| ❌ **未验** | **喂【真的 Developer ID** ✓**】⇒ 能否一路走到"签出一份带 Developer ID 的包"** ✗ |

**⇒ 后者要那张证书 ✓ —— 而它不在本机** ✗。

## ✅ **目标正文里那两处「待修」——**已经修了 ✓**，是正文过时了** ✗✓（2026-10-01 核 ✓）

**目标正文 ⑥ 写着** ✓：
> **整页图已经拍到两处此前从没进过画面的毛病 ✗（待修 ✓）：
> 左上角「已运行 1 小时…」被切 ✗；连接信息卡里一大片死白 ✗，而下面「运行日志」被挤成十几行 ✗。**

**⇒ 去核了一遍** ✓ —— **两处【都已经是真代码里的修复** ✓**】** ✓，
**而正文那句【是它之前的快照** ✗**】** ✓。

### ① 「已运行 1 小时…」被切 ✓ → **已修** ✓

`daemon/…/desktop/AdminWindow.kt:288` ✓：
```kotlin
// ⚠️⚠️ 三行 —— 细节那行【独占第二行】✗✓（2026-10-01 改 ✓）
//
// 原来是两行：[状态 + 按钮] / [连接码] ✗ —— 细节（版本 · pid · 已运行 ✓）
// 塞在"状态 + 按钮"那一行的 CENTER 里 ✗ ⇒ 被按钮挤成 ~252 点 ✗
// ⇒ 「已运行 1 小时…」永远显示成省略号 ✗✓（用户第 4(b) 条要的就是这个 ✓）。
//
// ⇒ 拆成三行 ✓：状态/按钮一行 ✓、细节独占一行 ✓、连接码一行 ✓。
// 细节行**没人跟它抢宽** ✓ ⇒ 有多少字就显示多少字 ✓。
val top = JPanel(GridLayout(3, 1, 0, 6))
```

### ② 卡片里一大片死白 ＋ 日志被挤 ✓ → **已修** ✓

`AdminWindow.kt:627` ✓：
```kotlin
// ⚠️⚠️ 那个 430 的高度上限【删掉了 ✗✓】（2026-10-01 改，用户报"宽度/布局" ✓）
//
// 它的来历 ✓（2026-09-25 ✓）：二维码换位图之后卡片被撑高 ✗，
// 把「运行日志」挤成 0 行 ✗ ⇒ 当时用上限压住卡片 ✓ …
//
// ⚠️ 但那正是"卡片里一大片死白"的根 ✗✓（整页图拍到的 ✓）：
// 卡片被钉在 430 ✗，而它真正的内容用不了那么高 ✓
// ⇒ 底下空出一大块 ✗，同时把「运行日志」压在下面只给十几行 ✗。
//
// ⇒ 现在内层滚动条没了 ✓ ⇒ 不需要这个上限了 ✓：
// 卡片按内容自然高 ✓、日志按 14 行自撑 ✓，谁高谁低由内容说话 ✓；
// 真装不下时整页滚 ✓ —— 那才是用户要的"一个滚动条" ✓。
```

### ⚠️ 而【这一轮我没能重新拍到整页图** ✗**】** ✓ —— **说清楚** ✓

**想让 `LayoutDump` 再跑一次** ✓（**图 ＋ 数互相印证，比只读代码强** ✓），**试了两条路都没成** ✗：
* **直接带 `AIRCONTROL_DIAG_LAYOUT=1` 起 daemon** ✗ ⇒ **窗口压根不开** ✓
  （**它要按 `a`** ✓，**而这里是 gradle 起的、没有 TTY** ✗）；
* **改成"发一次配对"** ✓ —— **窗口【真的拉起来了** ✓
  （日志：`→ 已经拉起一个 Server服务端窗口来问这一句 ✓` ✓），
  **而 dump 【还是没出来** ✗**】** ✓。

**⇒ 所以这一条的准确状态是** ✓：
**「两处修复【在代码里核实了** ✓（**带日期、带原因、带取舍 ✓**）；
**而"整页图重新拍一遍"【没做成** ✗】」** ✓ ——
**不是"两处都是好的"那种话** ✗（**图没出来，就不说图的话** ✓）。

## 🐛 **「已经在跑 → 只开窗口」这条路【一声不吭地没开成** ✗✓**】**（2026-10-01 追 `LayoutDump` 时撞见的 ✓）

### 怎么撞见的 ✓

**想让 `LayoutDump` 再跑一次** ✓（**上一节那两处修，只有代码证据、没有重新拍的图** ✗），
**试到第四次才找到【该看哪儿** ✓**】**：

**`DesktopAdmin.startAdmin` 是【另起一个进程** ✓**】**（`ProcessBuilder(cmd)` ✓）——
**而那个子进程的 stdout 【写进 `<home>/admin.log`** ✓**】** ✓，**不在主进程的日志里** ✗。

**⇒ 一读它** ✓：
```
[admin] 已经在跑（pid=15613 端口=18091）→ **只开窗口** ✓（绝不起第二个 ✓）
```
**⇒ 【就这一行** ✗**】** ✓ —— **后面什么都没有** ✓。

### 这意味着什么 ✓

**窗口子进程【起来了** ✓、**判断对了** ✓（**服务确实在跑 ✓，它确实只该开窗口** ✓）——
**而【窗口没建出来** ✗、**【也没报错** ✗**】** ✓。

**⚠️ 而这条路正是【配对时走的那条** ✓**】**：
**`PairingGate.askViaWindowOrFile` 发现没有窗口 ⇒ `DesktopAdmin.startAdmin(home, null)`** ✓
⇒ **它打算弹的正是"要不要同意这台设备"那个窗口** ✓。

**⇒ 【也就是说：在这种环境下（无 GUI 会话 / 屏幕锁着 ✓），
"有人想连进来"那件事【可能【根本没人问** ✗✓**】** ✓ ——
**而它【不报错** ✗】、**主进程那边也以为"已经拉起窗口了"** ✓
（**日志里就是这么写的** ✓：`→ 已经拉起一个 Server服务端窗口来问这一句 ✓`）。

### ⚠️ 这一条【我没能修** ✗**】** ✓ —— **所以只说清楚它是什么** ✓

* **它是不是【只在锁屏下** ✓**】才这样** ✗？—— **不知道** ✗
  （**没试过"屏幕解锁时点一下会不会正常弹"** ✓）；
* **它会不会【超时后自动拒绝** ✓**】从而不算"卡住"** ✗？—— **不知道** ✗
  （**配对那侧拿到了 `paired`** ✓，**说明 approve 文件那条路是通的** ✓，
  **但"窗口弹不出来"和"没人点头"是两件事** ✓）。

**⇒ 所以记的是** ✓：**【现象 ＋ 怎么找到的 ＋ 还没查清的两点** ✓**】** ✓，
**不是"修好了"** ✗。

## 🎉🎉🎉 **整页图拍到了** ✓✓ —— **一张图【一次验掉三条** ✓**】**（2026-10-01 ✓）

### 先记【怎么才拍到的** ✓**】** —— **上一轮那条"没验到"有解了 ✓**

**上一轮记录了"窗口子进程一声不吭"** ✗ —— **而这一轮找到了绕过去的路** ✓：
**不经过 `DesktopAdmin` 的 spawn** ✓，**直接跑那个入口** ✓：
```bash
AIRCONTROL_DIAG_LAYOUT=/tmp/x/layout.png \
  ./gradlew :daemon:run --args="admin --home <home> --ws-port <port>"
```
**⇒ `LayoutDump` 【立刻就出图了** ✓**】** ✓：
```
[diag] 已存图：/tmp/…/layout.png（738×869）
[diag] 已存【整页】图：/tmp/…/layout-整页.png（723×1057）
[diag] ════════ 转储结束 ════════
```

**⚠️ 而这条【也顺手把上一轮那个判断钉实了** ✓**】** ✓：
**`LayoutDump` 本身【没坏** ✓**】** ✓ ——
**坏的是"被 spawn 出来的那个窗口进程"** ✗（**它连窗口都没建** ✓）。

### 📸 证据 ✓（`docs/evidence/2026-10-01-桌面窗口整页.png` ✓）

**整页图上【一眼能看到三条** ✓**】** ✓：

| 目标正文里说的 | 图上看到的 |
|---|---|
| **① 「已运行 1 小时…」被切** ✗ | **`版本 0.2.4 · pid 3666 · 已运行 12 秒`** ✓ **完整，不截断** ✓ |
| **② 卡片里一大片死白** ✗ | **二维码下面【紧接着就是「终端会话」** ✓**】** ✓ —— **那段死白没了** ✓ |
| **② 下面「运行日志」被挤成十几行** ✗ | **`运行日志（最近 14 条）`** ✓ **—— 14 条，不是被压扁的十几行** ✓ |
| **④ 终端应用管理没实现** ✗ | **`aircontrol` / `work-1` / `work-2` 三行都列着** ✓，**每行【进去】【结束】** ✓，**下面【＋ 新建会话】** ✓ |

**⇒ 【②那两条 ＋ ④，一次全看到了** ✓**】** ✓ ——
**而 ① 那一条** ✓：**细节那行【独占一行** ✓（`:288` 那个 `GridLayout(3, 1)` ✓）**，
"已运行 12 秒"【一个字都没被省略** ✓**】** ✓。

### 🎯 所以「那本账」现在的状态 ✓

* **① 四条主线** ✓：**滚轮/自适应/不超屏/终端管理** ✓ —— **前三条**有量化证据 ✓，
  **第四条**现在【**有图** ✓】；
* **⑥ 那两处** ✓：**从"只有代码证据"升到【有图** ✓**】** ✓。

**⚠️ 而 ④ 的四个动作** ✓：**这张图证明的是"**看见**"** ✓（**三行都列着** ✓）；
**"新建/进去/结束"三个动作的证据【在别处** ✓ ——
**`SessionPanelClickTest`（真按了按钮 ✓）＋ `attachCommand` 那条纯函数单测** ✓（**前面几节** ✓）。

## ✅ **那本账的最后一条也结了** ✓ —— **旧 `JDialog` 【彻底退休** ✓**】**（2026-10-01 核 ✓）

**目标正文里写着** ✓：
> **同意弹窗新旧两条路并存 —— 已做"分工"✓（`185e21f6` ✓），
> 还剩"把旧 `JDialog` 删掉"✓（前提：先把"没有桌面窗口"那条路也接上 ✓）。**

**⇒ 去核了一遍** ✓ —— **它【也已经是做完了的** ✓**】** ✓。

### 判据有三条 ✓（**不看注释说"退休了"，看代码里还有没有** ✗）

**① `PairingGate.kt` 里 `JDialog` 出现 4 次 ✓ —— 【四处【全是注释** ✓**】** ✓：
```
 176 [注释] 它叫 `askByDialog` ✓，会自己弹一个 Swing `JDialog` ✗。
 200 [注释] 而现在窗口总会被叫起来 ⇒ 旧框（下面那个 JDialog）才真能退休 ✓
 206 [注释] 整个 Swing `JDialog` ✗（连同 `closeDialog()` ✓、`dialog` 字段 ✓、`ALWAYS_ON_TOP_MS` ✓）
 237 [注释] 那正是旧 `JDialog` 当初存在的理由 ✓（而它拿不到焦点 ✗）
```
**⇒ 【四条都在讲"它原来长什么样、为什么现在不需要了"** ✓**】** ✓ ——
**那是【该留的历史** ✓（**省得下一个人再想"要不要加个弹框"** ✓），**不是没删干净** ✗。

**② `PairingGate.kt` 的 import 里【一个 Swing 都没有** ✓**】** ✓：
```kotlin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
```

**③ 全仓 `daemon/src/main` 里，`JDialog` 【只剩 `PairingGate.kt` 这一个文件** ✓**】** ✓
（**而它是注释** ✓）。

### 它现在的样子 ✓

**API 就五个** ✓：`decide` ✓ ／ `watchApprovalFile` ✓ ／ `cancelAll` ✓ ／
**`hasTerminal` ✓ ／ `askViaWindowOrFile` ✓** ——
**最后那个就是"分工"之后那条路** ✓（**窗口抬起来 ＋ 落一个 `pending-approval` 文件** ✓，
**人在窗口里点 ✓，或者 `echo y > approve`** ✓）。

### ⚠️ 于是目标正文里那本账 ✓：**五条【全部结清** ✓**】** ✓

| 账目 | 状态 |
|---|---|
| **iOS 画质三档** | ✅ **已修 ✓，且运行时验到了** ✓（`@8fps` ＋ 顶栏「原画」✓） |
| **iOS 通知权限** | ✅ **早就修好** ✓（**且运行时验到了** ✓ —— **那个系统权限框** ✓） |
| **`AirScreen` 把 `status` 注册两次** | ✅ **已修** ✓ |
| **同意弹窗新旧并存** | ✅ **分工做了** ✓ ＋ **旧 `JDialog` 也删干净了** ✓ |
| **（阶段本身）四条主线** | ✅ **四条都验过** ✓ |

**⚠️ 而正文里【有两条是过时的** ✗✓**】** ✓（⑤ 的"区域各自滚动还没治" ✓、⑥ 的"两处待修" ✓）——
**它们【都已经修了并且拍了图** ✓**】**（见本文件前面几节 ✓）。

## 📋 **本阶段四条主线：一条一条说"验了没"** ✓（2026-10-01 收口 ✓）

**用户那句要求是** ✓：**「逐条都要能说出"验了没"」** ✓ ——
**所以这一节【不写"都做了"** ✗**】** ✓，**逐条写【判据是什么** ✓**、跑出来什么** ✓**、以及【还没验的** ✗**】** ✓。

### ① 「滚动只能在右侧边角」✗ → **已修，有可复跑的判据** ✓

**根因** ✓：**页面里套了三个各自滚动的区域** ✗（**外层整页** ＋ `cardScroll` ＋ `logScroll` ✓）⇒
**光标落在内层上时滚轮被内层吃掉** ✗。

**判据** ✓：**可见的竖直滚动条【恰好一个** ✓**】** ✓
（**多于一个 ⇒ 又分区域了** ✗；**一个都没有 ⇒ 滚不动** ✗）。

**跑出来** ✓：
```
转储里 4 条记录 ／ 去重后可见 1 条（竖直 1、水平 0）
竖直可见：bounds=723,0 15x869
✅ 可见的竖直滚动条恰好一个 ⇒ 整页一个滚动
```
**怎么跑** ✓：`bash scripts/check-desktop-one-scroll.sh` ✓（**约两分钟 ✓**）。

### ② 「自适应」✗ → **已修，有可复跑的判据** ✓

**判据** ✓：**`view` 的宽【必须等于】视口宽** ✓。

**跑出来** ✓：
```
视口 723x869 ／ view 723x1057 ／ 能滚到=188
✅ view 的宽 == 视口宽（723）⇒ 跟着窗口自适应
```
**⚠️ 而这一条【本来量不了** ✓**】** —— **因为 `LayoutDump` 早就在打这两个数** ✓，
**只是【我一直没读那两行** ✗✓**】** ✓（**`↳ 视口 extent=… view=…`** ✓）。

**⚠️ 反面长什么样** ✓：**`view` 的宽等于它的 `pref`** ✓ ⇒ **右边缘留白或内容被切** ✗。
**实测那一跑里 `pref=753` 【比视口 723 还大** ✗**】** ✓ —— **而 `view` 还是 723** ✓ ⇒ **没被钉住** ✓。

### ③ 「打开时还不要超出屏幕」✗ → **已修，有可复跑的判据** ✓
### —— ⚠️ **而它是【这一轮才发现的真 bug** ✗✓**】**

**判据** ✓：**窗口 `bounds` 必须落在 `maximumWindowBounds` 里** ✓。

**⚠️ 而为了有这个判据** ✓，**这一轮给 `LayoutDump` 补了一行** ✓
（**窗口 bounds vs 屏幕可用区** ✓）—— **因为组件树里【没有"窗口"那一层** ✗**】** ✓，
**`maximumWindowBounds` 也不是组件** ✓ ⇒ **在那之前【只能靠眼睛** ✗**】** ✓，
**而锁屏时"从外面看"根本做不到** ✗。

**⚠️ 补上那一行【当场就照出病灶** ✗✓**】** ✓：
```
窗口 738x901 @410,229 ／ 屏幕可用区 1412x923 @58,33
❌ 窗口【超出屏幕】
```
**⇒ `229 + 901 = 1130`** ✗，**可用区底 `33 + 923 = 956`** ✗ ⇒ **底下挂出去 174 点** ✗。

**病灶** ✓：**建窗口时夹过** ✓（**尺寸 ＋ 位置** ✓），**而那是【二维码还没画出来时** ✓**】** ✓；
**二维码一出来，那边补的 `pack()` 会让窗口长高** ✗，**长完【没人再夹** ✗✓**】** ✓。

**修法** ✓：**把两处夹提成 `clampToScreen(frame)`** ✓，**补完 `pack()` 之后再调一次** ✓。

**修完跑出来** ✓：
```
修之前：窗口 738x901 @410,229   （229 + 901 = 1130 > 956）
修之后：窗口 738x901 @410,55    （55 + 901 = 956，正好贴底）
✅ 窗口装得下 ⇒ 打开时不超出屏幕
```

### ④ 「终端应用管理」✗ → **做出来了，四个动作分别有证据** ✓

| 动作 | 证据 | 那是什么类型的证据 |
|---|---|---|
| **看见** | **整页图里 `aircontrol` / `work-1` / `work-2` 三行都列着** ✓ | **图** ✓（`docs/evidence/2026-10-01-桌面窗口整页.png` ✓） |
| **新建** | **`[ok] 按钮真的建出了会话：session-1`** ✓ | **真按了按钮** ✓（`SessionPanelClickTest` ✓，**`doClick()`** ✓） |
| **结束** | **`[ok] 同意之后真的结束了`** ✓ ＋ **`[ok] 不同意时它还在`** ✓ | **真按了按钮** ✓（**含"不同意 ⇒ 一个都不许少"** ✓） |
| **进去** | **`cd '/Users/张 三/我的 项目' && '/opt/home brew/bin/tmux' -u attach -t 'it'\''s'`** ✓ | **纯函数单测** ✓（**命令构造** ✓，**不拉 Terminal** ✓） |

**⚠️ 而"进去"那个按钮【没有真点过** ✗**】** ✓ —— **点它会真的把 Terminal.app 拉起来** ✗，
**那是会打扰人的副作用** ✓ ⇒ **只验了它拼的命令** ✓（**那也正是唯一容易错的地方** ✓）。

### ⚠️ 于是【这一阶段还剩什么没验** ✗**】** ✓

| 事项 | 状态 |
|---|---|
| **Windows / Linux 那两条线** | **不拦这台** ✓（`line/windows` 落后 develop 525 个提交 ✗，**得由那台机 merge** ✓） |
| **Android 真机走查** | ✗ **没做** ✓ —— **要插手机** ✓ |
| **iOS 画质三档：切到「省流」「流畅」** | ✗ **没验** ✓ —— **只验了默认档（原画）那条链** ✓ |
| **CI 那步签名：喂【真的 Developer ID** ✓**】** | ✗ **没验** ✓ —— **本机没有那张证书** ✓ |
| **发版本身（合 `main` ＋ 打 tag）** | ✗ **没做** ✓ —— **那一步真的会发出去** ✓，**该由人来按** ✓ |

## 🎯 **「画质三档」那三个 chip **拍到了 ✓**，坐标也量出来了** ✓（2026-10-01 ✓）

### 怎么拍到的那张 ✗✓

**先前那张「5-点开「控制」之后」【拍早了** ✗✓**】** ✓ ——
**源码里 `画质` 那行外面套着 `vif({ ctx.showScreen })`** ✓
⇒ **它【只在"屏幕"视图开着时才出现在面板上** ✓**】** ✓ ——
**而那张图是【还是终端视图时拍的** ✗**】** ✓，**上面根本没有画质那一行** ✗。

**⇒ 所以给那条走查【末尾补了一步** ✓**】** ✓：
**`屏幕` 开了之后再点一次「控制」✓，拍一张** ✓ ——
**写到 `/tmp/ios-11-controls-withscreen.png`** ✓（**证据已存 `docs/evidence/2026-10-01-ios-画质三档.png`** ✓）。

### 📸 图上是这样的 ✓

```
视图:  [终端] [屏幕]              ← ⚠️【两个都亮着 ✗ —— 见下面那条观察 ✓】
布局:  [左右] [上下]
画面:  [铺满屏幕] [原始尺寸]        ← 【新的一行 ✓】
画质:  [原画] [省流] [流畅]         ← ⚠️⚠️【就是它 ✓】「原画」亮着 ✓
输入:  [触摸] [光标]
```
**⇒ 【"原画"亮着 ✓，和顶栏那句「画面 8fps · 原画」【对得上** ✓✓**】** ✓ ——
**那是那个画质名 bug 修好之后的第二个证据** ✓。

### 📐 坐标（**876×1904 那张上量的** ✓，**没猜** ✗）

```
原画  (148, 1012) ≈ (0.169, 0.531)
省流  (268, 1012) ≈ (0.306, 0.531)
流畅  (388, 1012) ≈ (0.443, 0.531)
```
**⇒ 【下一轮就能写"点它、看杠杆变不变"那条了** ✓**】** ✓ ——
**判据现成** ✓：**服务端日志那行 `@8fps`** ✓（**省流应是 `@1fps`** ✓、**流畅应是 `@10fps`** ✓，
**见 `ScreenQualityLevel.levers()`** ✓）。

### ⚠️ 而图底下那一段【更值得记** ✓**】** ✓

**当时屏幕是锁着的** ✗ ⇒ **采集不到画面** ✓ —— **而它是这么说的** ✓：
```
画面出不来
Server服务端说它采不到屏幕。终端、命令、会话照常能用 ✓
**授权显示是开着的** ✓，但系统实际没把画面给出来 ✗ ——
这多半是 macOS 的授权和当前这个进程【对不上】了 ✓
```
**⇒ 【它【不装** ✓：说清是什么 ✗、哪些还能用 ✓、去哪儿开 ✓**】** ✓ ——
**这正是用户第 7 条那个场景下【该有的样子** ✓**】** ✓。

**⚠️ 而同一次日志里还有一条** ✓：**`采集流卡住了 5 次 → 【重建采集器】✓`** ✓ ——
**它【自己会恢复** ✓**】** ✓（**锁屏时采不到新帧** ✗，**但流【挂得上** ✓，**`/screen` 出现 16 次** ✓）。

### 🛑 **收回一条观察：「终端」和「屏幕」两个 chip 都亮着** ✗✓（2026-10-01 自己更正 ✓）

**当时我写下的是** ✓：
> **图里「终端」和「屏幕」两个 chip 都亮着** ✗ —— **那是个单选** ✓ ⇒ **不该同时亮** ✗。

**⚠️ 而【去核了代码之后，这条【站不住** ✗✓**】** ✓ ——
**而且【不是"实现漏了"，是【我读漏了** ✗**】** ✓：

```kotlin
:1122  // ── 三个视图：**各自独立开关** ✓，**各自一种选中色** ✓ ──
:1123  // 点一下选中、再点一下取消 ✓。**颜色不同不是为了好看**：
:1124  // **两三个同时开着时，光看「哪个亮着」分不清谁是谁** ✓。
...
:1155  // 「转录」= 结构化会话（ACP）✓。它和「终端」是两条路 ✓，
:1156  // 但**不是互斥选项** ✓ —— **和另外三个视图一样各开各的** ✓。
```

**⇒ 【四个视图是【故意各开各的** ✓**】** ✓ ——
**而**颜色就是给这件事准备的** ✓**（**`ACCENT_TERMINAL` / `ACCENT_SCREEN` / `ACCENT_SHOT` ✓**）——
**⚠️ 回头看那张图** ✓：**「终端」是【红底** ✓**】、「屏幕」是【蓝底** ✓**】** ✓ ——
**【两回事** ✓，**而我当时只看了"都亮着"、"没看颜色"** ✗✓】** ✓。

**⚠️ 而我把"单选"那句【挪错了地方** ✗✓**】** ✓：
**那句注释（`ConsolePage.kt:1244`）说的是【画质那三个 chip** ✓**】** ✓
（**它确实是单选** ✓ —— **"恒有且只有一档生效"** ✓），
**而「视图」这一组【从来就是多选** ✓**】** ✓。

**⇒ 所以那条的正确状态是** ✓：**【不是 bug** ✓**】** ✓ ——
**「视图」多选、【画质】单选，两者规则不同、各自合理** ✓。

**⚠️ 这一条的教训** ✓：**我【拿 A 处的规则去套 B 处** ✗✓**】** ✓ ——
**而两处的规则本来就不同** ✓。**⇒ 看图得出假设之后，【去核它所在的那段代码** ✓**】** ✓，
**别拿隔壁那段的注释当依据** ✗。

## ⚠️ **「切画质看杠杆变不变」这条：**点到了 ✓**，但【锁屏状态下验不了** ✗✓**】**（2026-10-01 ✓）

### 做了什么 ✓

**给那条走查【末尾补了两下** ✓**】** ✓：
**`省流` → 重新开面板 → `流畅`** ✓ —— **坐标是从 `11-` 那张图上量的** ✓
（**`原画 0.169 / 省流 0.306 / 流畅 0.443`，y 都是 `0.531`** ✓）。

**判据【不在测试里** ✓**】** ✓：**服务端日志那行 `/screen … @Nfps`** ✓ ——
**`8` = 原画** ✓、**`1` = 省流** ✓、**`10` = 流畅** ✓（**见 `ScreenQualityLevel.levers()`** ✓）。

### 跑出来什么 ✓

**测试跑到了那两步** ✓（**`12-切到省流之后` 与 `13-切到流畅之后` 两张都拍到了** ✓）——
**而服务端日志里【只有一条 `@8fps`** ✗**】** ✓，**`@1fps` / `@10fps` 【一条都没有** ✗**】**。

### ⚠️ 而原因【不是点歪** ✗✓**】** ✓ —— **是"没有帧"** ✓

**先量了那一跑里 `11-` 那张** ✓：**「画质」那一行在 `y≈1022/1904 ≈ 0.537`** ✓ ——
**我点的 `0.531` 落在 `y≈1011`** ✓，**而那个 chip 从 ~995 到 ~1049** ✓ ⇒ **它在 chip 里** ✓。

**⇒ 那为什么没生效** ✗？**因为【屏幕是锁着的** ✗**】** ✓：
```
采集流卡住了 5 次 → 重建采集器
ScreenCaptureKit 采集失败：等画面超时（5 秒内一帧都没来）
```
**⇒ 【一条帧都没来** ✗**】** ✓ —— **而那行 `@Nfps` 是【帧统计** ✓**】** ✓：
**它统计的是"20 帧 / 2.8 秒"** ✓
⇒ **没有帧 ⇒ 【压根不打这一行** ✗✓**】** ✓。
**那唯一一条 `@8fps` 是【刚接上时** ✓**打的** ✓（**那会儿还没进入"采不到"** ✓）。

### ⇒ 所以这条的准确状态 ✓

**「切画的动作【做了 ✓，判据【也定死了 ✓，
但【锁屏状态下这条【验不了 ✗✓】—— 因为没有帧、就没有帧统计。」**

**⚠️ 而这不是"再试一次坐标"能解决的** ✗ —— **要验它，得【屏幕是解锁的** ✓**】** ✓
（**真机上跑一次就行** ✓，**而这台机器做不到** ✗）。

**⚠️ 顺带：那两下点击【也没有白费** ✓**】** ✓ ——
**`12-` / `13-` 两张图【把"切了之后面板长什么样"留下来了** ✓】，
**而且它们【又一次印证了"点任意 chip 都会收面板"** ✓**】** ✓（**`13-` 那张上面板是收着的** ✓）。

## 📐 **桌面窗口的布局又改了一次** ✓（2026-10-01 晚 ✓）—— **分页 ＋ 权限上移 ✓**

### 用户原话 ✓

> **「server服务端的布局，应该在连接状态下面就用页来分开一个，如"连接信息|终端会话|运行日志"，
>   底部的权限应该自动到顶部与运行状态放一块，因为权限直接影响运行状态」**

### 改成了什么 ✓

**① 三段 → 页签** ✓（`JTabbedPane` ✓）。**为什么要改** ✗：
**那三段的使用时机【完全不同 ✓**】—— **连接信息：开机看一眼 ✓；终端会话：管理时看 ✓；
运行日志：出问题时看 ✓、【而且它会长 ✗】**。
⇒ **原来竖着码 ⇒ 日志一长就把另外两段顶到屏幕外 ✗** ——【想看连接码得先滚过一堆日志 ✗✓】。

**② 权限区从 `south` 挪到 `top`** ✓。**用户说得对** ✓：
**「服务运行中」和「录屏／辅助功能有没有给」【本来就是一件事的两面 ✓】** ——
**权限没给 ⇒ 服务虽然跑着、屏幕和输入却是废的 ✗**
⇒ **放在"底部最后一行"等于把「为什么不能控制」和「服务在不在跑」隔了整整一屏 ✗**。

**⚠️ 而 `hint`（关闭说明）【留在底部 ✓】** —— 它**不是"影响运行状态"的东西 ✗**，
**是"关窗口时会发生什么"✓** ⇒ **留在最后一行【离那个动作最近 ✓】** ✓。

### ⚠️ 而第一版【有三处不对 ✗，是【看图看出来的 ✓】**（用户："自己截图看看，对不对" ✓）

| # | 毛病 | 根因 |
|---|---|---|
| **①** | **状态行和权限之间【一大块死白 ✗】** | **`GridLayout(4,1)` 的首选高 = 【4 × 最高那行 ✗】**（**不是各行之和 ✗**）—— 三行时看不出来 ✓，**加到四行就露馅 ✗** |
| **②** | **「连接信息」【写了两遍 ✗】** | **`cardPanel` 上那个 `TitledBorder` ✗** —— **页签已经说了 ✓** |
| **③** | **版本行【跑到右边 ✗】** | **`BoxLayout` 按各行【自己的对齐】摆 ✓，而 `JPanel` 默认【居中 ✗】** |

**⚠️ 而 ① 那个毛病【本文件自己已经写过一次 ✗✓】** ✓ ——
**`mid` 那段注释：「不能用 `BorderLayout` ✗，`CENTER` 会把最后那个拉满 ✗」** ✓
⇒ **【同一类毛病 ✓（一个"均分/拉满"的布局管理器 ✗），同一个解法 ✓（竖着码、每行自撑 ✓）】。**

### 实测 ✓（**三条判据全过 ✓，而且是量出来的 ✓**）

```
竖直可见滚动条：恰好 1 个 ✓   ← 【分页没有多出第二个 ✓】
视口 693x536 ／ view 693x594 ／ 能滚到=58 ✓
窗口 708x568 @410,287 ✓ 装得下 ✓
⇒ 窗口 708x667 → 708x568（死白挤掉 99 点 ✓）；能滚到 116 → 58 ✓
```

**⚠️ 而"三段变页签"之后，这条判据【本该重新看一遍 ✓】** ✓ ——
**因为它数的是"可见的竖直滚动条有几个"✓，而日志那一页内部【本来就有滚动区 ✗】** ✓
⇒ **实测【仍然只有一个 ✓】**（**日志那页的滚动区在 `vif` 里 ✓，没页签时它不参与布局 ✓**）。

**证据图** ✓：`docs/evidence/2026-10-01-桌面窗口分页与权限上移.png` ✓。


### 🔄 **同一天晚些：用户又点了三处** ✓（2026-10-01 ✓）—— **而这次把"操作"也验了 ✓**

**用户原话** ✓：
> **「服务端布局不好看，特别是页面切换标题。你看应该放中间还是左侧，还是右侧，以及样式。
>   另外连接信息内部页面扫码等，左侧有空白，没有居中。检查。实际去操作看看，体验这些做好。
>   还有权限，没有根据操作系统变，比如 windows 好像没有辅助功能什么的，它的权限是什么型应该对应」**

| # | 改了什么 ✓ | 判据 ✓ | 结果 ✓ |
|---|---|---|---|
| **①** | **页签：居中 → 三个等宽铺满** ✓ | 看图 ✓ | **三个一行、不再换行 ✓** |
| **②** | **二维码 ／ 内层页签：居中** ✓ | 看图 ✓ ＋ 量 ✓ | **左空从 197 点变成对称 ✓** |
| **③** | **权限按操作系统渲染** ✓ | **4 条往返单测 ✓** | **`input.txt` 里有 `platform` ✓** |
| **★** | **顺带修掉一个藏了很久的漏读** ✗✓ | 同上 ✓ | 见下 ✓ |

#### ★ **那个漏读（**这是今天最值钱的一条** ✓**）

**`InputStateFile.render` 【一直在写】`screen` ／ `screen-settings`** ✓，
**而 `parse` 【一个都没读** ✗✓**】** ✓ ⇒ **界面拿到的永远是 `screenOk = true`** ✗
⇒ **「录屏」那一行【永远是 ✅，哪怕用户明明没授权** ✗**】** ✓。

**⚠️ 而【用户早就报过这件事** ✓**】** ✓：
> **「录屏与系统录音、辅助功能都没授权，但是 Server服务端显示录屏授权了」**

**当时疑心是 `CGPreflightScreenCaptureAccess()` 查询不准** ✗ ——
**而这半边的病灶【压根是"写出去没读回来"** ✗✓**】** ✓。

**⚠️ 为什么老单测没逮到** ✗：**它【只测了 `parse` 这一侧** ✓**】** ✓ ——
**手写一段文本喂进去 ✓，而那正好是 `parse` 认得的格式** ✗
⇒ **【"写"和"读"谁都没跟对方对过账 ✗✓】** ✓。
**⇒ 新单测故意从 `render` 出发（往返 ✓）** ✓。

#### 🔄 **「实际去操作」这条【先前没做到，现在做到了** ✓**】** ✓

**我先前验的是【截图** ✗**】** ✓ —— **它只能证明「长得对」** ✓，
**证明不了「点下去会不会真的切」** ✗✓。
**⚠️ 而"点不动"恰恰是页签【最容易坏的地方 ✗**（**监听器没接上 ✓／重建时丢了选中页 ✓／
两套页签索引串了 ✓**）—— **这三种【在界面上看起来都正常 ✗✓】** ✓。

**⇒ 现在 `LayoutDump` 会【真的切一遍** ✓**】**：
```
外层：[0]连接信息 | [1]终端会话 | [2]运行日志
      #0✓（可见=0）  #1✓（可见=1）  #2✓（可见=2）
内层：[0]二维码 | [1]IP 地址 | [2]连接串
      #0✓（可见=0）  #1✓（可见=1）  #2✓（可见=2）
✅ 每一页都切得动、且切过去之后只有它可见
```
**⚠️ 取它** ✓：**跑 `bash scripts/check-desktop-one-scroll.sh`** ✓（**那段就在它的输出里** ✓）。

#### ⚠️ **三个根因，都是"布局管理器的一条规矩"** ✓

| 毛病 ✗ | 根因 ✓ |
|---|---|
| **页签第三个换行掉下去** ✗ | **`calculateTabWidth` 直接 `usable/n`** ✗ —— 三个加起来**正好等于可用宽** ✗，而 `JTabbedPane` 排的时候**还要算页边距和分割线** ✗ ⇒ **差几个点就放不下** ✗ |
| **内层页签怎么都不肯铺满** ✗ | **`BoxLayout` 【只有当箱子里所有子件的对齐一致时】才把子件拉到整宽** ✗✓；**只要有一个不一样** ✗ ⇒ **它对【每一个】都改用"各按各的首选宽"** ✗（**而 `cardPanel` 里有个 `JLabel` 没设对齐、默认居中** ✗）。**⚠️ 为此白试了三轮** ✗ |
| **视觉判据 vs 数字判据** ✗ | **转储里内层页签一直报 `bounds=426`（没铺满）** ✗，**而图上它是居中的** ✓ ⇒ **【数字把我带偏了两轮 ✗✓，视觉才是判据** ✓】 |

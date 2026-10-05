# `daemon/Main.kt` 拆分规划（2026-10-05 记）

> 起因：用户点出「重构效率有些低，是不是验证太频繁……应该仔细全局规划好，快速修改」。
> 这份是**先规划后动手**的产物。每一条数字都是量出来的，不是估的。

## 一、现状（判据：`python3 scripts/survey-kotlin.py daemon/.../Main.kt`）

```
Main.kt  4804 行
  L1–315      imports ＋ 顶层常量/对象（31 个是【文件私有】）
  L316–3549   ★ class DaemonServer —— 3234 行
  L3551–3557  defaultHome()
  L3559–4143  fun main —— 585 行
  L4145–4804  顶层辅助函数（printConnectCard 119 ／ inputStateSnapshot 118 ／ watchStdinForRefresh 78 …）
```

## 二、★ 决定性事实：60% 的代码**结构上搬不动**

```
DaemonServer 3234 行里：
  ★ 33 个【成员扩展函数】 = 1927 行（60%）    ← 两个接收者
    61 个普通成员         =  373 行
    其余（构造参数／字段／注释）≈  934 行
```

那 33 个的形状是 `private suspend fun DefaultWebSocketServerSession.handleScreen()` ——
**`this` 有两个**：`DaemonServer`（读字段）＋ `DefaultWebSocketServerSession`（收发帧）。

**把这种函数搬到类外，必须把它第二个接收者变成参数** ⇒ 函数体里每一处用到那个接收者的地方
都要加前缀 ⇒ **那是重写，不是搬家**。它正是这个类扛着 3234 行的结构性原因。

⇒ **所以"把 10 个概念簇分到 10 个文件"这个方案不成立。** 别照它做。

## 三、可以做的（全部是纯机械搬家）

### Step A —— `class DaemonServer` 整体搬进 `server/DaemonServer.kt`（同包，不换包名）

⚠️ 前置检查做过：类体用到 **18 个**文件私有的顶层声明。但按性质分：

| 性质 | 个数 | 处理 |
|---|---|---|
| 屏幕／连接调参常量（`CAPTURE_TIMEOUT_MS` `MAX_CLIENTS` `SCREEN_CAPTURE_TIMEOUT_MS` `captureExecutor` `captureInFlight` …） | **15** | **跟类一起搬** ⇒ 在新文件里仍是 `private` ✓ |
| 类**和** `main()` 都要用（`printConnectCard` `printPairing` `section`） | **3** | 放开成 `internal` |
| 其余 13 个（`macScreenProbe*` `inputStateSnapshot` `secondInstanceMessage` `printHowTo` `rotatePinOnExpiry` `watchStdinForRefresh` …） | 13 | 类**不用**，留在 `Main.kt` |

⇒ **Step A 的真实代价是放开 3 个可见性，不是 18 个。**（这个数是查出来的。）

预期：`Main.kt` 4804 → **约 1570**；新增 `server/DaemonServer.kt` 约 3234。

### Step B —— 顶层辅助函数搬出去（L4145–4804，约 660 行）

按主题分：打印类（`printConnectCard` `printPairing` `printHowTo` `section`）／
启动辅助（`rotatePinOnExpiry` `watchStdinForRefresh`）／屏幕探测（`macScreenProbe*`）／
状态快照（`inputStateSnapshot` `secondInstanceMessage`）。

预期：`Main.kt` → 约 **910**。

### Step C —— 顶层常量区（L1–315）归位

屏幕那一族常量跟着 Step A 已经走了；剩下的按主题归到 B 步建的文件里。
预期：`Main.kt` → 约 **700**（只剩 imports ＋ `main()` ＋ `defaultHome()`）。

## 四、★ 到不了的地方（诚实说清）

**`server/DaemonServer.kt` 会停在 3234 行，进不了 500。**

按 `docs/code-taste.md` §10.15，那是**「类太大」**，不是「文件太大」。
而**它不能靠搬家解决** —— 见上面第二节。

两条路，选一条：

1. **接受它**，并把这个事实写进注释（"这个类的体积是结构性的，不是没整理"）；
2. **做一次真设计变更**：把那 33 个方法的第二个接收者收进一个会话对象
   （例如 `class Conn(val ws: DefaultWebSocketServerSession, val srv: DaemonServer)`），
   方法变成 `Conn.handleScreen()` —— 一个接收者，于是可以按簇分文件。

第 2 条不是搬家，风险大得多：它动的是 1927 行代码的**每一处接收者引用**。
要做得先有一条**能证明行为的判据**（现在只有编译；`daemon` 那套 E2E 测试很慢且偶发）。

## 五、工具（已经进仓库，别再造一遍）

```
python3 scripts/survey-kotlin.py <文件> [--min-lines N]    # 量每个声明的区间/注释占比/两个方向的引用
python3 scripts/move-block.py --src … --dst … --name …     # 搬一个声明并适配缩进/接收者
```

`survey-kotlin.py` 修过三个坑，每个都是实测栽的（详见脚本头部注释）：
字符串插值、多行声明体的起点、字符字面量。

---

## 六、★★★ 三次实测换来的那条规矩：区间边界不许"算"，只许"验"（2026-10-05 记）

Step A、Step C 各坏过一次（Step A 坏过一次，Step C 坏过一次）。三次的根因是同一个：
**我算出一个边界，而没有验证它。**

### 两种坏法

**坏法一：把一个"区间"当成"两次声明之间的所有东西"。**

Step C 里 `Tuning.kt` 我取的是「imports 之后第一个声明 → `main()` 的 KDoc 前一行」。
而 `defaultHome()` 正好坐在 `main()` 前面 ⇒ 它被卷进了「调参常量」那个文件。
**名字立刻变成谎话**（`Tuning.kt` 里装着一个配置目录函数）。

**坏法二：一个声明的区间算短了，切在构造中间。**

同一次 `SessionState.kt`：`AcpTranscriptEntry` 的区间我算成到 L1052 结束，
而它的体一直到 L1058 ⇒ `Main.kt` 里留下悬空的
`kind = kind, text = text, …, )` ⇒ 8 个 `Expecting a top level declaration`。

### 规矩

> **每一个要搬的区间，必须【恰好】是一个或多个完整声明 —— 从某个声明的第一行起，
> 到【同一个】声明的最后一行止。中间不许夹任何别的东西。**

⇒ 所以搬家前**必须**先跑这一条断言（它不需要动脑，只需要跑）：

```
对每个区间 [a,b]：
  ① L[a] 必须匹配「(internal|private|override|…) (fun|val|var|class|object|const val) <名字>」
     —— 它是【一个声明的开头】，不是一段注释、不是一个函数体的中段
  ② L[b] 必须让【括号深度回到 0】（用涂白过的文本数）
  ③ [a,b] 里【不许出现第二个同级的声明开头】
     —— 出现就说明这个区间其实是两个声明，得拆开
  ④ 区间【外】不许有它声明的东西被它引用却没跟着走
```

①②③ 都是纯结构的，能自动查。**别用"从这儿到那儿"去描述一个区间** —— 那是排版，不是结构。

### 另一条（Step A 里学到的）

**「切几个区间」比「省几次改动」重要。**
Step A 的原规划为了省 16 次 `private`→`internal`，要切 17 个区间；改成一个连续区间
＋ 18 次放开之后，一次过。**区间数量是出错面的直接度量。**

### 还有一条（工具里的）

选 import 时**宁可多带不可漏**：多带只是警告，漏了是编译错。
Step A 里我用「前面不能是 `.`」的排除去选 import ⇒ `?.cancelAndJoin()` 这种
带接收者的扩展函数调用**全被漏掉**（29 个错）。最后照搬全部 168 条。

---

## 七、★ 换判据之后重量的队列（2026-10-05）

`docs/coding-standards.md` 立起来之后，判据从「文件 500」换成「**最长方法 ≤ 60** 优先、
文件 ≤ 1500 次之」⇒ **待办清单短了很多，而且准了很多**。

### 文件 > 1500 的：只有 3 个

```
3420  daemon/.../DaemonServer.kt      ← 结构性，见本文第二节
1989  app/shared/.../page/ConsolePage.kt
1749  daemon/.../desktop/AdminWindow.kt
```

### 方法 > 60 的：43 个。按大小排的前 8

| 行数 | 位置 | 名字 | 备注 |
|---|---|---|---|
| **1487** | `desktop/AdminWindow.kt:163` | `build` | ★ **是线的 25 倍，全仓第一** |
| 585 | `daemon/Main.kt:325` | `main` | CLI 分发器 |
| 406 | `daemon/DaemonServer.kt:1457` | `handleScreen` | `/screen` 像素通道 |
| 369 | `page/MirrorSection.kt:126` | `mirror` | Kuikly UI |
| 334 | `daemon/.../FakeAcpAgent.kt:110` | `run` | **测试里的假 agent** |
| 330 | `desktop/AdminWindow.kt:573` | `renderCard` | 同一个文件的第二个 |
| 327 | `page/ControlsSection.kt:130` | `ViewContainer` | Kuikly UI |
| 252 | `daemon/DaemonServer.kt:927` | `authenticate` | |

### 因此下一批的优先顺序

1. **`AdminWindow.kt`** —— 它**同时**在两张榜上（文件 1749 > 1500，
   且它一个方法 1487 行 + 另一个 330 行 = 文件的全部问题都在两个方法里）。
   **一个文件两处占榜首 ⇒ 它是最该动的那个。**
2. `Main.main()` 585 —— CLI 分发器，可以照 `StopCli` 那个模式继续抽子命令。
3. `DaemonServer.handleScreen()` 406 —— 但见本文第二节：它在成员扩展函数里，
   搬家要动第二接收者，不是纯搬运。
4. Kuikly 那几个 `ViewContainer` / `mirror` —— 注意 `coding-standards.md` §4 的豁免：
   **声明式 UI 树天生要嵌套**，所以这几处先看「是不是一个函数搭了很多块互不相关的区域」，
   而不是看行数。

### ★ 怎么重新量（别抄上面的数字，跑命令）

```bash
bash scripts/report-file-sizes.sh 1500          # 文件榜
python3 scripts/survey-kotlin.py <文件>          # 单个文件的方法榜
```

---

## 八、★ 第一名 `AdminWindow.build()`（1487 行）怎么拆（2026-10-05 侦察完）

它是全仓第一（线的 25 倍），而且**同一个文件在两榜上**：文件 1749 > 1500，
而它的全部问题就在两个方法里。下面是侦察结果 —— **下一轮可以直接照着做**。

### 8.1 它的形状：一半是嵌套的局部函数

```
build()  L163–L1649 = 1487 行，53 个局部声明
  其中【嵌套的局部函数】（缩进 8，靠闭包共享 build 的局部变量）：
    renderCard            330 行   L573
    refresh                88 行   L1261
    renderCaps             80 行   L1086
    checkPendingApproval   72 行   L1188
    capsRow                53 行   L1028
    calculateTabWidth      29 行   L401（在 tabs 的 apply 里）
    pullCodeState          29 行   L925
    pushCode               24 行   L956
    codeRow                21 行   L589（在 renderCard 里）
    applyCodeState         18 行   L905
  合计约 744 行 —— 正好一半
```

**⇒ 所以 `build()` 的问题不是"一个 1487 行的方法"，是"一个方法里装着十几个局部函数"。**

### 8.2 为什么它们搬不动（和 `DaemonServer` 不同的一种）

它们是**局部函数**，捕获了 `build()` 的局部变量（53 个）。搬到类外面 ⇒
要么全部当参数传（参数表爆掉），要么**先把那些变量提升成字段**。

### 8.3 ★ 而这里有一条 `DaemonServer` 没有的路：它是单例

侦察确认（三条都是查出来的，不是估的）：

| 前提 | 证据 |
|---|---|
| `AdminWindow` 是 **`object`** | L41 `object AdminWindow {` |
| **有单实例守卫** | L47 `WINDOW_LOCK = "admin-window.pid"`；L91 `raiseExistingIfAny(home)` 管着 |
| `build()` **只有一个调用点** | 全文件 grep：只有 L138 一处 |

⇒ **把 `build()` 的 53 个局部变量提升成 `object` 的字段，是语义等价的**
（窗口一辈子只有一个，字段的生命期和原来那些局部变量一样长）。

> ⚠️ 对照：`DaemonServer` 那条路走不通，是因为 `DaemonWindow.show()` 在 `Main.kt` 里
> 有**两个**调用点 ⇒ 提升成单例字段有可能让两个窗口共享状态。**这两个类看着像，前提不同。**

### 8.4 执行顺序（一步一提交，每步编译）

```
Step 1  把 build() 的 53 个局部 val/var 提升成 object 的 private 字段
        （val → private lateinit var / 或可空型；初值留在原地变成赋值）
        ★ 这一步不改任何逻辑，只改【这些东西住在哪】。判据：编译 0 错。
Step 2  8 个嵌套局部函数变成 object 的 private 成员函数
        （它们不再需要捕获 —— 字段已经在作用域里了）。判据：编译 0 错。
Step 3  按概念把成员搬到别的文件：
          CardRender.kt   ← renderCard + codeRow（351 行）
          CapsRender.kt   ← renderCaps + capsRow（133 行）
          CodeState.kt    ← applyCodeState + pullCodeState + pushCode + checkPendingApproval（143 行）
          RefreshLoop.kt  ← refresh（88 行）
        ★ 每搬一块都先过 scripts/check-move-ranges.py 的四条断言。
Step 4  剩下的 build() 应该只剩"搭界面"那部分（约 740 行），再按 UI 区块分。
```

### 8.5 Step 1 的量：谁必须提升，谁可以不动（★ 已量，2026-10-05）

**先量再动** —— 量完发现要动的比想象中少：

```
build() 的局部声明        42 个（注意：不是 53 —— 那个数把 11 个嵌套 fun 也数进去了）
嵌套的局部函数            11 个，合计 725 行（= build() 的一半）
★ 必须提升成字段的        28 个
★ 可以留在 build() 里的   14 个：closeFile codePanel devicePanel dirBtn logPanel
                                mid natural pageScroll root sessionPanelRef
                                statePanel stateRow top usable
```

**每个嵌套函数捕获了几个**（这个分布决定了搬家好不好搬）：

| 函数 | 行数 | 捕获 |
|---|---|---|
| `renderCard` | 330 | 12 |
| `refresh` | 88 | 10 |
| `applyCodeState` | 18 | 8 |
| `pushCode` | 24 | 4 |
| `pullCodeState` | 29 | 3 |
| `checkPendingApproval` | 72 | 2 |
| `capsRow` | 53 | 2 |
| `renderCaps` | 80 | 1 |
| `openSettings` | 8 | 1 |
| ★ `dangerButton` | 12 | **0** |
| ★ `copyToClipboard` | 11 | **0** |

⇒ ★ **最后两个捕获 0 个 ⇒ 可以【立刻】搬走，不用等 Step 1。**
   先搬它们，是为了**把 Step 3 那条流水线先跑通一遍**（小、风险低、能证明工具链可用）。

⇒ 而 `renderCard` 捕获 12 个 ⇒ 它必须等 Step 1 做完才能动。**捕获数就是"这个函数有多难搬"的度量。**

**⚠️ 一条踩过的坑（记下来免得重踩）**：
`survey-kotlin.py` 的「逃出的局部」那一列给的是**「逃到 `build()` 之外」**的
（当时是 `closeFile, frame, options, rec` 四个），**不是「逃到嵌套函数里」的**。
**这两个数不是一回事** —— 拿前者去做 Step 1 的决定会漏掉 24 个。

---

## 九、★ `AdminWindow` 的结果，以及「机械搬家」这条路在哪里用完（2026-10-05）

### 9.1 账

| 步 | 做了什么 | 文件 | `build()` |
|---|---|---|---|
| 起点 | — | 1750 | 1487 |
| | 搬 `copyToClipboard` + `dangerButton`（零捕获） | 1716 | 1487 |
| | 搬 `openSettings`（1 参数） | 1706 | 1477 |
| | 搬 `checkPendingApproval`（2 参数 + 1 字段） | 1628 | 1399 |
| | 27 个捕获提升成字段（Step 1） | 1657 | 1345 |
| | 7 个局部函数 → 成员 | 1675 | **707** |
| | 7 个成员 → 4 个文件（扩展函数） | **1037** | 707 |
| | 搬 `tabs`（零捕获） | **977** | **646** |

```
文件：1750 → 977   ✓ 进线内（线 1500）
方法：1487 → 646   ✗ 仍是线的 11 倍（线 60）
代价：28 个字段 + 2 个成员函数放开成 internal（记账了）
新增：AdminWidgets.kt / CardRender.kt / CapsRender.kt / CodeState.kt / RefreshLoop.kt
```

### 9.2 ★ 为什么停在这里：剩下的不是「块」，是「一串语句」

到这一步，`build()` 里已经**没有一个嵌套的局部函数**（工具原话：「这个函数是可以整体搬的」），
剩下 16 个局部声明。而它们**大半不是可搬的块**：

```
val stateRow = JPanel(BorderLayout(8, 0))     ← 没有"体"
… 后面跟着一长串独立语句在配置它（add/属性/监听器）
```

⇒ **`val X = Foo().apply { … }` 那种"有体的块"已经全搬完了**（`tabs`、`statePanel` 那类）。
剩下的是**线性语句序列** —— 要再切，就得回答「哪几条语句属于同一个区域」，
那是**读懂 UI 结构之后的设计判断**，不是"按行号切一段搬走"。

### 9.3 所以再往下走需要什么（诚实说）

按仓库硬规矩「**重构只搬家，绝不顺手改逻辑**」，把线性语句重组成具名区域**不是搬家** ✗。
它得配另一种判据：**真把那个窗口跑起来看**（Swing 的窗口要起一个 daemon 才看得到；
生产那个正在跑，不敢动 ⇒ 现在只有"编译过"这一条判据，而那不够）。

⇒ 两条路，都要先解决判据：

1. **接受 646 行**，并在代码里注明「这个数里有 417 行是注释，真代码约 227；
   再往下切是 UI 区域重组，不是搬家」；
2. **先造出那个判据**：起一个**独立 home 的测试 daemon**（不碰生产那个），
   把管理窗口的几何/布局 dump 出来（仓库已有 `LayoutDump` 和 `AIRCONTROL_DIAG_LAYOUT`）。
   有了它，"重组没改变界面"才有得证。

★ 我倾向第 2 条先说清楚代价再动 —— 因为**没有判据的重组，等于把"编译过"当成了正确**，
而这一程已经反复证明那条不够（`ConsolePage` 那次整块重写吞掉 `ref`/`event` 就是"编译过"骗人的例子）。

### 9.4 但 `AdminWindow` 这一程的收益是实的

- **文件进线内**（1750 → 977，线 1500）
- **最长方法砍掉 57%**（1487 → 646）
- **5 个新文件**各自有单一主题（卡片渲染／权限区／连接码状态机／刷新循环／控件）
- 而且**每一步都有判据**：编译 0 错 + `check-all.sh` 全绿 + （搬函数时）逐字核对

---

## 十、判据齐了之后：UI 区域重组要先做「第二批提升」（2026-10-05）

### 10.1 判据已经就绪（`scripts/` 里两个脚本）

```
bash scripts/dump-admin-window.sh /tmp/before      # 重构前：窗口图 + 整页图 + 每个组件的 bounds
…重构…
bash scripts/dump-admin-window.sh /tmp/after
python3 scripts/compare-admin-dumps.py /tmp/before /tmp/after
```

两半分级（标定过）：
- **bounds 零容差** —— 实测同一份代码连跑两次，189 行**逐字节一致**
- **PNG 比差异率，门限 2%** —— 实测基线噪声 **0.871%**（字体抗锯齿抖动，不是布局变化）
- 反向自测过：造一处 +1 像素的改动 ⇒ 判「变了」并**指出那一行**；原样 ⇒ 判「没变」

### 10.2 而下一刀之前，要先补一件事

`build()` 里现在还剩 14 个**纯局部**：`closeFile codePanel devicePanel dirBtn logPanel mid
natural pageScroll root sessionPanelRef statePanel stateRow top usable`。

而"抽一个 UI 区域"要用的正是它们。例：**"把顶部那一排装好"**这一段（L378–L386）：

```kotlin
listOf(stateRow, stateDetail, codePanel).forEach {
    it.alignmentX = java.awt.Component.LEFT_ALIGNMENT
}
top.add(stateRow)
top.add(stateDetail)
top.add(codePanel)
root.add(top, BorderLayout.NORTH)
```

它要 `stateRow` / `codePanel` / `top` / `root` —— **四个里两个还是局部** ⇒ 抽不了。

⇒ **所以顺序是：先做「第二批提升」（把这 14 个里被目标区域用到的提升成字段），再抽区域。**
提升本身零风险（`AdminWindow` 是单例，前面已经证过），而且它一次做完，
后面每一刀都不用再想这件事。

### 10.3 一个被纠正的错误认知（值得记）

我一直以为「`top` 那块有 54 行」。量出来是 **3 行**：

```kotlin
val top = JPanel().apply {          // ← 就这三行
    layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
}
// 后面 50 行是【注释 ＋ 一串独立语句】在配置它
```

**工具是对的，我的记忆是错的。** 而这正好说明为什么"按块搬"这条路到头了 ——
`val X = Foo().apply { … }` 那种**有体的块**已经全搬完，剩下的是**线性语句序列**，
识别"哪几条属于同一个区域"是设计判断，而**判据现在已经有了**（10.1）。

---

## 十一、★ `DaemonServer` 的判据【已经存在】—— 我一直在说"要造"，那是错的（2026-10-05）

### 11.1 现成的：`:daemon:test`

daemon 模块有 **129 个测试类**，而且 E2E 覆盖**正好对着 `DaemonServer` 那些方法**：

| 测试 | 对着哪个方法 |
|---|---|
| `DaemonE2ETest` | 真 daemon ＋ 真 WS 交互（握手、重连、配对） |
| `ScreenChannelE2ETest` | ★ `handleScreen`（406 行那个） |
| `FileListE2ETest` / `FileReadE2ETest` / `FileUploadE2ETest` | 文件那几个 handler |
| `ConnectedDevicesE2ETest` | 会话/设备清单 |
| `AcpWiringE2ETest` / `CodexWiringE2ETest` | 结构化会话那两条 |
| `LocalCodeTest` / `PermApprovalTest` / `PairingGateTest` … | 本地控制、审批、配对闸 |

⇒ **不用造判据。** 我前面几轮反复说"需要造行为判据才能动 `DaemonServer`"—— **那是错的**，
现成的就在那儿，我没去查。

### 11.2 实测基线（`./gradlew :daemon:test`）



```
耗时：6 分 28 秒
结果：EXIT=1，BUILD FAILED
用例：753 条（129 个测试类）；失败 1 / 错误 0
失败集合：【只有一条】
    DaemonE2ETest > reconnects automatically after the daemon process is killed()
        java.lang.IllegalStateException at E2EHelpers.kt:75
```

而 `E2EHelpers.kt:75` 是那句「daemon 在 N 秒内没有开始监听端口」，**它自己的注释里就写着**：
> 「原来只有'等到超时'一条路 …… **实测全量跑偶发就是这一条**」

⇒ **所以它不是"必须全绿"的闸**，正确用法是：

> **判据 = 「失败集合不变」** ✗✓
> 即：改动前跑一次记下失败集合，改动后跑一次，**不许出现新的失败**。
> （那一条已知的偶发**不算**回归；但**它变多了**就说明有问题。）

### 11.3 对 `DaemonServer` 那 33 个方法意味着什么

| 问题 | 答案 |
|---|---|
| 有行为判据吗 | **有**，`:daemon:test`（6.5 分钟） |
| 覆盖够吗 | 对着那 33 个方法**逐个有 E2E 或单测**（见表） |
| 那还缺什么 | 只缺**你的决定**：要不要做那次真设计变更（把第二接收者收进会话对象） |

⇒ 之前我把这件事说成"没判据所以不能动"，**那个理由是假的**。
真实的理由只有一个：**那次改动等于重写 1927 行**，风险与"搬家"不是一个量级。

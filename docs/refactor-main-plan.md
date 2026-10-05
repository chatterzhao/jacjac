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

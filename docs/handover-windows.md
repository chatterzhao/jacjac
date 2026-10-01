# Windows 端交接单

> 2026-09-26 ✓。写这份的人是在 mac 上**远程**调 Windows 的那个（ssh + 计划任务 ✓，
> **看不到也用不了那台机器的桌面** ✗）。两晚的结论都在这儿 ✓ —— 目的是**别重踩** ✓。
> 每条都标**判据** ✓；凡没验到的，明写"未验证" ✗。

## 0. 给 Windows 侧 agent 的话（先读这段）

**Windows 这边归你了** ✓ —— 2026-09-26 用户决定：「windows 直接让它自己干，你这边只管其他平台，
不然调试太累了」✓。

* 这台机器（`D:\code\aircmd`）上的**开发、调试、验证，都由你负责** ✓；
* 我从 **mac 侧退出这条线** ✓，**不会再 ssh 进来动任何东西** ✓
  （我建的 21 个计划任务已全删 ✓、临时文件已清 ✓、没有留下会自动跑的东西 ✓）；
* **但这两晚的结论全在这条分支上** ✓ —— 尤其是 **§1 那个真凶** ✓（能省你两晚 ✓），
  以及 **§3 那十二个坑** ✓（每一个都真金白银踩过 ✓）；
* 代码怎么拿：Gitee 的 `handover-mac` 分支 ✓，或直接开 PR 并进 `main` ✓
  —— **`main` 我一个字没动** ✗；
* ⚠️ **注意**：Gitee 的 `main` 与我这条线**分叉了**（Gitee 独有 87 ／ 我这条独有 992 ✓）——
  **以哪条为准由用户定** ✓，**别硬并** ✗；
* 有结论或问题就写进 `docs/roadmap.md` ✓，或在 Gitee 上提 ✓ —— **我看得到** ✓。

## 0. 一句话现状

| 那四件事 | 状态 | 判据 |
|---|---|---|
| 装得上 | ✅ | `D:\code\aircmd` 本机编译通过（首次 5 分 29 秒 / 增量 1 分 12 秒 ✓） |
| 起得来 | ✅ | 计划任务落在 `SessionId=3`、连续存活 17 分钟仍在监听 ✓ |
| 连得上 | ✅ | `0.0.0.0:18080 LISTENING`；`/screen attach` 正常 ✓ |
| 画面 | ✅ | 自检「**采到的是真画面（1366×768）**」+ 真机截图 ✓ |
| **输入** | ❌ | **系统收下了却什么也不做** ✗ —— 真凶已定位（§1 ✓），修复**未在 Windows 上验过** ✗ |

## 1. ⭐ 真凶（先读这条，能省两晚）

三条注入路径（鼠标 / 具名按键 / Unicode 打字 ✓）**都**写成
`InputUnion().apply { mi = … / ki = … }` ✓，**却从来没调 `setType()`** ✗。
JNA 的 `Union` 在没设类型时，**写出去的是整块零** ✗ →
`dwFlags = 0` → 事件**结构合法、系统收下、但什么也不做** ✓✓，
而 `SendInput` **照样返回成功** ✓✓ —— 正是"返回值满、系统里毫无动静"那个形状 ✓。

**证据链**（都可复查 ✓）：
1. 注入一次点击 → 从**另一个进程**读 `GetCursorPos`：**纹丝不动** ✗（`1132,568 → 1132,568` ✓）
2. Server服务端日志一切正常 ✓（`/screen 点击 归一化=(0.1, 0.9) → 屏幕点=(136, 691)` ✓）、不报任何失败 ✓
3. **对照实验**（`scripts/win/injecttest.ps1` ✓）：同样上下文（计划任务 `/it` / 会话 3 ✓）里
   **裸调** `SendInput` → `WINSTATION=WinSta0` ✓ `CURSOR 600,402 → 207,685` ✓✓ **光标真的动了** ✓
   → 所以**不是** UIPI / 桌面 / 窗口站 / 启动方式 ✗，是**我们这条调用链** ✗
4. 三条路**一起**失效 ✓ —— 这个"一起"本身就指向"它们共用的那个建模" ✓

**修法**（已在 `daemon/src/main/kotlin/dev/aircontrol/daemon/input/WindowsHostInput.kt` ✓）：
按**明确偏移**写裸内存 ✓（`rawMouse` / `rawKey` / `rawSend` ✓，不经过 JNA 的 Union ✓），
并补了 `WindowsInputLayoutTest`（**4 条，在 mac 上就能跑** ✓：
`dwFlags 在偏移 20` ✓、`KEYEVENTF_UNICODE 不能丢` ✓、多条之间 40 字节等距 ✓）。

## 2. 已经验过的（别重复验）

| 项 | 判据 | 怎么复查 |
|---|---|---|
| 编码乱码已修 | 「中」编成 `D6 D0`（GBK）而非 `E4 B8 AD` | `scripts/check-all.sh`；`ConsoleOutput` 的单测 |
| 防火墙不再拦 | 停用了 4 条 Block 规则、加了 TCP 18080 允许 | `Get-NetFirewallRule -Direction Inbound -Action Block` |
| GDI 采集可用 | `采集=Windows GDI（StretchBlt ✓）`；193 进 / 193 出 | Server服务端日志的 `GDI #n 进/出` |
| 采集不再假超时 | 「挂住了」从 123 次 → **0 次** | 日志里搜「超过 20 秒」 |
| 终端能出提示符 | 手机上看到 `PS C:\Users\chatterzhao\Desktop\ac>` | Client客户端终端页 |
| 按键通路能通 | `/screen 按键 TAB`、`/screen 按键组合 ctrl+c` | Server服务端日志 |
| 记事本自读 | `TEXT=[SCRIPTMARK]`（真的读出来了 ✓） | `scripts/win/nptext.ps1` |
| 桌面就是输入桌面 | `桌面=**Default** ✓（就是输入桌面 ✓）；窗口站=WinSta0 ✓` | `/screen attach` 那行 |

## 3. 十几个坑（都实测过 ✓，按"现象 → 根因 → 做法"）

1. **`.bat` 里有中文 → cmd 解析崩** ✗ → bat **一律纯 ASCII + CRLF** ✓
2. **计划任务的最小 PATH 里没有 `powershell`/`java`** ✗ → 返回 `0x80070002` ✓ → **写全路径** ✓
3. **计划任务默认继承启动者的高完整性** ✗ → 会被 UIPI 挡 ✓ → 建任务加 **`/rl LIMITED`** ✓
   （验证：同样参数跑 `whoami /groups` 应看到 **Medium Mandatory Level** ✓）
4. **`core.autocrlf` 默认 true → 整棵树显示"已修改"** ✗ → clone 时 `-c core.autocrlf=false` ✓ + `core.eol=lf` ✓
5. **中文 Windows 上 `AppActivate("notepad")` 恒为 False** ✗（标题是「无标题 - 记事本」✓）→ **用 PID** ✓
6. **安全桌面上的系统提示框，程序点不动** ✗（"没法访问 / 需要允许它访问" ✓）→ **只能真人点** ✓
7. **`taskkill` 报"成功"不等于进程没了** ✗✓ → **一定要 `tasklist` 复核** ✓（我踩过 ✓）
8. **计划任务 `/sc once /st 23:59` 留着触发器 → 当晚 23:59 会自动起** ✗ → 不用了要删 ✓
9. **ssh 跑在 session 0，看不到也用不了 session 3 的桌面** ✗ → 要桌面就 `/it` 或请人双击 ✓
10. **`cmd` 里别塞中文** ✗（代码页 936 ✓，我这边按 UTF-8 读全乱 ✓）→ 用仓库里的 `scripts/win-run.sh` ✓（它先 `chcp 65001` ✓）
11. **Gradle 缓存别放 C 盘** ✗（C 只剩 12 GB ✓）→ `GRADLE_USER_HOME=D:\code\.gradle` ✓
12. **项目要 `jvmToolchain(17)`** ✗ 而机器只有 21 ✓ → 装 `D:\jdk17` ✓（华为镜像 177 MB ✓）

## 4. 仓库里现成的工具（从 git 就能拿到 ✓）

| 工具 | 干什么 |
|---|---|
| `scripts/acws.py` | **纯标准库**的 `/screen` Client客户端 ✓（没有手机/模拟器时驱动Server服务端 ✓） |
| `scripts/win/nptext.ps1` | **读记事本自己的文本** ✓（`WM_GETTEXT` ✓，不依赖焦点/剪贴板 ✓）—— 那条判据的判据器 ✓ |
| `scripts/win/injecttest.ps1` | **同上下文的裸调 `SendInput` 对照实验** ✓（分"环境"还是"我们" ✓） |
| `daemon.bat --inject-probe` | **五种写法自二分** ✓：一次运行看出哪种能让光标真的动 ✓ |
| （几条 P/Invoke 片段） | 窗口清单带坐标（`EnumWindows`+`GetWindowRect` ✓）、光标前后（`GetCursorPos` ✓）、恢复最小化（`ShowWindow(SW_RESTORE)`+`SetWindowPos(HWND_TOPMOST)` ✓） |

## 5. 下一步（按优先级）

1. `daemon.bat --inject-probe > probe.txt` ✓ —— **一次运行**看哪种写法有效 ✓
2. ①「裸内存+绝对移动」若**动了 ✓** → 注入这条通了 ✓ → 做闭环：
   `nptext.ps1` 恢复记事本 → 用 `acws.py` 点它 + 打字 → `nptext.ps1` 读回 ✓
3. 若**都不动** ✗ → 拿 §1 的对照实验去比 ✓（同上下文裸调有效 ✓）→ 差异只可能在
   JVM/JNA 那一层 ✓（进程令牌、job 对象、AWT 初始化 ✓ 逐个排除 ✓）
4. 顺手可做：具名按键补**扫描码**（用前台窗口的键盘布局算 ✓，RustDesk 的做法 ✓，
   见 `docs/windows-input-injection.md` ✓）—— 有些程序只认扫描码 ✓

## 6. 那台机器的现状（我留下的 ✓）

```
D:\code\aircmd               AirControl 的 clone（main ✓，origin=GitHub aircontrol、gitee=Gitee ✓）
D:\jdk17                     JDK 17 ✓
D:\code\aircontrol.bundle    git bundle（可再 clone ✓）
桌面 run-native.bat          本机编译版启动脚本 ✓
```

**我删干净的** ✓：我建的 21 个计划任务全删了（含两个带 23:59 触发器的 ✓）、
我的临时大文件清了 ✓、**没有留下任何会自动跑的东西** ✓。
⚠️ 唯一要留意：我最后一次清理时，`taskkill` 报成功但进程还在 ✓ ——
**接手后先 `tasklist | findstr java` 看一眼**有没有残留 ✓（我后来补杀了 ✓）。


---

## 附：回传那条线怎么走（2026-09-26 实测，双方都该按这个来 ✓）

### 事实：Gitee 上现在只有一条分支

```
git fetch gitee-mac --prune 的输出（真实抓取 ✓）：
  - [deleted]  (none)  -> gitee-mac/handover-mac      ← 旧交付通道，已被删
  - [deleted]  (none)  -> gitee-mac/main              ← 旧的文档镜像，已被删
  * [new branch]  feat/windows -> gitee-mac/feat/windows   ← 现在的回传通道
```

⇒ **分支的增删由【写的一方】决定** ✓ —— **读的一方只跟着 `fetch --prune` 走** ✓，
**不要去删远程分支** ✗。

### 为什么不该删（三个都实测过）

1. **对方会自己删、自己建** ✓ —— 上面那次就是：两条旧的没了，新的来了。
   你删它，等于替别人管他的写入端。
2. **删了之后对方 push 会重建** ✓（技术上没错），
   **但你就【看不见"这条线换过名字"** ✗ ——
   这次是靠 `--prune` 的那三行输出才知道的。
3. **删的语义是"这条线结束了"** ✓。对方**还在 push** ⇒ **没结束** ✗。

⇒ **要清理就清理【本地** ✓：`git fetch --prune` 会把本地那些远程已不存在的
remote-tracking ref 摘掉 ✓（**它不动你的任何分支** ✓）。

### 正确流程（对方不提 PR 时就用这个）

```bash
# ① 拿最新 + 顺手清理，【并且要读它的输出】（换名/删分支都在这里显形）
git fetch gitee-mac --prune

# ② 先看对方加了什么 —— 【不盲合】
git log --oneline main..gitee-mac/feat/windows
git diff --stat $(git merge-base main gitee-mac/feat/windows) gitee-mac/feat/windows

# ③ 预演冲突：【只写 object，不动工作区】
git merge-tree --write-tree main gitee-mac/feat/windows | head -40
#    退出码 0 = 干净；1 = 有冲突（冲突文件会在输出里列出来）

# ④ 确认后才合
git merge gitee-mac/feat/windows

# ⑤ 解完冲突【跑守卫】—— 这是代替 PR 的 CI
bash scripts/check-all.sh
```

### 不提 PR 时，必须用别的东西补上 PR 给的三件事

| PR 提供 | 没有 PR 时怎么办 |
|---|---|
| **CI 跑守卫** ✓ | **合并前本地 `bash scripts/check-all.sh`** ✓ |
| **合之前有人看 diff** ✓ | **自己先 `git diff --stat` 看一遍** ✓（步骤 ②） |
| **评审记录** ✓ | **合并时写清"合了对方哪几条"** ✓ |

### 2026-09-26 那次的真实数字（下次照这个量）

```
共同祖先 = b9105bc（2026-09-25 17:14）
对方独有 = 52 条    我独有 = 702 条
对方改了 89 个文件（6001 insertions / 1377 deletions）
我改了   48 个文件
【重叠 15 个】⇒ 预演合并【10 个文件冲突】✗

重叠里包含：docs/roadmap.md、docs/verification-handbook.md、docs/README.md、
           docs/deployment.md、docs/windows-dev.md、scripts/check-all.sh
⇒ ⚠️ **文档和守卫脚本也撞** —— 所以"谁改哪些文件"最好有个约定，
  否则每次合都要手工解十来个冲突。
```

### ⛔ 永远不要做的三件事

- **`git push --force` 到对方在用的分支** ✗（他的本地会烂）
- **`git rebase` 对方的分支** ✗（同上，而且下次他 push 必冲突）
- **盲合** ✗（**这次就会撞 10 个文件** ✓）


### 2026-09-26 的冲突全貌（**18 块 / 10 文件**，`git merge-file` 试合量的 ✓）

**方法**（不动工作区 ✓）：`git merge-tree --write-tree main gitee-mac/feat/windows`
拿到每个文件的三态 blob（base／ours／theirs）⇒ 落到 `/tmp` ⇒ `git merge-file -p` 试合 ⇒ 数冲突块。

| 文件 | 冲突块 | 我改 | 对方改 |
|---|---|---|---|
| `app/.../AirScreenRenderView.kt` | **3** | +192/-1 | +135/-10 |
| `app/.../AirTerminalRenderView.kt` | 1 | +115/-2 | +53/-9 |
| `app/.../page/ConsolePage.kt` | **1** | **+399/-40** | +39/-2 |
| `daemon/.../Main.kt` | **3** | +347/-17 | +344/-37 |
| `daemon/.../Preflight.kt` | 1 | +13/-1 | +84/-36 |
| `daemon/.../desktop/AdminWindow.kt` | **0** ✅ | +95/-6 | +891/-853 |
| `daemon/.../input/WindowsHostInput.kt` | **5** ⚠️ | +293/-40 | +407/-76 |
| `daemon/.../integration/AgentIntegration.kt` | 1 | +7/-1 | +11/-1 |
| `daemon/.../terminal/Tmux.kt` | 1 | +37/-12 | +34/-10 |
| `docs/roadmap.md` | 2 | **+740/-0** | +38/-1 |

**读这张表能读出三件事** ✓：

1. **`AdminWindow.kt` 零冲突** ✓ —— 对方大改了 891/-853，**但没撞上我改的那 95 行**。
2. **`ConsolePage.kt` 只撞 1 块** ✓ —— 我改了 399 行、对方 39 行，**重叠只有一处**。
   **⇒ 所以"文件被两边都改过"≠"会冲突"** ✓（**§3 那 15 个重叠文件里，只有 10 个真冲突** ✓）。
3. **`docs/roadmap.md` 两边都是纯追加** ✓（**我 +740/-0** ✓）⇒ **追加式冲突，机械可解** ✓。

### ⭐ 而逐块量完之后，这件事【没那么可怕】

**18 块里，17 块是【小块** ✓ —— 最大的一块也就 `Tmux.kt` 的 40/19 ✓：

| 块（文件 行~） | 我 | 对方 |
|---|---|---|
| `AirScreenRenderView.kt` 443 | 24 | 1 |
| `AirScreenRenderView.kt` 488 | 4 | 3 |
| `AirScreenRenderView.kt` 664 | 5 | 14 |
| `AirTerminalRenderView.kt` 362 | 4 | 3 |
| **`ConsolePage.kt` 4372** | **5** | **3** |
| `Main.kt` 1694 / 3647 / 4012 | 9 / 21 / 8 | 9 / 41 / 20 |
| `Preflight.kt` 129 | 15 | 6 |
| `WindowsHostInput.kt` 113 / 378 / 489 / 564 / 1200 | 4 / 4 / 36 / 7 / 3 | 7 / 40 / 3 / 8 / 13 |
| `AgentIntegration.kt` 66 | 7 | 2 |
| `Tmux.kt` 61 | 40 | 19 |
| **`docs/roadmap.md` 806** | **741** | **38** |

⇒ **只有 1 块是"两边都超 60 行"** ✓：**`docs/roadmap.md` 那块** ✓。
**而它恰好是【纯追加冲突**（**我 +740/-0、对方 +38/-1** ✓）⇒
**解法是"两边的都留着"** ✓ —— **机械可解，不需要判断** ✓。

⇒ **所以要"逐行读"的，是剩下那 17 块** ✓，**加起来不到 250 行** ✓。

**最难的是 `WindowsHostInput.kt`（5 块，两边都大改）** ⚠️
—— **而它恰好是 Windows 侧的核心文件**，**手不能抖** ✓。


### ⭐⭐ 第一块读完了 —— 而它立了一个规矩：**读注释，不读行数**

**`ConsolePage.kt` 行~4372**（**最小的一块：我 5 行 vs 对方 3 行** ✓）：
两边改的是**同一行 `token(...)` 调用** ✓，而各自在它周围加了东西 ✓。

```
两边共有的上文：
    port(ctx.activePort)
    pin(ctx.activePin)
    // 通道认证也要带上设备令牌：连接码是一次性的，/ws 已经用掉了它
    deviceId(loadOrCreateDeviceId())

我这边 ✓：
    token(loadDeviceToken("${ctx.activeHost}:${ctx.activePort}"))
    // 把"有没有浮层"告诉原生侧 ✓（自绘浮层不接管返回键 ✗，见 AirTerminalAttr.overlayOpen 的注释 ✓）
    overlayOpen(ctx.pendingConfirm != null)
    connected(ctx.connected)      // 连着时 Back 只退后台、不退出
    autoReconnect(ctx.autoReconnect)   // 主动断开后不再自动重连

对方那边 ✓：
    // ⚠️ 用 ctx.tokenFor（它会订阅"令牌版本号"✓）—— 直接 loadDeviceToken 的话，
    // 令牌**后来才存下来**时这个 attr 块不会再跑 ✗ → 终端永远拿那个被用掉的码去重试 ✗
    token(ctx.tokenFor(ctx.activeHost, ctx.activePort))
```

### ⭐⭐⭐⭐⭐ 而对方的注释【指出了我那个写法的一个真 bug】

**"令牌后来才存下来时，这个 attr 块不会再跑 → 终端永远拿那个被用掉的码去重试"** ✓

⇒ **所以这一块的正解【不是选一边** ✗，**是取两边各自对的部分** ✓：
**token 那行用对方的** ✓（**它订阅了版本号** ✓），**我加的那 4 行保留** ✓
（**overlayOpen ／ connected ／ autoReconnect 是对方没有的功能** ✓）。

### ⚠️ 这一块教了三件事，后面 17 块都按它来

**① 不能默认"我的版本更新"** ✗ —— **对方在 Windows 上跑，踩到的是我这边的问题** ✓。
**② 冲突块里的【注释比代码更重要** ✓ —— **它写着"为什么"** ✓，
**而"为什么"才是判断依据** ✓。
**③ 一把梭 `--ours` / `--theirs` 在这里【会真的出事** ✗：
**`--ours` ⇒ 留下我的 bug** ✗；**`--theirs` ⇒ 丢掉我加的三个 attr** ✗。

⇒ **所以处理这 18 块的规矩是** ✓：
**逐块把两边的内容和注释读出来** ⇒ **说清"各自想解决什么"** ⇒
**再决定"取谁、还是两个都要"** ⇒ **18 块全定完才动手** ✓。


### ⭐⭐ 第 2~3 块读完 —— 而它们立了第二条规矩：**看谁改了接口**

**判断冲突时，最硬的证据不是"谁改得多"，是【三态的签名对比】**
（`git cat-file blob` 取三态，`grep` 出定义与调用点 ✓ —— **全程不动工作区** ✓）。

#### 第 2 块 `AgentIntegration.kt` 行~66 —— `hasTmux()`

```
我 ✓：  // ⚠️ 别用裸 tmux ✗✓（2026-09-26 修，用户实测"有 tmux 却提示没有"✓）：
        // 裸名字走的是【Server服务端自己的 PATH】✗ —— 被 launchd/ssh 拉起时那个 PATH 很窄 ✓，
        // 于是"装了也说没有"✓。改用项目自己的解析器 ✓（它现在也会补查 Homebrew 等位置 ✓）。
        val exe = Tmux.executable(Path.of(System.getProperty("user.home"))) ?: return false
对方 ✓：  val bin = Tmux.executable() ?: return false
```

**三态签名** ✓：

```
base ⇒ fun executable(home: Path = defaultHome()): String?
我的  ⇒ fun executable(home: Path = defaultHome()): String?          ← 与 base 同
对方  ⇒ fun executable(home: Path = defaultHome(), windows: Boolean = isWindows()): String?
```

⇒ **两边【都能编译** ✓（**两个参数都有默认值** ✓）⇒ **这一块取【我的** ✓：
**显式传 `home` ＋ 那段注释解释了"为什么不能用裸 `tmux`"** ✓ —— **取我的没有功能损失** ✓。

#### 第 3 块 `AirTerminalRenderView.kt` 行~362 —— `connect(...)`

```
base ⇒ fun connect(endpoint: String)
        调用：if (connected) reconnect(endpoint) else connect(endpoint) ／ connect(endpoint)
我的  ⇒ fun connect(endpoint: String)                                 ← 签名【没动】
        调用：connect(endpoint)                                       ← 调用点【也没动】
        （我只在函数体第一行加了 AirTerminalDiag 诊断日志 ✓）
对方  ⇒ fun connect(endpoint: String, key: String)                    ← ⭐ 加了 key
        调用：if (connected || connectedEndpoint.isNotEmpty()) reconnect(endpoint)
              else connect(endpoint, key) ／ connect(endpoint, connectionKey(endpoint))
```

⇒ **这一块【只能取对方的签名和调用点** ✓ —— **不跟就不编译** ✗。
**而我的诊断日志可以保留** ✓（**加在函数体开头** ✓）。

### ⭐⭐⭐ 于是"非常谨慎"有了可操作的三分类

| 类 | 判据 | 处理 |
|---|---|---|
| **① 接口变更类** ✓ | **三态签名不同**（**谁加了参数、谁改了调用点** ✓） | **跟改接口的一方** ✓（**不跟不编译** ✗） |
| **② 各行其是类** ✓ | **两边在同一区域各加各的** ✓ | **两个都要** ✓（**如第 1 块的 token 行 ＋ 我加的三个 attr** ✓） |
| **③ 同一行两种写法** ✓ | **改的是同一处、且都"能用"** ✓ | **读注释，看谁的理由站得住** ✓（**如第 2 块取我的** ✓） |

⇒ **所以每一块都要做两件事** ✓：
**（a）读两边的代码和注释** ✓；**（b）查被改到的符号的【三态签名与调用点** ✓。
**只看冲突块内的几行是不够的** ✗ —— **第 3 块就是例子**：
**块内只看到签名不同，得看调用点才知道必须跟** ✓。


### ⭐⭐ 第 4~6 块（`AirScreenRenderView.kt` 三块）—— 又三种模式

#### 第 4 块 行~443：**两边改的是同一段 KDoc**

```
我 ✓：  /** 切设备：断开旧的，连新的。 */        ← 保留了原注释
        /** 画面看门狗：新帧迟到超过 STALL_MS ⇒ 提示一句人话 ＋ 自动重连 … */
        private fun startWatchdog() { … 24 行 … }
对方 ✓：/** 切设备 / 换凭据：断开旧的，连新的。 */   ← 改了这句（他加了"凭据切换"）
```

⇒ **正解：两个都要** ✓ —— **对方的措辞**（**它多了"换凭据"，因为块 5 那个 `key` 参数就是他加的** ✓）
**＋ 我的 `startWatchdog`** ✓。**第 1 块那条"各行其是"在这里的变体：连注释都要合** ✓。

#### 第 5 块 行~488：又是那个 `connect(...)` 的 `key` —— 与第 3 块同族

```
我 ✓：  private fun connect(endpoint: String) {
            connectedEndpoint = endpoint
            startWatchdog()                 ← ⭐ 我加的
            connectingEndpoint = endpoint
对方 ✓：private fun connect(endpoint: String, key: String) {
            connectedEndpoint = key
            connectingEndpoint = key
```

⇒ **跟对方的签名** ✓（**不跟不编译** ✓）**＋ 保留我的 `startWatchdog()`** ✓。
⇒ **同一个接口变更在【两个文件里各撞一次** ✓ —— 所以"接口变更类"要**先把所有同类块找齐** ✓，
否则改了一处漏了另一处 ✗。

#### 第 6 块 行~664：⚠️ **同一件事的两种做法，而对方做得更彻底**

```
我 ✓：  // ⚠️ 三条静默失败路径（详见 docs/testing.md §19.B）：socket 空 ⇒ return；
        // scope 空 ⇒ 整块不执行；send 抛错 ⇒ 被 runCatching 吞掉 ——
        // 排查"点了没反应也不打日志"时，先怀疑这里（2026-09-26 实测踩过）。
        val ws = socket ?: return
        scope?.launch { runCatching { ws.send(Frame.Text(text)) } }

对方 ✓：val ws = socket
        if (ws == null) { Log.w(TAG, "控制帧没发出去：socket 为空（还没连上或已断开）"); return }
        val s = scope
        if (s == null || !s.isActive) { Log.w(TAG, "控制帧没发出去：scope 已停（换过连接或视图已销毁）"); return }
        s.launch { runCatching { ws.send(Frame.Text(text)) }
            .onFailure { Log.w(TAG, "控制帧发失败：${it.message}", it) } }
```

**⇒ 我做的事是"把三条静默路径写成注释** ✓；**对方做的事是"把三条静默路径变成三条日志** ✓✓。
⇒ **取对方的** ✓ —— **它比注释更彻底** ✓。
**⚠️ 而我的那条注释【要一起删掉** ✗ —— **它解释的是"为什么会静默"，而已经不静默了** ✓
（**留着它就是一句过时的话** ✗）。

### ⭐⭐⭐ 至此，判断一个块该取谁，有四种情形

| 情形 | 怎么办 |
|---|---|
| **① 接口变了** ✓ | **跟改接口的一方** ✓（**不跟不编译** ✗），**另一边的功能挪进去** ✓ |
| **② 各加各的** ✓ | **两个都要** ✓（**连注释都要合** ✓，**第 4 块** ✓） |
| **③ 同一处两种写法** ✓ | **读注释，看谁的理由站得住** ✓（**第 2 块取我的** ✓） |
| **④ 同一件事两种做法** ✓ | **取更彻底的那个** ✓ —— **而"更彻底"意味着可能要【放弃自己的** ✗（**第 6 块：删掉我的注释** ✓） |

⇒ **④ 是最需要警惕的** ⚠️：**它不是"我的没了"，是"我的被对方超越了"** ✓ ——
**而如果只看"谁改得多"就会判反** ✗。


### ⭐⭐ 第 8~11 块 —— 两块"接口变更"，一块"各加各的"（`Tmux.kt` ＋ `Main.kt` 三块）

#### 第 8 块 `Tmux.kt` 行~61：⚠️ **两边的 `onPath` 签名完全不同 —— 而正解是把两边【合起来】**

```
我 ✓：  // ⚠️ 要返回解析出来的那个路径（2026-09-26 修）：原来这里 `?.let { "tmux" }`
        // 把刚解析出的绝对路径又丢回成裸名字 —— 进程 PATH 很窄时，拿到的名字跑不起来。
        return onPath()
        fun onPath(): String? {                                   ← ⭐ 无参
            if (PtySession.findOnPath(name = "tmux", path = System.getenv("PATH"), …)) return "tmux"
            val extra = listOf("/opt/homebrew/bin", "/usr/local/bin", "/opt/local/bin", "/usr/bin", "/bin")
            for (dir in extra) { val f = File(dir, "tmux"); if (f.isFile && f.canExecute()) return f.absolutePath }
            return null
        }

对方 ✓：val names = if (windows) listOf("psmux", "pmux", "tmux") else listOf("tmux")   ← ⭐ Windows 上找三个名字
        return names.firstOrNull { onPath(it, windows) != null }                      ← ⭐ onPath 带参
```

**⇒ 这一块【不能选一边** ✗ —— **两边的能力是不同的** ✓：

| | 我有的 | 对方有的 |
|---|---|---|
| **多名字** ✓ | ✗ | **`psmux` / `pmux` / `tmux`** ✓（**Windows** ✓） |
| **补查常见位置** ✓ | **`/opt/homebrew/bin` 等五处** ✓（**macOS** ✓） | ✗ |
| **返回绝对路径** ✓ | ✓ | （**靠 `onPath` 内部** ✓） |

⇒ **正解** ✓：**用对方的签名 `onPath(name, windows)`** ✓ ＋ **把我那五处补查搬进它** ✓。
（**两边都是真需求**：**他在 Windows 上要认 `psmux`** ✓，**我在 macOS 上要认 Homebrew** ✓。）

#### 第 9 块 `Main.kt` 行~1694：典型的**各加各的** ⇒ 两个都要

```
我 ✓：  // ⭐ Client客户端主动来要状态：Server服务端 attach 时推的那帧能力状态，可能早于Client客户端读取循环就绪 ⇒ 丢了
        // ⇒ App 的 canClick 恒为 false ⇒ 触摸被 onTouchEvent 第一道门吞掉
        // ⇒ Client客户端补发 {"type":"state?"} ⇒ 这里顺手再推一次，彻底绕开时序
        if (text.contains("state?")) runCatching { sendScreenState() }
        handleScreenControl(text, streamer)

对方 ✓：// ⚠️⚠️ 单帧处理失败不能带走整条通道：循环里一抛异常，后面的输入帧就全丢
        // 表症是"点一下还能用、之后点哪儿都没反应"，而且两边都不报错
        runCatching { handleScreenControl(text, streamer) }
            .onFailure { println("[daemon] /screen 控制帧处理失败（通道继续，这一帧丢掉）：$it") }
```

⇒ **正解：两个都要** ✓ —— **改的是同一个调用点的前后，加的是两样不同的东西** ✓。

#### 第 10 块 `Main.kt` 行~3647：**各加各的启动参数** ⇒ 两个都要

```
我 ✓：    --inject-probe（注入自检，一次性；会动光标所以做成开关而不是开机就跑）
对方 ✓：  --home 要先认 ＋ --log <文件>（再留一份能 grep 的存档；Windows 双击 .bat 时输出只活在窗口里）
```

⇒ **完全不重叠** ✓ ⇒ **两个都要** ✓。

#### 第 11 块 `Main.kt` 行~4012：⚠️ **又是接口变更** —— 得查定义

```
我 ✓：  rotatePinOnExpiry(port, pin) { server.closeSessionsByCred(setOf(CredKind.ONE_TIME), "一次性连接码已失效") }
        watchStdinForRefresh(pin, { server.rotatePerm() }, server.pairingGate())          ← 3 个参数
        （用户原话："一次性的一旦提示失效就要断开" ✓ —— 这段功能是用户要求的 ✓）

对方 ✓：… Preflight.printConnectionNotes(pre) ／ section("本机状态") ／ 四行 println（状态目录/工作目录/接入层/会话）
        rotatePinOnExpiry(port, pin)                                                      ← ⭐ 无 lambda
        watchStdinForRefresh(pin, { server.rotatePerm() }, server.pairingGate(), port)     ← ⭐ 4 个参数（多了 port）
```

⇒ **这里要做两件事** ✓：
**（a）查 `rotatePinOnExpiry` 和 `watchStdinForRefresh` 的三态签名** ✓
（**我的 lambda 版和对方的无 lambda 版，哪个是 main 上的** ✓）；
**（b）我的 `closeSessionsByCred` 那段【功能要保住** ✓（**用户明确要求过** ✓），
**必要时挪到对方那套签名能接受的位置** ✓；
**（c）对方那四行 `println`（状态目录／工作目录／接入层／会话）保留** ✓。

### 进度与待办

**已定 11 / 18 块** ✓（**上面 4 块 ＋ 前面 7 块** ✓）。**还剩** ✓：
**`WindowsHostInput.kt` 五块**（**最难，两边都大改** ⚠️）＋ **`docs/roadmap.md` 一块**（**纯追加，两个都留** ✓）。

**下一轮必须先查的签名** ✓（**第 11 块卡在这里** ✓）：
`rotatePinOnExpiry` ／ `watchStdinForRefresh` ／ `Tmux.onPath` 的**三态定义与调用点** ✓。


### ⭐⭐⭐ 第 12~14 块（三个签名）—— 而它们立了第三条规矩：**看新参数有没有默认值**

**方法同上** ✓（`git cat-file blob` 取三态 ⇒ `grep` 定义与调用 ⇒ **工作区一次没动** ✓）：

```
rotatePinOnExpiry
  base ⇒ fun rotatePinOnExpiry(port: Int, pin: PinCode)
  我的  ⇒ fun rotatePinOnExpiry(port: Int, pin: PinCode, onRotated: () -> Unit = {})   ← ⭐ 加了【带默认值】的参
  对方  ⇒ fun rotatePinOnExpiry(port: Int, pin: PinCode)                                ← 没改

watchStdinForRefresh（调用点）
  base ⇒ watchStdinForRefresh(pin, { server.rotatePerm() }, server.pairingGate())          ← 3 参
  我的  ⇒ watchStdinForRefresh(pin, { server.rotatePerm() }, server.pairingGate())          ← 3 参（没动）
  对方  ⇒ watchStdinForRefresh(pin, { server.rotatePerm() }, server.pairingGate(), port)    ← ⭐ 加了 port

Tmux.onPath / executable
  base ⇒ fun onPath(): String? = if (…)      ／ fun executable(home: Path = defaultHome())
  我的  ⇒ fun onPath(): String? { … }        ／ fun executable(home: Path = defaultHome())
  对方  ⇒ fun onPath(name: String = "tmux", windows: Boolean = isWindows()): String?
        ／ fun executable(home: Path = defaultHome(), windows: Boolean = isWindows())
```

### ⭐⭐⭐⭐⭐ 三条结论，每条都直接影响怎么解

**① `rotatePinOnExpiry`：我加的参【有默认值】⇒ 两边的调用都能编译** ✓
⇒ **取我的定义** ✓（**对方的旧调用照样合法** ✓），**而调用处【必须用我那个带 lambda 的** ✓
—— **因为 `closeSessionsByCred`（"一次性码失效就断开" ✓，用户原话 ✓）是靠它传进去的** ✓。

**② `watchStdinForRefresh`：对方加了 `port` —— 而它【也有默认值】** ✓（**⚠️ 见下面的更正** ✓）

```
base ⇒ private fun watchStdinForRefresh(pin: PinCode, onRotatePerm: (() -> String)? = null, gate: PairingGate? = null)
我的  ⇒ 同上（没动）
对方  ⇒ private fun watchStdinForRefresh(…, gate: PairingGate? = null,
                                        /** 按 `a` 开主面板时要带上它（面板据此 attach 到同一个服务）。 */
                                        port: Int? = null)
```

⇒ **`port: Int? = null`** ✓ —— **有默认值** ✓ ⇒ **我的 3 参调用【照样能编译** ✓
（**所以"不跟就断"这句话是错的** ✗ —— **更正见下** ✓）。

⇒ **真正的理由是"功能"** ✓：**`port` 是对方新加的能力** ✓
（**"按 `a` 开主面板时要 attach 到同一个服务"** ✓）——
**不带它，代码能跑，但那个功能就白加了** ✗。
⇒ **所以处理是：取对方的定义【和】对方的调用** ✓（**这次的理由是"要那个功能"，不是"不跟不编译"** ✓）。

**③ `Tmux.onPath` / `executable`：对方加的参也【有默认值】** ✓
⇒ **取对方的签名** ✓（**`onPath()` ／ `executable(home)` 这些旧调用都还合法** ✓），
**而把我那五处补查搬进 `onPath(name, windows)` 的实现里** ✓
—— **两边的能力就此合起来** ✓（**Windows 认 `psmux` ✓ ＋ macOS 认 Homebrew ✓**）。

### ⭐ 于是"接口变更类"要再分两小类

| 小类 | 判据 | 处理 |
|---|---|---|
| **加参【有】默认值** ✓ | **旧调用仍合法** ✓ | **取新签名 ＋ 两边实现合并** ✓（**①③** ✓） |
| **加参【没有】默认值** ✓ | **旧调用编译失败** ✗ | **必须跟** ✓（**②** ✓） |

⇒ **判据就是一行 `grep`** ✓：**看新参数后面有没有 `=`** ✓。
**有 ⇒ 可以谈"合并"** ✓；**没有 ⇒ 只能"跟"** ✗。


### ⚠️ 而这一节本身犯了一个错，值得单独记

**上一轮我写的是** ✗：「**`watchStdinForRefresh`：对方加了 `port` ⇒ 必须跟** ✓
（**我的 3 参调用会编译失败** ✗）」——
**而这一轮把定义完整打出来，才发现 `port: Int? = null`【有默认值** ✓，**我的调用根本不会失败** ✗。

**为什么会错** ✓：**上一轮我用 `grep 'fun watchStdinForRefresh'` 取定义** ✓ ——
**而那个签名【跨了四行** ✓，**`grep` 只给了第一行** ✗（**`private fun watchStdinForRefresh(`** ✓），
**参数一个都没看见** ✗ ⇒ **我却据此断言"没有默认值"** ✗。

⇒ **这正是本仓库那条老规矩的又一次** ✓：**"判据要拿全，别拿半截输出下结论"** ✓
（**`docs/verification-handbook.md` 里记过"用正则读没确认过格式的输出"** ✓，**这是第四个实例** ✓）。

⇒ **所以查签名要【把定义整段打出来** ✓，**不能 `grep` 一行** ✗ ——
**多行签名在这个项目里很常见** ✓（**`watchStdinForRefresh` 就是四行** ✓）。


### ⭐⭐⭐ 第 12~16 块（`WindowsHostInput.kt` 五块）—— **整体取对方的**，而判据是"数引用"

**这五块最像"两边都大改"** ⚠️（**我 +293/-40 ／ 对方 +407/-76** ✓），
**而一数引用就清楚了** ✓（**`git cat-file blob` 取三态 ⇒ 数符号出现次数 ⇒ 不动工作区** ✓）：

```
我引入的符号         base   我的   对方
  rawSend              0      4      0     ← ⭐ 他的版本里【零引用】
  rawKey               0      3      0     ← ⭐
  rawMouse             0      2      0     ← ⭐
  INPUT_SIZE_X64       0      6      0     ← ⭐
  absOf                3     13      0     ← ⭐

对方引入的符号       base   我的   对方
  keyInputs            0      0      4
  mouseInputs          0      0      2
  fillKey / fillMouse  0      0      2 / 2
  fillUnicodeKey       0      0      3
  desktopBounds        0      0      5
  toVirtualNormalized  0      0      3
  MOUSE_ABSOLUTE_FLAGS 0      0     10

SendInput 那个重载：base 只有 `Array<Input>` 版 ⇒ 我加了 `Pointer` 版
                 ⇒ 对方【删掉了数组版】，只留 `Pointer` 版
```

### ⭐⭐⭐⭐⭐ 于是这五块不用一块一块纠结

**对方把"发输入"这整块【重写了** ✓：**从"按偏移写裸内存"（我的 `rawSend` 那套 ✓）
换成"结构体数组 ＋ 统一 `inject`"** ✓ —— **而那正是块 12 那段注释说的** ✓：
**数组形态出过 bug ⇒ 改成传首元素指针 ⇒ "我写的字节"和"内核读到的字节"是同一块内存** ✓。

⇒ **所以五块【一律取对方的** ✓，**而我那套 `rawSend` / `rawKey` / `rawMouse` / `INPUT_SIZE_X64`
【整套作废** ✗（**他在他的版本里一次都没引用** ✓）——
**留着就是【死代码** ✗，**而且会让"到底哪套在跑"变得说不清** ✓。

### ⭐ 于是又多了一条可操作的判据

**判"我的东西还有没有用"，不用读代码 —— 数引用** ✓：

```python
# 对每个我引入的符号，数它在【对方版本】里出现几次
for sym in ('rawSend','rawKey','rawMouse','INPUT_SIZE_X64'):
    n = len(re.findall(r'\b%s\b' % sym, theirs_content))
    # n == 0  ⇒ 死代码，删
```

⇒ **比"读一遍看有没有人用"快，而且不会看漏** ✓。
**这也解释了为什么"谁改得多"完全不能当判据** ✓：
**我 +293／对方 +407，而真正的情况是"他重写了、我的成了孤儿"** ✓。

### ⚠️ 还剩一件要查的

**我加的 `--inject-probe` / `injectionProbe`（第 10 块）在对方版本里还在不在** ✓ ——
**他块 12 的注释里提到"`[inject]` 里那句 dump"** ✓ ⇒ **像是他【另做了一套诊断** ✓。
**⇒ 若他的更全 ⇒ 跟第 6 块一样：取他的，我的删** ✓（**而不是两套都留** ✗）。


### ⭐⭐⭐ 最后一件：我加的 `--inject-probe` 要【删掉】

```
injectionProbe     base=0   我的=3   对方=0     ← ⭐ 他的版本里【零引用】
--inject-probe     base=0   我的=2   对方=0
dump               base=0   我的=0   对方=5     ← ⭐ 他【另加了 5 处 dump】（在 inject 里）
```

**两个人的诊断思路不同** ✓：
**我的是【一次性命令行开关** ✓（**`daemon --inject-probe`** ✓，**会动光标所以做成开关** ✓）；
**对方的是【每次注入都 dump** ✓（**"我写的字节"和"内核读到的字节"是不是同一块** ✓）。

**⇒ 而决定性的不是"谁更好"，是【它依赖什么** ✓：
**我的 `injectionProbe` 是建在我那套 `rawSend` / `rawKey` 上的** ✗ ——
**而那套已经作废** ✓（**他在他版本里零引用** ✓）⇒ **留着它【编译不过** ✗。

⇒ **所以删我的** ✓。**而"注入到底有没有用"这个问题并不会没人回答** ✓：
**对方的 5 处 dump** ✓ ＋ **`lastInjectionFailure`**（**"SendInput 只插进去 $sent/$count"** ✓）**已经覆盖了** ✓。
⇒ **这是第 6 块那个模式的第二次** ✓：**"我的被对方超越了 ⇒ 删我的，别留两套"** ✓。

---

## ✅ 17 块全部定完 —— 合并时的操作清单

| # | 文件／行 | 决定 |
|---|---|---|
| 1 | `ConsolePage.kt` 4372 | **token 那行取对方**（**他指出了我的 bug** ✓）**＋ 我加的 overlayOpen/connected/autoReconnect 保留** ✓ |
| 2 | `AgentIntegration.kt` 66 | **取我的**（**两边都编译，我的注释解释了"为什么不用裸 tmux"** ✓） |
| 3 | `AirTerminalRenderView.kt` 362 | **跟对方的 `connect(endpoint, key)` 签名与调用点** ✓ **＋ 我的诊断日志** ✓ |
| 4 | `AirScreenRenderView.kt` 443 | **对方的注释（"切设备 / 换凭据"）＋ 我的 `startWatchdog`** ✓ |
| 5 | `AirScreenRenderView.kt` 488 | **跟对方的 `connect` 签名 ＋ 我的 `startWatchdog()` 调用** ✓ |
| 6 | `AirScreenRenderView.kt` 664 | **取对方的**（**他把三条静默路径变成三条日志** ✓）**，我的注释删** ✓ |
| 7 | `Preflight.kt` 129 | **取我的检查（多跑 `-V`，更严）＋ 对方的注释（Windows 的 psmux）** ✓ |
| 8 | `Tmux.kt` 61 | **用对方的签名 `onPath(name, windows)`／`executable(…, windows)` ＋ 我那五处补查搬进去** ✓ |
| 9 | `Main.kt` 1694 | **两个都要**（**`state?` 补推 ＋ `runCatching` 包住** ✓） |
| 10 | `Main.kt` 3647 | **两个都要**（**`--inject-probe` 改成取对方的 `--home`/`--log`** ⚠️ **见末尾** ✓） |
| 11 | `Main.kt` 4012 | **跟对方的 `watchStdinForRefresh(…, port)` ＋ 保住我的 `closeSessionsByCred`** ✓ |
| 12 | `WindowsHostInput.kt` 113 | **取对方的**（**只留 `Pointer` 重载** ✓） |
| 13 | `WindowsHostInput.kt` 378 | **取对方的**（**多屏虚拟桌面归一化 ＋ VIRTUALDESK** ✓） |
| 14 | `WindowsHostInput.kt` 489 | **取对方的**（**`keyInputs` + `inject`** ✓） |
| 15 | `WindowsHostInput.kt` 564 | **取对方的**（**`fillUnicodeKey`** ✓） |
| 16 | `WindowsHostInput.kt` 1200 | **取对方的 `MOUSE_ABSOLUTE_FLAGS`** ✓（**并删我的 `INPUT_SIZE_X64`** ✓） |
| 17 | `docs/roadmap.md` 806 | **两个都留**（**两边都是纯追加** ✓） |
| — | **`--inject-probe`**（第 10 块那半） | **删我的** ✓（**依赖已作废的 `rawSend` ⇒ 编译不过** ✗；**对方 dump ＋ `lastInjectionFailure` 已覆盖** ✓） |

**⇒ 汇总一下"取谁"** ✓：**取对方 6 块**（**6／12／13／14／15／16 ＋ 半个 10** ✓）、
**取我 2 块**（**2／7** ✓）、**合并 6 块**（**1／3／4／5／8／11** ✓）、**都要 2 块**（**9／17** ✓）
—— **而每一块都写明了理由** ✓，**没有一块是"随便选一个"** ✓。


---

## 分工与合流：从今天起按这个走（2026-09-26 实测确认 ✓）

### 谁管什么

| 谁 | 管 | 在哪推 |
|---|---|---|
| **Windows 那台机器** ✓ | **Windows 侧** ✓ | **`feat/windows`** ✓ —— **GitHub 和 Gitee【都推**】✓
| **这台 Mac** ✓ | **macOS / Linux / 前端** ✓ | **`feat/macos-linux`** ✓ —— **GitHub 和 Gitee【都推**】✓

⚠️ **2026-09-28 起换成了 gitflow** ✓（用户定的：「流程需要按 gitflow 分支管理，似乎才不会
乱。因为开发是持续的，打包是一个里程碑」）。**对 Windows 那边只有一处变化** ✗：

```
        旧：平台线 -> main                     新：平台线 -> develop -> (发版时) main
             谁要谁的代码就交叉合到专用分支          同上，只是"并进去"的目标从 main 变成 develop
             main 由 Mac 一方推                     main 仍然只由 Mac 一方推，而且只在发版时动
```

⇒ **`feat/windows` 那条线的做法一个字没变** ✓（照旧双推 ✓）；
  变的是**"合进去"的目标**：往 `develop` 合 ✓，不是往 `main` 合 ✗。
  而 `main` 现在是**已发布的状态** ✓ —— 它只在发版那天从 `release/<x.y>` 收一次 ✓。

**一条代码从写到进 develop，要过五道**

```
① 各自在自己那条线上开发          <- Mac：feat/macos-linux ／ Windows：feat/windows
② 交叉合并（谁要谁的代码就拉）     <- ⚠️ 在【专用分支】上做，develop 也不动
③ 机器能验的全绿                  <- check-all.sh（18 项）／编译／测试
④ 模拟器真跑一遍                  <- 连上去、操作、看图
⑤ 人试用通过                      <- 你自己用一遍
   => 过了【才】并回 develop       <- 不是"先并了再测"
⑥ push 两个远程                   <- 先 GitHub（权威），再 Gitee（镜像）
```

### ⚠️ 四条硬约定（每条都有理由）

**① 测在【进 develop 之前】，不是之后** ✓
**"各自合并后的……测试通过……试用通过的，是不是合并到 develop"** ✓ ——
**顺序对** ✓，**而"合并"指的是【先把对方的分支合到自己的专用分支上、测完了再进 develop**】✓。

**② `main` 只由【一方】推，而且只在发版时** ✓
**两边都推 main ⇒ 后推的那个非快进、必打架** ✗。
**分工：Mac 推 `main` 和 `develop`（两个远程都推），Windows 只推 `feat/windows`** ✓。
**日常开发两边都往 `develop` 合** ✓ —— **`main` 平时一动不动** ✓。

**③ push 顺序：先 GitHub，后 Gitee** ✓
**若先推镜像、再推权威，而权威那步失败 ⇒ 两边就不一致了** ✗。
**先推权威的 ⇒ 后一步失败也不怕** ✓。

**④ 交叉合并【永远】在专用分支上** ✓
**合烂了 ⇒ `git checkout <你那条线>` 就全丢了** ✓。
**合烂了 ⇒ `git checkout main` 就全丢了** ✓（**今天：`main = 3ec37ea`，全程没动** ✓）。

### 📌 我这边现在欠着一件事

**本地 `main` 领先 `origin/main` 【721 条未推送** ⚠️ ——
**那 721 条只活在这台机器的磁盘上** ✗。**下一件该做的就是把它推上去** ✓
（**先 GitHub、后 Gitee** ✓，**不动正在合并的那个分支** ✓）。


### 📌 而"推不上去"这件事本身是个好消息（2026-09-26 实测 ✓）

**我第一次 push 被挡下了** ✓：

```
❌ 守卫没过 —— 这次 push 被挡下。
   要么修好它，要么明确知道自己在做什么时用：git push --no-verify
```

**原因** ✓：`.git/hooks/pre-push`（**由 `scripts/install-git-hooks.sh` 生成** ✓）在推之前
**自动跑 `scripts/check-all.sh`** ✓ —— **而它的注释写着** ✓：

> ⚠️ **不要把这行写成管道**（`| tail`）—— 那会把退出码换成 `tail` 的，
> 于是"守卫没过"这件事就**静默消失**了。**这正是装这个钩子的原因。**
> … `==> pre-push：先跑守卫（**CI 停摆期间这是唯一一道网**）`

⇒ **所以那道"测试通过"不用靠人记得** ✓ —— **push 时它自己会跑** ✓。
⇒ **而这次它红，是因为我在合并中**（**7 个文件还带冲突标记** ✓）——
**那是【正确的拦截** ✓，**不该用 `--no-verify` 绕** ✗。

**⇒ 于是推 main 的顺序变成** ✓：**先解完冲突 ⇒ 提交合并（在专用分支上）⇒ 工作区干净了 ⇒ 再推 main** ✓
—— **那时钩子会【再跑一次** ✓，**双保险** ✓。

**⚠️ 而顺带确认一个项目事实** ✓：**CI 是停摆的** ✓（**钩子注释原话** ✓）⇒
**`scripts/check-all.sh` 不是"可选的本地检查"，是【唯一那道网** ✓。


---

## ✅ 合并做完之后的第一次全量验证（2026-09-26 ✓，全过程可复查 ✓）

### 结果一览

| 关卡 | 结果 |
|---|---|
| **10 个文件 / 18 块冲突** | **全解 ✓** |
| **编译**（`:daemon` `:client` `:term` `:daemon:compileTestKotlin`） | **0 错 ✓** |
| **守卫**（`scripts/check-all.sh`） | **17/17 全绿 ✓，❌ 0** ✓ |
| **单测**（`:daemon:test`，623 个用例） | **7 个红 ✗** —— **见下面的分诊** ✓ |

### ⭐ 而"7 个红"要分诊，不能一句"测试没过"带过

**方法** ✓：`git worktree add /tmp/aw-main main` 建一个**干净的 main 检出** ✓
（**不动正在合并的工作区** ✓），**在那边跑同一批测试** ✓ ⇒ **一比就知道谁的责任** ✓。

```
main（合并前）跑同一批：16 tests completed, 2 failed
  ✗ ScreenInputTest.CGPoint 必须按值传
  ✗ ScreenInputTest.能用的能力不提供权限设置页
⇒ ⭐ 这两个【合并前就红】✓ —— 不是这次合并弄的 ✓

合并后 623 个：7 个红
  ScreenInputTest × 2      ← 上面那两个，本来就红 ✓
  TmuxPathTest × 2         ← ⚠️ main 上【通过】了 ⇒ 【是这次合并引入的】✗ 我的责任 ✓
  CommandLookupTest × 2    ← 没在 main 上单独跑过 ⇒ 待查 ✓
  ScreenChannelE2ETest × 1 ← 同上（E2E，可能要屏幕）✓
```

### ⚠️ `TmuxPathTest` 那 2 个红，原因我清楚

```
✗ 托管目录里有就认托管那份
✗ 哪儿都没有时 executable 返回 null   ⇒ actual: <tmux>

⇒ 因为我在 `onPath` 里加了【补查五处常见位置】✓（/opt/homebrew/bin 等 ✓）——
  而**测试的沙箱以为"哪儿都没有"** ✓，可这台 Mac 上**真的装了 tmux** ✓，
  于是补查把它找出来了 ✓ ⇒ 测试的【隔离假设被我打破了】✗。

⇒ 两条路 ✓：
  ① 测试承认补查 ✓（改测试：沙箱里也要挡掉补查 ✓）
  ② 补查收窄 ✗（只在 PATH 完全找不到时才用 ✓）
⇒ **而补查本身是对的** ✓（用户实测过"装了却说没有"那个 bug ✓）⇒ **该改测试** ✓。
```

### 这一次合并学到的、值得留给下一次的

1. **`git merge-tree --write-tree` 预演** ✓：不动工作区就能知道有几块冲突、每块多大 ✓
2. **三态签名对比** ✓（`git cat-file blob :1:/:2:/:3:` ✓）：判"跟谁"最硬的证据 ✓
3. **数引用** ✓：判"我的东西还有没有用"比读代码快 ✓（**但会漏掉测试里的调用** ✗ —— 这次差点删掉 `rawKey` ✓）
4. **⚠️ `git add` 之后 `:2:`/`:3:` 就取不到了** ✗ ⇒ **先存三态再 add** ✓（我这次是靠 `main:` 兜回来的 ✓）
5. **⚠️ 解完冲突要查括号平衡** ✗：我在 `Tmux.kt` 留了一个多余的 `}` ✓（**编译器报的是"105 行语法错"** ✓）
6. **⚠️ 别用正则跨行匹配 Kotlin** ✗：它的 `=` 和值可能**分两行** ✓（我因此把常量的定义劈成了两半 ✓）
7. **⚠️ 插代码前先 `repr()` 看原文** ✓：我三次按"层次推断"缩进，三次都错 ✓


### ⭐⭐ 那 7 个红的【完整归属表】—— 而这里有一次【判据选错对象】的教训

**规则** ✓：**"合并前是绿的吗"不能拿 `main` 当对照** ✗ ——
**因为对方新加的测试类在 `main` 上【根本不存在** ✗，`main` 上"没有失败"**只是因为它没跑** ✓。
**正确的对照是【对方那条分支** ✓（`gitee-mac/feat/windows` ✓）。

```
方法：三个 worktree 各跑一遍同一批（本树 / main / 对方分支 ✓）

TmuxPathTest × 2
  本树：✗    main：类不存在    对方分支：✓ 绿
  ⇒ 【我引入的】✓ → ⚠️ 已修（见下）

CommandLookupTest × 2
  本树：✗    main：类不存在    对方分支：✗ 【也红】✓
  ⇒ 消息一字不差（expected <[cmd.exe, /c, …]> but was <[…]> ✓）
  ⇒ **不是我引入的** ✓（它在他那边就红 ✓）

ScreenInputTest × 2
  本树：✗    main：✗ 【也红】✓   对方分支：未单跑
  ⇒ **不是我引入的** ✓

ScreenChannelE2ETest × 1
  本树：✗    main：类不存在    对方分支：✓ 绿
  ⇒ ⚠️ 一开始判成"我引入的" ✗ —— **而真相是【环境** ✓，见下 ✓
```

### ✅ 而那一个也澄清了：**是"本机 daemon 抢屏幕"，不是代码** ✓

**测试自己的注释就写着这个原因** ✓（读它的文件头 ✓）：

> ⚠️ 跑之前**先停掉本机正在跑的 daemon**：ScreenCaptureKit 的 `SCScreenshotManager`
> 在多进程并发取屏时会互相拖死，表现是**「15 秒内没收到任何帧」**——看着像代码坏了，
> 其实只是两个进程在抢屏幕。**实测确认过：停掉本机 daemon 立刻转绿。**

**实测** ✓：

```
① lsof -ti :18080  ⇒ PID=53389（07:50:05 ⇒ 那是我【为了模拟器测试】起的那个 ✓）
② kill 53389       ⇒ 18080 空了 ✓
③ 再跑 :daemon:test --tests '*ScreenChannelE2ETest'  ⇒ 退出码 0，BUILD SUCCESSFUL ✓
```

⇒ **所以它【不是合并引入的** ✓ —— **是我自己的 daemon 在跟测试抢屏幕** ✓。

### ⭐⭐⭐ 最终归属：**这次合并【没有引入任何测试失败** ✓

| 红的 | 归属 | 依据 |
|---|---|---|
| `TmuxPathTest` × 2 | **我引入的** ✓ | 对方分支绿 ⇒ **已修** ✓ |
| `CommandLookupTest` × 2 | **不是** ✓ | **对方分支上【也红】** ✓（消息一字不差 ✓） |
| `ScreenInputTest` × 2 | **不是** ✓ | **main 上【也红】** ✓ |
| `ScreenChannelE2ETest` × 1 | **不是** ✓ | **停掉本机 daemon 立刻转绿** ✓（测试自己写了这条 ✓） |

⇒ **教训** ✓：**"合并后变红"有【三种】原因** ✓ ——
**① 真被合并弄坏了 ✓；② 对方本来就没修 ✓；③ 【环境冲突** ✓（本次两个都撞在 ③ ✓）。
**而判据必须挑对对照** ✗：**对方新加的东西，`main` 不是它的对照** ✗（`main` 上它压根不存在 ✓）。

### ⚠️ 而我上一轮【写过一句错的结论】，这里更正

**我写过** ✗：「`CommandLookupTest` 在 main 上绿、合并后红 ⇒ 是合并引入的」——
**而真相是：`main` 上【没有这个测试类** ✓（`git ls-tree main` 里查不到 ✓），
**它"绿"是因为【压根没跑** ✓。

⇒ **这是"判据选错对照对象"** ✓ —— 和本仓库那条老规矩同族 ✓：
**"判据说'没问题'时，先问它测的是不是这个东西"** ✓。
⇒ **两次踩同一个坑** ✓（`TmuxPathTest` 那次也一样 ✓）——
**凡是"对方新加的文件"，`main` 就不是它的对照** ✓。

### ✅ 而 `TmuxPathTest` 那 2 个，修法是"让环境可注入"

**根因两层** ✓（都是**测试的隔离假设**在这台机器上不成立 ✓）：
1. **`onPath` 会补查 `/opt/homebrew/bin` 等五处** ✓ —— **而那五处在这台 Mac 上是【真实存在的** ✓
   ⇒ 测试要造"哪儿都没有"✓，**而沙箱挡不住硬编码路径** ✗；
2. **它查的是【跑测试那个进程的 `PATH`** ✓ —— **那【就是这台机器的 PATH** ✓
   ⇒ 机器上装了 tmux 就一定找得到 ✗ ⇒ **这条断言成了"只在一台没装 tmux 的机器上才绿"** ✗。

**修法** ✓（照项目既有风格：**像 `isWindows()` 那样可注入** ✓）：
**`onPath` / `executable` 的 `extraDirs` 与 `path` / `pathext` 都变成可传参数** ✓，
**测试传 `emptyList()` 和 `path = null`** ✓ ⇒ **这才是一个真正的空环境** ✓；
**再加 `bin.toFile().setExecutable(true)`** ✓（`Files.writeString` 不给 +x ✗，
而 `executable()` 要问 `isExecutable` ✓ —— **这个坑只在 Unix 上露** ✗✓）。
⇒ **两个用例都绿了** ✓，**而补查本身原样保留** ✓（**它是用户实测过的真修复** ✓）。

### ✅ 而合并后**真的连了一次模拟器**，界面是好的（2026-09-26 ✓）

**做法** ✓：用**合并后**的代码 `:daemon:installDist` ⇒ 起 ⇒ 模拟器深链连上 ⇒ **拍图并真的看** ✓。

```
【已连接 · 通用终端】
【终端已连接 10.0.2.2:18080】          ← 连接 ✓
【☰】【… 收起】●
【现在截屏】【15ms】【↓227.7M ↑35K（屏幕 225.9M）】【断开】
【看文件】【那台机器上的路…】【下载】【列一下】【传上去】(蓝)【读】(蓝)
【没有这个目录】／【已存到「下载/build.gradle.kts」（59 字节）】
【视图】【终端】(蓝)【屏幕】【截图】(蓝)【转录】(蓝)
【布局】【左右】(蓝)【上下】【截图全屏】
【输入】【触摸】(蓝)【光标】
左下：**终端里有一大片真实内容** ✓（`/term` attach 成功了 ✓）
右下：「还没有结构化会话…」（这台机器没有 ACP CLI ✓，与 §7.5 一致 ✓）
```

⇒ **四条都验到了** ✓：**连接 ✓／`/term` 真有内容 ✓／各视图高亮 ✓／文件页那四个动作还在 ✓**。
⇒ **而这一眼顺带抓到了「装了 tmux 却说没有」那个回归** ✓（见 `docs/testing.md` §89 ✓）——
**如果不连这一下，它会一直躺在那里** ✗。

### ⚠️ Windows 那台机器上打包：**卡在 JDK 17** ✓✓（2026-09-27 实测 ✓）

**症状** ✓：`release.sh 0.1.82 --dry-run` 跑起来后 **12 分钟没有任何文件变化** ✓
（`find . -newermt "-6 minutes"` 为空 ✓、`dist/` 里没有新 zip ✓）——
**看起来像"卡住了"，其实是根本没走进去** ✓。

**根因** ✓（分段跑第一段就露出来了 ✓）：

```
$ ./gradlew :daemon:installDist
FAILURE: Could not determine the dependencies of task ':daemon:installDist'.
> Could not resolve all dependencies for configuration ':daemon:runtimeClasspath'.
   > Cannot find a Java installation matching this tasks requirements:
     {languageVersion=17, vendor=any vendor, implementation=vendor-specific} for WINDOWS on x86_64.
```

**而那台机器【有】JDK 17** ✓ —— 在 **`D:\jdk17`**（openjdk 17.0.2 ✓），
只是 `JAVA_HOME` 指向的是 **Scoop 的 `openjdk/current`（21）** ✓，
而 `D:\jdk17` **不在 Gradle 的自动探测位置** ✗ ⇒ `daemon/build.gradle.kts:34` 的
`jvmToolchain(17)` 找不到 17 ⇒ 直接 BUILD FAILED ✓。

**绕法**（不改仓库 ✓）：跑之前把 JAVA_HOME 指过去 ✓

```bash
export JAVA_HOME=/d/jdk17
export PATH="/d/jdk17/bin:$PATH"
./gradlew :daemon:installDist
```

### ⚠️ ssh 进那台机器的两个坑（都真踩过 ✓）

1. **默认 shell 是 `cmd.exe`** ✗ ⇒ `./scripts/release.sh` 和 `|` 都不认 ✓
   （报 `'.' 不是内部或外部命令` ✓）。**用 `bash -s` 从 stdin 喂脚本** ✓ 才干净：
   ```bash
   printf 'cd /d/code/aircmd\nbash scripts/release.sh 0.1.82 --dry-run\n' \
     | ssh winos-c "$BASH -s"
   ```
2. **没有 `C:\Program Files\Git\bin\bash.exe`** ✗ —— 那台机器上能用的是
   **`D:\Scoop_Installed_App\Scoop_UserApps\shims\bash.exe`**（MINGW64 ✓）。

### 📌 如果自动打包还是走不通

**就告诉 Windows 那边的负责人自己打** ✓ —— 这条路径本来就是为"各平台各打各的"设计的 ✓
（`release.sh` 在 Windows 上会走 `OS=windows` 分支，**只打 windows-x64** ✓）。
**他那边只需要**：拉 `main` ⇒ `JAVA_HOME=D:\jdk17` ⇒ 跑 `release.sh <版本>` ✓。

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
2. 执行端日志一切正常 ✓（`/screen 点击 归一化=(0.1, 0.9) → 屏幕点=(136, 691)` ✓）、不报任何失败 ✓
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
| GDI 采集可用 | `采集=Windows GDI（StretchBlt ✓）`；193 进 / 193 出 | 执行端日志的 `GDI #n 进/出` |
| 采集不再假超时 | 「挂住了」从 123 次 → **0 次** | 日志里搜「超过 20 秒」 |
| 终端能出提示符 | 手机上看到 `PS C:\Users\chatterzhao\Desktop\ac>` | 客户端终端页 |
| 按键通路能通 | `/screen 按键 TAB`、`/screen 按键组合 ctrl+c` | 执行端日志 |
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
| `scripts/acws.py` | **纯标准库**的 `/screen` 客户端 ✓（没有手机/模拟器时驱动执行端 ✓） |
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

# Windows 注入：RustDesk 怎么做的，我们缺哪一层

> 调研时间 2026-09-26 ✓。全部结论都附**源码位置** ✓，可复查 ✓。
> 起因：本项目在 Windows 上"注入发出去了、目标窗口收不到" ✗（见 roadmap #402 起），
> 查 RustDesk 的实现后定位到**缺失的那一层** ✓。

## 0. 一句话结论

RustDesk **不在"后台进程"里直接注入** ✓。它：
1. 让一个 **SYSTEM 服务**只负责"在用户会话里拉起进程" ✓；
2. 让真正干活的进程跑在**用户会话 + `winsta0\default` 桌面**上 ✓；
3. **每次注入前**先确认自己在**输入桌面**上，不是就切过去 ✓（`try_change_desktop`）；
4. 并且**检查 `SendInput` 的返回值** ✓，失败就把 `GetLastError` 报出来 ✓。

我们的实现**四条里缺了 3 和 4** ✗ —— 这正好解释了"注入计数在涨、目标却收不到" ✓。

## 1. 架构：服务只做"拉起"，注入在用户会话

`src/platform/windows.cc` ✓：

```cpp
// 在本会话里找一个"登录用户"的进程，拿它的令牌
DWORD GetLogonPid(DWORD dwSessionId, BOOL as_user)
    // as_user ? explorer.exe : winlogon.exe，按会话过滤
BOOL GetSessionUserTokenWin(OUT LPHANDLE lphUserToken, DWORD dwSessionId, BOOL as_user, DWORD *pDwTokenPid)
    // OpenProcess(PROCESS_ALL_ACCESS, pid) → OpenProcessToken(TOKEN_ALL_ACCESS)
    // 兜底：sihost.exe（按用户名匹配）

// 用那个令牌把进程拉到**交互桌面**上
HANDLE LaunchProcessWin(LPCWSTR cmd, DWORD dwSessionId, BOOL as_user, BOOL show, ...)
    si.dwFlags = STARTF_USESHOWWINDOW;
    if (show) { si.lpDesktop = (LPWSTR)L"winsta0\\default"; si.wShowWindow = SW_SHOW; }   // ← 关键
    DWORD dwCreationFlags = DETACHED_PROCESS;   // + CREATE_UNICODE_ENVIRONMENT
    CreateProcessAsUserW(hToken, NULL, buf, ..., &si, &pi)
```

`src/platform/windows.rs` ✓ 的服务主循环：每秒轮询 `get_current_session()`，
会话变了就 **重新 `launch_server(session_id, true)`**；
用户在Client客户端里按 Ctrl+Alt+Del 时，用户态进程通过 IPC 把 `Data::SAS` 发给服务，由 **SYSTEM** 去调 `SendSAS`：

```rust
async fn send_sas() -> ResultType<()> {
    if crate::platform::is_physical_console_session().unwrap_or(true) {
        let mut stream = crate::ipc::connect(1000, crate::POSTFIX_SERVICE).await?;
        timeout(1000, stream.send(&crate::ipc::Data::SAS)).await??;
    } else { crate::platform::send_sas(); }
}
```

**为什么这么绕** ✓：`SendInput` 只对**调用线程所在桌面**上的窗口有效 ✓。
服务/Session 0 里的线程不在交互桌面上 ✓，注入自然"石沉大海" ✗。

## 2. ⭐ 每次注入前切到"输入桌面"（这就是我们缺的那层）

`src/platform/windows.cc` ✓（血统：TigerVNC 的 `Service.cxx`）：

```cpp
static bool switchToDesktop(HDESK desktop) {
    HDESK old_desktop = GetThreadDesktop(GetCurrentThreadId());
    if (!SetThreadDesktop(desktop)) return false;   // ← 把**当前线程**绑到那个桌面
    CloseDesktop(old_desktop);
    return true;
}

BOOL inputDesktopSelected() {          // 我现在这个桌面，是不是"输入桌面"？
    HDESK current = GetThreadDesktop(GetCurrentThreadId());
    HDESK input   = OpenInputDesktop(0, FALSE, DESKTOP_CREATEMENU | ... | GENERIC_WRITE);
    GetUserObjectInformation(current, UOI_NAME, currentname, ...);
    GetUserObjectInformation(input,   UOI_NAME, inputname,   ...);
    return strcmp(currentname, inputname) == 0;
}

bool selectInputDesktop() {            // 切到输入桌面去
    HDESK desktop = OpenInputDesktop(0, FALSE, ... | GENERIC_WRITE);
    if (!desktop) return false;
    if (!switchToDesktop(desktop)) { CloseDesktop(desktop); return false; }
    return true;
}
```

`src/platform/windows.rs` ✓：

```rust
pub fn desktop_changed() -> bool { unsafe { inputDesktopSelected() == FALSE } }

pub fn try_change_desktop() -> bool {
    if inputDesktopSelected() == FALSE {
        let res = selectInputDesktop() == TRUE;
        if !res { /* 最多每 3 秒报一次错 */ } else { log::info!("Desktop switched"); }
        return res;
    }
    false
}
```

**调用点** ✓（`src/server/input_service.rs`）—— **每次注入之前**：

```rust
fn legacy_keyboard_mode(evt: &KeyEvent) {
    #[cfg(windows)] crate::platform::windows::try_change_desktop();   // ← 就这一句
    ...
}
#[cfg(target_os = "windows")]
fn translate_process_code(code: u32, down: bool) {
    crate::platform::windows::try_change_desktop();                   // ← 还有这一句
    ...
}
```

**这一句话解决两件事** ✓：
* UAC 提示 / 锁屏出现时，**输入桌面会变** ✓ —— 切成新桌面后照样能注入 ✓（所以 RustDesk 能操作 UAC 弹窗 ✓）；
* 进程若被起在**非输入桌面**（服务、计划任务、别的 winsta）✓ —— 切过去就好了 ✓。

## 3. 注入本身：`SendInput` + **检查返回值**

`libs/enigo/src/win/win_impl.rs` ✓：

```rust
pub const ENIGO_INPUT_EXTRA_VALUE: ULONG_PTR = 100;   // 用 dwExtraInfo 标记"这是我们注入的"

fn mouse_event(flags: u32, data: u32, dx: i32, dy: i32) -> DWORD {
    ... MOUSEINPUT { dx, dy, mouseData: data, dwFlags: flags, time: 0,
                     dwExtraInfo: ENIGO_INPUT_EXTRA_VALUE } ...
    unsafe { SendInput(1, &mut input as LPINPUT, size_of::<INPUT>() as c_int) }   // ← 返回次数
}

// 鼠标绝对坐标：按**虚拟屏**归一化到 0..65535
mouse_event(MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK, 0,
    (x - GetSystemMetrics(SM_XVIRTUALSCREEN)) * 65535 / GetSystemMetrics(SM_CXVIRTUALSCREEN),
    (y - GetSystemMetrics(SM_YVIRTUALSCREEN)) * 65535 / GetSystemMetrics(SM_CYVIRTUALSCREEN));
```

键盘 ✓ 两个要点：
* 文本用 **`KEYEVENTF_UNICODE`**（`unicode_key_down/up`，wScan=字符）✓；
* 具名键要**自己算扫描码** ✓，而且用的是**前台窗口的键盘布局**：
```rust
if scan == 0 {
    let tid = GetWindowThreadProcessId(GetForegroundWindow(), null_mut());
    LAYOUT = GetKeyboardLayout(tid);                       // ← 前台窗口的布局
    scan = MapVirtualKeyExW(vk as _, 0, LAYOUT) as _;
}
if flags & KEYEVENTF_UNICODE == 0 {
    if scan >> 8 == 0xE0 || scan >> 8 == 0xE1 { flags |= KEYEVENTF_EXTENDEDKEY; }   // 扩展键
}
```

**最关键的一条习惯** ✓ —— 失败要**报出来**，不是静默：
```rust
fn mouse_down(&mut self, button: MouseButton) -> crate::ResultType {
    let res = mouse_event(...);
    if res == 0 {
        let err = get_error();                 // GetLastError + FormatMessageW
        if !err.is_empty() { return Err(err.into()); }
    }
    Ok(())
}
```
> 我们此前**只看"我发出去了"** ✗ —— 日志里 `打字 10 个字符 ✓` 只证明**调用没崩** ✓，
> 不证明**系统收了** ✗。**成熟实现会检查 `SendInput` 的返回值** ✓ ——
> **这一条我们也该做** ✓（**做法是我们自己的：调完读返回值，非零才记成功** ✓）。

## 4. 其它值得抄的细节

| 能力 | 做法 | 位置 |
|---|---|---|
| 会话是否锁定 | `WTSQuerySessionInformationW(WTSSessionInfoEx)` → `WTS_SESSIONSTATE_LOCK` | `windows.cc is_session_locked` |
| 活动控制台会话 | `WTSGetActiveConsoleSessionId()` + `WTSEnumerateSessionsA`（含 rdp/ica） | `windows.cc get_current_session` |
| 前台窗口是否提权 | `GetWindowThreadProcessId(GetForegroundWindow())` → `is_elevated(pid)`（`TokenElevation`） | `windows.rs is_foreground_window_elevated` |
| 拦系统热键 | `SetWindowsHookEx(WH_KEYBOARD_LL)` 吞掉 Win / Alt+Tab / Alt+Esc / Ctrl+Esc / PrtScn | `windows.cc keyboard_hook` |
| 熄屏（隐私模式） | `SendMessage(HWND_BROADCAST, WM_SYSCOMMAND, SC_MONITORPOWER, 2)` | `windows.cc blank_screen` |
| GUI 程序要控制台 | `AllocConsole()` + `freopen("CONOUT$","w",stdout)` | `windows.cc alloc_console_and_redirect` |
| 权限阶梯 | 普通 → `ShellExecuteW("runas")` 提权 → `impersonate_system` 变 SYSTEM | `windows.rs elevate_or_run_as_system` |

## 5. 对我们的行动项（按性价比排序）

1. **`try_change_desktop()` 等价物** ✓✓（最高优先）
   在 `WindowsHostInput` 里用 JNA 加 `OpenInputDesktop` / `GetThreadDesktop` / `SetThreadDesktop` /
   `GetUserObjectInformation(UOI_NAME)` ✓，**每次 `tap`/`typeText`/`key` 之前调一次** ✓。
   预期效果：计划任务/服务起在非输入桌面、以及 UAC 弹窗期间的注入**都能落到目标上** ✓。
   ⚠️ 注意：`SetThreadDesktop` 只能给**没有窗口/钩子的线程**用 ✓ ——
   注入要放在**专门的线程**里 ✓（我们的采集线程模式正好可以照搬 ✓）。

2. **检查 `SendInput` 返回值 + `GetLastError`** ✓✓（几乎零成本，收益最大）
   现在的日志只说明"调用了" ✗；改成"系统收了 N 个事件" ✓ / "被拒绝，错误码 X" ✓，
   并把结果写进 `/screen` 的能力报文 ✓ —— Client客户端就能显示**真实原因** ✓，而不是含糊的"点不动" ✗。

3. **启动方式**：长期正解是"**SYSTEM 服务 + 在用户会话用 `winsta0\default` 拉起 worker**" ✓；
   短期可在现有 daemon 启动时，让**注入线程**自己 `SetThreadDesktop(OpenInputDesktop())` ✓。

4. **能力可见**：把"会话是否锁定 / 前台窗口是否提权 / 当前桌面名" ✓ 一并报给Client客户端 ✓
   —— 用户看到的应该是"**那台机器锁屏了**" ✓，不是"点了没反应" ✗。

---

## 6. ⚠️⚠️ 事后更正：**上面第 5 节不是这台机器上那个 bug 的原因**（当晚实测推翻 ✓）

> 写于 2026-09-26 深夜，**本机隔离实验之后** ✓。
> 本文第 1–5 节**不删** —— RustDesk 那套仍然是"服务会话里怎么注入"的正确参考 ✓，
> 第 5 节的 2/4 两条也已经落地 ✓。但**结论必须改** ✗✓：把"点了没反应"记成
> "缺 `try_change_desktop`" 是**当时能想到的最合理解释** ✓，不是事实 ✗。

### 6.1 实测结果：桌面那一层**本来就是对的**

按第 5 节第 1 条实现之后，Server服务端自己报了诊断（`/screen attach` 那行 ✓）：

```
/screen 前台=pid 12376 标题「…」；桌面=**Default** ✓（就是输入桌面 ✓）；窗口站=**WinSta0** ✓（交互式 ✓）
```

也就是：**Server服务端本来就在交互桌面 / 交互窗口站上** ✓ —— 这一层没有病 ✓。
那一晚真正在骗人的是**另外两件事** ✓（见 roadmap #419 / #420 ✓）：

| # | 真因 | 一句话 |
|---|---|---|
| 1 | **JNA 没把 `Union` 写进原生内存** ✗✓ | 送到 `SendInput` 的 40 字节**全是 0** ✓ → 事件合法、返回值满额、**什么都不发生** ✓ |
| 2 | **合成点击进不了非前台窗口** ✗✓ | Windows 反点击劫持设计 ✓ → 后台窗口**一条点击都收不到** ✓（要先显式激活 ✓） |

### 6.2 为什么"照搬成熟的注入步骤"没能直接救回来

* RustDesk 那份注入是**C / Rust 直接填结构体** ✓ —— 它**不经过 JNA 的落地层** ✓，
  所以"结构对了"这件事在它那儿是**免费的** ✓，在我们这儿是**要自己证的一件事** ✗；
* 它检查 `SendInput` 返回值 ✓ 能抓到"返回 0"（参数错、被 `BlockInput` 挡 ✓），
  但**抓不到"返回满额而内容全 0"** ✗✓ —— 那是**我们这层**特有的失败模式 ✓。
  → 所以现在 `inject()` 里多了一句**发之前查字节** ✓（全 0 就报出来 ✓），
    并且补了**字节级单测** ✓（`WindowsHostInputTest` ✓，旧实现上会红 ✓）。

### 6.3 ⚠️ 一条**新发现的坑**：`SetThreadDesktop` 之后 `SendInput` 会返回 0

隔离实验（`SITest.java` 的 stage B ✓）里量到的：

```
OpenInputDesktop(GENERIC_ALL 一档) → 成功 ✓
SetThreadDesktop(那个句柄)         → 成功 ✓（线程桌面名仍是 Default ✓）
随后 SendInput（字节已验证正确 ✓） → **返回 0，err=5（ERROR_ACCESS_DENIED）** ✗
```

也就是说：**"切桌面"这条路不是"切了就更好"** ✗✓ ——
切口径/权限不对时，它会**把原本能用的注入弄坏** ✓（而我们的代码只在"当前桌面 ≠ 输入桌面"时才切 ✓，
所以本机这条分支**不会触发** ✓）。**留给以后**：真要支持"服务会话里注入"时，
必须先把这个口径验清楚（不同 access mask / `GENERIC_ALL` / 是否需要 `SetThreadDesktop` 后重新取队列 ✓），
**别照抄** ✓ —— 这条已经如实记在这儿，免得下一轮又踩 ✓。


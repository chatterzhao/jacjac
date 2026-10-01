# AirControl Windows 进程泄漏分析报告

## 1. 现场快照

### 异常进程统计

| 进程类型 | 数量 | 累计内存 | 起始时间 | 说明 |
|----------|------|----------|----------|------|
| **tmux.exe (psmux)** | **40+** | ~320MB | 22:03 起持续累积 | 终端后端，进程泄漏 |
| **powershell.exe** | **60+** | 大量 | 08:30 起持续累积 | 被 tmux/daemon spawn，不回收 |
| **conhost.exe** | **200+** | 大量 | 22:03 起持续累积 | 每个控制台窗口的后台进程 |
| **java.exe** | **6** | 306MB~719MB | 20:35 起 | aircontrol daemon 主进程 |
| **node.exe** | **5** | 最高 327MB | 20:07 起 | Web 服务/工具 |
| **msedge** | **8** | ~600MB | 23:07 起 | 浏览器（打开 psmux 文档页） |
| **FlClash/FlClashCore** | 2 | ~100MB | 08:04 起 | 代理工具（正常） |
| **tailscaled/tailscale-ipn** | 2 | ~40MB | 09-22 起 | Tailscale VPN（正常） |

### 系统状态
- **CPU 占用**: 58%（GDI 截图循环 5fps 持续消耗）
- **可用内存**: ~839MB
- **总进程数**: 400+

---

## 2. 根因分析

### 2.1 核心组件关系

```
aircontrol-daemon (Java, port 18080)
    ├── 使用 psmux (tmux.exe) 作为终端后端
    ├── GDI 屏幕捕获循环 (5fps, 产生 GDI #1~#N 日志)
    ├── spawn PowerShell 控制台
    ├── spawn conhost 控制台窗口
    └── 每次Client客户端连接 → ensureSession() → 可能创建新 tmux 会话
```

### 2.2 psmux 已知进程泄漏 Bug

本项目使用的 `tmux.exe` 实际是 **psmux**（`psmux/psmux`，v3.3.8），它是一个用 Rust 重写的 Windows 原生 tmux 替代品。该项目近期存在多个已确认的进程泄漏 bug：

#### Bug A: 暖服务器生成竞赛（已修复，PR #444）
- **问题**: `spawn_warm_server` 检查 `~/.psmux/__warm__.port` 和 spawn 之间**没有锁**。两个并发 `new-session` 调用都看到"没有 warm server"，各自 spawn 一个。只有最后一个被跟踪，其余变成**孤儿进程，永不被回收**。
- **实际效果**: 一台机器上出现 **18+ `__warm__` 服务器**（28 个服务器 / 62 个 pwsh / 93 个 conhost），耗尽桌面堆句柄，导致**所有终端会话同时崩溃**。
- **本项目影响**: aircontrol daemon 的 `TmuxSession.ensureSession()` 被多个 WebSocket 连接并发调用，每个连接都可能创建一个新 tmux 会话，且旧会话不清理。

#### Bug B: 进程终止逻辑反转（已修复，PR #445）
- **问题**: `Win32 TerminateProcess` 返回**非零为成功**，但 `do_kill` 和 `WinChildKiller::kill` 在成功时返回 `Err`，失败时返回 `Ok`。导致**杀进程操作总是失败**。
- **影响**: 杀死 tmux pane/window/session 的操作全部无效，进程永远不被清理。

#### Bug C: 退出进程树孤儿泄漏（已修复，PR #445）
- **问题**: 当 pane 的 shell 自己退出时（`try_wait()==Some`，`remain_on_exit=false`），pane 被丢弃但**只关闭了 ConPTY**。shell 的后台子进程（grandchildren）泄漏，因为 `kill_process_tree` 在这个路径上从未被调用。
- **影响**: 每次 shell 退出都留下孤儿进程。

#### Bug D: 幽灵Client客户端泄漏（已修复，PR #435）
- **问题**: Client客户端断线时，如果只有 writer 线程检测到断开（reader 线程没检测到），`ClientInfo` 永远不会被从 `client_registry` 中移除。`attached_clients` 计数器可能被过度递减。
- **影响**: 断线后Client客户端记录堆积，`list-clients` 显示虚假的已连接Client客户端。

#### Bug E: 无限进程生成（已修复，PR #460）
- **问题**: `status-interval` hook 使用 `-ga`（append）标志时，每次配置重载都会**追加**一个新的 handler 副本，而不是替换。`tmuxpanel` 冻结时反复 "Configuration reloaded"，handler 列表无限增长，每次 tick 触发**所有**已累积的 handler 同时启动 `pwsh.exe`。
- **实际效果**: **~400 个 psmux.exe 进程**，每秒增加 ~1 个，直到系统完全无响应。
- **本项目的关联**: aircontrol 的 `ScreenStreamer` 每 300ms 触发一次屏幕捕获，`TmuxSession.refreshAvailability()` 每 300ms 问一次 `tmux -V`，这些高频调用可能触发类似效应。

#### Bug F: 孤儿回收器误杀（已修复，PR #514）
- **问题**: `reap_orphaned_servers()` 在**每次 psmux 调用时**运行，终止本机上所有当前数据目录无法识别的存活服务器。不同 namespace 的调用会互相 kill 对方的服务器。
- **影响**: 一个只读的 `psmux -L probe list-sessions` 就能杀死机器上所有其他 session。

---

## 3. 代码层面分析

### 3.1 `TmuxSession.kt` — 进程创建无清理

```kotlin
// 每次 ensureSession() 都可能创建新会话
fun ensureSession() {
    val exists = tmuxRun("has-session", "-t", current).exitCode == 0
    if (!exists) {
        val code = tmuxRun("new-session", "-d", "-s", current).exitCode
        check(code == 0) { "failed to create tmux session '$current'" }
    }
    configureSession(current)
}
```

**问题**:
1. `createSession()` 方法（第 184 行）每次调用都创建一个新 tmux 会话，但**没有对应的 `kill-session` 清理逻辑**
2. 多个Client客户端连接时，每个连接的 `handleClient()` 都会调用 `tmux.ensureSession()`（第 741 行）
3. `switchTo()` 创建新会话后，旧会话**不被杀死**
4. 没有最大会话数限制，没有过期会话回收机制

### 3.2 `DaemonServer.kt` — Client客户端连接无上限节流

```kotlin
// 第 703 行
if (clients.size >= MAX_CLIENTS) { ... }
```

`MAX_CLIENTS = 8`，但每个Client客户端连接都会触发 `ensureSession()` + `pushLoop()` + `watchLoop()`。`watchLoop()` 每 2 秒探测一次接入层，`pushLoop()` 每 300ms 推画面。

**问题**: 虽然有 8 个连接上限，但实际观察到的连接数远超此限（可能是旧连接没被正确清理）。

### 3.3 `GdiCapturer.kt` — GDI 资源持续消耗

```kotlin
// 每帧创建一个 GDI 捕获，但 capture() 内部有打印日志
println("[daemon] GDI #$n 进 ✓")
// ... 捕获 ...
println("[daemon] GDI #$n 出 ✓（${System.currentTimeMillis() - enterMs} ms）")
```

**问题**:
1. `ScreenStreamer` 以 5fps 持续调用 `capture()`，每帧产生 2 行日志
2. 实测一帧约 400ms，5fps 请求会在单线程队列里越堆越多
3. `captureInFlight` 原子布尔变量尝试防止重叠，但队列积压仍然存在
4. GDI 对象（`screenDc`, `memDc`, `bitmap`）虽然"全程一个"，但频繁调用仍消耗资源

### 3.4 `PtySession.kt` — Shell 进程不断 spawn

```kotlin
fun tmuxAttachCommand(sessionName: String): List<String> =
    listOf(Tmux.executable() ?: "tmux", "-u", "new-session", "-A", "-s", sessionName)
```

**问题**: 每次 `PtySession` 创建都调用 `tmux new-session -A -s`，如果 tmux server 已经存在则 attach，否则新建。但 aircontrol 的多个实例可能各自创建独立的 tmux server。

### 3.5 `service.log` — GDI 循环证据

日志显示 `GDI #1 进 ✓` 到 `GDI #1392+ 出 ✓`，编号持续递增。这证明：
1. 屏幕捕获循环确实在持续运行
2. 每帧约 50-560ms（正常 400ms，但有波动）
3. 循环没有停止迹象（至少 1392+ 帧）

---

## 4. 问题总结

### 4.1 进程泄漏链

```
1. Client客户端连接 → handleClient() → ensureSession() → tmux new-session
2. 旧会话不被 kill → tmux server 累积
3. 每个会话关联 PowerShell + conhost
4. GDI 截图循环 5fps 持续消耗 CPU
5. watchLoop 每 2 秒探测 → 不断 spawn 新进程
6. 没有进程生命周期管理 → 泄漏累积
7. 最终结果: 400+ 进程，CPU 58%+，系统卡死
```

### 4.2 psmux 侧 Bug（本项目无法控制但受影响）

| Bug | 影响 | 状态 |
|-----|------|------|
| 暖服务器生成竞赛 (#444) | 并发 spawn 产生孤儿进程 | 已修复 |
| TerminateProcess 反转 (#445) | 杀进程操作失败 | 已修复 |
| 退出进程树孤儿 (#445) | shell 退出后子进程泄漏 | 已修复 |
| 幽灵Client客户端 (#434/#435) | 断线后记录堆积 | 已修复 |
| 无限进程生成 (#459/#460) | hook 叠加导致 spawn 风暴 | 已修复 |
| 孤儿回收器误杀 (#510) | 跨 namespace 杀进程 | 已修复 |

### 4.3 aircontrol 侧问题

| 问题 | 严重度 | 说明 |
|------|--------|------|
| tmux 会话无清理 | **高** | `createSession`/`ensureSession` 只建不杀 |
| 多Client客户端并发 ensureSession | **高** | Windows 上 psmux 首次启动慢，卡住事件循环 |
| GDI 捕获循环持续运行 | **中** | 5fps 无暂停机制 |
| `refreshAvailability` 高频调用 | **中** | 每 300ms 问 `tmux -V`，实测注释自己承认是"拒绝服务" |
| 多个 Java daemon 实例 | **中** | 观察到 6 个 java.exe，说明服务被重复启动 |
| 权限文件 Windows 不兼容 | **低** | `setPosixFilePermissions` 在 Windows 上是 no-op |

---

## 5. 建议修复

### 5.1 立即缓解（手动操作）

```bash
# 1. 杀掉所有泄漏进程
taskkill /F /IM tmux.exe
taskkill /F /IM powershell.exe

# 2. 杀掉多余的 daemon 实例（保留最新的一个）
# 保留 PID 最新的 java.exe，杀掉其他

# 3. 如果要彻底重启
taskkill /F /IM java.exe
taskkill /F /IM node.exe
```

### 5.2 代码修复建议

#### 修复 1: 添加 tmux 会话生命周期管理
```kotlin
// TmuxSession.kt — 添加会话清理
fun destroySession(name: String) {
    tmuxRun("kill-session", "-t", name)
}

// ensureSession 中加入最大会话数检查和清理
fun ensureSession() {
    val sessions = listSessions()
    if (sessions.size > MAX_SESSIONS) {
        // 杀死最旧的会话
        sessions.sortedBy { it.name }.take(sessions.size - MAX_SESSIONS)
            .forEach { destroySession(it.name) }
    }
    // ... rest
}
```

#### 修复 2: 降低 `refreshAvailability` 调用频率
```kotlin
// 不要在每 300ms 的推流循环里问 tmux -V
// 改为只在需要时调用，或缓存结果更久
```

#### 修复 3: 添加 GDI 采集暂停机制
```kotlin
// 当没有Client客户端连接时，停止 GDI 采集循环
if (clients.isEmpty()) {
    // 暂停 captureExecutor
}
```

#### 修复 4: 确保 daemon 单实例运行
```kotlin
// 启动时检查是否已有实例，有则退出或通信
// 当前观察到 6 个 java.exe，说明缺少单实例保护
```

#### 修复 5: 升级 psmux 到最新版
当前使用 v3.3.8，最新版已修复上述多个泄漏 bug（PR #444, #445, #435, #460, #514）。

---

## 6. 结论

**是的，这个项目存在 bug 导致进程泄漏。**

主要原因是：
1. **psmux 本身的多个进程管理 bug**（已在新版本修复，但本项目仍使用 v3.3.8）
2. **aircontrol daemon 缺少 tmux 会话的生命周期管理**（只创建不销毁）
3. **多个 daemon 实例同时运行**（观察到 6 个 java.exe），互相竞争资源
4. **GDI 截图循环 5fps 无暂停机制**，即使没有Client客户端也在持续消耗 CPU

这些 bug 的组合效果就是：每来一个Client客户端连接就创建一组新进程（tmux + PowerShell + conhost），旧进程不清理，GDI 循环持续跑，最终 400+ 进程把系统拖死。

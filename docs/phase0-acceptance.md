# Phase 0 验收报告

> 验收口径（[roadmap.md](roadmap.md)）：**一张截图 + 一条命令回显，在双端真实链路上稳定复现，即胜利。**
> 执行时间：2026-09-09。全部结果来自实测，不是「应该能跑」。

## 1. 结论

**Phase 0 达成。** Client客户端（Android 模拟器）在 macOS 与 Linux 两种Server服务端上都跑通了
「发命令 → Server服务端执行 → 手机渲染」，截图在 macOS 上正常、在无桌面 Linux 上按约定降级。

## 2. 链路矩阵（实测）

| Client客户端 | Server服务端 | 命令回显 | 截图 | 证据 |
|---|---|---|---|---|
| Kuikly App（emulator-5554） | macOS daemon | ✅ `echo hello-from-emulator` | ✅ 显示真实桌面 | 手机截图 + daemon 日志 |
| Kuikly App（emulator-5554） | Linux 容器 daemon | ✅ `echo cross-os-from-app` | ⚠️ 降级 `E_SCREENSHOT` | 手机截图 + 容器内日志 |
| PocSmoke（JVM，macOS） | macOS daemon | ✅ | ✅ 684KB PNG | CLI 输出 |
| PocSmoke（JVM，macOS） | Linux 容器 daemon | ✅ | ⚠️ 降级 | CLI 输出 |

Linux 端无桌面，截图按 [architecture.md](architecture.md) 第 3 节屏幕捕获矩阵
降级为 `E_SCREENSHOT`，Client客户端提示「无桌面环境时属预期降级」，**终端链路不受影响**。

## 3. 逐项对照 roadmap

| Phase 0 要求 | 状态 | 说明 |
|---|---|---|
| 硬编码 IP 打通（不搞自动发现） | ✅ | Client客户端连接参数（主机/端口/PIN）可输入，模拟器用 `10.0.2.2`、真机填 Tailscale IP |
| Kuikly 终端渲染 | ⚠️ 达标但**底座要换** | 当前是**等宽 `Text` 套 `Scroller`**——能「看」，不能「用」。Phase 1 必须换成 PTY 字节流 + 真终端模拟器，分析见 [terminal-pipe-design.md](terminal-pipe-design.md) |
| Robot 截图 → Base64 → Image 显示 | ✅ | daemon 截 PNG → base64 → Client客户端 `Image.src("data:image/png;base64,…")` |
| 另拿 Linux/容器验证纯终端连通 | ✅ | 用**真实Client客户端**验证（见上表第 2 行） |

## 4. 自动化验证

```bash
./gradlew clean test          # 22/22 通过（daemon E2E 5 + client 17）
cd app && ./gradlew :androidApp:assembleDebug   # APK 5.8M
```

`DaemonE2ETest` 覆盖：pin 认证、prompt 经真 tmux 回显、ping/pong、错 pin 关闭、
脏帧不中断事件流、截图有界响应（真 PNG 或按约定降级）。

## 5. 已知边界（不影响 Phase 0 达成）

- **截图在 Gradle 测试 JVM 里会降级**：macOS 下测试 JVM 拿不到 WindowServer，
  AWT Robot 永久阻塞。daemon 已加 5s 超时兜底，正向路径由 PocSmoke 与模拟器实测覆盖。
- **终端暂无彩色**：daemon 推的是带 ANSI 的全量画面，Client客户端 Phase 0 先剥离转义，
  彩色渲染属 Phase 1。
- **无自动重连**：断线落 `Closed`，重连状态机属 Phase 2（[protocol.md](protocol.md) 第 4 节）。
- **明文 `ws://`**：Phase 0 走 Tailscale/局域网，Android 侧已放行；Phase 1 收紧为 `wss://`。

## 6. Phase 1 增量：审批往返（2026-09-10）

Phase 0 验收之后，按 [integration-strategy.md](integration-strategy.md) 落地了接入阶梯的**两边**：

| 链路 | 结果 | 证据 |
|---|---|---|
| Claude Code `PreToolUse` 钩子 → daemon → **手机审批卡片**（完整命令文本）→ 点批准 → 钩子拿到 `allow` | ✅ | emulator-5554 实测 + 6 个自动化用例 |
| 手机点拒绝 → 钩子拿到 `deny` | ✅ | 自动化用例 |
| 无手机 / 断线 / 超时 → 返回 `{}`（没意见），交还 CLI | ✅ | 自动化用例 + 钩子脚本实测 |
| L4 兜底不弱于实施前 | ✅ | 29 个用例全绿 |
| 接入层对用户可见、按能力适配 | ✅ | 状态栏 `已连接 · claude-hooks` |

安装方式见 [daemon/hooks/README.md](../daemon/hooks/README.md)。

### 6.1 通知 + 前台保活（2026-09-10）

| 能力 | 结果 |
|---|---|
| App 在后台（按了 Home）时，审批请求仍能**推送到通知栏** | ✅ 实测 |
| 点通知**深链**回 App，且**连接与待批审批都还在** | ✅ 实测 |
| 智能体退出时通知（`agent_state`，ADR-6 进程观测） | ✅ 自动化用例 |
| 前台服务保住进程（`isForeground=true`） | ✅ 实测 |

联调挖出并修掉两个真问题：前台服务的通知通道未建就 `startForeground`
（系统判「坏通知」直接崩）；**会话归页面持有**——Activity 被系统回收再回来
就断连，已提到应用级（`AirClient`），页面只做订阅者。后者正是保活的实质。

## 7. 复现步骤

> 完整的编译、运行、调试信息见 [deployment.md](deployment.md)。

```bash
# Server服务端（二选一）
./gradlew :daemon:installDist
./daemon/build/install/daemon/bin/daemon --ws-port 8080 --pin 1234 --session aircontrol
# 或 Linux 容器：见 dev-environment.md 第 6 节

# Client客户端
cd app && ./gradlew :androidApp:assembleDebug
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
# 启动 App → 填 主机/端口/PIN → 连接 → 输入命令 → 截图
```

模拟器搭建见 [dev-environment.md](dev-environment.md) 第 9 节。

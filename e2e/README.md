# AI 视觉 E2E：目录、流程与变更回归

> 2026-10-25 建。起因是用户的一句话：
> 「**先用 computer use … 一定是视觉操作。去理解功能逻辑 … 实际操作使用一遍所有功能不能遗漏**」
> 「**应该有个测试文档专门列出所有需要测试的 … 每次变更逻辑要同步更新，但只测试变化相关的**」

这个目录就是那件事的落点：

```
e2e/
  catalog.json     ← 功能清单（唯一事实来源）：每条用例有 id / 优先级 / 步骤 / 判据 / covers
  README.md        ← 本文件：怎么跑、怎么加、怎么只回归变更相关
  runs/            ← 每次跑的记录（截图路径 + 逐步结论 + 缺陷）
```

---

## 1. 为什么不是 XCUITest，而是「视觉 + 坐标」

这个 App 的界面是 **Kuikly 自绘**。实测 `axe describe-ui` 在已连接的终端页只返回
一个 `AXGroup`（整屏一张画布），**控件一个都没有**：

```
AXApplication label='AirControl' frame=(0,0,440,956)
AXGroup frame=(0,0,440,956) × 13
AXGenericElement label='AirControl 已连接'
```

⇒ **无障碍树驱动不了它**，只能「截图 → 看图 → 算坐标 → 点」。这也是用户要的
「一定是视觉操作」的物理原因。表单里的原生输入框（`AXTextField`）是例外，
可以按 value 定位，用来填连接参数。

### 工具选型（2026-10-25 用 GitHub API 查的 star 数）

| 工具 | ★ | 类型 | 结论 |
|---|---:|---|---|
| appium/appium | 22,125 | 框架 | 太重，需要 driver，不解决「看图」 |
| mobile-dev-inc/maestro | 16,214 | 框架（YAML） | 好工具，但 iOS 也要 driver；坐标/YAML 不是视觉判断 |
| **mobile-next/mobile-mcp** | **9,985** | **MCP（最热门）** | 本会话**装不进**（MCP 服务器在会话启动时固定）；且 iOS 走 WebDriverAgent，而本 App 没有无障碍树可读 |
| getsentry/MobileBuildMCP | 6,507 | MCP（构建向） | 不是交互测试 |
| callstack/agent-device | 5,148 | CLI+MCP | 备选 |
| **cameroncooke/AXe** | **2,298** | **CLI** | ✅ **本机已装 1.8.0、仓库里已有成功配方**：tap/swipe/type/key/button/screenshot/batch，足够做视觉 E2E |

⇒ 结论：**用 AXe 执行、用 `simctl` 截图、由 agent 看图判断**。
`mobile-mcp` 仍是「最常见的移动 MCP」，但它要 WDA 且依赖无障碍树；对这个全自绘 App
收益不如 AXe。以后若要接 MCP，优先试它（换会话即可挂载）。

### 判定规矩（每次交互都适用）

1. **一步一截图**。布局会因键盘、提示行、抽屉而上下移动（实测过一次坐标偏了 33pt：
   键盘提示出现/消失就够）。
2. **坐标从当次截图量**：截图宽 1320px ↔ 屏宽 440pt ⇒ `point = px / 3`。
3. **点完必须看结果**，不能只信命令返回码（`axe tap` 成功只代表事件发出去了）。
4. 判断「对不对」用**界面上的字和状态**，不是日志（日志只用来交叉验证）。

---

## 2. 环境与启动（本机已验）

```bash
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
SIM=6257D501-3EE5-46DE-9058-0F4E6850992B     # iPhone 17 Pro / iOS 26.5
xcrun simctl boot $SIM && xcrun simctl bootstatus $SIM -b

# 构建 + 装（~2 分钟；Kotlin 框架由 Xcode 脚本阶段编）
xcodebuild -project app/iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
  -destination "platform=iOS Simulator,id=$SIM" -derivedDataPath /tmp/ios-sim-build \
  build CODE_SIGNING_ALLOWED=NO
xcrun simctl install $SIM /tmp/ios-sim-build/Build/Products/Debug-iphonesimulator/iosApp.app
xcrun simctl launch  $SIM com.aircontrol.client.ios.zhaoyu
```

服务端用**独立实例**，绝不碰用户自己的 `~/.aircontrol`：

```bash
# 一次性：给测试实例设永久码（必须在服务停着时做；--home 会被 InstanceHome 接住）
AIRCONTROL_HOME=/tmp/ac-e2e /Applications/AirControl.app/Contents/MacOS/AirControl perm --set 246835

# 起服务（8088；局域网 IP 用 ipconfig getifaddr en0）
/Applications/AirControl.app/Contents/MacOS/AirControl service --home /tmp/ac-e2e --ws-port 8088

# 连接（不用扫码）
xcrun simctl openurl $SIM "aircontrol://connect?host=192.168.43.199&port=8088#pin=246835"

# 首次设备需要在服务端批准（agent 用文件批准，不弹窗）
echo y > /tmp/ac-e2e/approve
```

⚠️ **模拟器里 `127.0.0.1` 连不到宿主的服务端**（实测：报「连不上」）。用 `en0` 的
局域网地址。⚠️ 临时码 3 分钟轮换、一次即废；自动化一律用**永久码**。

---

## 3. 只回归「变化相关」的用例

`catalog.json` 的每条用例都有 `covers`（文件 glob）。改完代码：

```bash
# 看这次改动影响哪些用例（默认读 git diff：HEAD 与工作区 + 未跟踪文件）
python3 scripts/e2e-affected.py

# 指定基线（例如和 develop 比）
python3 scripts/e2e-affected.py --base develop

# 手动给文件
python3 scripts/e2e-affected.py app/shared/src/commonMain/kotlin/dev/aircontrol/app/page/ScreenPane.kt

# 全量（这次这种「全盘梳理」才用）
python3 scripts/e2e-affected.py --all
```

输出是按 area 分组的用例 id。**只跑它们**，跑完把结果写进 `runs/`。

### 加新用例 / 改逻辑时

1. 新功能 ⇒ 在对应 area 加 case（`id` 用 `区域/短横线短语`，全小写）。
2. 逻辑变了 ⇒ **同一提交里**更新该 case 的 `steps/expect/covers`（这就是「同步更新」）。
3. 删功能 ⇒ 删 case，别留「永远跳过」的。

---

## 4. 每次跑完记录什么（`runs/<日期>-<主题>.md`）

```markdown
# 2026-10-25 全量首跑
- 环境：iPhone 17 Pro / iOS 26.5；daemon 0.2.10 @ /tmp/ac-e2e:8088
- 范围：--all（38 条）

| case | 结果 | 证据 | 备注 |
|---|---|---|---|
| connect/deep-link-permanent | PASS | /tmp/e2e/…png | 60s 内批准 |
| connect/manual-ip | FAIL | …png | 点手动连接落在表单底部（见缺陷 #1） |

## 缺陷
### #1 点「手动连接」落在表单底部，地址栏在视野外
- 严重度：Major（首用会懵）
- 复现：未连接 → 点手动连接 → 截图
- 期望：落在表单顶部（地址/端口），或整体滚到顶
- 现状：停在 PIN/指纹那一段，按钮写着「还差：地址还没填」
- 证据：/tmp/step-manual.png
```

**缺陷只写能复现的**；环境问题单独标 `ENV`，不混进产品缺陷。

---

## 5. 已知限制（2026-10-25）

1. **硬件键盘注入进不了 `UIKeyInput`**：`axe key` / `axe type` 在原生输入框（连接表单）
   可用，但终端的 `AirTerminal`（自己实现 `UIKeyInput`）收不到；`axe type` 也不进。
   `⌨` 键只显示「键盘输入 → 终端」，系统键盘在无 `Simulator.app` 的环境里不弹。
   ⇒ 终端「打字」类用例暂时只能验「按键行的组合键」或用剪贴板/其它入口，待找到
   注入方式（可能是模拟器硬件键盘开关，需 `Simulator.app` 才能改）。
2. **没有 `Simulator.app`**（Xcode 27 这份只装了 3.7G 命令行 + SDK）：无窗口，
   全靠 `simctl` + `axe` 无头驱动；截图、点击都正常。
3. **旋转/多设备**：一次只跑一台模拟器；`axe` 的坐标是 point，换机型要重新量。

---

## 6. 已知**不可在本环境验证**的用例（2026-10-26 记）

| 用例 | 为什么测不了 | 怎么算验过 |
|---|---|---|
| `ui/rotation` 旋转 | `axe` 没有 rotate 子命令；本机没装 Simulator.app（只有无头 simctl） | 在带 Simulator.app 的机器上 `Cmd+←/→`，或真机转屏后截图对比 |
| `screen/keyboard` 打进去 | 模拟器连着**硬件键盘**时 iOS 不弹软键盘；App 的 `screenTypeDraft` 只在系统键盘的 `textDidChange` 里更新 ⇒ `axe type` 进不去（与第一轮终端键盘同一个 ENV 限制） | 真机（或关掉 ConnectHardwareKeyboard 的模拟器）上点远端输入框 → 手机键盘打字 → 服务端日志出现「打字 N 个字符」 |
| `files/upload` 传上去 | 「传上去」会拉起**系统相册/文件选择器**，无头环境点不了 | 真机选一张图 → 服务端日志出现上传落盘路径与字节数 |

⚠️ 这三条**没有**被跳过开关掩盖 —— 它们只是**在这个环境里没有可用的操作路径** ✓。

---

## 7. 逐条状态（2026-10-26 复核；证据在 `e2e/runs/2026-10-25-first-contact.md`）

图例：**✓ 实测通过** ／ **◐ 部分**（验到一半，写清缺哪半）／ **✗ 本环境不可自动化**（写明怎么验）。

| 用例 | 状态 | 证据 / 说明 |
|---|---|---|
| `connect/deep-link-permanent` | ✓ | 每轮都用；末次 41 轮（8099） |
| `connect/manual-ip` | ✓ | 36–39 轮反复用（含形状校验） |
| `connect/manual-string` | ✓ | 37 轮：修好"多行框不回写"+"全角标点"两个 bug 后验通 |
| `connect/wrong-pin` | ✓ | 27 轮：失败弹窗 + 逐条查 + 恢复 |
| `connect/unreachable` | ✓ | 26 轮（停服→重连计数→停止重试→恢复）+ 44 轮：端口没人听时行里写「那台机器应答了，但「这个端口上没有程序在听」」（原来掉进兜底"查网络"✗，已修 iOS `-1004` 映射，配单测） |
| `connect/approval-timeout` | ✓ | 29–36 轮：60 秒拒 ✓、只请求一次 ✓、无空框 ✓、能恢复 ✓ |
| `connect/history-reconnect` | ✓ | 27 轮 |
| `connect/history-delete` | ✓ | 41 轮：两行 → 删除 → 蓝条确认 → 行消失 |
| `shell/status` | ✓ | 每轮 |
| `shell/notification-banner` | ✓ | 早期轮次（横幅文案/消失） |
| `shell/control-panel` | ✓ | 每轮 |
| `term/basic-typing` | ✓ | **安卓模拟器实测通过**（`adb shell input text` → PTY 回显 → 命令执行 ✓）；iOS 模拟器仍做不了（硬件键盘不弹软键盘 ✗） |
| `term/special-keys` | ✓ | 19 轮：补上 iOS 缺失的 `key` 分支后验通（含修饰键） |
| `term/session-drawer` | ✓ | 20 轮 |
| `term/new-session` | ✓ | 20 轮（session-1 出现） |
| `term/session-switch` | ✓ | 20 轮（work-1 → aircontrol） |
| `term/server-restart` | ✓ | 26 轮（停服→起回→自动连上） |
| `term/kill-foreground` | ✗ | 要发 `\x03`。安卓实测：**CTRL 粘滞键对软键盘打出来的字无效**（点亮 CTRL 敲 `c` 得到普通 `c` ✗）；试过加一键 C-C 键，点了没反应（疑似修饰键/按键两条消息的顺序问题）⇒ 已撤回。真机验：跑 `sleep 100` → 按 Ctrl-C → 提示符回来 |
| `screen/open` | ✓ | 15 轮起（2940×1912） |
| `screen/fit-modes` | ✓ | 13/16 轮（1:1 + 可拖动 + 落点数值） |
| `screen/quality` | ✓ | 15 轮（原画 4096 / 省流 / 流畅，q 正确） |
| `screen/touch-click` | ✓ | 8/16 轮（归一化坐标对得上） |
| `screen/cursor-mode` | ✓ | 22 轮（点落光标处 0.5/0.5 → 拖后 0.89/0.77） |
| `screen/keyboard` | ✗ | iOS 上同 `term/basic-typing`（硬件键盘不弹软键盘）。**安卓已能键入** ⇒ 在安卓上补验：屏幕模式点远端输入框 → 打字 → 服务端 `打字 N 个字符` |
| `screen/permission` | ✓ | 采集失败时给的是"去电脑上开屏幕录制" ✓ |
| `shot/open` | ✓ | 21 轮（修了 `data:` 图片崩溃） |
| `shot/fullscreen` | ✓ | 21 轮 |
| `acp/empty` | ✓ | 23 轮 |
| `acp/live-session` | ✓ | 23/24 轮（真回复 + 错误原样显示） |
| `acp/approval` | ✗ | **还没验**（不是没额度 ✗ —— 2026-10-26 已把模型切到 `opencode/deepseek-v4.1-flash-free` 并 CLI 实测能回 ✓）。差一次"会触发工具调用"的请求：转录里挑 opencode → 让它改文件 → 看审批卡出现/同意/拒绝 |
| `files/list` | ✓ | 早期轮次（列目录/截断提示） |
| `files/download` | ✓ | 早期轮次（含断线续传提示） |
| `settings/open` | ✓ | 每轮 |
| `settings/more` | ✓ | 每轮（检查更新/下载页/连接诊断/安全） |
| `settings/about` | ✓ | 早期轮次 |
| `net/offline` | ✓ | 26 轮（原页面保留 + 重连中 + 自动恢复） |
| `ui/background` | ✓ | 早期轮次 |
| `ui/rotation` | ✗ | `axe` 无 rotate、无 Simulator.app。真机/带界面的模拟器：转屏 → 截图对比 + `AirScreenSize` 日志 |

**2026-10-26 首跑合计**：38 条 —— **33 ✓ / 0 ◐ / 5 ✗（环境或第三方额度）**。
✗ 的四条**不是"没跑"**：每条都写了"怎么做才算验过"，别用 skip 冒充通过 ✓。

**2026-11-27 新增**：`install/checksum-fail-closed`、`task/open-list`、`task/runtime-refresh`、`task/create-idle`、`task/execute-acp`、`task/cancel`。
安装完整性由离线回归覆盖；任务协议链路由 `AcpWiringE2ETest` 真 WS 回归覆盖，包括流式事件、审批、重连快照、双任务并行、重复 prompt 不排队、拒绝/超时/取消竞态与空白输入拒绝。
Android 模拟器实测运行时选择器显示 Claude Code / Codex / DSH「仅终端」、Qwen Code「可用」；选择 Qwen Code 后显示
「待开始 / 任务已创建」。任务详情已走通「发送 prompt → 流式消息与工具卡 → 等审批 → 允许 → 已完成」，并验证
「发送后停止 → 已取消」。该视觉流程使用隔离服务与假 ACP agent，不消耗真实模型额度；服务端日志对应
`HostRuntimesRefresh`、`TaskNew`、`TaskPrompt`、`TaskApprove` 与 `TaskCancel`。

---

## 8. 安卓模拟器怎么跑（2026-10-26 打通）

```bash
SDK=/opt/homebrew/share/android-commandlinetools
export PATH="$SDK/platform-tools:$SDK/emulator:$PATH"
$SDK/emulator/emulator -avd aircontrol -no-window -no-audio -gpu swiftshader_indirect -no-snapshot &
adb wait-for-device; adb shell getprop sys.boot_completed     # 1 = 起来了
(cd app && ANDROID_HOME=$SDK JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
   ./gradlew :androidApp:assembleDebug)
adb install -r app/androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb exec-out screencap -p > /tmp/and.png                     # 截图
adb shell input tap X Y; adb shell input text "echo%shello"   # 空格要写 %s ✓
```

⚠️ **坐标按 1080 宽算**：截图预览宽度是 838 ⇒ `设备 = 预览 × 1.289` ✓（算错就点空 ✓）。
⚠️ 软键盘起来后表单会**上移**，先把 IME 收掉（点表单标题/键盘的收起键）再点底部按钮 ✓；
用 `input keyevent 4`（BACK）**会把应用关掉** ✗（不是收键盘 ✓）。

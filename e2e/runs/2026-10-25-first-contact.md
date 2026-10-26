# 2026-10-25 首次打通（视觉 E2E 底座）

- 环境：iPhone 17 Pro / iOS 26.5（`6257D501-…`，无 Simulator.app，纯 `simctl` + `axe`）
- 服务端：`0.2.10` @ `/tmp/ac-e2e`，端口 `8088`，永久码 `246835`（**只改测试实例**）
- 范围：本次只打通「配对 → 已连接 → 终端 → 会话抽屉」这条主链，并记录首屏问题；
  完整 38 条在后续轮次按 area 扫。

## 已验证（PASS）

| case | 证据 | 备注 |
|---|---|---|
| infra/headless-sim | `xcrun simctl io … screenshot` 出 1320×2868 | 无窗口也能截图 |
| infra/axe-tap | `/tmp/step-openurl.png` | 点按/滑动在无窗口下生效 |
| connect/deep-link-permanent | `/tmp/step-connected.png` | 先报「请在电脑上点同意」，`echo y > approve` 后进入主界面 |
| term/attach | `/tmp/step-reboot.png` | 重启模拟器后自动重连，终端打出第二个提示符 |
| term/session-drawer | `/tmp/step-menu3.png` | ☰ 打开会话抽屉：设备卡、aircontrol/work-1..3、+新建会话、设置、关闭 |
| shell/notification-banner | `/tmp/step-connected.png` | 横幅可见（但是否该可见见缺陷 #3） |

## 缺陷（按严重度）

### #1 点「手动连接」落在表单**底部**，地址栏在视野外 — Major
- 复现：未连接首页 → 点【手动连接】→ 截图 `/tmp/sim-manual.png`
- 现状：直接停在「连接码（PIN）/证书指纹」那一段，上面地址/端口被滚出视野；
  按钮灰着写「还差：地址还没填」。
- 期望：落在表单顶部（地址、端口），或整卡滚到顶；否则第一次用的人不知道要往上滑。
- 备注：第二次进入时（`/tmp/step-back.png`）同样停在底部 —— **像是记住了滚动位置**。

### #2 地址栏不校验，脏值直接拿去连 — Minor
- 复现：地址栏里是 `127.0.0.180883015`（我连点导致），界面照样进入「连接中…」并报
  「连不上」。
- 期望：明显不是 IPv4/域名的值，在失焦时就提示；至少不要显示成正常可连接状态。

### #3 通知权限已给，横幅仍说「通知被关了」— 待复核（可能是真 bug）
- 复现：首次连接弹系统通知授权 → 点【允许】→ 重启 App/模拟器 → 横幅仍在
  （`/tmp/step-reboot.png`、`/tmp/step-connected.png`）。
- 需要证据：系统设置里 AirControl 的通知是否确实开启；App 检测用的是哪个 API。
- 若是检测错了 ⇒ 用户会一直看到一条假的「开启」提示（和当年「权限明明开了还提醒」同族）。

### #4 终端：点了不聚焦 / 系统键盘不弹（ENV 待定）
- 复现：点终端区域 → 只滚动，不出现键盘；按 `⌨` 只出现「键盘输入 → 终端」提示；
  `axe key`/`axe type` 的字符进不去（但在原生输入框里可用）。
- 判断：先按**环境限制**记（`Simulator.app` 缺失、硬件键盘开关改不了），
  待换一台有完整 Xcode 的机器或用真机复核；不要直接当产品 bug 修。

### #5 Kuikly 全自绘 ⇒ 无无障碍节点 — Major（已知，见 UI 审计 #1）
- 证据：`axe describe-ui` 在已连接页只返回 13 个 `AXGroup`，没有任何控件。
- 影响：读屏、系统级自动化都拿不到；本 E2E 只能视觉+坐标。

## 环境备忘（踩过的坑）

- 模拟器里 `127.0.0.1:8088` → **连不上**；要用 `en0` 的局域网地址。
- 临时码 3 分钟轮换、一次即废；**自动化必须用永久码**。
- `perm --set` 会用 `InstanceHome`：`AIRCONTROL_HOME=/tmp/ac-e2e … perm --set` 是安全的；
  不加环境变量会写用户的 `~/.aircontrol`（**别这么干**）。
- 键盘提示行出现/消失会让底部按键行整体移动约 33pt ⇒ 每次点之前重新截图量坐标。
- 连接表单的四个输入框是原生 `AXTextField`（带 frame）；可以用 value/坐标精确点，
  但**键盘弹出后页面会自动滚动**，点第二个字段前必须重新定位。

---

## 追加：屏幕链路的两条硬证据（同一天 21:30 实测）

### #6 画质三档**全都不生效**（原画实际跑 0.72）— Critical
- 现象：顶栏写着「画面 8fps · **原画**」，服务端却在 attach 日志里收到 `q=0.6`：
  ```
  /screen attach 1470x956 @8fps … 画质=0.72（q=0.6）
  /screen 1470x956 @8fps 画质0.72：20 帧 / 3.6 秒 …
  ```
- 根因（一行）：`app/shared/.../screen/ScreenChannel.kt:202`
  ```kotlin
  append("&q=").append(if (quality == "low") "0.5" else "0.6")
  ```
  而服务端 `ScreenQuality.of` 只认 `low` / `normal` / `high`，**数字串一律落到 NORMAL=0.72**
  （`daemon/.../screen/FrameEncoder.kt:118`）。
  ⇒ 原画 high → 0.6 → 0.72；省流 low → 0.5 → **也是 0.72**；三档在服务端完全一样。
- 影响：这是"原画也不清晰"的**直接原因之一**（另一个是采集 1x，见 #7）。
- 归属：**一行客户端 bug**，不是编码器架构；修在 E2E 批次里即可，不必等画质重构。

### #7 macOS 采集按 **1x** 抓（1470×956），不是 Retina 的 2940×1912 — Major
- 证据：服务端 attach 写的是 `1470x956`，`maxWidth=1920` 根本没被用满。
- 根因：`daemon/native/macos/aircontrol_capture.m` 用 `gDisplay.width/height`
  （`SCDisplay` 的单位是**点**），直接当像素设进 `SCStreamConfiguration`。
  ⇒ 2940×1912 的屏只抓了 1470×956，等于**先砍一半**。
- 修法（画质阶段做）：用 `CGDisplayPixelsWide/High(gDisplay.displayID)`（或乘
  `NSScreen.backingScaleFactor`）取像素尺寸，再按 maxWidth 等比缩。
- 影响：即使 q 修好，原画的天花板也只有 1x；结合客户端缩到 493 宽，字一定糊。

### #8 视图 chip 是**多选**，同时开会互相挤
- 实测：先点【截图】再点【屏幕】⇒ 两个视图同时存在，上下分栏；屏幕只剩顶部一条
  （`/tmp/e2e-screen2.png`）。这符合代码注释（"看终端和看屏幕本来就可以同时进行"），
  但**同时开三个视图时没有最大高度/折叠**，屏幕会被挤成一条横带。
- 待定：是否要给"多视图同时开"一个上限或提示；先记进目录的 `screen` 区。

---

## 第二轮：三条修复落地 + 离线自愈实测（2026-10-25 22:40–22:47）

### 已修并**截图验证** ✅

| # | 修复 | 判据（截图/日志） |
|---|---|---|
| 6 | `ScreenChannel` 的 q 改成发 `low/normal/high`（新增 `screenChannelUrl` 纯函数 + 6 条单测） | 服务端日志：`画质=0.92（q=high）`（原画档）——修复前是 `q=0.6 → 0.72` |
| 1 | 「新建连接」落在表单底部 | `/tmp/v-form4.png`：地址/端口/PIN/指纹**全在视野内**，顶部就是地址栏 |
| 3 | 通知横幅每次启动假报 5 秒 | 启动后 3s 截图（`/tmp/v-banner-3s.png`）**没有**「通知被关了」横幅 |

### #1 的真根因（第一版猜错了，记录在此）

不是"Scroller 记住了上次偏移"。仪表化（`println` + `simctl launch --console-pty`）抓到：

```
[ac-e2e] scrollFormToTop: 设 0（content=964.09 view=892.0）
[ac-e2e] scrollFormToBottom 被调用 × 3
```

`LabeledField` 的 `ref { setText(value) }` 每次组合都跑 ⇒ 每个字段触发一次
`textDidChange` ⇒ 而它当时还调 `onTap()` ⇒ **一次开表单 = 三次 `scheduleFormScroll()`**
⇒ 700ms 后把刚设好的 0 又拽回底部。修法：`textDidChange` 里去掉 `onTap()`，
保留 `inputFocus { onTap() }`（键盘挡住按钮才是它要解决的场景）。

### 离线自愈（net/offline）实测 ✅

把测试服务端停掉再拉起：
- 停掉后：顶栏「重连中」+ 琥珀横幅「网络断了·原页面先留着 / 正在自动重连；输入已暂停，
  恢复后会自动继续」+【立即重试】【断开】——**没有踢回首页** ✓（`/tmp/state.png`）
- 服务端起来后：**自动**回到「已连接」，终端/屏幕恢复 ✓（`/tmp/after-reconnect.png`）

### 新工具（本轮为了不再"量坐标"而建）

- `scripts/mac/ocr.swift`：截图 → Vision OCR → 文字 + 像素框
- `scripts/e2e-tap-text.sh`：截图 → OCR → **按文字**点（`--list` 只列候选）
  实测：「控制」「断开」「新建连接」「地址」都能一次点中 ✓
  ⚠️ 踩到两个坑：macOS `mktemp` 不接受 `XXXXXX.png` 这种后缀；脚本里要自己
  `export DEVELOPER_DIR`（否则 `xcrun` 找不到 Xcode）。

### 顺手确认的界面事实（写进 catalog）

- 有连接历史时，首页没有「手动连接」，入口是 **【+ 新建连接】**（首次才有两个大按钮）。
- 点【断开】会弹确认框，明确说「授权会被撤销，下次要重新确认」；取消/断开两个按钮。

---

## 第二轮追加：三档画质实测 + 一个新 Major（2026-10-25 22:54–22:58）

### 三档都真的生效了（q 修复的端到端判据）✅

| 点击 | 服务端 attach（真日志） |
|---|---|
| 原画 | `1470x956 @8fps maxWidth=1920 画质=0.92（q=high）` |
| 省流 | `400x260 @1fps maxWidth=400 画质=0.40（q=low）` |
| 流畅 | `280x182 @10fps maxWidth=280 画质=0.40（q=low）` |

### #13 切档后**旧屏幕流没关**，多个 /screen 并行 — Major

切到省流（22:57:56 attach 400x260 @1fps）之后，服务端**还在**每 20 帧打印
`1470x956 @8fps 画质0.92`（22:58:20、22:58:23）；中间又夹着 `280x182 @10fps`。
⇒ 同一客户端**同时**挂着原画/省流/流畅三条流 ✓，直接后果：
- 流量叠加（顶栏 `↓31.8M`）；
- 顶栏状态行在 `8fps · 省流` / `10fps · 流畅` 之间跳（**最后一条 stats 覆盖**）；
- 省流档顶着「8fps」的标签（用户以为没生效）。

**待查**：切档时旧 `ScreenChannel` 有没有 `disconnect()`；Kuikly 重建原生视图时
旧视图的 `dealloc` 是否兜底断开。修好后的判据：**服务端同一时刻只有一条 `/screen`**
（或旧的那条明确打出 `/screen 收摊`）。

### 其他记下的小问题

- #9 关于页只有一段介绍：**没有版本号、许可、隐私/开源声明、联系方式**（设置页底部有版本 ✓）。
- #10 「更多 → 连接诊断」在刚经历过断线（服务端停了约 6 分钟）后仍显示「还没有断开记录」
  —— 要么只记"非用户主动断开"，要么记录在重连成功后被清掉了；待查。
- #11 设置页收起连接卡片后，**「取消」按钮还孤零零留在页面上**（`/tmp/v-settings.png`）。

**#13 的进一步证据（app 自己的 NSLog，`/tmp/app-stdout4.log`）**：
```
22:57:55.678 建通道用的画质杠杆：maxWidth=400 maxFps=1 quality=low
22:57:55.680 通道复用（key=…|token=）        ← 另一个实例，token 还没到
22:57:55.681 建通道用的画质杠杆：maxWidth=400 maxFps=1 quality=low
22:57:55.681 通道复用（key=…|token=sC5P…）   ← 又一个实例
```
⇒ 同一时刻存在**多个 AirScreen 视图实例**，各建各的通道 ✓；切档后旧的实例
（原画那条）**没有被 dealloc** ⇒ `dealloc` 里的 `[_channel disconnect]` 没跑 ✗。
下一步要查的是：Kuikly 在"换档/换布局"时是否重建了原生视图、旧视图被谁 retain 住。

### #13 已修并验证（2026-10-26 03:25–03:30）✅

三层原因，缺一不可：

1. **同一窗格写了两个 `vif` 分支**（`BodySections.kt`）——聚焦状态一变就卸载重建
   ⇒ 新 `AirScreen` 视图、新通道；改成**每个窗格只有一个 `vif`**，flex 用表达式给。
2. **通道身份键里没有画质杠杆**（`AirScreen.m`）——切档时 key 不变 ⇒ "复用"旧通道，
   新参数不生效；把 `w/fps/q` 并进 key ⇒ 同视图换档走"换通道"（先关旧再建新）。
3. **`disconnect()` 只 cancel、没关 socket**（`ScreenChannel.kt`）——客户端以为断了，
   服务端还在推；改成**先显式 close（带关闭帧），失败再 cancel 会话**。

外加 `didMoveToWindow` 兜底：视图离开窗口就断流（不依赖 dealloc 及时）。

**验证（服务端真日志，切两次档）**：
```
03:29:43 原画 attach 1470x956 @8fps q=high
          ↳ 之后 280x182 的统计【一条都没有】 ✓
03:30:19 省流 attach 400x260 @1fps q=low
          ↳ 之后 1470x956 的统计【一条都没有】 ✓
顶栏：画面 1fps · 省流 ✓（此前那条"省流仍显示 8fps"是旧流 stats 覆盖造成的，
       旧流一关，标签自然就对了 —— 不是独立的标签 bug ✓）
```

---

## 第五轮：后台/前台、转录空态、文件面板（2026-10-26 03:32–03:35）

### 通过 ✅
- **ui/background**：`axe button home` 退到桌面 → `simctl launch` 回来，
  仍在「已连接」，视图/布局/画质/控制面板都保持原样，**没有重新配对** ✓
  （`/tmp/v-bg.png`、`/tmp/v-fg.png`）。
- **acp/empty**：转录视图空态有明确说明（"还没有结构化会话 / 走事件流"）+
  四个已验证 CLI 的入口（Gemini CLI / Qwen Code / OpenCode / Cline）✓（`/tmp/v-transcript.png`）。

### #14 文件面板的路径输入不好用 — Minor（部分未验完）
- 默认路径框是**空的**，只显示「那台机器上的路…」；下面的提示才说
  「只能看工作目录里 (/Users/zhaoyu/Downloads/code/my-aircmd/AirControl)」。
- 输入 `.`（工作目录本身）→ **「没有这个目录」** ✗（相对路径的解析可疑）。
- 输入绝对路径时，iOS 的自动补全气泡会**盖在控制面板上**（`/tmp/v-files4.png`），
  点「列一下」经常被它吃掉；按 Esc 关闭补全时输入框被清空。
- 待办：给一个「列当前工作目录」的默认入口；相对路径 `.` 应等价于工作目录；
  路径输入框的补全不要在面板上方遮挡操作区。

---

## 第六轮：修 #9 / #11 / #14，验成（2026-10-26 03:39–03:42）

| # | 修法 | 判据 |
|---|---|---|
| #11 孤儿「取消」 | `newConnCancelRow` 的条件从 `newConnOpen` 改成 `newConnOpen && connSectionOpen` | 收起连接卡片后设置页**没有**「取消」（`/tmp/r6-settings.png`） |
| #9 关于页太空 | 补三条：`版本 <CLIENT_VERSION>`、源码地址、数据去向 | `/tmp/r6-about.png` 三条都在 ✓ |
| #14 文件面板 | 空路径=工作目录（本来就是这样），把 placeholder 改成「留空 = 工作目录；例：…」 | 留空点「列一下」→ **真的列出工作目录**：`20 个目录 · 13 个文件`，可见 `.git/app/e2e/scripts…`（`/tmp/r6-list.png`） |

⚠️ 顺带修了 E2E 工具自己的一个坑：`e2e-tap-text.sh` 在**没找到**目标文字时，
原来会**复用上一次的候选文件**再点一次（实测连点三次「关于」就是这么来的 ✗）。
现在找不到就**失败退出**，并明说「屏幕上没有 X」（不退化）。

另：关于页那句原来写成「Server 服务端」（多一个空格），已统一成仓库术语「Server服务端」。

### #10 复测：断线仍然**没有**归因记录（2026-10-26 03:43）

现场：`kill` 掉服务端 → App 日志只有重连过程
（`重连尝试 #2/#3/#4 … Could not connect`），**一条 `[acp] 断开归因` 都没有** ✗。
⇒ `recentDrops` 仍是空 ⇒ 「更多 → 连接诊断」还是「还没有断开记录」✗（#10 成立）。

代码线索：`noteDrop` 只在**读循环收尾**与**看门狗超时**里调 ✓；
而"服务端进程被杀 ⇒ 下一次重连直接失败"这条路上，读循环可能是被
`gen != generation` **静默顶掉**的（收尾前就 return）⇒ 谁也没记 ✗。
**已修（2026-10-26 03:52）**：两条一起改 ——
1. `supervise()` 第一轮重连时**兜底记一条**（服务端被杀这条路读循环会被 `gen != generation` 静默顶掉）；
2. `readLoop` 的 `CancellationException` 要**分清是谁取消的** —— Ktor 用它在"会话被关"时抛，
   原来一律当成"我们自己取消" ⇒ 归因只剩一句没用的 `cancelled` ✗。
   现在是：代号没变、也没主动终止 ⇒ 记「socket 被关（多半是对端关闭）」✓。

加了 `noteOutage()`：**同一段断开只记一次**（读循环/看门狗/重连循环谁先发现就用谁）✓。

**复测**：kill 服务端 → 重启 → App 日志恰好 **1 条**归因
`读循环｜socket 被关（CancellationException，多半是对端关闭）`；
设置 → 更多 → 连接诊断 显示
「最近 1 次断开的原因：· 读循环｜socket 被关（…）」（`/tmp/r7-diag.png`）✓

### 第七轮追加：#15 中文键盘把 `.` 变成 `。`；#16 读失败没有提示

**实测现场**（`/tmp/r7-read.png`）：
```
App 里敲的是      README.md
输入框里是        README。md          ← 中文键盘把点折成了句号
服务端日志        看文件失败：找不到：/…/README。md
界面              什么都不显示 ✗（连点三次也没反应）
```
同一件事也解释了 #14 的疑点：敲 `.` 想列工作目录，实际发出去的是 `。` ⇒「没有这个目录」✓。

- **#15 修法**：新增 `files/normalizeFilePathInput()`（只折**标点**：。，、；：（）【】／＼－～），
  `fileRead` / `fileList` / `fileDownload` 发出前统一归一；6 条单测。
  实测：输入 `AGENTS。md` → 服务端按 `AGENTS.md` 读成功，内容显示出来（`/tmp/r7-read5.png`）。
- **#16 修法**：`E_FILE_READ` 原来**没人接** ⇒ 服务端回了「找不到」，界面静默 ✗。
  现在写进 `fileReadError` ⇒ 文件浮层打开并显示原因 +「改一下」按钮
  （`/tmp/r7-read4.png`：`找不到：/…/README.md`）。

---

## 第八轮：下载 ✅、ACP 建会话 ✅、ACP 发送 ✗（#17）

### files/download ✅
留空路径会列工作目录；填 `AGENTS。md`（中文键盘）→ 归一后下载成功：
```
04:08:25 [daemon] 下载：AGENTS.md（11.3 KB，1 块）
App：已存到「…/Documents/AGENTS.md」（11613 字节）
```
⚠️ 小问题：这行"已存到"是**一整行超长路径**，会被键盘的候选条盖住、也超出右边界
（`/tmp/r8-download.png`）——建议换成"已存到 Documents/AGENTS.md"这类短文案 + 可展开详情。

### ACP 建会话 ✅（真 CLI）
点面板里的「OpenCode」：
```
[agent] 起进程：/Users/zhaoyu/.opencode/bin/opencode acp（cwd=…）
[acp] 进程起来了，接下来握手（initialize）
[acp] 会话建好了：ACP v1；可登录：opencode-login；会话恢复 true …
[daemon] ACP 会话就绪：id=ses_… cwd=…
```
转录面板出现「转录 1 条 / ACP v1 …」+「命令 3 个」，输入框与发送键就位 ✓。

### #17 ACP「发送」无反应 — **已定案：不是产品 bug，是输入法没上屏**
复现：点输入框（中心）→ 键盘注入输入 `hello`（截图里框内**确实有 hello**）→ 点【发送】。
现象：
- 输入框被清空、光标还在；
- 转录仍是「1 条」，没有用户那条；
- 服务端**没有任何 ACP prompt**（只有 Ping），也没有错误。
推断（未证）：`ctx.acpDraft` 可能仍为空（`textDidChange` 没更新），
于是 `acpSend("")` 在客户端被 `trimmed.isEmpty()` 静默丢掉 ✗，而按钮**已经清空输入框** ✗。
**探针结论**（`println` 两次，已删）：
```
[ac-e2e] composer textDidChange：""        ← 只有这一条
（输入框里却看得见 hello）
```
—— 中文输入法把 `hello` 当成**正在上屏的拼音**（marked text），Kuikly 收不到
`textDidChange` ✓；**按一下空格提交**之后才来 `textDidChange："hello"` ⇒
`acp 发送：draft=5 字` ⇒ 服务端 `session/prompt` → `ACP 一轮结束：end_turn` ✅
（转录里出现了真回复：`Hello! 👋 How can I help you today? …`，`/tmp/r8-guard1.png`）。

⇒ **产品侧留了一条保护**：`发送` 在"草稿为空且没有图片"时**什么都不做、也不清空输入框**
（原来会把用户正在拼的字一起抹掉 ✗，看起来像"发出去了但丢了" ✓）。

---

## 第九轮：画面三档终于**画出来了**（iOS）

### 修的是什么
「画面」三档以前**只影响触摸换算**（`ScreenTap`），绘制写死 `ScaleAspectFit`
⇒ 点「铺满屏幕」屏幕上什么都不会发生 ✗（本目录第一轮就记了这条）。

`AirScreen.m` 新增 `p_layoutImage`：按 `ScreenTap.toFrameNormalized` **同一套算式**布局
（`scale = min/max/1`、`dw = sw*scale`、`left = (vw-dw)/2 - offX`），
并在**新帧 / fit 变化 / offX/offY 变化 / layoutSubviews** 时重算；
容器 `clipsToBounds = YES` 裁掉超出部分。

### 实测
- **FIT**：整张桌面都在（菜单栏 + Dock + 窗口）✓
- **ORIGINAL**：明显放大（1pt/px；Retina 上等于 3×）—— 只看得见窗口一部分 ✓
  （`/tmp/r9-panel.png` 对比 `/tmp/r9-original.png`）
- **FILL**：算式与触摸一致；本机这块窗格的长宽比刚好和画面接近 ⇒ 肉眼看和 FIT 差不多 ✓
  （要看清裁切得切到「上下」布局或换窗口比例）

⚠️ 记一条语义待定：ORIGINAL 现在是 **1 画面像素 = 1 point**（Retina 上 3×），
与 `ScreenTap` 的 `scale = 1` 一致 ✓；若真想要「1 像素 = 1 屏幕像素」，
得给 `ScreenTap` 加一个 density 参数（两端一起改）—— 放到最后的画质/渲染阶段做 ✓。

### 工具：OCR 会卡死
`e2e-tap-text.sh` 的 Vision OCR 在复杂画面（整张桌面）上**两次卡住不返回** ✗。
已加 **20 秒硬超时**（`perl alarm`）：超时就报"这次不点"，不再把整轮 E2E 挂死 ✓。

### 画面三档：落点与绘制**一致**（探针实测，2026-10-26 04:40）

仪表化 `p_normalizedFromViewPoint`（临时 NSLog，已删）：

| 画质 | frame | view | 模式 | 点 | 归一化 |
|---|---|---|---|---|---|
| 省流 | 400×260 | 410×282 | ORIGINAL | (8, 199.5) | (0.0075, 0.7250) |
| 原画 | 1470×956 | 410×289 | ORIGINAL | (8, 193.0) | (0.3660, 0.5513) |

- 省流时帧只有 400 宽 ⇒ 1:1 画出来几乎正好铺满窗格 ⇒ 三档看起来差不多 ✓（不是没生效）
- 原画时 1470 宽 ⇒ 1:1 就是 3.6 倍 ⇒ 点窗格左缘落在画面 **36.6%** 处 ✓，
  与算式 `(8 - (410-1470)/2)/1470` 完全一致 ✓ ⇒ **画在哪儿、点就落在哪儿** ✓

⚠️ 上一条「ORIGINAL 下 x 映射可疑」是我**误读**（那时画质是省流、帧宽 400）——
   探针一打就清楚了，**不是 bug** ✓。

---

## 第十一轮：画质第一步 —— 采集尺寸与"原画不缩"

### 先纠正一条**事实**：#7「采集只有 1x」在这台机器上**不成立** ⚠️

```
swift -e 'CGDisplayPixelsWide(CGMainDisplayID())'  → 1470×956
CGDisplayBounds                                      → (0,0,1470,956)
```
⇒ **这台 Mac 的桌面本身就是 1470×956**（不是 Retina 的 2940）✓
⇒ `SCDisplay.width` 在这里**恰好等于像素** ✓，采集一直是"原生"的 ✓（#7 是误判）。

但 **Retina 机器上它是错的** ✓（SCDisplay 用点）：所以仍然改成
`CGDisplayPixelsWide/High`（取不到再退回点）—— 对 1x 机器无影响、对 2x 机器修好一半分辨率 ✓。

### 原画不再被二次缩

`ScreenQualityLevel.ORIGINAL.maxWidth`：**1920 → 4096**（服务端允许的上限）。
1920 会把 2940 宽的 Retina 桌面**再缩一次** ✗；4096 则"按桌面真实像素夹住" ✓
（1080p 的机器仍是 1920，不会放大 ✓）。

实测 attach：
```
/screen attach 1470x956 @8fps 采集=screencapturekit（1470x956，maxWidth=4096）；画质=0.92（q=high）
```
⇒ 采集 = 桌面原生 ✓、原画不再缩 ✓。

### 下一步（编码器架构，需要数据再定）

当前是 **64px 瓦片 + 每片 JPEG（q=0.92）**，只发作变化的瓦片。
待量：① 原画下每帧 KB；② 瓦片 vs 整帧的差异；③ 换视频编码（HEVC/H.264）的收益/代价。
这台 1x 桌面上"手机窗格约 1230 设备像素 / 源 1470"⇒ 只缩 1.2 倍，
**看不出糊更多是源分辨率与编码**，得用 Retina 桌面才有说服力。

---

## 第十二轮：把"测不了"的三条写清楚 + 编码器对照计划

### 实测确认测不了（不是没测）
- `screen/keyboard`：点屏幕、按 ⌨、`axe type "hello"` —— 服务端**没有**「打字」记录；
  原因同第一轮终端键盘：模拟器有硬件键盘时 iOS 不弹软键盘，App 的 `screenTypeDraft`
  只从系统键盘的 `textDidChange` 来 ⇒ 注入路径不存在 ✓。
- `files/upload`：会拉系统选择器，无头点不了 ✓。
- `ui/rotation`：`axe` 无 rotate、无 Simulator.app ✓。

三条都写进了 `e2e/README.md §6`（含"怎么算验过"），**没有用 skip 冒充通过**。

### 编码器对照实验（下一轮做）
当前基线（原画 1470×956、q=0.92、64px 瓦片、只发变化瓦片）：
```
20 帧 / 2.8 秒 = 64.4 KB ⇒ 3.3 KB/帧 ⇒ 约 24 KB/秒 @8fps（基本静止）
```
对照项：
1. 整帧 JPEG（1 片）—— 量每帧 KB，确认是否 50× 以上；
2. q 0.92 → 0.95、瓦片 64 → 128 —— 量 KB/帧 + 截图看文字边缘；
3. 视频编码（HEVC/H.264）：只在 1/2 的数据明显不够好时才上（要做 VideoToolbox +
   AVSampleBufferDisplayLayer，是跨端大改）。
判据：**用户可见的"字更清楚"**优先于"流量更小"；静止桌面必须仍然只发变化瓦片。

---

## 第十三轮：原画"清晰"的关键一步 —— 原始尺寸＝1 设备像素 + 可拖动（iOS）

### 病根（比编码器更直接）
「原始尺寸」原来按 **1 画面像素 = 1 point** 画 ✗ ⇒ 3x 屏上等于**放大 3 倍** ✓
⇒ 切到"原始尺寸"看到的是一张**糊掉的大图**，而且**不能拖**、只能看中间一块 ✗
（用户那句"原画也不清晰"很可能就是这个 ✓）。

### 修法
1. **1 画面像素 = 1 屏幕像素**：帧尺寸先 `/ UIScreen.scale` 再算布局
   （1470px → 490pt，几乎正好铺满 410pt 的窗格 ✓）；
   触摸/滚动/拖动**全部用同一套 pt 单位** ✓（`ScreenTap` 收到的 view/frame 单位一致 ✓）。
2. **原始尺寸档：单指拖 = 拖动画布**（原来拖下去是"滚动远端"，本地画布纹丝不动 ✗）；
   边界 `|off| ≤ (dw-vw)/2`，到边就停 ✓；`offX/offY` 直接进 `p_layoutImage` ✓。

### 实测（`/tmp/r13-1to1.png` → `/tmp/r13-1to1pan.png`）
- 1:1 后桌面**几乎正好铺满**窗格、表格文字**清楚可读** ✓（以前是模糊的 3 倍放大）；
- 单指左拖 ⇒ 画布跟着走（Dock 从左边露出来、窗口右移）✓；
- 同一档下点按仍按 `off` 换算 ✓（算式与触摸共用 `offX/offY`）。

⚠️ **Android 还没跟上**（同一套语义 + 拖动）：下一轮补，判据一样"1 像素=1 屏幕像素、可拖"。

---

## 第十四轮：Android 对齐 —— 画面三档的绘制走**共有几何**

### 事实澄清
Android 的 **拖动本来就有**（`TouchGesture` 的 ORIGINAL 平移 + `onPan` 回调）✓，
缺的只是**绘制**：`onDraw` 写死"等比铺满、留黑边" ⇒ 三档点了没反应 ✗（和 iOS 同一个病）。

### 修法
1. 新增共有纯函数 `view/ScreenLayout.kt`：
   ```
   scale = FIT ? min : FILL ? max : 1（ORIGINAL）
   dw = fw*scale; left = (vw-dw)/2 - offX
   ```
   与 `ScreenTap.toFrameNormalized` **同一套算式** ✓；5 条单测（适应留白 / 铺满为负 /
   原始 1:1 / 拖动偏移 / 非法尺寸）✓。
2. Android `onDraw` 改调 `screenLayout(...)`，把 `screenFit` / `screenOffX` / `screenOffY`
   真正用上 ✓；尺寸日志顺手加上 `fit=` 与 `off=`，以后排查"画多大"更直接 ✓。

### 验证程度（**说清没验到的**）
- 共有数学：**单测过** ✓；
- Android 编译：`:androidApp:compileDebugKotlin` **过** ✓；
- **Android 真机/模拟器上的视觉**：本机没有可用设备（`adb devices` 空）⇒ **没验** ✗ ——
  只验到"编译 + 与 iOS 同一套数学"，必须在一台 Android 上再截一次图才算完 ✓。

⚠️ iOS 那边仍是自己的 ObjC 实现（已截图验过）；两边算式一致，
下一步可以让 iOS 也调共有 `screenLayout`，彻底消灭第二份实现。

---

## 第十五轮：高分采集真的成了（2940×1912）+ 带宽实测

### #7 最终修法
上一轮改成 `CGDisplayPixelsWide` **并没有修好**（这台机它也只给 1470×956 ✗）。
正解是**当前显示模式的像素尺寸**：
```
CGDisplayModeGetPixelWidth/Height(CGDisplayCopyDisplayMode(id)) → 2940×1912 ✓
（screencapture 同样是 2940×1912 ✓，可交叉验证）
```
已改 `aircontrol_capture.m`（取不到再退回 SCDisplay 的点尺寸）。

### 中途一次"采集挂了"的真相
改完第一次试 2940 时，App 报 `画面出不来 — Can't create cache file!`。
**不是尺寸上限**：杀掉 App 重开、daemon 用同一份库，`/screen attach 2940x1912` 成功 ✓。
⇒ 那是**旧 App 进程里 SCK 状态已经坏了**（这一轮反复重启/切档把它折腾坏了）✓，
换进程即恢复。这条要记进"排查陷阱"：**画面报 cache file 错时，先重启 App 再怀疑尺寸/权限**。

### 带宽（原画 2940×1912、q=0.92、64px 瓦片、只发变化）
```
20 帧 / 8.7 秒 = 375.7 KB ⇒ 19.2 KB/帧 ⇒ 约 43 KB/秒 @8fps（基本静止的桌面）
```
对比 1470 宽时 ~3.3 KB/帧：**数据量约 6 倍，但绝对量仍然很小**（43 KB/s）✓。
⇒ **高分采集不需要换编码器也能接受**；"字更清楚"这一条已经拿到 ✓。
编码器要不要换（HEVC）留给数据更极端时再议 —— 目前没有证据支持先动它。

---

## 第十六轮：2940 源下复验三档与落点（数值对得上）

| 档位 | 点在哪 | 归一化（服务端日志） | 与算式 |
|---|---|---|---|
| 适应（FIT） | 窗格左缘（屏幕 x=20） | `(0.0195, 0.984)` | 控件左缘在屏幕 x≈12 ⇒ `(20-12)/410 = 0.0195` ✓ |
| 原始尺寸（1:1） | 窗格左缘（屏幕 x=14） | `(0.2929, 0.5455)` | `dw=2940/3=980pt`、`left=(410-980)/2=-285` ⇒ `(2+285)/980 = 0.2929` ✓✓ |

⇒ **画在哪儿、点就落在哪儿**，在 2940×1912 的源上同样成立 ✓
（`/tmp/r16-fit.png` 整张桌面、`/tmp/r16-orig.png` 1:1 裁切 + 可拖）。

### 排查陷阱补一条（写进 `docs/` 时带上）
「画面出不来 — Can't create cache file!」**先重启 App**（旧进程 SCK 状态会坏），
再怀疑尺寸/权限 —— 本轮被它误导了一次（同一份库、换进程就好）✓。

---

## 第十九轮：找到"按键行没反应"的真凶 —— iOS **根本没实现 `key`**

### 真凶（不是坐标，是缺一整条分支）
共有层 `AirScreen.sendKey()` 发的是 `renderView.callMethod("key", payload)` ✓，
而 iOS 的 `hrv_callWithMethod` 只认
`keyframe / inputMode / screen-permission / input-permission` —— **没有 `"key"`** ✗✗。
⇒ 屏幕上那排 **ESC / TAB / CTRL / 方向 / END / PGUP / 历史** 在 iOS 上**点了等于没点** ✓
（上一轮"服务端没日志、远端没反应"就是这么来的 ✓）。
Android 一直在实现它（`"key" -> …`）⇒ 又是"同一份共有层、两端不一致" ✓。

### 修法
`AirScreen.m` 补 `"key"` 分支：载荷两种形态都认（裸名字 `TAB` /
`{"name":"TAB","mods":["shift"]}` ✓，与 Android 逐字一致），
发出 `{"type":"key","name":…,"mods":[…]}`，并打一行诊断。

### 验证（真注入 + 画面变化）
```
App 日志： AirScreen 按键 → Server服务端 TAB
App 日志： AirScreen 按键 → Server服务端 TAB（修饰键 alt）   ← 点 ALT 再点 TAB
截图：前后两张 hash 不同 ✓（TextEdit 里真的插入了制表符）
```
⇒ 普通键与**修饰键组合**两条路都通 ✓。

---

## 第二十轮：会话抽屉 / 新建会话 / 切换会话（真机模拟器实测）

### 通过 ✅
- **抽屉**：终端布局下点 ☰（(103,852)）→「会话」抽屉：设备卡「192.168.43.199 已连接（已连上）」+
  「控制 / +」、会话列表（aircontrol/zsh、work-1..3/node）、+ 新建会话、设置 ✓
- **新建会话**：点「+ 新建会话」→ 设备卡变「新建会话中…」→ 列表顶部出现 **session-1** ✓
  （服务端 `<- SwitchSession`，并出现「会话 session-1 才 N 秒 ⇒ 先不记档」）
- **切换会话**：点 work-1 → 抽屉关、终端换成该会话（`<- SwitchSession` ✓）；
  再切回 aircontrol → 提示符回来 ✓（三次 `SwitchSession` 全在服务端日志里）

### 观察到的一点（先记下，不算 bug）
work-1 是 `node` 会话、当时没有输出 ⇒ 切过去是**一片黑**，没有任何"这个会话是空的"提示 ✓。
对终端来说"空就是空"是对的，但用户可能以为是切失败 —— 可以后续在**空 pane** 上加一行淡提示。

### 按键行坐标（终端布局）
☰ 在 (103,852)；带屏幕视图时整排键会左移（☰ 变到 ≈(58,817)），
**每次点之前要按当次截图量**（这一轮为此白点了几次辅助键 ✓）。

---

## 第二十一轮：点「现在截屏」直接把 App 崩掉 —— Kuikly 的 Image 没人接管

### 现场
点「现在截屏」→ 服务端 `<- ScreenshotReq` ✓ → 截图一回到页面，**进程直接没了** ✓
（模拟器回桌面；App 日志：`*** Terminating app due to uncaught exception
'NSInternalInconsistencyException', reason: 'should expand hr_setImageWithUrl:forImageView:'`）。

### 根因
Kuikly 的 iOS `KRImageView setImageWithUrl:` 在**没人注册 expand 回调**时
**直接 `NSAssert(0, …)`** ✓ ⇒ App 里**任何 `Image(src = …)` 都会崩** ✗。
截图用的是 `data:image/png;base64,…` ✓，正好踩中。
（参考实现里 `KuiklyRenderComponentExpandHandler` 就是干这个的，本仓一直没接 ✓。）

### 修法
`AirScreen.m` 里加 `AirDataImageLoader`（`+load` 时注册为 componentExpandHandler）：
- `data:image/…` → base64/百分号解码成 `UIImage` 直接设上 ✓；
- 其它 URL → `return NO`（不处理，但也不会再断言 ✓）。

### 验证（本轮截图）
```
点头 → 服务端 <- ScreenshotReq → 截图出现在右窗格 ✓（App 仍 ALIVE ✓）
点「截图全屏」→ 整屏显示 + 「关闭」按钮 ✓（ALIVE ✓）
```
⇒ `shot/open`、`shot/fullscreen` 两条**都通过** ✓。

⚠️ 另一条经验：模拟器上「截图全屏」里还能看到 macOS 的「iosApp 意外退出」弹窗
（上一轮崩的那次留下的）—— **验收看的是"有没有图、有没有崩"，不是弹窗里写了什么** ✓。

---

## 第二十二轮：光标模式验通（点落在【光标处】，不是手指处）

### 判据（数值）
1. 先点一下屏格：服务端 `归一化=(0.5, 0.5)` → 屏幕点 `(735,478)` ✓
   —— 手指点在 (350,650)，**点击却落在画面正中** ✓ ⇒ 正是"点 = 在光标处点左键" ✓。
2. 在屏格里从 (200,550) 拖到 (350,620)：App 日志 `手势：单指 pan ✓（光标模式=是）` ✓；
3. 再点一下：`归一化=(0.890, 0.768)` ✓ —— 与拖动位移对得上
   （0.5 + 150/416 ≈ 0.86 ✓；0.5 + 70/~290 ≈ 0.74 ✓）。

⇒ `screen/cursor-mode` **通过** ✓（拖动移光标、点=左键、长按松手=右键的口径都在这条链上）。

### 一条布局教训
三视图同时开（终端＋截图＋屏幕）时，屏格被挤到最下面、触摸很难落准；
**测屏幕/光标先把「截图」关掉**（只留终端＋屏幕），一次就中 ✓。

---

## 第二十三轮：转录页空态 ✓；但**多视图下它被压得太矮**，审批这条路走不进去

### 验到的
- 控制 → 视图【转录】→ 空态正确：「还没有结构化会话」+ 说明 + 已验证的 CLI 列表
  （Gemini CLI / Qwen Code / OpenCode…）✓（`acp/empty` ✓）

### 卡住的（**记成交互问题**，不是"测过了"）
三视图同时开（终端＋截图＋屏幕）时，转录格只剩约 130pt 高：
**CLI 列表被裁掉、条目点不动** ⇒ 起不了结构化会话 ⇒ 触发不了审批卡 ✗。

⇒ 这是真问题 ✓：**用户把转录打开时，界面没有给它让位置**。
建议修法（下一轮）：打开【转录】时自动收起别的视图（或至少把布局切成上下 + 给转录一个最小高度），
并在空态里把"点哪个 CLI"做成**整行可点**（现在下半截被裁掉，点上去没反应 ✓）。

### `acp/approval` 的验收步骤（留给真机/修好之后）
1. 控制 → 视图【转录】→ 点一个带 ✦ 的 CLI（Gemini CLI / OpenCode）→ 起结构化会话；
2. 发一句会写盘/执行命令的提示（例如「在 /tmp 建一个 acp-approval.txt」）；
3. 转录里应出现**审批卡**（工具名 + 详情 + 允许/拒绝）→ 点允许 ✓ 再看工具结果卡；
4. 反例：点拒绝 ⇒ 工具不执行、会话继续 ✓。

---

## 第二十四轮：转录格不再被压扁；审批卡被**第三方额度**挡住

### 修好并验证 ✅
`TranscriptPane` 两个分支都加了最小高度（空态 280、有会话 240，`flex(1f)` 保留）：
- 三视图同开时，转录的空态**完整显示**：Gemini CLI / Qwen Code / **OpenCode** / Cline / Codex
  五行全都露出来、都能点 ✓（上一轮是"被裁掉、点不动" ✗）；
- 点 OpenCode → 会话起来了：`转录 4 条`、`命令 3 个`、历史回复（Hello! 👋…）都在 ✓；
- 输入框能聚焦、能打字（注意：**中文输入法会把英文变成候选词** ✗ ——
  先打英文再按 Return(40) 提交，才不会选中候选；空格(44) 会选第一个候选 ✓）；
- 点发送 → 输入框清空、转录里出现新事件 ✓。

### 卡住的：`acp/approval` 触发不了（**不是我们的 bug**）
发「run bash mkdir -p /tmp/acp-approval-test」后，agent 回的是：
```
Internal error: Free usage limit reached. Free models work in OpenCode …
subscribe to OpenCode Go to keep going: https://opencode.ai/go
```
⇒ **免费额度用尽**，它根本不会发起工具调用 ⇒ 不会出现审批卡 ✗。
这条要等有额度的账号（或换一个支持结构性审批的 CLI）才能验；
验收步骤已写在上一条记录里 ✓。

（顺带又验了一遍 `acp/live-session`：发送 → 事件流里出现 agent 的回复/错误 ✓，
错误也**原样显示**在转录里，没有被吞掉 ✓。）

---

## 第二十五轮：ACP 的报错串进了【设备卡】，把「控制 / +」挤出屏幕

### 现场
抽屉里的设备卡变成：
```
● 192.168.43.199   Internal error: Free usage limit reached. Free models work in OpenCode …
```
⇒ 几十字的长文本把这张卡撑满 ✗ ⇒ **右侧的「控制」和「+」被挤出屏幕、点不到** ✗
（`+` 是"加一台设备"的唯一入口，被挤掉等于**连接类功能全被堵住** ✓）。

### 根因
`deviceRow` 在**已连接**时显示的是 `device.status` —— 而 `status` 是"**最后一条消息**"的槽位 ▼
ACP 的错误一写进去，连接状态就被它顶掉了 ✗（连接状态本应是固定的一句话 ✓）。

### 修法
已连接时固定显示「**已连接**」✓；未连上仍走 `friendlyConnectErrorShort(status)` ✓。

### 实测（截图）
```
● 192.168.43.199  已连接   [控制] [+]
```
「控制」「+」都回来了 ✓，卡片不再被长文本撑爆 ✓。

### 尚未实测的清单项（下一轮）
`connect/manual-string`、`connect/wrong-pin`、`connect/unreachable`、
`connect/approval-timeout`、`connect/history-reconnect`、`connect/history-delete`、
`term/kill-foreground`。
（表单要打 IP/端口，而**中文输入法会把 `.` 变成 `。`** ✗ —— 得先解决输入法，或改用连接串/历史。
这一轮先把卡片的坑填了 ✓。）

---

## 第二十六轮：把服务端停掉 —— 重连状态机、停止重试、自动恢复

### 验到的（截图 + App 日志）
1. **服务端停掉**：设置里的设备行变成
   `192.168.43.199:8088  ● 重连中（第 6 次 · 已试 25 秒）…` + `停止重试 / 修改 / 删除` ✓
   —— 次数与秒数都是**现算、会走**的 ✓（日志：`重连尝试 #6（已试 25 秒）`、
   `NSURLErrorDomain -1004 Could not connect to the server`）；
2. **停止重试**：按钮变成 `重新连接 / 修改 / 删除`，状态行 `已断开连接` ✓ —— 不再无限重试 ✓；
3. **服务端起回来**：点「重新连接」→ 顶栏先显示「重连中 + 网络断了·原页面先留着」，
   ~10 秒内自动恢复成「**已连接**」，终端提示符回来 ✓
   （`term/server-restart`、`net/offline` 又各验了一遍 ✓）。

### 一处**文案缺口**（记下来，不算 bug）
"服务端不在"这种失败，行里显示的是「**已断开连接**」✓ —— 读不出"是对面没在跑" ✗。
`friendlyConnectErrorShort` 本来准备了「服务端不可达」这类短句 ✓，但这条路径没走到它
（状态是"重连中/已断开"，不是"连接失败"）⇒ 可以下一步把"重连用尽/停止"时的副标题也走短句表 ✓。

### 仍未实测
`connect/manual-string`（要打含 `.` 的串，中文输入法会把 `.` 变 `。`）、
`connect/wrong-pin`（改 PIN 要做对输入框焦点 —— 这一轮点偏了两次，没改成功）、
`connect/approval-timeout`、`connect/history-delete`、`term/kill-foreground`。

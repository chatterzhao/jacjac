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

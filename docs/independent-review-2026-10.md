# 独立评审：AirControl 现在到哪了、下一步该做什么

> 评审时间：2026-10-23
> 方法：读产品/架构文档 → 盘点 git worktree 与版本链 → 用现有 APK 在 Android 模拟器上真跑首次启动 → 读关键代码
> 立场：**这份文档不是致敬，也不是挑刺**。它只回答两个问题：**现在能不能用**、**先修哪里最值**。

---

## 0. 结论先行

**产品意图是清楚的，工程底子也比大多数同类原型厚。真正卡住「好用」的不是功能数量，而是三件事：**

1. **第一次成功连接的门槛仍然高** —— 首启只有一句「去设置连接」，进去后要填 IP/端口/连接码；扫码藏了一层，局域网里也没有自动发现。
2. **内部工作记号漏进了用户界面** —— 用户能直接看到 `✓` / `✗`、`**` 这类本该只出现在文档和提交信息里的符号（实测见 §3.3）。
3. **发布的「真相」对不上** —— 源码是 0.2.7，公共仓 `latest.json` 是 0.2.6，更新检查读的却是这份；版本链、tag、App Store 提交状态三处各说各话。

**先做这三件，收益远大于再加一个新视图。**

---

## 1. Worktree 与仓库状态（实测，2026-10-23）

| 位置 | 分支 | 状态 | 判断 |
|---|---|---|---|
| `AirControl/` | `develop` | 干净，HEAD `88c3a5e0`（2026-10-05） | 主开发树 |
| `AirControl-dev/` | `line/macos-linux` | 干净，HEAD `02e406d5`（= develop + 一次合并） | 打包/验证线，**没有独有代码** |
| `aircontrolpublicrepo/` | `main` | 干净，**领先 origin 17 个提交、落后 8 个** | 公共仓已分叉，需人工对账 |

- 两棵工作树的**文件内容一致**；差异只有 `.DS_Store`、`app/local.properties`、`vendor/psmux/...zip` 这类本地产物。
- 自 2026-10-05 之后**没有新提交**。也就是说：App Store 0.2.7 那两次提交之后，代码层面停了 18 天。
- 本地有 **230 条分支**，其中 226 条已合进 develop，4 条未合（`feat/dialog-gate-all`、`fix/pair-field-multiline`、`refactor/split-daemon-e2e-final` 与平台线）。分支卫生差，但**没有丢失的在研工作**。
- `main` 严格落后 develop 829 个提交（`main` 上没有任何 develop 没有的提交）。发版规则里的「main ⊆ develop」成立，但 main 早已不是发布真相。

**版本链实测：**

| 位置 | 值 |
|---|---|
| App `CLIENT_VERSION` | `0.2.7` |
| Server `DAEMON_VERSION` | `0.2.7` |
| `dist/public-repo/CHANGELOG.md` 最新一节 | `0.2.6`（**没有 0.2.7**） |
| `dist/public-repo/latest.json` | `0.2.5` |
| `aircontrolpublicrepo/latest.json`（工作树） | `0.2.6` |
| `aircontrolpublicrepo` 的 `origin/main:latest.json` | `0.2.0` |
| git tag 最新 | `v0.2.6` |

⇒ **App 里的「检查更新」读的是公共仓 latest.json**。它现在能告诉用户的版本，和源码/商店里实际存在的版本不是同一件事。这是「好用」里的信任问题，不只是发布流程问题。

---

## 2. 这个应用到底想做什么（我的理解）

一句话：**手机是屏幕和手，电脑是身体，AI 是住在身体里的工人。**

它补的是手机上的 AI 缺的两样东西：

- **动不了** → 终端模式：手机直接操作电脑上的真实 PTY/tmux，跑任何 CLI；
- **看不见** → 屏幕模式：手机看电脑的真实画面，并能点/打字。

它**不做** Agent，也不经过厂商服务器；连接是用户自己的两台设备直连。三条红线（管道与水源、去 SSH 化、知情即控制）在文档里是硬的，代码里也大体守住了。

真正区别于「云端 Agent」产品的，不是模型能力，而是：**一机多智能体并行**（多个 tmux 会话各跑各的 CLI）+ **终端级透明**（不依赖某个 CLI 的私有协议）。这个定位是成立的。

**但「去 SSH 化」目前只完成了一半**：连上之后是按钮和列表（做到了）；**连上之前**仍然要用户知道 IP、端口、连接码（没做到）。首次连接是整个产品里最像 SSH 的一步。

---

## 3. 独立评审：做得好与不好

### 3.1 做得好的（不吹，都是有证据的）

| 项 | 证据 |
|---|---|
| 错误分诊做得比多数商业产品细 | `docs/connect-errors.md` 按「服务端没跑 / 地址错 / 端口错 / 码错 / 等同意 / 证书变了 / 断线」逐条给检测信号和用户话术；`ConnectDiagnosis.kt` 有对应实现 |
| 关键行为有确定性测试，不只靠手点 | 协议镜像、ACP 合并规则两侧同名用例、终端 ANSI 调色板、屏幕画质档位、连接串解析等 |
| 文档诚实 | `known-test-reds.md` 记录「只在全量里红」的用例；roadmap 里大量「✗ 已回退 / 没验到」的记录，没有报喜不报忧 |
| 设计 token 收口 | `design/Ds.kt` 明确禁止裸色值，记录了对比度陷阱（`textFaint` 4.10:1 不过 AA） |
| 真机验证纪律 | 截图判据、先量坐标再点、改 UI 必须看渲染结果，这些写进了 `verification-handbook.md` |

### 3.2 结构性问题（不影响今天跑，但影响长期）

1. **核心文件仍然过大**：`DaemonServer.kt` 3449 行、`ConsolePage.kt` 2094 行、`AirSession.kt` 1010 行。仓库自己的规范是「先看最长方法，再看成员数，最后才看行数」，但 3.4k 行的服务类已经让「改一处要读多久」成为固定成本。
2. **一套 UI 三种真相**：Kuikly 页面、Android 原生渲染视图、iOS 原生视图各自维护一块；终端在 Android 上仍是 vendored Termux，iOS 是共有 `TerminalBuffer`。这不是 bug，但每次改交互都要问「两端是不是都改了」。
3. **功能面铺得比验证面快**：文件传输、@ 文件、ACP 图片、屏幕画质、设备管理、检查更新都在；但 `docs/roadmap.md` 里仍有大量「已实现、真机未验」的条目。功能存在 ≠ 用户能走通。

### 3.3 首次启动实测（Android 模拟器，现有 0.2.7 APK）

**第一屏**：顶部「未连接」+ 右上「☰ / 设置」，屏幕中下部一句「还没有任何连接配置」、一句「首次使用需要先连上你的 Server服务端（那台跑着 AI 的电脑）」，一个整宽蓝色按钮「去设置连接 →」。**其余约 70% 是空的。**

问题不在留白，在**信息缺口**：

- 没有告诉用户「Server服务端去哪装、装完长什么样」；
- 没有把最省事的「扫码连接」放在首屏；
- 没有局域网自动发现，用户必须知道 IP；
- 首屏没有「先试试/看看它能做什么」的入口。

**设置页**（点「去设置连接」后）：确实把「扫码连接」放在了第一项，但——

- 整个设置是一张很长的单页，连接、检查更新、诊断、安全、关于全堆在一起，没有分组导航；
- 「取消」按钮孤零零挂在表单中段右侧，和「连接并保存」不在一个视觉组里；
- 提交按钮在未填完时直接变成「还差：地址还没填」，把**校验信息塞进按钮**，可点区域和语义都不清；
- 「连接诊断」里用户能直接看到 `还没有断开记录 ✓（一直连着的话这里就是空的）`；
- 版本号在页面最底，和「关于」分开，符合之前的用户要求，但整页缺少「我现在该做什么」的层次。

**文案里泄漏的内部记号（实测命中，不是推测）：**

```
设置 → 连接诊断：还没有断开记录 ✓（一直连着的话这里就是空的）
连接失败弹窗：刚才那台电脑上的 Server服务端已经联系不上了 ✓ —— …
连接诊断：网络是通的、Server服务端也在 ✓ —— 它只是不认这个码…
扫码状态：扫到了，但还没连上 ✗ —— 看「连接历史」里的提示 ✓
扫码状态：相机已打开 ✓ 对准二维码 —— 扫到会自动连上 ✓
剪贴板：这台设备上还没接上剪贴板，复制没成功 ✗
键盘归属：键盘输入 → 终端 ✓
屏幕权限：…手机这边改不了 ✓；…点「重新检测」✓
```

`✓` / `✗` 是**写文档和提交信息时的记号**，不是给用户看的标点。用户看到的是「系统在跟我打勾打叉」，既像调试残留，也破坏语气。同类问题还有 `**加粗**` 漏进 UI（仓库里已有一次教训，但只修了那一处）。

**术语层**：桌面窗口标题出现「AirControl Server服务端 · Server服务端窗口」，手机扫码页写「用手机上的 AirControl Client客户端」。`Server服务端` / `Client客户端` 本身是用户定的正式名，但和英文产品名拼在一起就重复了（`Client客户端` = Client + 客户端）。应统一为「AirControl」+「Server服务端 / Client客户端」，不要 `AirControl Client客户端`。

### 3.4 连接与恢复

最近 30 个提交几乎都在修连接弹窗：按 WS 真实状态驱动、断线换内容、取消按钮、阶段文案、证书不匹配、端口占用、协议不匹配。这说明**这条链路此前很不稳**，也说明它现在有较多补丁叠在一起。

从代码看，`ConnectView` / `ConnectDiagnosis` / `ConnectPane` / `ConnectLogic` 四处分担同一件事的状态与话术。**能工作，但下一次改连接流程仍然容易改漏一处。** 这不是立刻要动的，但应该在下一次连接相关改动时收口成单一状态机。

### 3.5 App Store

`appstore-0.2.7-diagnosis.md` 的结论是对的：**不是构建失败，是 10-04 两条审核问询 18 天没人回 + 账号级协议未接受。** 代码侧能做的是：

- 把用户可见文案里的 `Tailscale` / `100.x` 改成中性说法（「你已有的 VPN 或组网工具」），降低自动判定为 VPN 的概率；
- 把三条 VPN 问询的正面回答预写进 App Review Information；
- macOS 的 `network.server` 解释准备好（这个权限是真的需要）。

但**第 0 步只有账户持有人能做**：接受 Apple Developer Program 更新后的协议。不做这一步，回复完也提交不上去。

---

## 4. 优先级（按「一个普通用户能不能自己走通」排序）

### P0 —— 这一轮就要做

1. **首启三步 + 扫码主动作**
   - 首屏直接给三条：装 Server服务端 → 打开它看到二维码 → 扫码连接；
   - 主按钮「扫码连接」，次按钮「手动填地址」，再给「还没装？去下载」；
   - 不改协议、不动连接逻辑，只改入口。
2. **清掉用户可见文案里的 `✓` / `✗` / `**`**
   - 只改用户能看到的字符串，不改注释与日志；
   - 加一条守卫：UI 字符串里出现这些记号就红；
   - 实测截图确认。
3. **版本链对齐**
   - `dist/public-repo/latest.json`、`aircontrolpublicrepo/latest.json`、CHANGELOG 与源码版本对齐；
   - 公共仓分叉人工对账（17 ahead / 8 behind），不要强推覆盖远端；
   - 让「检查更新」读到的东西和实际发布一致。

### P1 —— 首启走通之后

4. **局域网自动发现**：Server服务端通过 mDNS/Bonjour 广播，Client客户端在「新增连接」里直接列出附近机器；扫码保留为跨网/精确入口。
5. **设置页分组**：连接 / 设备 / 外观与输入 / 诊断 / 关于；每项进子页，首层只留入口和当前状态。
6. **连接状态收口**：把 `ConnectView` / `ConnectDiagnosis` / `ConnectPane` 的判据收敛成单一状态机，减少「四处各说一句」。
7. **无障碍与字号**：`textFaint` 只用于占位符；11.5sp 说明文字在手机上偏小，正文至少 13sp；按钮可点高度统一。

### P2 —— 结构与发布

8. **App Store 0.2.8 准备**：中性化 VPN 相关文案、预写审核备注、重新归档。
9. **大文件拆分**：`DaemonServer` / `ConsolePage` / `AirSession`，按「判据先行、小步可编译」的既有方法做。
10. **分支与公共仓卫生**：合并/删除 226 条已合并分支，公共仓建立单向同步流程。

---

## 5. 这一轮明确不做什么

- **不重写连接协议**，不在没有真机证据前改 TLS/审批门。
- **不为了「看起来现代」重做视觉**；先把入口、文案、状态说清楚。
- **不新增第三个视图**；先把终端/转录/屏幕三条走顺。
- **不动 `main`**；发版仍走 release 分支。

---

## 6. 验收口径（这一轮）

| 改动 | 判据 |
|---|---|
| 首启三步 | 模拟器 `pm clear` 后首启截图：能看到三条步骤、扫码按钮、手动入口、下载入口 |
| 文案清理 | 新增守卫在 `check-all.sh` 里通过；再故意种一个 `✓` 会红；模拟器截图确认设置页与连接弹窗没有记号 |
| 版本链 | `latest.json` / CHANGELOG / 源码三处版本一致；`check-all.sh` 通过 |
| 全量 | `bash scripts/check-all.sh` 0 失败；`app` 构建成功；改动截图留档 |

> 记住仓库自己的那条规矩：**「编译过」不等于「改好了」**。用户看得见的东西，判据必须是截图。

---

## 7. 本轮已落地（2026-10-23，均已实测）

### 7.1 首启三步 + 扫码主动作

- 首屏从「还没有任何连接配置 / 去设置连接」改成：标题 + 一句定位 + 三步（装 Server服务端 → 打开看二维码 → 手机扫码）+「扫码连接」主按钮 +「手动连接」次按钮 +「还没装？去下载」。
- 「手动连接」会**直接落到 IP 表单**（`startNewConnection(MODE_IP)`），不再出现「点了手动却停在扫码页」。
- 判据：模拟器 `pm clear` 后首启截图（三步、两个按钮、下载入口都在）；点「扫码连接」能拉起相机；点「手动连接」落在 IP 表单。

### 7.2 用户可见文案清理

- 清掉 App 与桌面窗口用户可见字符串里的 `✓` / `✗`；统一裸的「服务端 / 客户端」；修掉 `**` 漏进 Swing 标签与确认框的两处。
- 新增守卫 `scripts/check-ui-copy.sh`（扫 Kuikly 界面、Android 渲染状态串、桌面 UI），并接进 `check-all.sh`。
- **守卫验过会失败**：临时加一条 `"… ✓"` → 退出码 1 并点名；删掉后 916 条字符串全过。

### 7.3 「连上之后屏幕中央有一块灰色空框」——真因不是输入框

实测：连上后终端中央一直有一块 300×48 dp 的灰底圆角框，无字、无按钮，换输入焦点也不消失。

- 用 `dumpsys activity top` 定位到它是一层 `KRView`（300 dp 宽，正好等于连接进度卡片的 `width(300f)`）。
- 真因：连接进度浮层的**外层 `vif` 在连上后仍为真**（`connectView` 返回 `READY`），内层文案换了、卡片背景却留在原生视图层。
- 修法：外层判据加 `!ctx.connected` —— 连上即整块移除；进度由顶栏承担。
- 判据：重装 → 自动重连 → 截图，灰框消失；终端恢复整块高度。

### 7.4 端到端实测（不是只看编译过）

用 `--home /tmp/ac-test-home --ws-port 18080 --pin 1234` 起了一个独立 Server服务端，模拟器经深链连接：

```
[daemon] 已授权设备「Android SDK built for arm64」
[daemon] <- ListAiProfiles
[daemon] /term attach（80x24）
```

手机终端里输入 `echo hi` → 屏幕上显示 `hi`（截图留档）。同时验过：通知权限在连上之后才问、关掉通知横幅后终端可用、键盘弹起时键条在键盘上方。

> 这一条同时证明了「首启 → 扫码/深链 → 电脑同意 → 终端可用」整条链，而不是只改了首屏。

### 7.5 屏幕视图：两排键 + 半屏宽 + 隐形的命中区

实测屏幕视图（2026-10-23，模拟器 + 真 macOS 桌面）：

| 现象 | 根因 | 修法 |
|---|---|---|
| 屏幕只有半屏宽（384px），桌面缩成一条 | 「视图」是叠加不是切换，竖屏仍按「左右」分栏 | 竖屏打开屏幕时自动切「上下」 |
| 同一屏出现**两排键**（屏幕一排 + 终端一排） | 键条条件只排除了转录，没排除屏幕 | 键条按**焦点**归属：屏幕拿到焦点，终端那排收起；点回终端再出现 |
| 点空白处会莫名弹键盘、画面被压扁 | 页面里有一个 `size(1f,1f)` 的隐形 `Input`，原生输入框仍占 300×48 命中区 | 绝对定位挪到屏幕外（仍收 `keyboardHeightChange`） |
| 屏幕与终端同开时，屏幕仍只占一半高 | 两块都 `flex(1f)` | 屏幕拿到焦点时按 2 : 0.35 分配（屏幕约 85%） |

判据：截图里只有一排键、屏幕占满宽度、点空白不再弹键盘；屏幕点击仍能注入
（daemon 日志：`/screen 收到控制帧 type=click … → 屏幕点=(331,349)`）。

### 7.6 设置页收口：首屏只留「连接」，低频内容进「更多」

实测设置页原来是一张很长的单页：连接表单、Server 状态、检查更新、下载地址、
连接诊断、安全、关于全堆在一起，一屏要滚很久；而用户进来最想做的事只有「连上」。

改法：

- 首屏保留：`连接 Server服务端`、`更多`、`关于`、最底部的 `AirControl 0.2.7`；
- `更多` 子页装：检查更新 / 下载地址 / 连接诊断 / 安全；
- `关于` 仍是独立子页；
- 两个子页互斥打开，各自带「返回」；设置页本身不消失（返回时原处）。

判据：首屏截图（三项 + 版本号）、`更多` 子页截图（更新/链接/诊断/安全）、
`关于` 子页截图；`返回` 能回到首屏。

### 7.7 局域网自动发现（Android / Server 端）

设置 → 连接 Server服务端 → 展开 → + 新建连接 →「附近的电脑」：

- Server服务端每 2 秒广播 `{"kind":"aircontrol","v":1,"name":…,"ws":…,"wss":…,"fp":…,"ver":…}` 到 UDP 47823；
- 包里**没有连接码**，发现 ≠ 能连；点「用这台」只填地址/端口/指纹，PIN 仍要人输；
- `host` 用 UDP 源地址，不用包里写的 —— 多网卡时拿到的才是"从这个网络看过去"的地址；
- Android：`DiscoveryScanner` + 8 秒手动扫描；iOS：暂未接，界面不显示搜索按钮（不做一个按了没反应的入口）。

判据：
- 真 daemon 广播 → 宿主 Python 收到包（`ws=18083`，无 pin）；
- `DiscoveryBeaconTest` 钉字段契约（且断言包里没有 pin/code）；
- `DiscoveryProtocolTest` 6 条（正常/TLS/源地址优先/坏包/name 回退/去重）；
- `DiscoveryScannerTest` 起真 socket 收本机 UDP；
- 模拟器注入广播 → 列表出现「valid Mac / 127.0.0.1:18443 · 加密」→「用这台」→ 表单填入 18443 + 完整指纹，按钮变成「还差：连接码还没填」。

详见 [discovery.md](discovery.md)。

### 7.8 断线重连：三个“看起来在重连、其实已经死了”的根

这一节是 2026-10-23 实测（模拟器 + 真 daemon，kill -9 模拟崩溃）挖出来的。

#### ① 配对成功后历史里没有令牌 → 行上永远写「连接码已失效」

- 现场：连上、终端已通 → kill -9 daemon → 历史行立刻变成「连接码已失效，请修改后连接」。
- 根：`Paired`（令牌落盘）**可能早于** `connected` 变真、`pendingSave` 才落库的那一刻；
  而 `onTokenSaved` 里那次 `syncHistoryTokens()` 跑的时候，这条历史还不存在。
  ⇒ 历史记录 `deviceToken` 为空。
- 修：成功落库时 `loadDeviceToken(fresh.key)` 一并写进 `ConnEntry`（`MirrorSection.kt`）。
- 验证：修前截图行写「连接码已失效」；修后同一操作行写「重连中（第 2 次 · 已试 2 秒）」。

#### ② `Paired` 只清了“等同意”，没清 `lastAuthError` → 服务端死了还让人去点同意

- 现场：daemon 已 kill，弹窗仍是「连接失败 / 没有点同意连接」。
- 根：首次配对时客户端开了两条 WS，一条被 `E_NOT_TRUSTED` 拒、另一条被批准；
  `Paired` 清了 `awaitingApprovalHint`，但 `lastAuthError` 留着。
- 修：`Paired` 是“这台设备已被授权”的权威信号，同时 `lastAuthError = ""`（`DeviceSession.kt`）。
- 验证：修后 kill daemon，弹窗是「正在连接」＋行「重连中」，不再指向“点同意”。

#### ③ 握手超时被当成“协程取消” → 整个重连循环静默退出

- 现场：kill daemon 后，行停在「重连中（第 N 次 · 已试 16 秒）」不动；
  daemon 重新起来也不重连；但终端/屏幕通道还在 Ping（它们有自己的重连）。
- 根：`open()` 的 `withTimeout(HANDSHAKE_TIMEOUT_MS)` 抛 `TimeoutCancellationException`，
  它是 `CancellationException` 的子类；`supervise()` 有一条
  `catch (e: CancellationException) { throw e }`（真取消要往上抛）
  ⇒ **一次握手超时 = 循环退出**。
- 修：`withHandshakeTimeout()` 把超时翻译成 `HandshakeTimeoutException`（普通 `Exception`），
  让 `supervise()` 的 `catch (e: Exception)` 接住并继续下一轮。
- 验证：`HandshakeTimeoutTest`（androidUnitTest）真起一个永不完成的 block，
  断言抛 `HandshakeTimeoutException` 且消息带毫秒；Android 构建 + iOS
  `compileKotlinIosSimulatorArm64` 都过。

#### ④ 通知 UI 的异常也不能打死重连循环

- `notifyState` 最终走平台回调；真机日志里出现过
  `Callback function must create on context thread` / `observable must access on context thread`。
  如果它抛出来，`supervise()` 只能接业务异常 ⇒ 循环同样会退出。
- 修：`notifyStateSafely()` 包住重连路径上的状态通知，失败只记日志，重连继续。

#### 还没收口的

- **端到端“kill → 重启 → 自动重连成功”没有拿到一次干净的截图证据**：
  本轮测试里 daemon 重启本身有 10–20 秒的启动/屏幕自检窗口，几次都撞在
  “端口还没 LISTEN”上；修完 ③ 后循环已能继续尝试（行从第 4 次走到第 7 次），
  但测试时序没等到一次成功重连。**下一轮必须补这一张图**，不能拿“代码看起来对”当结论。
- 重连中如果已有一次失败诊断，弹窗会显示「连接失败 / 重试」而行仍写「重连中」——
  两者语义打架；下一轮要把“自动重试中”和“已放弃”分开。

#### ⑤ 自动重试中不能同时说“失败”

- 现场：列表行「重连中（第 7 次 · 已试 52 秒）」，弹窗却写「连接失败 / 连不上那台机器」
  并给一个「重试」按钮 —— 一个说在重试、一个说失败了。
- 根：`connectView` 原来把 `diagnosis.title` 排在 `sessionActive` 前面，只要有过一次
  失败诊断，就永远画“失败”，哪怕 `supervise()` 还在自动重试。
- 修：`TRANSIENT_CONNECT_FAULTS`（`SERVER_DOWN` / `HOST_WRONG` / `TOO_MANY_TRIES`）
  ＋ `sessionActive` ⇒ 画 `CONNECTING`「正在重连」，失败原因降为 detail；
  **永久错误**（码不对 / 证书变了 / 协议不匹配 / 端口被占…）仍然先说原因，不被盖住。
- 测试：`ConnectViewTest` 新增两条 —— 暂时失败仍在重试 ⇒「正在重连」；
  码不对即使会话还在转 ⇒ 仍显示「连接码…」。

#### ⑥ daemon 重启后令牌对不上 ⇒ 已修（有并发测试）

- 现场（`/tmp/ac-r6-home`）：daemon `devices.tsv` 是 `J4acc…`，App prefs 是 `kD-eh…`，
  `pending-approval` 里躺着这台设备；主 WS `open()` 返回了，却一直停在 `CONNECTING`。
- 根：`DeviceTokens.pair()` **既改内存映射又写文件**，两条 WS（主控 / 终端 / 屏幕）同时配对时，
  文件可能落到上一枚哈希；重启加载旧令牌 ⇒ App 拿新令牌来，被当成新设备重新审批。
- 修：
  - `DeviceTokens.verify/find/all/pair/revoke/revokeAll` 全部 `@Synchronized`；
  - `persist()` 改成**临时文件 → fsync → rename**，不会再写一半；
  - App `AirSession.open()` 每次重连都从磁盘重新取一次令牌（磁盘是唯一那份）。
- 验证：
  - `DeviceTokensTest.concurrent pairings leave exactly one token that survives reload`：
    32 个线程同时配对，磁盘上只有一枚有效，内存与磁盘一致；
  - 真机：App prefs 的令牌 SHA-256 **等于** `devices.tsv` 的哈希；kill→重启后
    `pending-approval` 不再出现，`connected.tsv` 直接是 `TOKEN`。

#### ⑦ `authorized` 只在 connect() 复位 ⇒ 重连后永远“正在连接”

- 现场：daemon `connected.tsv` 明明写着 `TOKEN`、`<- Ping` 也在，手机却一直「正在连接」；
  重启 App 反而好了。
- 根：`authorized` 是“这一代连接已拿到授权证据”的标志，却只在**首次** `connect()` 里复位。
  断线重连时 `markAuthorized()` 一进门就 `if (authorized) return` ⇒
  **新连接其实认证成功、Capabilities 也到了，READY 却被吞掉**。
- 修：`open()` 每代连接开头 `authorized = false`。
- 验证：修前 kill→重启后 UI 永远「正在连接」（daemon 侧已 TOKEN）；修后同一操作
  kill 时「正在连接 / 重连中（第 3 次 · 8 秒）」→ daemon 重启 → 「已连接 · 通用终端」。

#### ⑧ Android `postToKuikly` 原来“直接跑” ⇒ UI 更新被丢掉

- 现场：logcat 每条 WS 回调都报
  `Kuikly 线程校验失败：Callback function must create on context thread` /
  `observable must access on context thread`。
- 根：旧注释说 Android 只禁主线程、后台线程允许 —— **这个版本的 Kuikly 不是**。
  回调在 WS 读线程上改 observable，更新被校验丢掉（不崩，但界面不动）。
- 修：Android `postToKuikly` 改用 `KuiklyRenderCoreContextScheduler.scheduleTask(0, block)`，
  排到 Kuikly 自己的 context 线程（不是主线程）；shared 的 androidMain 显式依赖
  `core-render-android`。
- 验证：同一 kill→重启流程，logcat **不再出现** Kuikly 线程校验失败；
  重试计数从「第 3 次 · 8 秒」正常刷新到「第 4 次」。

#### 端到端判据（2026-10-23 11:50，模拟器 + 真 daemon）

1. App 用令牌连上，终端可用；
2. `kill -9` daemon → 手机：「正在连接」＋行「重连中（第 3 次 · 已试 8 秒）」；
3. 同一实例目录/端口重启 daemon（约 10 秒后 LISTEN）→ 手机**自动**回到
   「已连接 · 通用终端」，终端历史仍在，**没有再弹审批**；
4. logcat：`[session] Hello: deviceId=mSEePgJv tokenLen=43`，
   `[session] 重连 open() 返回（attempt #4）`，无 Kuikly 线程错误；
   daemon `connected.tsv` = `TOKEN`。

### 7.9 桌面窗口：权限已绿时「重新检测」不再是红色危险按钮

- 现场（独立实例 `--home /tmp/ac-r24-home --ws-port 18098` 截图）：
  两行权限都是 ✅，右边却各有一个**红底白字**「重新检测」——
  看起来像“这两项出错了”，而实际只是“再测一次”的安全动作。
- 根：`CapsRender` 把「重新检测」也用了 `dangerButton`；
  而 `dangerButton` 自己的注释写明“只用在**缺权限**时那两颗号召性按钮上”。
- 修：新增 `neutralButton`（同尺寸、普通外观），「重新检测」改用它；
  「去开权限」仍然是红色危险按钮（只在缺权限时出现）。
- 验证：`:daemon:installDist` 后起独立实例，用 `screencapture -l <windowid>` 只截窗口
  （绕过系统权限弹窗）：两行绿色 ✅ + 两个普通「重新检测」，红色只剩“缺权限”场景。
- 未验：用手指真点一次「重新检测」；这一轮只改视觉，没动重测逻辑。

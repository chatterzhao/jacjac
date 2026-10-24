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
- 另：在独立实例里点开「连接设备」页，空态显示
  「已连接 0 · 历史 0」＋「还没有设备连过　用手机上的 Client客户端 扫码连一次就会出现在这里」，
  没有空白/错位（窗口截图）。
- **运行日志**页：点开后显示「运行日志（最近 14 条）」，内容是真实启动日志
  （工作目录、pty 接入层、tmux 会话、版本 0.2.7、下次启动命令），不是空壳；
- **关窗确认框（这一轮走通了）**：用 AX 的 `kAXCloseButtonAttribute` 按窗口关闭按钮，
  弹出 sheet「关闭 AirControl Server服务端窗口」：
  「关闭这个窗口时，服务进程要一起退出吗？」＋「记住我的选择（下次不再问）」＋
  「取消 / 只关这个窗口 / 一起退出服务进程」。
  按 Return（默认「只关这个窗口」）后：两个窗口都消失，
  **服务进程 82048 仍在、18101 仍在 LISTEN**，admin 进程退出、floater 留着。
  ⇒ 「只关窗口」与「停服务」确实是两件事。
  注：对话框按钮的像素点击/AXPress 没触发（Swing 模态 sheet 的自动化限制），
  最后用键盘默认按钮走通；这是测试限制，不是产品行为。
- **「一起退出服务进程」也验了**：重新开窗 → 关闭 → 用 AX 把焦点放到
  `AXDescription=一起退出服务进程` 的按钮上 → 按 Space：
  窗口消失、**18102 不再 LISTEN**、service pid 87825 消失、admin 进程退出
  （floater 87826 还留了一下，随后单独清掉）。
  ⇒ 两个分支都成立：只关窗口留服务；一起退出会停服务并释放端口。
- **floater 生命周期（这一轮验了）**：服务与桌面都退出后，右下角浮窗**没有立刻消失**，
  而是变成琥珀色「服务已停止 · 0 台设备」——这是 2026-10-05 用户点名的设计：
  浮窗独立于服务，显示服务状态、点它可重开桌面。
  随后连续 90 次（每秒一次）读不到 `service.pid` 与 `admin-window.pid` ⇒ 浮窗退出；
  `floater.log` 末尾两行：
  `[floater] 服务与桌面连续 90 次都不在 ⇒ 浮窗自己退出 ✓`
  `[floater] 窗口没了 ⇒ 退出进程 ✓`
  ⇒ 「服务一停就闪退」与「永远留着」都不是当前行为；90 秒是**故意**的宽限。
- 未验：用手指真点一次「重新检测」（只验视觉）。

### 7.10 重连弹窗：连过又断，不能说成“端口错了/连接失败”

- 现场（模拟器，真 daemon 被杀）：列表写「重连中（第 2 次 · 已试 4 秒）」，
  弹窗却写「连接失败 / 连不上」并给「重试」；历史行还挂着「连接码不对」。
- 根因三处：
  1. `EOFException: the server prematurely closed the connection` 被
     `ConnectDiagnosis` **无条件**判成 `PORT_OCCUPIED`（“端口上是别的东西”）——
     这个判据只对“从没连过”成立；连过又断是服务端没了；
  2. `DeviceSession.lastAuthError` 在 `READY` 时没清，旧「连接码不对」一直挂着，
     把诊断带偏；
  3. 断线重连且没有认证错误时，`MirrorSection` 没有给暂时性诊断，
     弹窗只能落到失败分支。
- 修：
  - `prematurely` 分支加 `knownGood`：连过 ⇒ `SERVER_DOWN`「Server服务端断线了」，
    没连过才 `PORT_OCCUPIED`；
  - `onState == READY` 清 `lastAuthError`；
  - `RECONNECTING && lastAuthError.isBlank()` 时填 `SERVER_DOWN` 诊断。
- 验证：
  - 新单测「连过又断 是服务端断线 不是端口被占」通过；
  - 模拟器连上后 `kill -9` daemon：弹窗变为 **「正在重连」**，
    历史行干净的「重连中（第 2 次 · 已试 4 秒）」，不再有「连接码不对」；
  - 重新起 daemon：自动恢复「已连接 · 通用终端」，终端历史还在。
- 未验：真实 Wi-Fi 抖动/休眠唤醒；这一轮用杀进程模拟断线。

### 7.11 桌面窗口停服务后，旧连接码/二维码还挂着

- 现场（独立实例，点「停止服务」）：状态已变成「服务没在跑」，
  但「连接信息」里仍是**上一次的 1130 和完整二维码**，下面小字还写
  「服务没在跑 —— 起来后这里会显示」。用户会照着扫，然后连不上。
- 根因：`renderCard(port)` 只拿 `port` 画别的，连接码/二维码仍读
  `connect.txt`（服务上次写的），服务停了文件还在。
- 修：`port == null` 时**不读旧文件**，直接显示
  「（服务没在跑 —— 启动服务后这里会显示连接码和二维码）」，并 return。
- 实测（同一实例）：
  - 点「停止服务」→ 占位文案，旧码/二维码消失；18106 端口释放、service pid 消失；
  - 点「启动服务」→ 新码 1454、二维码回来；18106 重新 LISTEN；
  - 点「重启Server服务端」→ pid 从 28336 变 28489，端口仍是 18106。
- 未验：真实用户点这三个按钮的手感；这一轮用 AX/坐标点击驱动。

### 7.12 「屏幕」链路真跑：8fps / 原画 / 输入说明都在

- 环境：模拟器（API34）连真 daemon（`/tmp/ac-r35-home`，18107），
  control 面板里点「屏幕」。
- 结果（截图）：
  - 顶栏「已连接 · 通用终端」＋右侧「画面 8fps · 原画」；
  - 中间是**真实 Mac 桌面帧**（能看到 Qwen 窗口、系统弹窗、Dock）；
  - 下方三条输入说明：
    「点一下 = 点击 · 拖动 = 滚动 · 长按后拖 = 拖拽」、
    「前台窗口：qemu-system-aarch64 —— 键盘会注进这里，不是你在 AirControl 里看到的那个终端」、
    「点进 Server服务端的输入框，再在这里打字」＋「打进去」。
- 判据：不是黑屏、不是占位，帧率/画质/输入提示都来自实际通道。
- 未验：在画面上真点/拖（会在**真 Mac 桌面**上产生实际点击，这一轮不替用户做）；
  顶栏仍写「通用终端」是**会话类型**，不是当前视图名——是否要改成「屏幕」是文案决策。
- **2026-10-23 补验：点击注入成立**。把 Mac 前台换成 **TextEdit**（不是 qemu）后，
  在手机屏幕帧里点一下（归一化 x=0.651、y=0.344）：
  - daemon 日志：`/screen 收到控制帧 type=click {"x":0.6509,"y":0.3440,"button":"left"}`；
  - Mac 前台从 **Terminal 变成 TextEdit**（说明点击真的落到宿主上）；
  - 判据不是"看画面变了"，而是**宿主前台进程变了** + 控制帧日志。
- **屏幕键盘（2026-10-23 再补）**：切到屏幕时先调 `terminal.hideKeyboard()` 收走终端焦点；
  再点**真正的屏幕输入框**（y≈1753，不是上方空白），`adb input text` 后 daemon 收到
  `type=text` 控制帧（N/R/S/… 逐字）⇒ **键盘注入协议层通了**。
  ⚠️ 但 `adb input text` 太快，输入框里的字符顺序错成 `_EEKCNRS…`。
- **正常速度（约 0.3 秒/字）再验**：输入框里得到正确的
  `touch /tmp/r40_screen_kb`，daemon 连续收到 `type=text` 逐字帧；
  ⇒ **屏幕键盘的 UI 输入在正常速度下是对的**。
- **宿主键盘已验（2026-10-23 补）**：先把系统「Python 本地网络 / tmux 录屏」弹窗处理掉，
  再在屏幕输入框逐字输入 `touch /tmp/r40_screen_kb`：
  Mac 的 **Terminal 提示符后确实出现了这条命令**（截图）⇒ 键盘字真的到了宿主。
- **执行（ENTER）仍未验**：改用 debug 钩子直接进屏幕视图后，屏幕键盘的字确实
  进了宿主 Terminal；`↵` 也命中了（daemon：`/screen 按键 ENTER`），但宿主命令行
  **没有换行执行**，`/tmp/r43_screen_kb` 没生成。最可能是宿主 macOS 的**日文输入法
  还在 composition**：`Enter` 被它吃掉去提交候选，而不是发给 shell。
  ⇒ “字到宿主”成立，“按回车执行”仍未验；下一轮先把宿主输入源切到 ABC 再验。
- **debug 钩子（2026-10-23 加）**：`aircontrol.view=screen` / `aircontrol.controls=1`
  只在 debug 构建生效，用来绕过顶栏/面板坐标不稳；设置方在 `KuiklyRenderActivity`，
  应用方在 `ConsolePage.body()`，release 不读这些 extra。
- 早先“字进了终端”的主因是**点在了输入框上方的空白**（y≈1684），不是产品串台。

### 7.13 「转录」链路真跑：空态、输入归属、键盘指示器

- 环境同 §7.12（模拟器 + `/tmp/ac-r35-home` 18107），control 面板点「转录」。
- 结果（截图）：
  - 左边终端、右边「转录 0 条」；
  - 空态：「正在等它开口…（上面输入框发一句；@ 可以找文件）」；
  - 点**真正的输入框**（不是分栏空白处）→ 顶栏变「键盘输入 → 转录」；
  - 输入 `hello` → 字进的是**转录输入框**，左边终端没有被写（这次点对了）。
- 教训（测试侧）：第一次点在分栏空白处，键盘/焦点仍在终端，`hello` 进了终端 ——
  那不是产品串台，是我点错了位置；**先确认点在输入框里，再下结论**。
- ⚠️ **2026-10-23 更正**：本机现在有可用的 ACP CLI——`opencode`。
  `AcpRealCliProbeTest` 真跑通过：握手 5 秒，`image=true audio=false`，
  带图一轮回 **22 条事件**（`docs/structured-agents.md` §10.3）。
  ⇒ “本机没有支持的 CLI”已过时；仍未验的是**手机 UI 点「发送」接这个真实 agent**、
  「上下」布局切换。
  （control 面板坐标又点偏了）。

### 7.14 真机按键测试：ENTER / SPACE / 方向键没到宿主（真 bug，未修）

用仓库现成的 `scripts/key-reporter.sh` + `ScreenKeyLiveTest`（真终端 raw 字节记录器）：

```
[带外] TAB        → b'\t'              ✅
[带外] Shift+TAB  → b'\x1b' '[' 'Z'    ✅
[带外] Ctrl+C     → b'\x03'            ✅
[带外] BACKSPACE  → b'\x7f'            ✅
[带外] ESC        → b'\x1b'            ✅
[带外] ENTER      → （什么都没到）      ❌
[带外] SPACE      → （什么都没到）      ❌
[带外] UP/DOWN/LEFT/RIGHT → （都没到）  ❌
```

⚠️ **更正（2026-10-23 同日）**：用一个**独立 Java/JNA 程序**（同一组
`CGEventCreateKeyboardEvent`/`CGEventPost` 声明，不经过 Gradle test worker）
向同一个记录器发 Return，记录器**收到了 `b'\r'`**。
⇒ **JNA 绑定本身没坏**；上表那次失败是 **Gradle test worker 的焦点/TCC 上下文**，
不能据此判 daemon 产品有 bug。屏幕 `↵` 仍未验成，原因回到“宿主焦点被
Chrome/qemu 抢走”，**不是 JNA、也不是键码表**。下面这段保留为排查记录。

**2026-10-23 再往下查一层**：给 `CGEventCreateKeyboardEvent` 加了“是否造不出来”的日志，
测试里 `TAB/ENTER/SPACE/方向键` **都没有打印 null** ⇒ 事件对象造出来了，
问题在**投递/焦点**这一层，不在 `macKeyCode` 映射。还试过显式
`CGEventSourceCreate(1)` 作为事件源，**没有改善**（已还原，不留未验证改动）。

**2026-10-23 差分实验**：用独立的 Swift `CGEvent`（`keyboardEventSource: nil`,
`virtualKey: 36`, HID/session tap）向同一个记录器发 Return，记录器**立刻收到 `b'\r'`**
（有/无 50ms 间隔都一样）⇒ macOS/TCC/事件源都没问题，
**问题在 daemon 的 JNA 调用/投递路径**。下一步应写一个最小 JNA 探针（同一组
`CoreGraphicsLib` 声明）直接发 Return，分清是 JNA 绑定还是 daemon 线程/状态。

**最小 JNA 探针（2026-10-23）**：新增 `MacKeyProbeTest`，**绕过 `MacHostInput`**，
用同一组 `CoreGraphicsLib` 声明直接 `CGEventCreateKeyboardEvent(null, 36, …)` +
`CGEventPost(0, …)` 发 Return。结果：记录器**仍然一个字节都没收到**。
对照：独立 Swift `CGEvent` 同样的 keycode **能到**。
⇒ 锅在 **JNA 路径/测试进程上下文**，不在 daemon 的按键表或事件状态。
⚠️ 这也意味着 `ScreenKeyLiveTest` 跑在 Gradle test worker 里，**不能直接当作
daemon App 的判据**（TCC/进程身份可能不同）；下一步要么用打包后的 daemon 真跑，
要么检查 JNA 的 `CGEventCreateKeyboardEvent` 参数映射（`Boolean`/`Short`）。
（探针测试已删，不留会失败/会注入真实按键的测试。）

**打包 daemon 真跑（2026-10-23）**：改用 `daemon/build/install/daemon/bin/daemon`
（不是 Gradle worker）+ 模拟器屏幕视图，想直接按 `↵`。被**宿主的 tmux 录屏弹窗**卡住：
每次 `/screen attach` 都弹「tmux 请求绕过无痕窗口选择器」，点「允许」后
**Chrome for Testing 又抢回前台**，Terminal 无法保持焦点；因此这一轮**没有拿到**
打包 daemon 的 Return 判据。下一轮要么换一个**非 tmux** 的终端做目标，
要么先把 tmux 的屏幕权限在系统设置里固定下来。

**下一步（不要盲改）**：
1. 把 `KEYS` 拆成独立测试/独立进程，排除“修饰键测试留下状态”；
2. 对 `MacHostInput.key` 的 keyCode 36/49/123-126 单独打日志 + 事件标志；
3. 对照 `CGEventCreateKeyboardEvent` 的 source/flags，确认是否被 Secure Input
   或 Accessibilità 的键盘过滤吃掉；
4. 修好后 `ScreenKeyLiveTest` 必须全绿，再回头看屏幕 `↵`。

这一条是**产品缺陷**，不是测试环境噪音；修好前不要对外说“屏幕键条都能用”。

### 7.15 局域网发现空态：文案与条件提示正常，但模拟器收不到宿主广播

- 打开「设置 → 连接 → 展开 → 新建连接」，「附近的电脑 → 搜索附近的电脑」；
- 约 8 秒后页面显示：
  > 附近没找到。手机和电脑要在同一个 Wi-Fi，Server服务端要正在运行。
- 这是**空态**，不是错误弹窗；没有卡死、没有假结果。
- ⚠️ 空态本身**不能判定发现坏了**：Android 模拟器是 NAT（10.0.2.x），
  收不到宿主 UDP 广播。
- **2026-10-23 用伪造广播验通了**：扫描期间在模拟器内执行
  `cat /data/local/tmp/beacon.json | timeout 1 nc -u 127.0.0.1 47823`，
  包里 `name=FakeMac, ws=18111`：
  - 结果出现 **「FakeMac / 127.0.0.1:18111 · 明文」**＋「用这台」；
  - 点「用这台」→ 页面提示 **「已填入「FakeMac」，输入电脑上显示的连接码。」**，
    地址 `127.0.0.1`、端口 `18111` 自动填好，PIN 留空并显示「还差：连接码还没填」。
  ⇒ **发现 → 用这台 → 填地址/端口、不代替 PIN** 这条链是通的。
- 未验：真机同一 Wi-Fi 的真实广播；发现结果里的加密（wss/fp）分支。

#### 7.13.1 转录「发送」没有结构化会话时，以前是**静默**的（已修）

2026-10-23 真机：转录视图显示「正在等它开口…」，输入 `hello` 点「发送」：

- 服务端确实收到 `AcpPrompt`，并按设计回
  `Error("E_NO_ACP", "还没有结构化会话 —— 先在智能体列表里打开一个标注了结构化的 CLI。")`；
- 但 `DeviceSession.onProtocolError` 只存认证/列目录错误，**把 E_NO_ACP 丢了**
  ⇒ 界面还是「转录 0 条 / 正在等它开口」，用户以为“发出去了但没回”。

修复：

- `DeviceSession` 新增 `acpNote`，收 `E_NO_ACP / E_ACP_* / E_AGENT_FAILED` 时存原话；
- `ConsoleCtx.acpNote` 镜像到界面；
- `transcriptStream` 用琥珀色显示这句；有这句时**不再显示**「正在等它开口」。

判据（模拟器）：发送 `hello5` 后出现
「还没有结构化会话 —— 先在智能体列表里打开一个标注了结构化的 CLI。」
且下面不再有「正在等它开口」。

#### 7.13.2 空 `AcpState` 把“没有会话”装成了“有会话”（已修）

根因：daemon 对 `AcpSync` 的“这边没有会话”会回一个
`AcpState(agent="", label="")`（这是 wire 层约定的空值），
而 `DeviceSession` 直接 `acpState = st` ⇒ `canPrompt()` 变 true
⇒ 转录显示“正在等它开口”，空态里的 **agent 入口被跳过**；
点发送才收到 `E_NO_ACP`。

修复：`onAcpState` 遇到 `agent.isBlank()` 时把 `acpState` 归零成 null，
并清空 `acpEvents/acpPlan/acpNote`。

判据（模拟器截图）：现在显示的是 **「还没有结构化会话」** 空态，
不再是“正在等它开口”。

**同日继续修完芯片**：

- daemon 日志证明 `Agents 7 个`（5 个 acp），app 日志 `agents=7 acp=5` ⇒ 不是快照丢了；
- 根因是空态里的 `for (agent in ctx.agents)` 是**构建期循环**，
  Agents 在握手后才到 ⇒ 芯片永远不出现；
- 改成 `vfor({ ctx.agents })`，但 **creator 内必须恰好一个孩子**，
  不能在里面 `if (agent.acp)`（实测直接崩：`vfor creator闭包内必须需要且仅一个孩子节点`）；
- 正确写法：外层包一个 `View`，不支持结构化的给 `height(0f)`，
  里面再 `vif({ agent.acp }) { structuredChip(...) }`。

**2026-10-23 真机闭环**（模拟器截图）：

1. 空态显示 5 个芯片：Gemini CLI / Qwen Code / OpenCode / Cline / Codex；
2. 点 **OpenCode** → daemon 起 `opencode acp`，握手成功，`ACP 会话就绪`；
3. 输入 `hello` 点「发送」→ 转录 7 条，收到
   “Hello! 👋 How can I help you today? …”，`ACP 一轮结束：end_turn`；
4. 顶部显示上下文 7%（18371/262144）。

⇒ **手机 UI → 真 opencode → 事件流 → 回合结束** 这条链通了。

#### 7.13.3 杀 App 再回来：opencode 会话与转录恢复了（2026-10-23）

真机（模拟器 + 打包 daemon）：

1. 空态点 OpenCode，握手成功；
2. 发 `hello`，收到回复，`end_turn`；
3. **force-stop App**，再启动（`--es aircontrol.view transcript`）；
4. daemon：`<- AcpSync（会话还在，回状态 + 转录 ✓）`；
5. 界面恢复：**转录 9 条**、OpenCode 状态摘要、上下文 7%（18411/262144）、
   输入框仍在；不用重新点 agent。

⇒ ACP 的“App 断开/重连后会话还在”这条链通了（daemon 端的会话生命周期
独立于手机连接，符合设计）。

#### 7.13.4 真 opencode 的 tool_call 也在手机上跑通了（2026-10-23）

在转录里发：

> run echo hi

daemon/agent 日志：

```
ACP 事件 tool_call：shell
ACP 事件 tool_call_update：echo hi
ACP 事件 agent_message_chunk：Done — `echo hi` ran and printed: hi
ACP 一轮结束：end_turn
```

再发 `create /tmp/ac-approval-test`，它用 `mkdir -p` 真的创建了
`/tmp/ac-approval-test`（`ls` 验证存在），回复“Created …”。

⇒ **手机输入 → opencode 工具调用 → 宿主执行 → 结果回传** 这条链通了。

⚠️ 这一轮**没验到审批卡**：opencode 默认自动批准了这些安全命令
（没有 `session/request_permission`）。审批 UI 仍需用
`permission: ask` 的配置或 codex/fake agent 验；不能因为“这轮没弹”就说审批坏了。

#### 7.13.5 审批卡真机渲染通过；但「批准」后回合被 cancelled（待修）

用 `OPENCODE_CONFIG_DIR` 指向一份 `permission: {"bash":"ask"}` 的临时配置，
再在手机发 `run echo hi`：

- 真机卡片出现：标题「智能体请求批准：echo hi」、命令 JSON、cwd、
  「拒绝」「批准」两个按钮（截图）；
- 点「批准」后 daemon 收到 `ApprovalDecision`，但 opencode 回合
  以 **`cancelled`** 结束，tool 卡片显示「失败了」。

**2026-10-23 用日志查清（重要）**：

- 之前几次“批准”其实**点在了左边「拒绝」按钮**上（x=268 是拒绝的中心；
  批准的中心是 x≈392）⇒ `allow=false`；
- 点对「批准」后日志：
  ```
  [approval] 选项=[allow_once/once, allow_always/always, reject_once/reject] allow=true
  [approval] decide acp-… allow=true hit=true
  [approval] await acp-…：结果=true
  ```
  ⇒ **按钮映射、approvalId、optionId（once）全对**；
- 但 opencode 仍然 `ACP 一轮结束：cancelled`，tool 没有输出。

⇒ 这不是 AirControl 的按钮/映射 bug，是 **opencode ACP 对 `selected/once` 的处理**
（或它对这个 permission 请求的实现）导致的；需要换 Cline/Codex 对照，或给 opencode 报 issue。
**我们的 UI 侧结论：审批卡能正确把「批准」传成 allow=true。**

#### 7.13.6 审批时工具卡不再误报“跑着呢”（2026-10-23 修）

opencode 会在 `session/request_permission` 的同一批消息里提前发
`tool_call_update: in_progress`；界面原来同时显示“待你处理”和“跑着呢”。

修复：

- `AcpApproval` 解析 `toolCall.toolCallId`，`ApprovalRequest` 带到手机；
- 工具卡在 `pendingApproval` 非空且同一 `toolCallId`（或 id 缺失/文本匹配）时，
  把 `in_progress` 显示成 **「等待批准」**（琥珀色），不再说“跑着呢”；
- 纯函数 `acpToolStatusLabel(status, waiting)` + 单测钉住。

真机截图：审批卡在上，工具卡显示「工具 / echo hi / **等待批准**」。
⚠️ 点批准后 opencode 仍 `cancelled`，那是 #14301 的另一半，另案处理。

#### 7.13.7 审批卡按 agent 的选项逐个画（2026-10-23 真机）

opencode 给了三个选项：

```
allow_once/once  allow_always/always  reject_once/reject
```

审批卡现在直接画三个全宽按钮：

```
Allow once     （绿）
Always allow   （绿）
Reject         （红）
```

点 **Always allow** 后 daemon 日志：

```
[approval] decide acp-… allow=true option=always hit=true
[approval] await acp-…：结果=Answer(allow=true, optionId=always)
```

⇒ App → 协议 → broker → ACP 都拿到了 agent 的**原始 optionId**。
opencode 仍以 `cancelled` 收尾（#14301 的另一半，第三方问题）。

工具卡同时显示「等待批准」，不再误报「跑着呢」。

### 7.16 扫码被拒相机后，回退不够明确（2026-10-23 真机走查）

⚠️ **更正**：不是 App 首启自动拉相机，是**我点了首启的「扫码连接」**后
系统弹「允许拍照/录像」。现象仍值得修：

1. 点「不允许」→ 第三方扫码壳弹
   「Barcode Scanner — Sorry, the Android camera encountered a problem…」；
2. 点 X 关闭后，回到连接页；但扫码表单里只有「打开相机扫码」，
   没有紧挨着它的「改用 IP 连接」；
3. 相机不可用时，用户看到的是第三方壳的英文原话，不是我们的人话。

**同日已修**：

- 扫码表单里「打开相机扫码」旁多了 **「改用 IP 连接」**；
  点它直接切到 IP 表单（截图验证），不再要求用户先关掉英文报错再自己找；
- 首启本身**不会**自动拉相机（本次已确认）；首启页也有「手动连接」。
- 仍未改：第三方扫码壳自己的英文报错（它在 `AirScanActivity` 里），
  我们只能保证旁边有可点的回退。

### 7.17 断网保留原页面；只有“重试也不会变对”的失败才收页面（2026-10-23 真机）

用户要求：远程桌面断网时应该**维持原页面在合适状态**显示网络超时；
只有连接码失效才准确断开并提示正确（一次性码 / 永久码逻辑要对）。

实测与修复：

- 原来 `connected` 直接等于 `READY` ⇒ daemon 一被杀，主区域整块切回连接历史
  （终端/ACP 正开着也被踢走）。
- 现在 `connected` = “这次会话还该留着”：真正 READY 过、且不是
  认证/证书/版本这类硬失败 ⇒ 保留原页面；
- 新增 `reconnecting`：顶栏显示 **重连中**（琥珀），内容区上方压一条
  **「网络断了 · 原页面先留着」** + 「立即重试 / 断开」；
- 网络恢复 READY ⇒ 横幅消失，原页面继续；
- **认证失败**（一次性码过期/用过、永久码不认、设备被撤销）⇒ 清 hadSession、
  收页面、走连接失败卡与 `diagnoseConnect`；
- 证书/版本不匹配也按硬失败收页面（安全事件不能伪装成网络抖动）。

真机：

| 场景 | 结果 |
|---|---|
| 固定码连接后 kill daemon | ✅ 终端/ACP 页面保留，顶栏“重连中”，横幅“原页面先留着” |
| 用过期的一次性码 | ✅ 回连接页，标题“连接码不对”，逐条查说明临时码只能用一次/约 3 分钟 |
| 永久码 | ✅ `--pin` 固定码不轮换；首次连接确认后，同一码再次连不重复问 |

一次性码与永久码的权威实现仍在 `PinCode`：
`isFixed` = 永久（不刷新、不过期）；否则一次性（成功即 `refresh()`，3 分钟过期）。

### 7.18 重启 daemon 后不再重新弹“同意连接”（2026-10-23）

现象：App 明明存着令牌，daemon 重启后日志却是
`令牌未通过，改走连接码审批：… 带令牌=true 已授权设备数=1`
—— 用户又得回电脑点一次。

根因：首次连接时 App 可能同时开两条 `/ws`（页面重建 / 重复 addDevice），
两条都走完连接码审批；`devices.pair()` **每调一次就轮换一枚新令牌**，
App 只存下其中一条，服务端保留最后一条 ⇒ 重启后必然有一枚对不上。

修复：新增 `DeviceTokens.pairIfNew()`：
- 设备还没有记录 → 正常发令牌；
- 已有记录 → **不轮换、不重发 Paired**（真正换令牌走显式撤销/重新授权）。

真机验证（同一实例目录、同一固定码，kill 后重启）：

```
19:37:02 [daemon] /term attach（40x57）
19:37:02 [daemon] <- ListAiProfiles
19:37:02 [daemon] <- AcpSync
```

没有“有设备想接进来”，App 也不需要再点同意；截图里终端/ACP 原页面保留，
随后顶栏恢复“已连接”、重连横幅消失。

单测：`pairIfNew` 第二次返回 null，第一枚令牌仍然 `verify` 通过。

### 7.18.1 撤销后重新配对（2026-10-23，单测）

`revoke()` 后 `pair()` 必须发一枚**新**令牌：旧令牌不能再用，新令牌可用。
这条覆盖“手工断开 = 撤销授权”的服务端语义，已加进 `DeviceTokensTest`。
（App 的「断开」按钮走 `disconnectAndRevoke`，会先发撤销帧再摘连接。）

### 7.19 屏幕通道在 daemon 重启后自己回来（2026-10-23）

`/screen` 原来只在**凭据变化**时重试；主连接 READY 了，屏幕却停在
「画面还没来 / 屏幕通道没通」，要手动点「重试接一次」。

修复：`AirScreenView.reconnectNow()`（原生 `reconnectNow`），
页面在 `nowConnected && wasReconnecting` 的边沿触发一次。
不让 `ScreenConnection` 自己退避，避免和 attr 重绘同时开出多条 `/screen`。

真机：屏幕视图连接后 kill daemon → 重启：

```
19:43:57 [daemon] /screen attach 1470x956 @8fps …
19:43:57 [daemon] /screen 收到控制帧 type=state?  {"type":"state?"}
19:44:00 [daemon] /screen … 20 帧 / 2.6 秒 …
```

只有一条 attach；截图上桌面画面自己回来，横幅消失，不需要手动重试。

### 7.20 重连时屏幕输入也硬暂停（2026-10-23）

终端已经 gate；屏幕还留着键条和「打进去」，断网时可能把触摸/按键写进死 socket。

修复：

- `AirScreenAttr.inputEnabled`，页面按 `connected && !reconnecting` 下发；
- Android 原生 `onTouchEvent` 直接返回 false；
- `sendControl` 拦截 `type:text` / `type:key`；
- 页面在重连时收起屏幕键条与「打进去」输入行。

这样断网时画面仍保留（黑屏/最后一帧），但不会产生“看起来点了、其实没发出去”的假操作。

真机截图（kill daemon 后）：屏幕区保留，但底部的 ESC/TAB/方向键整排和
「打进去」输入行**消失**，只剩横幅「输入已暂停，恢复后会自动继续」。
这也验证了页面在 `reconnecting` 时确实收起了屏幕输入控件。

### 7.21 手工断开要先把撤销帧送出去（2026-10-23）

真机：控制面板 →「断开」→ 确认后，App 回到连接页并显示“已撤销授权”；
但服务端 `devices.tsv` 里那台设备的令牌**还在**。

根因：`disconnectAndRevoke` 注释写着“给撤销帧一点时间”，代码却是
`revokeDeviceToken()` 之后**立刻** `removeDevice()` → socket 先关，帧没飞出去。

修复：

- `AirSession.revokeDeviceToken(onSent)` 发完帧后等 300ms 再回调；
- `AirClient.disconnectAndRevoke` 在回调里 `postToKuikly { removeDevice(id) }`；
- 本地令牌先清，界面仍即时回连接页。

真机截图：控制面板「断开」确认框清楚写出“下次连接需要重新确认”。
还要补一次“确认后服务端 devices.tsv 变空”的截图/日志。

### 7.22 单实例按版本分流（2026-10-23）

行业做法：同版本已在跑 ⇒ 单实例附着/提示，不再起第二个；换版本 ⇒
先停旧版再起新版，不静默杀（旧进程里可能还有 agent/终端会话）。

实现：

- `secondInstanceMessage(other, currentVersion)` 分三种：
  - 同版本：`同版本 0.2.8 已在跑 … daemon status / daemon admin`；
  - 旧版本：`跑的是旧版本 0.2.7 … 先 daemon stop --home … 再启动新版`；
  - 版本未知：仍按“别起第二个”拒绝。
- `secondInstanceExitCode`：同版本 **0**（幂等），异版本/未知 **3**。
- 单测 `SecondInstanceTest` 三条。
- 真机 CLI 实测：
  - 同版本第二次启动 → `EXIT=0`，提示同版本已在跑；
  - 把 `service.pid` 版本改成 0.2.7 再启动 → `EXIT=3`，提示先 `daemon stop`。

### 7.23 顶栏长状态会从按钮底下穿过去（2026-10-23 真机）

手工断开后顶栏写了整句“已断开，并撤销了本机授权。下次连接需要重新确认；如果用的是
临时码，还要回Server服务端取一个新的。”——真机截图里这句话**横穿**了顶栏的
`☰` / `设置` 按钮。

修复：

- 顶栏状态文字加 `flex(1f)`，只占自己的格子；
- 断开后的顶栏只说短句「已断开，授权已撤销」，长解释移到 `notice`。

⚠️ 修复已编译，**还没补修复后的真机截图**（下一轮补）。

### 7.24 撤销后同一个永久码也必须重新同意（2026-10-23 真机）

真机：撤销授权后点「重新连接」，本应重新弹「同意连接」；
实际服务端日志却是“令牌未通过 → 改走连接码审批 → **已授权设备**”，
直接又连上了。

根因：撤销时 `devices.revoke()` 删了设备记录，但 `permApprovedCode`
还等于当前永久码 ⇒ `permNeedsApproval` 认为“这个码已经同意过”。

修复：撤销成功时 `permApprovedCode = ""`；提示语也从
“需要新的连接码”改成 **“需要重新同意（连接码可以不变）”**。

真机完整链路已验：

1. 控制面板 →「断开」→ 确认；
2. `devices.tsv` 清空，日志“设备已撤销授权…下次连接需要重新同意”；
3. 点「重新连接」→ 弹出 **「请在电脑上点「同意连接」」**；
4. 同意 → 重新配对，`devices.tsv` 出现**新令牌**，终端恢复。

顶栏同时验证短句「已断开，授权已撤销」，不再横穿 `☰/设置`。

### 7.25 0.2.8 的 iOS/macOS 产物已打出来（2026-10-23）

App Store 0.2.7 仍在审核队列，按 Apple 规则**建不了 0.2.8 版本**；
先把构建准备好：

| 产物 | 结果 |
|---|---|
| iOS 归档 | `build/release-ios/iosApp.xcarchive`，0.2.8 / build 4 |
| macOS 包 | `build/release/AirControl-Server-macOS-v0.2.8.pkg`，66M，3rd Party Mac Developer Installer 已签 |
| 版本链 | `check-version-chain.sh` ✅ 源码/MAS/iOS 一致；App Store 仍 0.2.7（排队） |

⚠️ 第一次 `check-mas-package.sh` **没过**：沙箱里启动 120 秒仍活着、注入可用，
但没采到画面。保留日志后看到真因：

```
java.lang.UnsatisfiedLinkError: libfontmanager.dylib
  Library not loaded: @rpath/libbrotlicommon.1.dylib
```

JDK 的 `libbrotlidec` 用 `@rpath/libbrotlicommon.1.dylib`，而
`bundle-jdk-deps.sh` 只扫 `/opt/homebrew` 绝对引用 ⇒ 漏了它 ⇒ AWT 字体/截图初始化失败。
不是 TCC。

修复：`bundle-jdk-deps.sh` 显式补 `libbrotlicommon.1.dylib`，再统一改写成
`@loader_path`。重打 app-image + MAS pkg 后体检通过：

```
✅ 沙箱里启动后 120 秒仍活着
✅ 屏幕采集拿到真画面
✅ 输入注入可用
✅ MAS 包体检通过
```

### 7.26 桌面「重新检测」真机验证通过（2026-10-23）

`daemon admin` 打开 0.2.8 主面板，AUV 截到窗口，CUA 点击第一个「重新检测」后
服务端日志出现：

```
[daemon] 收到「重新检测」✓ —— 已重跑注入自检并重写能力位 ✓
```

先前“点不动”的真因是**坐标空间用错**：窗口截图是 1416×1230 **像素**，
而窗口 frame 是 708×615 **点**。按点坐标点像素位置会落到背景/别的控件上。
正确做法：用 CUA 返回的截图像素坐标（如第一个「重新检测」≈ 1230,197），
或在 AUV 里按它的坐标契约换算。

这条同时验证了桌面窗口的权限行、版本 0.2.8、以及「重新检测」到服务端
`recheck` 信令的整条链路。

### 7.27 「附近的电脑」搜不到时给出可执行下一步（2026-10-23 真机）

模拟器里 daemon 在 18145 运行、广播线程已启动，但 Android 模拟器 NAT 收不到
主机广播；App 搜索 8 秒后只显示「还没有搜索结果」，没有解释。

修复：

- 搜索结束仍为空 ⇒ 说明「模拟器/NAT、不同网段或访客 Wi-Fi 都可能收不到广播」；
- 同一行给 **「改用 IP 连接」**，不再要求用户自己往下找；
- 去掉重复的顶栏状态与 QR 区第二个「改用 IP」，一屏只留一个回退入口。

真机截图：设置 → 展开连接 → 扫码表单里出现
「没搜到。模拟器/NAT、不同网段或访客 Wi-Fi 都可能收不到广播…」
+ 「搜索附近的电脑」「改用 IP 连接」。

⚠️ 真实手机 + 同一 Wi-Fi 的发现仍未验证（模拟器环境不代表 LAN）。

### 7.28 iOS 也接上“重连输入暂停”（2026-10-23）

共享层已经把 `AirScreen.inputEnabled` / `AirTerminal.inputEnabled` 下发；
Android 已 gate，iOS 之前忽略这两个属性。

补上：

- `AirScreen.m` / `AirTerminal.m` 接收 `inputEnabled`（默认 YES）；
- `AirScreen -p_sendControlJSON:` 与 `AirTerminal -p_sendBytes:` 在 NO 时直接丢弃；
- iOS 归档 0.2.8 重新编译通过（build 4）。

这保证两端在断网保留页面时，都不会把触摸/按键写进死 socket。

### 7.29 本地发布在 macOS 上不再被跨平台打包卡死（2026-10-23）

`release.sh 0.2.8 --app … --dry-run` 原来在 macOS 上会继续调
`pack-daemon.sh linux-x64`，而后者按设计禁止跨平台 ⇒ 本地发布必失败。

修复：macOS 本机只打 **macOS zip/dmg + APK**，Linux/Windows 明确提示交给
CI matrix，不再硬撞 `pack-daemon` 的跨平台闸。

dry-run 实测产出：

```
AirControl-Client-Android-v0.2.8.apk
AirControl-Server-macOS-Apple-Silicon-v0.2.8.dmg
AirControl-Server-macOS-Apple-Silicon-v0.2.8.zip
SHA-256SUMS
```

APK 7.0M / dmg 75M / zip 22M；APK 内含 0.2.8 / minSdk 24。
⚠️ 产物来源是 `develop`，按仓库规矩**只能验、不能发**；正式发布要走
`release/<x.y> → main → tag`。

### 7.30 Android 补上正式应用图标（2026-10-23）

Android Lint 报 `MissingApplicationIcon`：Manifest 里一直没有 `android:icon`，
装到桌面是系统默认图标。

补上：

- `mipmap-*` 自适应前景 + 传统 48/72/96/144/192；
- `mipmap-anydpi-v26/ic_launcher.xml`（背景 #0B0F14 + 前景）；
- Manifest `android:icon` / `android:roundIcon`。

`aapt dump badging` 已确认 APK 带
`application-icon-…: res/mipmap-…/ic_launcher.png`；
Lint 的 MissingApplicationIcon 应消失。

真机补验：系统「App info」页已显示新图标（白色终端窗口 `>_`、蓝底），
不再是默认安卓头像；截图见 2026-10-23 记录。

### 7.31 macOS 0.2.8 构建已上传 TestFlight（2026-10-23）

jpackage 把 `CFBundleVersion` 设成 `2.8`，而 App Store 构建号要求整数；
`pack-mas-pkg.sh` 增加 `AIRCONTROL_MAS_BUILD`，这次用 **12**：

- 重新出签名 pkg，`CFBundleShortVersionString=0.2.8`、`CFBundleVersion=12`；
- MAS 体检通过（沙箱 120s、真画面、输入注入）；
- `asc builds upload` 成功：

```
uploadId 9bf44c38-5781-46eb-b481-f23a8654f197
state    PROCESSING → VALID
build    12 / APP_STORE_ELIGIBLE
```

⚠️ 0.2.7 仍在审核队列 ⇒ **建不了 0.2.8 版本**；这个 build 先作为
TestFlight 构建等后续挂到 0.2.8 版本上，不代表已提交审核。

### 7.32 iOS 0.2.8 签名 IPA 已导出并上传（2026-10-23）

`pack-ios-archive.sh` 打的是未签名归档；用 `asc xcode export` 导出 IPA：

```
version 0.2.8 / build 4 / bundle com.aircontrol.client.ios.zhaoyu
```

上传：

```
uploadId 9d515d9d-ae40-4bca-9919-6991740d8fb6
state    PROCESSING → COMPLETE
build    VALID / APP_STORE_ELIGIBLE
```

至此两个平台都有可用的 0.2.8 构建：

| 平台 | 版本/构建 | 状态 |
|---|---|---|
| iOS | 0.2.8 / 4 | VALID |
| macOS | 0.2.8 / 12 | VALID |

⚠️ 0.2.7 仍在审核队列，**0.2.8 版本还建不了**；这两个 build 先等审核结束后挂到 0.2.8。

### 7.33 无障碍对比度：最弱一档文字 4.10:1 → 4.71:1（2026-10-23）

按 WCAG 2.2 AA 实测 token（不是目测）：

| 对 | 比度 | 结论 |
|---|---|---|
| `textDim` #9BA7B4 / bg #0D1117 | 7.73:1 | ✅ |
| `link` #3B82F6 / bg | 5.15:1 | ✅ |
| `destructiveText` / `destructive` | 5.44:1 | ✅ |
| `textFaint` #6B7683 / bg | **4.10:1** | ❌ 正常字号 |

`textFaint` 被用在占位符、会话次要状态等**正常文本**上，4.10 不过 AA。
改为 `#85909D`：

```
bg #0D1117       5.83:1
surface #161B22  5.33:1
surfaceHi #1F262E 4.71:1  ← 最差值，仍过 AA
```

仍然是"最弱一档"，但可读。真机设置页截图已补，视觉上仍是弱化文字，
没有变成正文色。`Widgets.kt` 里“4.10 达标”的旧注释一并改正。

补记：对比度修复属于 Client；iOS 归档已重打为 **build 5** 并上传
（uploadId `af8b9de5-9f4a-4909-af67-5f7de307cca7`），状态 **VALID /
APP_STORE_ELIGIBLE**。macOS Server 构建 12 不涉及这套客户端色板，保持原构建。

### 7.34 TalkBack 从“整页只有一个空 View”到主按钮可读（2026-10-23）

`uiautomator dump` 实测（修复前）：整个设置页只有一堆空 `FrameLayout`，
`text=""`、`content-desc=""`、`clickable=false` ⇒ **TalkBack 读不到任何东西**。

Kuikly 本身有 `accessibility(...)` 属性（Android 侧 setContentDescription +
ImportantForAccessibility）；给公共按钮集中补上：

- `actionButton` / `iconActionButton` / `iconOnlyButton` / `modifierButton` / `tabButton`；
- icon-only 的菜单按钮补 `label = "打开会话抽屉"`；
- tab 会读“已选中”，修饰键会读“已开启”。

修复后同一页面实测：

```
扫码连接，已选中  click=true focusable=true
IP 连接            click=true focusable=true
连接串             click=true focusable=true
搜索附近的电脑      click=true focusable=true
改用 IP 连接        click=true focusable=true
打开相机扫码        click=true focusable=true
打开会话抽屉        click=true focusable=true
设置               click=true focusable=true
```

⚠️ 仍只是**按钮级**修复：Kuikly 自绘的正文 Text 仍没有 native 节点，
TalkBack 还不能逐段读说明文字。这是 P1，下一步要在框架层做虚拟节点。

（TalkBack 标签随 iOS 归档 build 6 一并上传：uploadId
`da2b7447-dea4-463e-b5d5-208e6a1b3e4d`，状态 **VALID / APP_STORE_ELIGIBLE**；
build 5 作废不再使用。）

### 7.35 发布清单在“没有 release/0.2 分支”时误报绿（2026-10-23）

`check-release-readiness.sh` 原来：

```
rel_sha=$(git rev-parse release/0.2 || echo '?')
behind=$(git log main..release/0.2 | wc -l)
[ "$behind" = 0 ] ⇒ ✅ release/0.2 已经全在 main 里了
```

分支不存在时 `git log` 也失败、`wc -l` 仍是 0 ⇒ **把“根本没有发布分支”
说成“只差 tag”**。实测本机 `release/0.2` 确实不存在。

修复：先 `git rev-parse --verify --quiet release/0.2`；不存在就明确
`❌ 找不到 release/0.2 分支 —— 不能打 tag`，并给出建分支的命令，不再输出绿。

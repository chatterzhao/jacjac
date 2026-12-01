# AirControl 文档体系

AirControl 是 AI 时代的移动总控台：**手机是屏幕，PC/云服务器是主机，AI 是手**。手机通过 Remote Control 模式连接算力节点，指挥跑在其上的任意 AI CLI，本人不做 AI。

## 文档地图

| 文档 | 内容 | 读者 |
|---|---|---|
| [overview.md](overview.md) | 产品定位、哲学、场景、术语表 | 所有人，先读这篇 |
| [handover-line-windows-merge.md](handover-line-windows-merge.md) | **交接**：`line/windows` 那 119 个提交是怎么合进来的（含四个「只有真跑才现形」的坑） |
| [terminology.md](terminology.md) | **术语约定**：PC 侧一律叫 **Server服务端**、移动侧一律叫 **Client客户端**（不许再出现"Server服务端 / Client客户端 / Client客户端…"）；含自检脚本与两条批量替换的坑 | 所有人 |
| [architecture.md](architecture.md) | 系统拓扑、端职责、跨 OS 适配矩阵、关键技术决策（ADR） | 开发者 |
| [three-views-and-task-model.md](three-views-and-task-model.md) | **三视图与任务模型**（2026-10-29 设计稿）：我们**只做通道**；终端=PTY 会话、远程=**一块屏幕**（不是"桌面"）、任务=**以任务为会话**且 **runtime 可切换**（热切不做 ⇒ 换引擎=新 attempt）；AHP 管任务/多端同步、ACP 管一轮对话；含 runtime 目录、消息草稿、P0–P3 验收 | 做任务视图/协议的人 |
| [protocol.md](protocol.md) | 通信协议 IDL、错误码字典、连接与重连状态机 | 开发者 |
| [release-readiness-0.2.10.md](release-readiness-0.2.10.md) | **0.2.10 发布就绪评估**：已验 10 项（含服务端 4 条交互、协议兼容、AHP 任务层）、**两条阻断**（连接失败浮层按钮点不动、码不对仍无限重试）、未验清单；每条都带证据 | 发版负责人 |
| [roadmap.md](roadmap.md) | 开发里程碑、各阶段红线、Non-Goals、验收口径 | 所有人 |
| [references.md](references.md) | 外部参考项目（DSH Mobile 等）的精读结论与借鉴清单 | 开发者 |
| [pairing.md](pairing.md) | 配对：连接串格式、地址挑选、二维码（ADR-5） | 开发者 |
| [dev-environment.md](dev-environment.md) | deck 容器化开发环境：Linux Server服务端模板、跨平台验证步骤、踩坑记录 | 开发者 |
| [scope-and-differentiation.md](scope-and-differentiation.md) | **边界与差异化：我们做什么、不做什么**（取舍准绳） | 所有人 |
| [integration-strategy.md](integration-strategy.md) | 接入策略：ACP → CLI 自带 → PTY 的能力阶梯与能力级降级（ADR-8） | 开发者 |
| [terminal-pipe-design.md](terminal-pipe-design.md) | **终端管道的最优设计**：PTY + 终端模拟器，为何不做逐 CLI 适配 | 开发者 |
| [remote-desktop-design.md](remote-desktop-design.md) | **像素通道设计**：`/screen` 通道、编码协商、脏矩形、采集与输入回传（ADR-10） | 开发者 |
| [security.md](security.md) | **管道安全模型**：配对/授权/加密三分离、能力位、观看指示（ADR-9，收口缺口 G2） | 开发者 |
| [controlled-indicator.md](controlled-indicator.md) | **被控提示（浮窗）＋ 连接历史**：浮窗跟着**服务进程**在（角标＝**连着的 Client客户端 数**，0＝没有）✓、**关浮窗＝停服务**、**点浮窗＝开桌面**；「终端会话」改成「**连接历史**」（已连接在上／断开在下／**每设备一个断开**／默认折叠、展开看终端）✓；断开分**临时码**（要重连）与**永久码**（问是否重置 ⇒ 所有永久码设备重连＋重新授权）✓。含实测接口表与 3 条待拍板 ✓ | 做被控端 UI 的人 |
| [app-management.md](app-management.md) | **应用管理与三方件分发**：tmux/psmux/tailscale **不再打进包** ✗ ⇒ 传 release（官方原名 ＋ sha256 ✓）；**默认不装、不阻塞** ✓（⚠️ 现状是"启动时后台自动装" ✗）；应用管理页接 `roadmap.md` #1064 那七条 ✓ | 做打包/发布/Server服务端界面的人 |
| [feature-requirements.md](feature-requirements.md) | 对标业界手机Client客户端的功能需求与差距清单（2026-09-09） | 所有人 |
| [acp-alignment-2026-10.md](acp-alignment-2026-10.md) | **ACP 对照**：本地 freely/Zed 参考、v1 schema、opencode #14301、AirControl 的审批/模式/能力差距 | 做 ACP/Agent 集成的人 |
| [design/ui-ux-spec.md](design/ui-ux-spec.md) | **UI/UX 规范（Client+Server）**：设计令牌（色/字/间距/圆角/触达）、Client 四屏（任务列表/详情/选 Runtime/远程）、Server 面板、三视图交互契约、状态与异常、可实现性约束、验收判据；Lunacy 设计稿与导出约定见 `design/lunacy/` | 做 UI/UX 与实现的人 |
| [design-system-v2.md](design-system-v2.md) | **设计系统 v2**：Calm technical cockpit；现状审计、token、组件规则、分阶段落地；后端状态/错误/审批契约 | 做 UI/UX/前端/后端的人 |
| [roadmap-review.md](roadmap-review.md) | 路线图评审：阶段排序的问题与修订后的阶段（2026-09-09） | 所有人 |
| [setup-and-tools.md](setup-and-tools.md) | **安装与工具管理**：三种安装方式（skill / 脚本 / 安装包）+ 工具管理界面 | 用户、开发者 |
| [config-templates.md](config-templates.md) | **配置模板**：TOML 模板 + 注释驱动 UI，官方变更不用发版 | 开发者 |
| [release-formal.md](release-formal.md) | **发正式版够不够**：分支模型（gitflow + 两条平台线）、两条发版路、差哪几件（rc/冻结线/hotfix/版本号）| 
| [cross-platform-release.md](cross-platform-release.md) | ⭐ **一份代码、两个平台打包、发到同一个 Release**：两台机器各构建 ⇒ 收齐 ⇒ **只发一次**（GitHub 用 `--clobber`／Gitee 同名跳过 ⇒ 各发各的会互相顶掉）| 发布者 |
| [daemon-lifecycle.md](daemon-lifecycle.md) | **Server服务端的生命周期**：什么时候活/死、谁来收它（**进程泄露的防线** ✓） |
| [distribution.md](distribution.md) | **分发**：该执行哪个脚本、CI 配置、发布后核对 | 发布者 |
| [release-credentials.md](release-credentials.md) | **发版凭据与上传**（**已脱敏** ✓）：六个 secret 各是什么、证书怎么建、p12 怎么导、iOS 归档→ipa→上传那条链、踩过的坑 | 发布者 |
| [macos-dev-bootstrap.md](macos-dev-bootstrap.md) | **macOS 一条命令引导**：模板入仓 / 生成脚本忽略、**有账号→签名公证**、**没账号→本地可打开**、判据与移植办法 | 开发者 |
| [appstore-copy-ios.md](appstore-copy-ios.md) | **App Store 上架文案**（iOS ✓）：名称／副标题／推广文本／描述／关键词五栏各写什么、**为什么这么写**（含刻意不写的那些 ✗）、截图清单、以及上传前必须先办的两件事 | 发布者 |
| [structured-agents.md](structured-agents.md) | **结构化智能体**：受管子进程 + ACP 适配器 + 实测矩阵（能力阶梯的 L1） | 开发者 |
| [kuikly-thread-discipline.md](kuikly-thread-discipline.md) | **线程纪律**：谁能在哪儿碰 Kuikly（主线程碰它必崩，含两个已知例外） | 改Client客户端的人**必读** |
| [verification-handbook.md](verification-handbook.md) | **验证手册**：什么叫"验过了"、自动化点屏幕的铁律、写检查的纪律 | 所有人，尤其动手验之前 |
| [deployment.md](deployment.md) | **部署与调试手册**：编译打包、本地运行、容器化部署、模拟器调试、联调矩阵、常见问题 | 开发者 |
| [windows-dev.md](windows-dev.md) | **在 Windows 上开发**：bundle 直传、CRLF/JDK17 两个坑、双仓库与 ssh 差异、本机编译、**自己搭模拟器+Server服务端调试**（2026-09-26 起） | 开发者 |
| [windows-input-injection.md](windows-input-injection.md) | **Windows 输入注入**：RustDesk 那套（服务拉起/切输入桌面/查返回值）+ **本机隔离实验推翻的结论**（真因是 JNA 结构没写进原生内存 + 合成点击进不了非前台窗口） | 改注入的人**必读** |
| [device-debugging.md](device-debugging.md) | **真机调试（无数据线）**：Tailscale/局域网、装 APK、adb 无线调试、SSH——**已脱敏** | 开发者 |
| [connect-errors.md](connect-errors.md) | **连接报错总表**：每一种处境（服务端没跑／地址错／端口错／码错／等同意／断线…）靠**什么信号**检测出来、Client客户端该说哪句话 |
| [phase0-acceptance.md](phase0-acceptance.md) | Phase 0 验收报告：链路矩阵、逐项对照、复现步骤 | 所有人 |
| [app-client.md](app-client.md) | Kuikly Client客户端Client客户端（Android）：结构、设计依据、构建验证 | 开发者 |
| [kuikly-h5-feasibility.md](kuikly-h5-feasibility.md) | ⛔ 已否决的 H5 验证路径记录（非产品路线，留作 spike 存档） | 历史追溯 |
| [archive/raw-talk.md](archive/raw-talk.md) | 原始讨论稿存档（代号 JacJac，未加工） | 历史追溯 |
| [windows-dev.md](windows-dev.md) | **在 Windows 上开发**：bundle 直传、CRLF 坑、JDK 17、双仓库与 ssh 差异（和 mac 不一样）、本机编译、`--inject-probe` 注入自检 | 做 Windows 端的人 |
| [windows-input-injection.md](windows-input-injection.md) | **Windows 注入调研**：RustDesk 怎么做（注入前切输入桌面 / 检查 `SendInput` 返回值），我们缺哪一层 | 做 Windows 端的人 |
| [handover-windows.md](handover-windows.md) | **Windows 端交接单**：真凶与修法、已验过的清单、十二个实测坑、现成工具、下一步 | **接手 Windows 的人，先读这篇** |
| [windows-shell.md](windows-shell.md) | **在 Windows 上跑 `.sh`**：三种跑法各自的实测结果、`bash -s` 从 stdin 喂（绕开 cmd 的引号规则）、`JAVA_HOME=/d/jdk17`、以及 lsof/ps/timeout 在那边的替代 | **要在那台机器上跑脚本前，先读这篇** |
| [macos-permissions.md](macos-permissions.md) | **macOS 权限与更新惯例**：TCC 是**应用级**（按 bundle id ✓，RustDesk 源码判据 ✓）、它查哪三条权限、怎么装 LaunchDaemon、更新/单实例的行业惯例；**以及我们"裸 java"跑法的坑** | 做 macOS 端的人 |
| [input-ux.md](input-ux.md) | **输入交互**：RustDesk Client客户端怎么做（触摸/光标模式分开 ✓、隐藏输入框**差分**实现实时+退格 ✓、粘滞修饰键的按键行 ✓、两个 FocusNode 的焦点规则 ✓）＋**我们的现状与实现计划** | 做Client客户端输入的人 |
| [testing.md](testing.md) | **测试与夹具**：五个视图（终端/屏幕/截图/省流量/转录）各自的**验证结论与判据** ✓ + **六条夹具纪律** ✓（别凭记忆猜 ☰ 面板状态 ✓、`uiautomator dump` 不会关面板 ✓、下结论前先裁图放大 ✓、别拿"日志里没失败"当成功 ✓、两个Server服务端会抢 ScreenCaptureKit ✓、chip 坐标用 dump 现取 ✓）|
| [user-machine-issues.md](user-machine-issues.md) | **用户机器上的待处理事项**：不属于本项目代码、但会影响使用的问题 ✓（★ **那条已修** ✓：2026-10-04 `git -C /opt/homebrew checkout -- bin/brew` ⇒ **Homebrew 6.0.22** ✓✓；原文那条「必须用官方安装器」的修法**实测是错的** ✗ ⇒ 已更正 ✓；另记「驱动 iOS 模拟器」的四道坎 ✓ 与「还剩一件：bottle 下载源 ✗」✓；**以及 `xcodebuild` 报 `sandbox_apply: Operation not permitted` 的根因（调用方在沙箱里）+ 自动经 tmux 转发的修法 + 必要条件速查表** ✓）|
| [known-test-reds.md](known-test-reds.md) | **已知的测试红，以及为什么它们不是产品 bug** ✓：`DaemonE2ETest` 那条守着「60 秒没监听」✓ 而**照它的配置手起只要 8 秒** ✓ ⇒ 只在全量里红 ⇒ 相互干扰 ✓；另记一条**已修**的（`session-1` 名字撞车 ✓）与「先读失败原文再猜」的教训 ✓ |
| [code-taste.md](code-taste.md) | ★ **什么算好品味** ✓：文件行数 ≤ 500 ✓、判据要落在你真改的那一处 ✓、界面基线（对比度 ≥3:1 ✓／输入框内边距 ≥12dp ✓／键盘遮框要「一聚焦就滚」✓）、别把折叠叠折叠 ✓、设置页该满屏＋子页 ✓、注释只写「为什么」✓；★ **每条都挂着本仓真实踩过的坑**（行号／数字／commit ✓），不是空话 ✓ |
| [coding-standards.md](coding-standards.md) | ★ **什么算好品味** ✓：文件行数 ≤ 500 ✓、判据要落在你真改的那一处 ✓、界面基线（对比度 ≥3:1 ✓／输入框内边距 ≥12dp ✓／键盘遮框要「一聚焦就滚」✓）、别把折叠叠折叠 ✓、设置页该满屏＋子页 ✓、注释只写「为什么」✓；★ **每条都挂着本仓真实踩过的坑**（行号／数字／commit ✓），不是空话 ✓ |
| [independent-review-2026-10.md](independent-review-2026-10.md) | **独立评审（2026-10-23）**：worktree/版本链实测、应用意图、首次启动实测、结构性问题、P0–P2 优先级与验收口径 | 所有人，尤其排期前 |
| [dependency-security-2026-10.md](dependency-security-2026-10.md) | **依赖安全审计（2026-10-23）**：Netty 4.1.111→4.1.139（16 条 CVE）、Ktor 2.3.12→2.3.13（CVE-2024-49580）、其余组件的升级/不升级理由、验证边界、`check-deps-security.sh` 守卫 | 开发者、发版前 |
| [android-signing.md](android-signing.md) | **Android 发布签名现状**：0.2.6 是 debug 证书签的；为什么不能直接换 key；A/B/C 迁移选项；`check-apk-signer.sh` 发布闸与实测 | 发版 / 管密钥的人 |
| [update-installer.md](update-installer.md) | **应用内更新（Android）**：下载 APK → FileProvider → 系统安装器；安全边界、SHA/签名、失败重试、debug 钩子、0.2.7 已发布记录 | 做发版 / 更新的人 |
| [appstore-review-2026-10-23.md](appstore-review-2026-10-23.md) | **App Store 实况（2026-10-23）**：iOS/macOS 0.2.7 都已 WAITING_FOR_REVIEW、无 blocking issue；现在不要重提/改 metadata；被拒时怎么读消息、回复、重提 | 发版负责人 |
| [ui-review-2026-10-24.md](ui-review-2026-10-24.md) | **UI/交互审查（2026-10-24）**：六维评分 7.7/10、通知条/连接卡片/读屏改进、0.2.9 剩余 P1/P2 | 做 UI / 无障碍的人 |
| [discovery.md](discovery.md) | **局域网自动发现**：UDP 47823 广播格式、为什么不用 mDNS、包里为什么没有连接码、Android/iOS 支持边界、验证手法与未验项 | 做首次连接 / 配对的人 |
| [refactor-main-plan.md](refactor-main-plan.md) | ★ **什么算好拆分规划** ✓：文件行数 ≤ 500 ✓、判据要落在你真改的那一处 ✓、界面基线（对比度 ≥3:1 ✓／输入框内边距 ≥12dp ✓／键盘遮框要「一聚焦就滚」✓）、别把折叠叠折叠 ✓、设置页该满屏＋子页 ✓、注释只写「为什么」✓；★ **每条都挂着本仓真实踩过的坑**（行号／数字／commit ✓），不是空话 ✓ |

## 改了什么 → 该同步哪份文档 → 跑哪个守卫

**这一节是这份地图的用处所在。** 文档散着放，改完容易漏同步 ——
所以把"什么改动牵连什么"写下来，而不是指望记性。

| 你改了什么 | 必须同步 | 守卫 |
|---|---|---|
| 线协议（`AirMessage` 三份副本 / 错误码 / 版本号） | `protocol.md`、`roadmap.md` §2 与 §4.2 | `check-all.sh`（协议镜像 / 往返 / 审批往返） |
| 转录合并规则（daemon 或 app 任一侧） | **两份用例表都要补**、`roadmap.md` | `check-merge-rule-parity.sh` |
| 新增平台回调（选图 / 扫码 / 权限 / 生命周期） | `kuikly-thread-discipline.md` | `check-bridge-discipline.sh` |
| 发版相关（脚本、版本号、打包、CI） | `distribution.md`、`dist/public-repo/CHANGELOG.md` | `release.sh <版本> --dry-run` |
- [macOS 上架 Mac App Store（收费 ¥9.9）—— 还差什么](macos-appstore-plan.md) —— **证书 ✗ ／ `.pkg` ✗ ／ 记录 ✗ ／ 付费协议 ✗**，四条各标了「谁能做」✓；含「`Developer ID` ≠ App Store」这类实测过的坑 ✓
  ⚠️ **2026-10-03 实测：其中三条已经过时** ✗✓ —— 记录**已建**（macOS `6818530505` ✓）、付费协议**已签**（10-02 03:56 ✓）、App **已提交过**（且被打回 ✓）⇒ 只剩**证书**还是真卡点 ✓
- [App Store 打回：Guideline 2.1 - Information Needed](appstore-2.1-information-needed.md) —— ★ **两个 App 都被这条打回** ✗✓：**不是崩溃** ✗，是"新账号审核历史少 ⇒ 要**补充信息**" ✓；Apple 原文逐字抄 ＋ 要的**六项**（含**真机录屏**）＋ 改发 **0.2.7** 的决定 ✓
| 用户看得见的行为 | `dist/public-repo/CHANGELOG.md`（写给用户，不是 commit log） | 发布时的文案 / 敏感数据 / 源码泄漏三道闸 |
| 接入层能力（ACP 变体、能力位、降级） | `structured-agents.md`、`integration-strategy.md` | daemon 的 ACP 测试 |
| 边界（做什么 / 不做什么） | `scope-and-differentiation.md` | — （这是判断，不是代码） |
| **新增一个守卫** | **只改 `scripts/check-all.sh` 一处** | CI 的 `守卫` workflow 会自动带上 |

> 规矩：**能力达不到的地方要写清楚达不到**（`roadmap.md` §4.2 就是干这个的）。
> 一份报喜不报忧的文档，比没有文档更坏。

## 命名约定

- 应用名：**AirControl**（目录名 `aircontrol/`，协议 URI scheme `aircontrol://`，tmux 会话前缀 `aircontrol_`）。
- 控制模式：手机 App 指挥远端 AI CLI 的产品模式统称 **Remote Control**（借鉴 DSH Mobile / Cursor Remote Control 的行业命名）。
- 历史代号 JacJac 与 aircmd 仅存在于 `archive/raw-talk.md` 与 git 历史中，正式文档一律不用。

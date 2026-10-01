# 路线图评审（2026-09-09）

> ⚠️ **本文件是 2026-09-09 的评审记录，已被 [roadmap.md](roadmap.md) 的
> 2026-09 重构版取代。** 保留它是因为里面有当时的判断依据，
> 但**阶段划分以 roadmap.md 为准**——本文的 Phase 编号已经重排过。
>
> 评审对象：[roadmap.md](roadmap.md) 的五个阶段（原稿）。
> 评审标准只有一条：**能不能变成一个「手机控制电脑」真正可用的应用**。
> 结论：Phase 0 达标，但阶段排序有一处硬伤、有一处缺失、有一处需要重新论证。

## 1. 先说 Phase 0 的账

Phase 0 的验收口径（一张截图 + 一条命令回显）已达成，见 [phase0-acceptance.md](phase0-acceptance.md)。
但两条原稿约束被实测证伪，需要修正记录：

| 原稿约束 | 实际 | 判断 |
|---|---|---|
| 「PoC 阶段不写 Gradle 多模块」 | daemon / client / app 三个模块 | 约束错了。Kuikly 要 Kotlin 2.1.21、daemon 锁 2.0.21，不拆开互相牵制 |
| 「Kuikly WebView + xterm.js」 | 等宽 `Text` 套 `Scroller` | 当时为了快，但**这笔账要在 Phase 1 还**（见下） |

## 2. 硬伤：终端是「截屏轮询」，不是「终端流」

Phase 0 的实现是 daemon 每 300ms `tmux capture-pane -p -e` 拉一次**全屏快照**，
Client客户端剥掉 ANSI 当纯文本显示。它能证明大动脉，但**不构成「控制」**：

- 没有滚动历史（只有当前屏）；
- 不是流，输出是一跳一跳的；
- 输入延迟最坏 300ms+；
- 光标定位、全屏 TUI（vim/htop/claude 的交互界面）全废——因为快照抹掉了光标语义。

**Phase 1 必须回到「PTY + 终端模拟器」路线**（[roadmap.md](roadmap.md) 原稿的直觉是对的，
只是当时只说了 xterm.js，没说清 PC 侧要换成 PTY）。
完整分析见 [terminal-pipe-design.md](terminal-pipe-design.md)：daemon 只搬运字节，
手机侧嵌一个真正的终端模拟器把字节执行成字符网格。Phase 0 的等宽 Text 方案
保留为「降级显示」的备选，不作为主线。

> 附带结论：这条路决定之后，**daemon 侧要换成 PTY 字节流**（`tmux pipe-pane` 或 pty4j），
> 不再用 `capture-pane` 轮询。

## 3. 排序硬伤：断线重连不该排在 Phase 2

roadmap 把「断线重连 / 前台保活」放在 Phase 2（设备管控）。
但手机的现实是：**锁屏、切 Wi-Fi/蜂窝、切后台，都会断流**。
没有重连与保活，这个应用活不过五分钟——它不是「容错增强」，是**可用性前提**。

→ **前移到 Phase 1**。好消息是设计已经现成（[protocol.md](protocol.md) 第 4 节
的世代号 + 就绪顺序 + adopt 现有会话流），实现成本可控。

## 4. 缺失：感知（通知）

产品哲学写的是「人只在任务节点上给意图、做判断、看结果」。
但如果**人必须一直盯着手机屏幕**才知道 AI 卡住了、要批准、或跑完了，
这条哲学就没兑现。

→ **新增「感知」阶段**：AI 需要输入 / 任务完成 / 异常退出时，手机能收到通知，
人再打开 App。这是「不必一直开着」的关键，也直接对标参考产品的形态
（DSH Mobile 处理审批/追问/进度、Codex Client客户端接续任务）。

## 5. 太晚：一键安装 + 扫码配对排在 Phase 4

roadmap 把分发放「Phase 4 按需」。但**装不上 = 没法真用**：
现在装 daemon 要 `./gradlew installDist` 再手敲一堆参数。

[architecture.md](architecture.md) ADR-5 已经写好方案（install.sh + 取虚拟 IP/PIN/指纹拼 URI + 二维码），
成本很低，收益是「这台电脑从此可被手机控制」。

→ **前移到 Phase 1**。

## 6. 需要重新论证：ADR-1 内嵌 Mina SSHD

ADR-1 的三条理由——零侵入零提权、跨平台一致、绝对路由控制——**用 WS 承载 PTY 字节流同样成立**。
而 SSH 的代价是实打实的：

- Client客户端要背一整套 SSH Client客户端栈。参考项目的实测教训：
  iOS 上 SSH 依赖 NMSSH + OpenSSL，**模拟器编不过，只支持真机切片**（见 [references.md](references.md) 第 4 节）；
- 「切换智能体」的路由控制在 daemon 内部做即可，不需要 SSH 认证层；
- 参考项目（DSH Mobile）**根本不用 SSH**，走 HTTP RPC + 事件流。

→ 建议做一个**决策 spike**：用 WS 承载 `tmux pipe-pane` 的字节流，
和 SSH 方案对比（实现成本 / Client客户端依赖 / 终端保真度）。
在结论出来之前**不投入 Mina SSHD**。

> 注意：这动的是「原稿」级 ADR，需要你拍板；本文只提出质疑与验证路径。

## 7. 修订后的阶段

> 2026-09-09 补充：对标业界同类产品后的功能优先级见 [feature-requirements.md](feature-requirements.md)。
> 该调研把**通知**与**审批**提到 P0，本节据此调整（通知、审批进 Phase 1）。

| Phase | 主题 | 交付 | 相对原稿的变化 |
|---|---|---|---|
| **1** | **可用闭环** | 真实终端流（xterm.js + PTY 字节流）；**协议化接入（ACP / app-server / hooks）+ 审批交互**；**通知**（本地推送 + 深链）；断线重连 + 前台保活；扫码配对（ADR-5）；一键安装脚本 | 吸收原 Phase 1 的配对 + 原 Phase 2 的重连 + 原 Phase 4 的安装；新增审批与通知；终端改回 xterm.js |
| **2** | **控制面（去 SSH 化）** | Action Sheet 折叠面板；@ 文件模糊搜索；AI 报错指示 + 一键切换智能体；会话列表 / 多机器模型 | 原 Phase 1 的 @搜索 + 原 Phase 2 的折叠面板/切换智能体；新增会话模型（diff 深度解析不属管道，见 [scope-and-differentiation.md](scope-and-differentiation.md) §4.2） |
| **3** | **感知与透明** | 成本/token 透明（协议化后可得）；离线推送（FCM/APNs）；流量透明化 | 新增；流量从原 Phase 1 挪来 |
| **4** | **体验增强** | 远程桌面 WebP 单帧流；文件管理 + 在线编辑器 | 原 Phase 3 |
| **5** | **分发生态** | 鸿蒙适配；jpackage 打包；Syncthing 同步引导 | 原 Phase 4（安装脚本已前移） |

**依赖关系**：Phase 1 是唯一的硬门槛——不做完，后面全是空谈。

## 8. 立即要做的三件事

1. **ADR-1 决策 spike**（第 6 节）+ **协议化接入评估**（[feature-requirements.md](feature-requirements.md) 第 4 节）
   ——不解决它，Phase 1 的终端、审批、成本可见性全都定不下来；
2. ~~**重连状态机**~~ ✅ 已完成（世代号 + 退避重连 + 进程级 E2E）；
3. **通知 + 审批交互**——业界共识的第一、第二位能力，我们目前文档零提及。

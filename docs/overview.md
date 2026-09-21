# AirControl 产品概览

> 状态标记：`[原稿]` = 讨论稿既有决策，不再动摇；`[补充]` = 整理/对标参考实现后补齐，需评审转正。
> 上游文档：[README.md](README.md)（文档地图与命名约定）

## 1. 一句话定位

**AirControl 是 AI 时代的“KVM 切换器”——手机是屏幕，PC/云服务器是主机，AI 是手。不做 AI，让所有 AI 都能被手机指挥。**

Slogan：顺应 AI Vibe 化趋势，将手机连接算力节点，通过对话释放 PC/云端级能力。

产品边界一句话版：**手机（控制端）→ 管道（AirControl）→ 智能体（AI CLI，跑在执行端）**。

## 2. 术语表

`[补充]` 概念统一命名，全部正式文档一律使用这些词。

| 术语 | 定义 |
|---|---|
| 控制端 | 手机 App（Kuikly + KMP），发号施令、渲染终端/桌面、统计流量 |
| 执行端 | 无 GUI 常驻 Daemon（Kotlin/JVM），内嵌 SSH Server，管理 tmux 与 AI CLI |
| 智能体 | 执行端上的 AI CLI 进程（Claude Code / Aider / …），跑在 tmux 会话里 |
| 切换智能体 | 一键终止当前 CLI 进程并切换到另一个 CLI，复用同一 tmux 会话 |
| 管道 | AirControl 本身。只做控制与传输层，绝不自建 Agent |
| Remote Control | 产品控制模式的统称：手机以远程控制面板形态指挥远端算力节点，不搬 IDE |
| 双通道 | SSH 通道（终端数据流）+ WebSocket 通道（控制/文件/截图流），统一 Token 关联 |
| 知情即控制 | 只统计手机↔执行端链路流量并透明展示，不做后台限流 |

## 3. 产品哲学（三条红线，不可违背）`[原稿]`

1. **管道与水源**：AirControl 是极致的控制层与管道，绝不自己造 Agent。底层 AI CLI 是水源；水源出问题，靠“切换智能体机制”（一键切换 CLI）解决。
2. **Vibe 化操作**：用户只表达直觉意图，AI 完成底层复杂操作。去 SSH 化：Action Sheet + 模糊搜索，而非命令行记忆。
3. **知情即控制**：全局流量透明化，只统计手机与执行端之间的链路流量。把控制权交还用户，拒绝自作聪明的后台限流。

## 4. 核心场景 `[原稿]`

| 场景 | 流程 |
|---|---|
| 编程开发 | 手机发令 → PC 端 Claude Code 执行 → 终端实时滚动。报错？底部一滑切换 Aider，新智能体读取本地代码继续干 |
| 数据汇总 | 资料在 PC 里，手机发令“清洗 Q3 下的 CSV 日志生成 Markdown”，PC 端 AI 遍历目录、读取数据、本地生成文件 |
| 云端调遣 | 地铁上掏出手机，连接租用的 Sealos 容器（跑着 Claude Code），发指令跑测试，流量角标实时跳动 |

## 5. Remote Control 模式的定位 `[补充]`

对标产品验证了这一形态（见 [references.md](references.md)）：

| 产品 | 形态 |
|---|---|
| DSH Mobile | 手机按官方协议连电脑上的 DeepSeek Harness，处理审批/追问/进度 |
| Cursor iOS | 启动云端 Agent + Remote Control 操作电脑上的 Agent |
| ChatGPT 桌面版 | Codex 进入移动端后接续 Mac 主机上正在运行的任务 |
| Claude Code Remote Control | 手机接续本机会话 |

共同结论：**具体编码交给 Agent 后，人只在任务节点上给意图、做判断、看结果——这些动作不要求人坐在电脑前。** AirControl 的定位是远程控制面板，不是把完整 IDE 搬到手机上；长 Prompt、大段 Diff、持续思考仍属于桌面。

AirControl 与上述产品的差异化：**它们绑定单一 Agent 家族，AirControl 通过“切换智能体机制”兼容任意 AI CLI，且坚持终端级透明渲染（tmux + 伪终端），控制粒度更深一层。**

## 6. 远期生态：多端工作区同步（非阻塞）`[原稿]`

- 产品愿景：公司 PC 和家里 Mac 都装了 Daemon，手机对 A 机器改了一半，回家打开 B 机器，上下文和文件改动自动同步。
- 引导模式（优先）：Daemon 检测系统是否已装 Syncthing；有则接管 REST API 配置共享，无则弹官方链接引导安装。
- 内嵌模式（远期）：Syncthing 核心库打包进 Daemon，免安装透明同步。
- 定位：诱人的增强功能，绝不阻塞 MVP 主干。

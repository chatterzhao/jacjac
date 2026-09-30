# 原始讨论稿（历史存档，未加工）

> 来源：公众号讨论的完整定稿文本，未做任何整理。仅作历史存档，内容以 `docs/` 下的正式文档为准。
> 文中代号 JacJac 已在正式文档中统一更名为 AirControl。
>
> --- 以下为原文正文 ---

经过对网络穿透、SSH 底层机制、跨 OS 命令分发、以及 UI 框架纯净度的深度推演，我们彻底扫清了从“概念”到“工程落地”的最后盲区。
以下为融合所有讨论精华的绝对最终版工程宪章。本文档将作为 AI 编码与团队执行的唯一准则，不再做架构级动摇。
JacJac 项目蓝图：AI 时代的移动总控台 (最终定稿)
〇、一句话定位与 Slogan
电梯 Pitch：
"JacJac 是 AI 时代的‘KVM 切换器’——手机是屏幕，PC/云服务器是主机，AI 是手。我们不做 AI，我们让所有 AI 都能被你的手机指挥。"
Slogan：
"顺应 AI Vibe 化趋势，将手机连接算力节点，通过对话释放 PC/云端级能力。用移动的便利和算力节点的威力，让工作生活起飞。"
一、产品哲学与核心场景
1. 核心哲学
管道与水源：JacJac 是极致的控制层与管道，绝不自己造 Agent。底层 AI CLI 是水源。水源出问题，通过极速“换脑机制”（一键切换 CLI）解决。
Vibe 化操作：用户只需表达直觉意图，AI 自动完成底层复杂操作。去 SSH 化，用 Action Sheet 和模糊搜索打造Client客户端体验。
知情即控制：全局流量透明化，只统计手机与Server服务端之间的链路流量。把控制权交还给用户，拒绝自作聪明的后台限流。
2. 核心场景
编程开发：手机发令，PC 端 Claude Code 执行，终端实时滚动。报错了？底部一滑切换 Aider，新大脑读取本地代码继续干。
数据汇总：资料躺在 PC 里，手机发令“清洗 Q3 下的 CSV 日志生成 Markdown”，PC 端 AI 自己遍历目录、读取数据、本地生成文件。
云端调遣：在地铁上掏出手机，连接花 20 块租的 Sealos 容器（跑着 Claude Code），发指令跑测试，终端疯狂滚动，流量角标实时跳动。
二、技术架构选型 (纯血 Kotlin 全栈铁三角)
三、端的重构与跨 OS 支持机制
1. 重新定义“端”
Client客户端：纯 Kuikly Kotlin DSL UI + KMP 逻辑。职责：发号施令、渲染终端、显示画面、统计流量。
Server服务端：无 GUI 的常驻后台 Kotlin/JVM Daemon。职责：内置 SSH Server、管理 tmux 会话、调用本地 AI CLI、屏幕捕获、执行文件操作。
2. Server服务端跨 OS 适配机制 (Kotlin 统一逻辑，分发不同命令)
Server服务端是一套核心 Kotlin 代码跑在 JVM 上，针对操作系统的差异，通过 System.getProperty("os.name") 判断，在代码里做“if/else”分发不同系统命令。
终端会话管理：
Linux/Mac: 执行 tmux new-session -A -s JacJac_claude。
Windows (无 WSL): 降级直接调用 powershell.exe，不支持断线重连。
文件 @ 模糊搜索：
优先检测 fd 命令，有则全平台执行 fd <keyword>。
无 fd 降级：Mac/Linux 执行 find，Windows 执行 Get-ChildItem。
远程桌面动态降级：
Windows/macOS/带桌面 Linux：支持捕获屏幕。
无桌面 Linux/云容器：Daemon 返回 CAP_SCREEN_UNSUPPORTED，Client客户端直接隐藏桌面按钮。
3. 为什么不依赖系统 OpenSSH？
坚决不使用系统自带 OpenSSH，必须在 Daemon 内部使用 Apache Mina SSHD 自建 SSH 服务。
零侵入零提权：不碰系统 sshd_config，不需要 root 权限，普通用户双击即跑，避免破坏用户系统原有服务。
跨平台一致：只要 JVM 跑起来，SSH 服务就起来，完美契合 Docker/Sealos 等云原生环境。
绝对路由控制：在代码层拦截认证，动态决定将连接路由到哪个 tmux 会话，实现优雅的“换脑”机制。
四、核心功能模块深潜
1. Secure AI Login (重塑 SSH 体验)
双通道并行：App 后台同步建立 SSH（终端数据流）和 WebSocket（控制/文件/截图流），通过统一设备 Token 关联。
tmux 会话绑定：SSH 强制登录即执行 tmux -f ~/.tmux.JacJac.conf attach，拒绝进入默认 Shell，确保环境严格绑定特定 AI 工具。
2. 杀手级 UX：一键脚本与扫码直连
放弃手动输入 IP 和 PIN 码。Server服务端的部署必须做到“一键拉起，扫码即连”。
Linux/云服务器：执行 curl -fsSL https://JacJac.com/install.sh | bash。

> **【归档注】** 上面这个域名和 `aircontrol.dev` 一样**都不存在**——是当时的设想。
> 实际地址见 [install-server.md](../install-server.md) / 公开仓。本文保留原样作历史记录。
脚本/安装包自动化职责：
环境自检（无 JRE 则自动下载/内置）。
静默检测并配置 ZeroTier/Tailscale，自动加入虚拟局域网。
获取虚拟 IP 后，结合生成的 PIN 码与公钥指纹，拼装 URI（JacJac://connect?ip=100.x.x.x&pin=1234&fp=8A3F）。
在终端输出该 URI 的字符画二维码（或 Win/Mac 弹出小窗口显示二维码）。
Client客户端：首页只有“扫码连接设备”按钮。扫码后自动解析并在后台静默完成握手，用户无感配对。
3. 远程桌面 (务实的演进路线)
PoC 阶段：直接拉取一张系统截图显示，验证通道可用。
MVP 阶段 (GPU 加速单帧流)：废弃复杂视频流硬编解码。PC 端使用 JNA 调用 DXGI (Win) / ScreenCaptureKit (Mac) / X11 (Linux) 捕获屏幕，内存中压缩为高质量 WebP 单帧推送。Client客户端直接渲染。画质极佳，工程量可控。
流量透明化：画面右上角实时显示 链路流量: ↓ 15.4 MB，用户根据流量自发控制开关。
4. “甩锅机制”与容错设计
状态指示器：PC 端 AI 进程异常退出时（通过检查 tmux pane 的进程 PID），手机顶部亮黄灯提示。
一键切换大脑：提示框提供“切换至 Aider 重试”，将多 CLI 切换变为产品亮点。
五、远期生态：多平台工作区同步 (非阻塞)
定位：极其诱人的增强功能，绝不阻塞 MVP 主干。
产品愿景：用户在公司 PC 和家里 Mac 都装了 Daemon。手机对公司 PC 的代码改了一半。回家打开 Mac，上下文和文件改动自动同步。
实现策略：
引导模式（优先）：Daemon 设置加滑块“开启工作区多平台同步”。检测系统是否已装 Syncthing。若有，接管 REST API 配置共享；若无，弹官方链接引导安装。
内嵌模式（远期）：将 Syncthing 核心库打包进 Daemon，实现免安装透明同步。
六、开发里程碑与红线
放弃幻想，按以下阶段严格执行。AI 编码时严禁跨阶段过度设计。
Phase 0: 48 小时 PoC 生死验证 (极简主义)
目标：跑通“手机发消息 -> Server服务端执行 -> 手机渲染”大动脉。严禁搞复杂 UI 和工程化封装。
网络连通：两边直接安装 Tailscale，硬编码 Tailscale IP 实现打通。不搞自动发现。
终端验证：Kuikly 中写一个包含 WebView 的自定义组件加载 xterm.js。Server服务端用 Kotlin 起个 Ktor WebSocket，收到消息后执行 ls，结果通过 WS 推给手机，xterm.js 打印。验证 Kuikly 与 WebView 的线程通信。
桌面验证：Server服务端用 Kotlin Robot 截图转 Base64 推到手机，Client客户端用 Kuikly 的 Image 组件显示。验证通道可用。
UI 布局：随便，能用就行。输入框直接用 Kuikly 的 TextField 组件垫在 WebView 组件下方即可。
跨平台验证：必须额外拿一台 Linux 测试机（或 Docker 容器）验证纯终端连通性，确保架构不为单机绑死。
Phase 1: 核心大动脉与伪终端 (2-3 周)
接入 Apache Mina SSHD，跑通“自然语言 -> Claude Code 执行 -> 伪终端彩色渲染”闭环。
实现流量统计拦截器（KMP 层），终端右上角显示流量。
实现 PIN 码 + 指纹缩略图配对逻辑。
文件 @ 提及基础功能：调Server服务端 find 或 fd 做模糊搜索。
Phase 2: 设备管控与容错 (2-3 周)
Kuikly 实现底部设备栏折叠面板（Action Sheet 式样）。
实现 AI 报错状态指示与一键切换 CLI。
断线重连机制，SSH 断线视为假死，网络恢复后自动重连。
Phase 3: 终极体验与流媒体 (3-4 周)
远程桌面切换为 GPU 加速 WebP 单帧流（JNA 调 DXGI/SCK/X11）。
Windows UAC 权限与 Mac 屏幕录制权限引导。
远程文件管理与在线编辑器。
Phase 4: 分发与生态 (按需)
实现一键安装脚本与二维码扫码直连。
鸿蒙端编译与适配。
Daemon 打包为独立可执行文件（jpackage 打包带 JRE 版本）。
引导集成 Syncthing 多平台同步。
七、启动前必备“三件套” (Phase 0 首日任务)
在让 AI 写第一行业务代码前，必须确立以下基础定义：
1. 通信协议 (IDL - 纯 Kotlin data class)
enum class PayloadType { COMMAND, FILE_LIST, SCREEN_REQ, ERROR, STATUS, CAP_SCREEN_UNSUPPORTED }
data class JacJacMessage(
    val req_id: String,       // 追踪生命周期
    val session_token: String,// 绑定设备与 tmux
    val type: PayloadType,
    val payload: String       // JSON 或 Base64
)
2. 错误码字典 (给 UI “甩锅”用)
E001: CLI_NOT_FOUND (提示：未检测到 Claude Code，请安装或切换大脑)
E002: WORKSPACE_NO_PERMISSION (提示：Daemon 无法写入工作目录)
E003: SCREEN_CAPTURE_PERMISSION_DENIED (提示：请授权屏幕录制权限)
E004: TMUX_NOT_FOUND (提示：当前环境无 tmux，已降级为裸 Shell，不支持断线保持)
3. Server服务端 Daemon 启动配置模板
java -jar JacJac-daemon.jar \
  --ws-port 8080 \
  --ssh-port 2222 \
  --workspace "~/Projects" \
  --pin "1234"
八、最终定调
蓝图已定。从产品哲学到跨平台架构，从底层内置 SSH 封装到扫码分发，全栈 Kotlin 保证了逻辑的极致复用与纯净。通过 JVM 统一宿主、分发系统命令的机制，我们以极小代价跨过了 Win/Mac/Linux 三个平台鸿沟。
PoC 阶段不搞工程化，不写 Gradle 多模块，不搞异构 UI，硬编码 IP，一张截图，连接打印即胜利。
准备开机。

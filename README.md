# AirControl

**AI 时代的 KVM 切换器：手机是屏幕，PC/云服务器是主机，AI 是手。**

不做 AI，只做管道 —— 让跑在你电脑上的任意 AI CLI，都能被手机指挥。

- **Server服务端**：那台电脑上的守护进程、桌面面板与浮窗，握着算力、文件与终端
- **Client客户端**：手机上那个 App，负责看结果、发指令、点批准
- 两者之间只有一条直连通道，**不经过我们的服务器**

## 现在能做什么

| 视图 | 能力 |
|---|---|
| **终端** | PTY / tmux 会话，输入法直连、点按定位光标、字号自适应 |
| **屏幕** | 看得见、点得动、打得出字（macOS + Windows）；省流量模式三个杠杆一起收 |
| **任务** | 每个任务一条独立 ACP 会话：流式回复、工具调用卡片、点一下批准、多任务互不阻塞 |

运行时目录如实报告本机装了什么（OpenCode / Claude Code / Codex / DeepSeek Harness / Qwen Code）；
**只有已验证 ACP 接入的运行时能创建任务**，其余显示「仅终端」而不是假装可用。

已发布版本与用户可见变更看 [`dist/public-repo/CHANGELOG.md`](dist/public-repo/CHANGELOG.md)。

## 仓库结构

| 目录 | 是什么 |
|---|---|
| `daemon/` | Server服务端：线协议、终端、屏幕采集与注入、agent 适配器、任务注册表 |
| `app/` | Client客户端（Kotlin Multiplatform / Kuikly），Android / iOS / 桌面 |
| `client/` | 两端共用的协议编解码与会话状态机 |
| `term/` | 终端模拟器（转义序列与渲染） |
| `docs/` | 设计、协议、验收与踩坑记录 —— **入口是 [`docs/README.md`](docs/README.md)** |
| `scripts/` | 守卫、打包与发布脚本（107 个，每个都能单独跑） |
| `dist/` | 发布产物与公开仓镜像 |

## 开始

```bash
bash scripts/check-all.sh     # 满闸：37 项守卫 + 定向测试 + 打包；必须 0 退出
```

- 环境：JDK 17；改 `app/` 还要 Android SDK 与 `ANDROID_HOME`
- **第一次接触**：先读 [`AGENTS.md`](AGENTS.md)（分支规矩与日常五步）、再看 [`CONTRIBUTING.md`](CONTRIBUTING.md)
- **代码规范**：最长方法 60 行、参数 5 个、单文件 1500 行 —— 数字与检查命令在
  [`docs/coding-standards.md`](docs/coding-standards.md)，为什么是这些数在
  [`docs/code-taste.md`](docs/code-taste.md)
- **验收口径**：结论必须来自实测；改动用户看得见的东西，判据是**截图**，不是「编译通过」

## 术语

只有两个名字：**Server服务端**、**Client客户端**。
不要写「执行端 / 移动端 / 控制端 / 被控端」，也不要写裸的「服务端 / 客户端」——
理由与替换时的两个坑见 [`docs/terminology.md`](docs/terminology.md)。

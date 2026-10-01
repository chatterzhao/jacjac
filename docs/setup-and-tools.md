# 安装与工具管理

> 上游：[roadmap-review.md](roadmap-review.md) §7、[scope-and-differentiation.md](scope-and-differentiation.md)
> 状态：**主体已实现**（见 [roadmap.md](roadmap.md) Phase A）。
> 实现位置：`daemon/src/main/kotlin/dev/aircontrol/daemon/setup/`（ShellConfig / AiProfile / AiSetup / AiSetupCli）。
> 未实现的：**工具自动安装**（现在是让 AI 按 skill 装）、配置模板（[config-templates.md](config-templates.md) 那一套）。

这份文档定的是**「怎么把东西装上」和「装完怎么管」**——包括 AirControl 自己，
也包括它依赖的那些工具。

---

## 1. 两个层次，别混在一起

| | 装什么 | 为什么需要 |
|---|---|---|
| **AirControl Server服务端** | 我们的 daemon | 手机连上电脑的那条通道 |
| **辅助工具** | tmux / Tailscale / AI CLI | **AirControl 自己不管干活**，干活的是这些 |

**装完 AirControl 不等于能用**——机器上没有任何 AI CLI，连上了也没意义。
所以这两层要在同一个流程里照顾到。

---

## 1.1 运行依赖：Server服务端和Client客户端完全不同

**别把两边混为一谈**——它们的依赖不是一个量级。

### Server服务端（跑在你电脑上的那个）

| 依赖 | 必需？ | 谁负责装 | 现状 |
|---|---|---|---|
| **Java 17+** | ✅ **必需** | Linux：`install.sh` **自动下便携 JRE**（不动系统）<br>macOS：⚠️ **目前要用户自己装** | 见下 |
| **tmux**（Windows 上是 **psmux**） | 🟡 强烈建议 | AI 装 / 用户装 | 没有会降级（少会话管理） |
| **Tailscale** | ⬜ 可选 | 用户自己装并登录 | 只在"手机在外面也要连"时才需要 |
| **AI CLI** | ✅ **必需** | AI 装 | **没它连上了也没意义** |

#### ⚠️ Windows 上那个 `tmux` 不是 tmux

**真正的 tmux 没有 Windows 版**（POSIX 程序，官方构建只有 Linux / macOS）。
Windows 上原生能跑的是 **[psmux](https://github.com/psmux/psmux)**——用 Rust 重写的 tmux 替代品。

所以无论用 `winget install psmux` 装、还是从官方 release 下 zip 解压，都出来**三个文件**：

```
psmux.exe    pmux.exe    tmux.exe
```

**它们是同一个 psmux 的三个别名版本，不是真正的 tmux。**
摆三个名字纯粹是**照顾敲命令的习惯**（大家用惯了 `tmux`），敲哪个都一样——
官方 README 的原话是 *"Use `psmux`, `pmux`, or `tmux`. They're identical."*

实测（2026-09-27）：三个文件**大小完全相同**（7180288 字节）、SHA-256 不同
（内嵌的自更新元数据不同）、**共享同一个 socket、看得到彼此建的会话**——
确实是"一个程序、三个名字"。

**为什么值得写清楚**：看到 `tmux.exe` 很容易以为"这台机器上有 tmux"，
然后按真 tmux 的行为去预期、报问题报到 tmux 项目去。
**Windows 上的 psmux 问题要去找 [psmux](https://github.com/psmux/psmux)，不是 tmux。**

AirControl 自己的做法：**主名用 `psmux.exe`**（别在托管目录里摆一个 `tmux.exe` 让人误会），
**别名照样放齐**（用户敲 `tmux` 的习惯得照顾）。托管目录是 `~/.aircontrol/bin/`。

**Server服务端是 JVM 程序**（Kotlin 编译成字节码），所以**它绕不开 Java**——
这是打包成 19.5 MB 也解决不了的事：**发布包里没有 JRE**。

**⚠️ 已知缺口**：`install.sh` 的便携 JRE 只覆盖 Linux
（下载地址写死了 `/linux/${arch}/jre/`）。**macOS 用户得自己 `brew install openjdk@17`。**

> 可补：Adoptium 也有 macOS 的 JRE 包，`install.sh` 里把平台段改成变量即可。
> **是否补，待定**——它会让 macOS 的安装多下载 ~40 MB。

### Client客户端（App）

| 平台 | 需要 Java？ | 为什么 |
|---|---|---|
| **Android** | ❌ **不需要** | Kotlin 编译成 **dex**（打进 APK），运行时是 ART |
| **iOS** | ❌ 不需要 | Kotlin/Native 编译成原生二进制 |
| **鸿蒙** | ❌ 不需要 | 同上 |

**所以用户装 App 不用管任何运行时环境**——这是"一键装"该有的样子。
**Server服务端那边达不到这个程度，是因为它要跑在用户已有的机器上、还要起 CLI 进程。**

### 暂时支持的 AI CLI

| CLI | 别名里的工具段 | 状态 |
|---|---|---|
| **DeepSeek harness** | `dsh` | 目标之一（配置方式待验证） |
| **OpenAI Codex CLI** | `codex` | 目标之一（`CODEX_HOME`） |
| **Claude Code** | `claude` | 目标之一（`--settings`） |
| **OpenCode** | `opencode` | 目标之一（`OPENCODE_CONFIG`） |

**这四个是"暂时支持"的范围**。别的一律走 PTY 兜底——**任何 CLI 都能用，
只是拿不到结构化审批**（这正是 §3.4 那条"兜底是不变量"的意思）。

### 各平台打包现状

| 平台 | Server服务端 | 手机 App |
|---|---|---|
| **macOS arm64** | ✅ 有包（**需自装 Java**） | ❌ |
| **macOS Intel** | ❌ 无包 | ❌ |
| **Linux x64** | ✅ 有包（**含便携 JRE**） | ❌ |
| **Windows** | 🟡 借用 Linux 包（纯 JVM，含 `daemon.bat`） | ❌ |
| **Android** | — | ✅ APK |
| **iOS** | — | ❌ |
| **鸿蒙** | — | ❌ |

---

## 1.2 权限边界：配置在Server服务端，Client客户端**只读 + 选择**

**这条是硬边界，不是偏好。**

写入配置的动作包括：生成 CLI 的配置文件、改用户的 `.zshrc`。
**这些权限太敏感，不能让远程设备触发。**

| | Server服务端（桌面应用） | Client客户端（App） |
|---|---|---|
| 读终端列表 / alias 列表 | ✅ | ✅ |
| **写配置、改 `.zshrc`** | ✅ **只能在这** | ❌ **不提供** |
| 选择用哪个终端 / 哪个 alias | ✅ | ✅ |
| 启动 | ✅ | ✅ |

**为什么**：手机可能丢、可能被别人拿到。**一个人拿到你的手机，不该等于能改你电脑的 shell 启动脚本** ——
`.zshrc` 写坏的后果是"你所有终端都打不开"（见 §3.8），
而那个后果会**发生在Server服务端**，不在手机上。

**所以协议里只有读**：

```
Client客户端→daemon    list_terminals / list_ai_profiles     ← 读
daemon→Client客户端    terminals / ai_profiles               ← 读的结果
Client客户端→daemon    open_agent / switch_session / …       ← 用
（没有 save_ai_profile / delete_ai_profile）
```

> **曾经的错误**：早期版本把 `save_ai_profile` / `delete_ai_profile` 放进了协议，
> 等于**任何已配对的手机都能写Server服务端的 `.zshrc`**。已移除。

### 1.2.1 Server服务端持有的东西

Server服务端是**唯一**的配置事实源。它记着：

| 记什么 | 放哪 |
|---|---|
| 这台机器上有哪些**终端**（zsh / bash / fish / pwsh…） | `~/.aircontrol/` 下 |
| 有哪些 **AI 档案**（= 别名） | `~/.aircontrol/ai-auth/<档案名>/` |
| 每个档案的配置 | 同上，各自的原生格式 |

**用户新装了一个终端**（比如 brew 装了 fish）→ **在Server服务端界面上添加** → 之后Client客户端就能读到、能选。

**Client客户端不自己发现终端**——它读Server服务端给的列表。因为"这台机器上有哪些终端"是**Server服务端的事实**，
手机猜不了也不该猜。

### 1.2.2 终端工具的默认值（开发时）

**配置时让用户勾选用哪个终端**，但**开发时要给每个系统一个默认值**——
用**系统自带、且大家倾向用的那个**：

| 系统 | 默认 |
|---|---|
| macOS | zsh（系统自带，10.15 起就是默认 shell） |
| Linux | bash（绝大多数发行版自带） |
| Windows | powershell（系统自带） |

**用户没勾就按这个来**——不能让他"不选就没法用"。

## 2. 安装 AirControl：三种方式，各管一类人

| 方式 | 给谁 | 入口 | 状态 |
|---|---|---|---|
| **skill** | 有 AI 助手的人 | 把 `aircontrol-skill.md` 丢给自己的 AI，说「按这个装」 | ✅ 已有 |
| **脚本** | 习惯命令行的人 | `curl -fsSL <公开仓>/install.sh \| bash` | ✅ 已有 |
| **安装包** | 前两条都跑不通时 | 从 Release 手动下载 zip，自己解压 | ✅ 已有（产物在） |

**三者的关系不是「三选一」，而是「逐级降级」**：

```
skill    ── 最省事（AI 全包：判断平台、装依赖、配 CLI）
  ↓ 没 AI 助手
脚本     ── 一条命令（选包 / 便携 JRE / 多源回退 / SHA 校验 / 打印配对信息）
  ↓ 脚本也跑不通（网络、权限、奇怪环境）
安装包   ── 手动（最少依赖，但后面的事都得自己做）
```

**为什么 skill 排第一位**：真实用户不会执行脚本（**会执行脚本的人本来就会配置**）。
让他们**已有的 AI** 去装，门槛才是真的降下来。

> ⚠️ **`install.sh` 已经处理了便携 JRE**（`install.sh:117-156`）：Linux 上没 Java 时
> 自动下载 Temurin JRE 17 到安装目录，**完全不动系统**。macOS 上提示 `brew install openjdk@17`。
> **手动装（第三种方式）没有这一层**，Java 要自己保证。

---

## 3. 工具管理：**在Server服务端做**（见 §1.2 的权限边界）

| 途径 | 说明 | 状态 |
|---|---|---|
| **脚本** | 命令行装（或用 skill 让 AI 装） | 🟡 skill 已写 |
| **Server服务端界面** | 装工具 + 生成配置 + 写别名 | ❌ **未实现** |

⚠️ **不在Client客户端做。** 写入配置、改 `.zshrc` 这类动作权限太敏感，
不该由远程设备触发（理由见 §1.2）。**Client客户端只读结果、只做选择。**

**Server服务端可能跑在无桌面的云主机上**，所以"Server服务端界面"有两种形态：
- **有桌面**（自己的电脑）→ 本地窗口
- **无桌面**（云主机）→ 走**终端里的交互界面**，而不是图形窗口

### 3.1 Server服务端的工具管理要能做什么

```
检测  →  这台机器上装了哪些（tmux / tailscale / 各 AI CLI），以及有哪些 shell 终端
安装  →  缺哪个装哪个，用该工具官方的安装方式
配置  →  填 URL / API Key / Model，按该 CLI 的原生格式生成配置文件
别名  →  生成别名并安全地写进用户选中的那些终端配置（ShellConfig 负责）
```

**做完之后，Client客户端读到的就是这些结果**（§1.2.1）。

### 3.2 配置隔离（硬性）

**绝不能污染用户已有的配置。**

| 位置 | 放什么 |
|---|---|
| `~/.aircontrol/ai-auth/<档案名>/` | **只放 AirControl 管的东西**——每个档案一个目录 |
| 用户的 `~/.claude/`、`~/.codex/` | **一个字节都不碰** |

参考 `~/.ai-auth` 那套（目录名编码语义 + 每个工具一个当前槽位），
但**用自己的目录**，两边互不干扰。

**这样做的直接好处**：用户卸载时**整个删掉 `~/.aircontrol/ai-auth/` 就行**，
他自己的 AI 配置毫发无损。

### 3.3 配置是怎么生成的（实现方案）

**流程只有一条**：

```
手机 App 里填 / 选（工具、提供商、模型、权限）
     ↓
Server服务端按**该 CLI 自己的格式**生成配置文件
     ↓
写进 ~/.aircontrol/ai-auth/<档案名>/config/
     ↓
生成 / 更新别名，指向那份配置
     ↓
「快速启动」点一下 → 新建 tmux 会话 → 执行别名
```

**配置由 App 生成，不由用户手写**——这是这个功能存在的全部理由：
用户不会写 `settings.json`，也不该知道它长什么样。

### 3.4 关键分歧：这个 CLI 支不支持「启动时传入配置路径」

**这一条决定了我们能不能"指哪儿用哪儿"。**

| 类型 | 说明 | 我们的做法 |
|---|---|---|
| **A. 支持传入** | 启动时能传文件或目录 | 配置放**我们的目录**，别名把路径传进去。**完全不碰它的默认目录** |
| **B. 不支持** | 只认官方默认位置 | **实现时再定**。可能要借环境变量，或换 `HOME` 之类的包装方式；也可能那就只能"引导用户自己去配" |

**已知属于 A 的（五个全部实测确认）**：

| CLI | 怎么指定 | 形态 | 验证手段 |
|---|---|---|---|
| **Claude Code** | `--settings <文件>` | 单文件 | `--help` |
| **Codex** | `CODEX_HOME=<目录>` | **一整个目录** | `codex doctor` **打印出它实际用的路径** |
| **OpenCode** | `OPENCODE_CONFIG=<文件>` | 单文件 | **独特标记对照**：设了它就读我的，不设就读默认 |
| **Cline** | `--config <目录>`（另有 `--data-dir`） | 一个目录 | `--help` |
| **dsh**（DeepSeek harness） | **`DSH_HOME=<目录>` + `--profile <名字>`** | 一个目录（`$DSH_HOME/profiles/<名字>/`） | 不传 `--profile` 时报 "`--profile <name> is required`" |

**五个全部是 A 类** —— 意味着整套「配置放我们自己的目录、别名指过去」的方案
**对这四个目标工具全部适用**，不会撞上"只认官方默认目录"的墙。

> **验证方法值得记下来**（下次加新 CLI 时照做）：
> 1. 先看 `--help` / `<cmd> doctor` 里有没有传路径的参数或路径回显
> 2. **环境变量不会出现在 `--help` 里**——opencode 就是这样。
>    对靠环境变量的，**放一个独特标记进配置，设与不设各跑一次对照**，
>    能读到标记才算数。
> 3. 都不行才是 B 类。

**已知属于 B 的**：暂无。

### 3.4.1 权限是配置的一部分，不是单独的机制

**「权限档位」在不同 CLI 上的落点完全不同**：

- Claude Code：启动参数 `--dangerously-skip-permissions`
- 别家：可能是配置文件里的一个字段，也可能根本没有这个概念

**所以我们的做法是**：**档案里只存一个权限档位**（如 `auto` = 完全权限），
生成配置时**翻译成该 CLI 认的形式**——是参数就写进别名，是字段就写进配置文件。

**别名最后一段就是它**（`airctl-dsh-ds-flash-auto` 的 `auto`），
理由见 §3.5：**它是危险档位，必须在名字里显式可见，不能藏在配置里。**

---

### 3.5 AI CLI 的配置怎么放：参考 `~/.ai-auth` 的做法

**这一节是设计的核心**，因为「每个 CLI 的配置方式都不一样」——不是我们想设计成
这样，是它们本来就是这样。

#### 它们各自的指定方式（实测）

| CLI | 怎么指定配置 | 配置的**形态** |
|---|---|---|
| **Claude Code** | `claude --settings <文件>` | **单个文件** `settings.json` |
| **OpenCode** | `OPENCODE_CONFIG=<文件> opencode` | **单个文件** `settings.json` |
| **Codex** | `CODEX_HOME=<目录> codex` | **一整个目录**（`auth.json`、`config.toml`、`history.jsonl`…） |
| **Cline** | `cline --config <目录>` | **一个目录** |

**注意最后两行**：有的指向**文件**、有的指向**目录**。
所以我们的存储不能假设"一个档案 = 一个 json 文件"，得**按目录组织、由启动方式去指**。

#### `~/.aircontrol/ai-auth/` 的结构

**目录名 = 别名名**，一一对应，不用记两套。

```
~/.aircontrol/ai-auth/
  airctl-dsh-ds-flash-auto/          一个档案 = 一个别名
    tool                             dsh          ← 冗余存一份，方便脚本判断
    meta.json                        显示名、创建时间（AirControl 自己的元数据）
    config/                          该 CLI 的配置，**用 CLI 自己的格式**
      settings.json                  （Claude / OpenCode：单文件）
      或 auth.json + config.toml + …  （Codex：多文件）
```

**两条设计约束**：

1. **配置用 CLI 原生格式存**，我们不发明新格式。
   否则 CLI 一升级改了格式，我们就要跟着改——**那就变成"适配"了**，而我们的定位是不需要适配。
2. **`config/` 目录整体交给 CLI**。Codex 会往里写 `history.jsonl` 之类的运行时数据，
   我们**不读、不解析、不同步**——那是它的地盘。

#### 别名命名

```
airctl - <工具> - <提供商> - <模型> - <权限>
  │        │        │         │        └─ 权限模式
  │        │        │         └────────── 模型
  │        │        └──────────────────── 提供商
  │        └───────────────────────────── 工具
  └────────────────────────────────────── 固定前缀（AirControl）
```

**例**：`airctl-dsh-ds-flash-auto`

```
dsh    工具（DeepSeek harness）
ds     提供商（DeepSeek）
flash  模型（flash 档）
auto   权限模式（自动批准，即完全权限）
```

**权限模式 `auto` 的含义要写明白**：它对应各 CLI 自己的"跳过权限确认"开关
（Claude Code 的 `--dangerously-skip-permissions` 就是这一类）。
**这是一个危险档位**——用它意味着 AI 在Server服务端可以不经确认直接动手。
所以：

- 它必须是**命名里显式可见的一段**，不能藏在配置里
- 界面上要**能一眼看出当前选的是不是 auto**

> 其他权限模式（如每次都要批准）暂未定，等实现时再定名。

#### 启动方式（按 `tool` 分支）

```zsh
# Claude Code           —— 指向**文件**
alias airctl-claude-ds-pro-auto='claude --settings "$HOME/.aircontrol/ai-auth/airctl-claude-ds-pro-auto/config/settings.json"'

# OpenCode              —— 指向**文件**
alias airctl-opencode-ds-flash-auto='OPENCODE_CONFIG="$HOME/.aircontrol/ai-auth/airctl-opencode-ds-flash-auto/config/settings.json" opencode'

# Codex                 —— 指向**目录**
alias airctl-codex-ds-pro-auto='CODEX_HOME="$HOME/.aircontrol/ai-auth/airctl-codex-ds-pro-auto/config" codex'

# Cline                 —— 指向**目录**
alias airctl-cline-ds-flash-auto='cline --config "$HOME/.aircontrol/ai-auth/airctl-cline-ds-flash-auto/config"'

# dsh（DeepSeek harness）—— 实测确认走 DSH_HOME + profile
alias airctl-dsh-ds-flash-auto='DSH_HOME="$HOME/.aircontrol/ai-auth/airctl-dsh-ds-flash-auto/dsh" dsh --profile ds-flash'
```

**用 `$HOME` 而不是写死的绝对路径**——这样整个 `~/.aircontrol/ai-auth/` 连同别名
可以整体搬到另一台机器（或换个用户）而不用改。

> ⚠️ 参考的 `~/.ai-auth` 那套用的是写死的绝对路径（`/Users/<用户名>/...`）。
> 我们改进这一点：**写 `$HOME`**。

### 3.6 配置表单（App 端长什么样）

**字段顺序是有讲究的**——第一个字段决定"写到哪儿"，所以它排最前：

| # | 字段 | 说明 |
|---|---|---|
| **1** | **目标终端**（**多选**） | **自动检测这台机器上有哪些**，列出来让用户勾。**勾几个，别名就写几处** |
| 2 | **别名** | 给一个建议值，**但用户可以自己改**；开头强制 `airctl-`，没写就自动补 |
| 3 | 工具 / 提供商 / 模型 | 拼出别名主体，也是生成配置的依据 |
| 4 | **权限档位** | **由用户选**，不是我们替他定 |
| 5 | URL / API Key | 用户自己填（§3.4.1：权限是配置的一部分） |

**关于别名那一条**：

- 建议值 = `airctl-<工具>-<提供商>-<模型>-<权限>`（如 `airctl-dsh-ds-flash-auto`）
- **用户可以整段改掉**——它是他自己的快捷方式，不是我们的命名规范
- **但 `airctl-` 前缀是强制的**：没写就补上，写了别的就纠正过来
  （理由：这是 AirControl 生成的，得能一眼认出来、也方便将来批量清理）

### 3.7 写进哪些文件：自动检测 + 多选

**第一步是问系统"你有哪几个终端"，不是我们写死一份列表。**

| 终端 | 配置文件 | 检测 |
|---|---|---|
| **zsh** | `~/.zshrc` | 文件存在 |
| **bash** | Linux `~/.bashrc`；macOS `~/.bash_profile`（也常是 `~/.bashrc`） | 文件存在 |
| **fish** | `~/.config/fish/config.fish` | 文件存在 |
| **PowerShell** | `$PROFILE`（Windows / 跨平台都有） | `pwsh` 或 `powershell` 在 |
| **cmd** | ⚠️ **没有标准启动脚本** | 见下 |

**多选就是"都写"**：勾了 zsh + bash，同一份别名在 `.zshrc` 和 `.bashrc` 里**各有一份**——
用户换 shell 也能用。**这是他勾多个的意义。**

**⚠️ cmd 的问题**：cmd 不像 zsh/bash 那样有启动脚本，它靠注册表 `AutoRun`。
**先标记为待验证**——改注册表比改文本文件危险得多，**没验证清楚之前不要动**。

### 3.8 写入必须满足的四条（硬性）

| # | 要求 | 做法 |
|---|---|---|
| 1 | **改前先备份** | `~/.zshrc.airctl.bak`（带时间戳更好）。**每改一个文件都先备份它** |
| 2 | **幂等** | 重复保存**不会重复写**。靠标记块：先搜自己的块，有则整块替换，无则追加 |
| 3 | **只动自己那块** | `# >>> airctl managed >>>` … `# <<< airctl managed <<<` 之外，**一个字节都不碰** |
| 4 | **原子写** | 临时文件 + rename。**不允许直接 `writeText` 覆盖 shell 配置**——写一半断电就毁了 |

**并且用 Kotlin 读写，不调用 `sed -i`**：macOS 是 BSD sed（`-i` 要带空参数）、
Linux 是 GNU sed（`-i` 不带），**写错一个 `.zshrc` 就烂了**。

### 3.9 开发与测试纪律（防误改）

**这是唯一会破坏用户环境的功能，所以纪律要写在文档里，不能只靠自觉。**

| 纪律 | 做法 |
|---|---|
| **测试绝不碰真实配置** | 测试时把 `HOME` 指到临时目录，**在真实 `~/.zshrc` 上跑测试是禁止的** |
| **必须有的单测** | 标记块内替换／块外一个字符不变／重复执行幂等／文件不存在／块只有一半／CRLF 行尾／文件末尾无换行 |
| **实测验收** | 拿一份**真实 `.zshrc` 的副本**跑一遍，`diff` 确认**只有标记块变了** |
| **备份可回滚** | 备份文件要能被用户自己找到、自己还原 |

**一条底线**：**这个功能出问题时，用户损失的不能超过"多了一行 alias"**——
所以宁可少写，不可写错。

---

## 4. 手机 App 的界面划分

**两个入口，职责不同——一个管「用」，一个管「管」。**

```
首页
 └─ 抽屉（左上汉堡打开）
      └─ 右上角 [+]  ← 快速启动：列出可用档案，点一下就启动
                        （tmux 新建会话跑那个别名）

设置
 └─ 新增一个折叠区（和「连接Server服务端」并列）  ← 安装与配置
       ├─ 装了哪些工具 / 缺哪些
       ├─ 装工具
       └─ 配档案（URL / Key / Model）
```

| 入口 | 位置 | 职责 | 频率 |
|---|---|---|---|
| **快速启动** | 抽屉**右上角 `+`** | **用**——列出档案，点击启动 | **高频** |
| **安装与配置** | **设置**里的折叠区 | **管**——装工具、配 Key | 低频 |

**为什么这么分**：高频的（启动）放在顺手的地方；低频的（安装配置）
收进设置，别占首屏。这和现在「连接Server服务端」在设置里折叠是同一个思路。

### 4.1 快速启动的底层

点一个档案 → **tmux 新建会话**（tmux 没装则自动装）→ 执行对应的别名
（如 `airctl-dsh-ds-flash-auto`）。

**别名怎么来**：安装/配置时写进 shell 配置。但这块有个**必须守住的底线**：

> ⚠️ **绝不能改坏用户的 `.zshrc`。**

**安全做法**（详见 §6）：
- 只动**自己带标记的一块**，标记外一个字节不碰
- **用 Kotlin 直接读写文件，不调用 shell 命令**——避开 macOS/Linux 的 `sed -i` 差异
- 原子写（临时文件 + rename），避免写一半断电把配置毁掉
- 幂等：先搜，有则改，无则增
- **Windows 没有 `.zshrc`**，需要抽象成「启动方式」而非「别名」

---

## 5. 分阶段

| 阶段 | 做什么 | 依赖 |
|---|---|---|
| **1** | skill 补全工具安装说明 | 无（纯文档） |
| **2** | Server服务端：工具的检测 / 安装 / 写配置接口 | `~/.aircontrol/ai-auth/` 格式定稿 |
| **3** | 手机 App：设置里的「安装与配置」折叠区 | 阶段 2 |
| **4** | 手机 App：抽屉右上 `+` 快速启动 | 阶段 2、3（要有档案可列） |
| **5** | shell 配置的安全读写（含 Windows 抽象） | 独立，风险最高，单独做单独测 |

**阶段 5 必须单独做、单独测**——它是唯一可能**破坏用户环境**的一块。

---

## 6. 红线

| 不能做 | 为什么 |
|---|---|
| ❌ 改 `~/.claude`、`~/.codex` 等已有配置 | 那是用户自己的 |
| ❌ 改 `.zshrc` 标记区块以外的内容 | 改坏了用户终端就打不开 |
| ❌ 用 `sed -i` 等 shell 命令改配置文件 | macOS/Linux 语法不同，写错就毁 |
| ❌ `sudo` 装东西 | 不需要 root；用户没授权 |
| ❌ 替用户选 AI CLI / 模型 / 服务商 | 那是用户的决定 |
| ❌ 把 API Key 写进 AirControl 的文件、日志、回显 | 密钥只进它自己的配置 |
| ❌ 卖云服务器、做数据中继 | 那是「不经过第三方」这条定位的底线 |

---

## 7. 和 roadmap 的关系

`roadmap-review.md` §7 的 Phase 2 里有一条「**一键切换智能体**」。这份文档是它的扩写：

```
原：「一键切换智能体」  =  切换已经装好的 CLI
现：「智能体管理」  =  检测 → 安装 → 配置 → 档案管理 → 一键切换 → 别名生成
```

**为什么必须扩写**：原来那条**假设 CLI 已经装好了**。但对真实用户
（教师、职员）来说，**「装 CLI」和「配 API Key」才是真正的门槛**——
跨不过这一步，「一键切换智能体」根本无从谈起。

---

## 6. Windows / psmux：tmux 配置怎么落（2026-09-26 ✓✓✓✓✓）

**背景** ✓：Windows 上**没有 tmux** ✗ —— 那边装的是
[psmux](https://github.com/psmux/psmux) ✓（WinGet 包 `marlocarlo.psmux` ✓），
**并且它装了一个 `tmux.exe` 别名** ✓ ⇒ **在 Windows 上敲 `tmux`，跑的是 psmux** ✓。

### ⚠️ 第一个坑：psmux 的配置搜索顺序**和 tmux 不一样** ✗

| | 按顺序找，**第一个找到的就停** |
|---|---|
| **tmux** | `~/.tmux.conf` → `~/.config/tmux/tmux.conf` → `/etc/tmux.conf` ✓ |
| **psmux** | **`~/.psmux.conf` → `~/.psmuxrc` → `~/.tmux.conf` → `~/.config/psmux/psmux.conf`** ✓ |

⇒ **两条结论** ✓：
1. **psmux 【会读 `~/.tmux.conf`】** ✓ ⇒ **我们那套布置在 Windows 上【不用改路径】就生效** ✓（**实测见下** ✓）；
2. ⚠️ **但谁要是新建了 `~/.psmux.conf`，`~/.tmux.conf` 就【不再被读】** ✗ ⇒
   **AirControl 那块会【静默失效** ✗。⇒ **所以：不要在 Windows 上随手建 `~/.psmux.conf`** ✓；
   **真要建，第一行必须是 `source-file ~/.tmux.conf`** ✓。

### ⭐ 实测（winos-c，psmux 3.3.8 ✓）

```
psmux -V                     ⇒ tmux 3.3.8 psmux 3.3.8 (66cf613 2026-08-18)
~/.tmux.conf                 ⇒ 标记块 3 行 + 块外的 psmux 专属项
~/.aircontrol/tmux.conf      ⇒ 2078 字节，合法 UTF-8，LF 行尾（AirControl 生成的那份）
psmux show-options -g -v …   ⇒ 六条【全部生效】✓
```

**⇒ 关键一条** ✓：**`source-file ~/.aircontrol/tmux.conf` 里的 `~`，psmux 【会展开】** ✓
（**文档只承诺 `PSMUX_CONFIG_FILE` 的 `~` 会展开** ✗ ⇒ **这条是【实测出来的** ✓）。

### ⚠️ 第二个坑：**`bind -n WheelUpPane …` 在 psmux 上【无效** ✗

`TmuxConfig.settings()` 里那条 ✓：
```
bind -n WheelUpPane if-shell -F -t = "#{mouse_any_flag}" "send-keys -M" "if -Ft= '#{pane_in_mode}' …"
```
**那个键名是 tmux 的特殊键** ✗ ⇒ **psmux 不认** ✓
（**实测：`psmux list-keys` 共 63 行，里面【没有 WheelUpPane** ✗，**而其余六条设置都生效** ✓）。

**psmux 的等价物是它自己的选项** ✓：
```
set -g scroll-enter-copy-mode on     # 默认就是 on ✓，显式写一遍免得将来版本改默认
```

⇒ **所以 Windows 上要补这一条** ✓（**放在 `~/.tmux.conf` 的【标记块之外】** ✓，见下）。

### ⭐ 三个文件的分工（Windows 与 macOS 一致 ✓）

| 文件 | 谁管 | 能不能手改 |
|---|---|---|
| `~/.aircontrol/tmux.conf` | **AirControl 生成** ✓ | ❌ **改了会被覆盖** ✗ |
| `~/.tmux.conf` 的**标记块内** | **AirControl** ✓（`# >>> airctl managed >>>` … `# <<< airctl managed <<<` ✓） | ❌ |
| `~/.tmux.conf` 的**标记块外** | **人** ✓ | ✅ **平台专属项写这儿** ✓ |

### ⚠️ 未验的一件事（如实记 ✗）

**`default-terminal "screen-256color"` 在 Windows 上会不会碍事** ✗ ——
它设的是 **pane 里的 `TERM` 环境变量** ✓。**Windows 原生程序不看 `TERM`** ✓，
**但 Git Bash 里的 ncurses 程序会看** ✓（**Git 自带 terminfo，含 `screen-256color`** ✓）
⇒ **推测无害，但【没实测过** ✗（**要验得在 pane 里跑 `infocmp` / `less`** ✓）。

### ⚠️ 落盘时踩到的两个坑（都跟"写文件"有关 ✓）

**坑一：PowerShell 5.1 的 `-File` 按 ANSI 读脚本** ✗

我给 Windows 传含**中文注释**的 `.ps1` 脚本（UTF-8 **无 BOM**）✓，
`powershell -File` 却**按 GBK 解码** ✗ ⇒ **脚本里的中文字符串在内存里就已经是乱码** ✓ ⇒
`Add-Content` 把**双重编码**的内容写进了 `~/.tmux.conf` ✓
（**字节层面仍是合法 UTF-8** ✓，所以 `file` 看着没问题 ✗，**但内容是「鈺愨晲鈺愨晲」** ✓）。

⇒ **解法（本会话采用的** ✓）：**别用脚本传内容** ✗ ——
**在本地写好文件，用 `scp` 传过去** ✓（**scp 只搬字节，不解析、不转码** ✓）。

**坑二：Python 3.9 的 `Path.write_text()` 不认 `newline=`** ✗

我写了 `p.write_text(body, encoding='utf-8', newline='\n')` ✓ ⇒ **`TypeError`** ✗ ⇒
**本地文件根本没被写** ✓ ⇒ **而 `scp` 于是把【上一版坏文件】又传了一遍** ✗ ⇒
**回读时"看起来没变"** ✓ —— **而我【没检查退出码** ✗，差点当成"scp 没生效" ✓。

⇒ **解法** ✓：**用 `write_bytes(body.encode('utf-8').replace(b'\r\n', b'\n'))`** ✓，
**并在每一步之后【检查退出码** ✓（**这条是本会话反复立过的规矩** ✓）。

**⇒ 两条合起来一句话** ✓：**"写进文件"和"写对文件"是两件事** ✓ ——
**前者看退出码** ✓，**后者看回读的字节** ✓（**本会话 §42 补 已记过同一件事** ✓）。

---

## 7. 测 harness 用 **opencode**（免费 ✓）—— 别的别碰（2026-09-26 用户定的 ✓）

### 用户的原话

> **注意如果要测试 harness，测试 opencode，它是免费的。其他如 claude code、codex cli 等都是要收费，我们没登录。**

⇒ **所以本机验「转录 / 结构化会话」那条支，只用 `opencode`** ✓ ——
**别去调 `claude` / `codex` / `cursor-agent`** ✗（**它们要收费、而我们没登录** ✓，
**跑起来只会得到"要你登录"** ✗，**那是环境限制，不是产品缺陷** ✓ ——
**分不清这两件事，就会把一个不存在的 bug 记进 roadmap** ✗）。

### 这台机器上的实测（2026-09-26 ✓）

```
opencode            /Users/zhaoyu/.opencode/bin/opencode    版本 1.18.32 ✓
opencode acp        ★ 就是我们要的：start ACP (Agent Client Protocol) server ✓
可用模型（10 个，其中 7 个带 -free ✓）：
  opencode/big-pickle · ling-3.0-flash-fin-free · longcat-2.5-preview-free
  mimo-v2.6-flash-free · muse-spark-1.3-contributor-free · nemotron-3-ultra-free
  nemotron-3.5-lightning-free · space-bunny-free
  deepseek/deepseek-flash · deepseek/deepseek-v4-pro
认证：~/.local/share/opencode/auth.json ⇒ ● DeepSeek (api)  ← **已登录 ✓**
```

### ⭐ 而项目**本来就认它** —— 只差版本号那一格

`daemon/.../integration/AgentCatalog.kt` 里早就有这一条 ✓：

```kotlin
AgentSpec(
    command = "opencode",
    label = "OpenCode",
    acpArgs = listOf("acp"),          // ← 和 `opencode acp` 对得上 ✓
    promptImage = true,
    loadSession = true,
    evidence = "opencode 1.18.31 / 2026-…：初始化回 protocolVersion=1，" +
        "loadSession=true，sessionCapabilities{close,fork,list,resume}，…",
)
```

⇒ **验过的是 1.18.31** ✓，**而这台装的是 1.18.32** ✓ —— 所以**那份 evidence 值得复验一次** ✓。

### ⇒ 于是它解锁了一个卡了很久的待办

**「转录 / ACP 支」** ✓ 一直是**「等一个 ACP CLI 来验」** ✗（**`docs/testing.md` §7.5 记着** ✓：
界面上的文案「这台机器还没有已被验证支持结构化的 CLI」✓，**而那正是当时的事实** ✓）。
**现在有了** ✓ —— **`opencode acp` ＋ 已认证的 DeepSeek** ✓ ⇒ **那条支可以真的验一遍了** ✓。

**判据**（照 §7.5 那条链 ✓）：
```
① Server服务端 `<- ListAiProfiles` 该不再是 `AiProfiles 0 个`
② 手机上「转录」视图该从"还没有结构化会话"变成**真的事件流**（一块一块来的那种 ✓）
③ 而 `AgentCatalog` 的 evidence 要按**这次实测**更新（版本号 + 真实握手内容 ✓）
```

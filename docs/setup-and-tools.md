# 安装与工具管理

> 上游：[roadmap-review.md](roadmap-review.md) §7、[scope-and-differentiation.md](scope-and-differentiation.md)
> 状态：`[规划]`，未实现部分在下方标注。

这份文档定的是**「怎么把东西装上」和「装完怎么管」**——包括 AirControl 自己，
也包括它依赖的那些工具。

---

## 1. 两个层次，别混在一起

| | 装什么 | 为什么需要 |
|---|---|---|
| **AirControl 执行端** | 我们的 daemon | 手机连上电脑的那条通道 |
| **辅助工具** | tmux / Tailscale / AI CLI | **AirControl 自己不管干活**，干活的是这些 |

**装完 AirControl 不等于能用**——机器上没有任何 AI CLI，连上了也没意义。
所以这两层要在同一个流程里照顾到。

---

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

## 3. 工具管理：也是两个途径

| 途径 | 说明 | 状态 |
|---|---|---|
| **脚本** | 命令行装（或用 skill 让 AI 装） | 🟡 skill 已写 |
| **桌面应用界面** | App 里的**工具管理界面**：安装 + 配置 | ❌ **未实现** |

**「桌面应用」这里指的是执行端侧的界面能力，手机 App 是它的操作入口。**
理由：执行端可能跑在**没有桌面的云主机**上（Sealos / 轻量云），
它自己弹不出窗口；而用户手上一定有手机。

### 3.1 工具管理界面要能做什么

```
检测  →  这台机器上装了哪些（tmux / tailscale / 各 AI CLI）
安装  →  缺哪个装哪个，用该工具官方的安装方式
配置  →  填 URL / API Key / Model，写进那个工具自己的配置
```

### 3.2 配置隔离（硬性）

**绝不能污染用户已有的配置。**

| 位置 | 放什么 |
|---|---|
| `~/airctl-ai-auth/<档案名>/` | **只放 AirControl 管的东西**——每个档案一个目录 |
| 用户的 `~/.claude/`、`~/.codex/` | **一个字节都不碰** |

参考 `~/.ai-auth` 那套（目录名编码语义 + 每个工具一个当前槽位），
但**用自己的目录**，两边互不干扰。

**这样做的直接好处**：用户卸载时**整个删掉 `~/airctl-ai-auth/` 就行**，
他自己的 AI 配置毫发无损。

---

## 3.5 AI CLI 的配置怎么放：参考 `~/.ai-auth` 的做法

**这一节是设计的核心**，因为「每个 CLI 的配置方式都不一样」——不是我们想设计成
这样，是它们本来就是这样。

### 它们各自的指定方式（实测）

| CLI | 怎么指定配置 | 配置的**形态** |
|---|---|---|
| **Claude Code** | `claude --settings <文件>` | **单个文件** `settings.json` |
| **OpenCode** | `OPENCODE_CONFIG=<文件> opencode` | **单个文件** `settings.json` |
| **Codex** | `CODEX_HOME=<目录> codex` | **一整个目录**（`auth.json`、`config.toml`、`history.jsonl`…） |
| **Cline** | `cline --config <目录>` | **一个目录** |

**注意最后两行**：有的指向**文件**、有的指向**目录**。
所以我们的存储不能假设"一个档案 = 一个 json 文件"，得**按目录组织、由启动方式去指**。

### `~/airctl-ai-auth/` 的结构

**目录名 = 别名名**，一一对应，不用记两套。

```
~/airctl-ai-auth/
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

### 别名命名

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
**这是一个危险档位**——用它意味着 AI 在执行端可以不经确认直接动手。
所以：

- 它必须是**命名里显式可见的一段**，不能藏在配置里
- 界面上要**能一眼看出当前选的是不是 auto**

> 其他权限模式（如每次都要批准）暂未定，等实现时再定名。

### 启动方式（按 `tool` 分支）

```zsh
# Claude Code           —— 指向**文件**
alias airctl-claude-ds-pro-auto='claude --settings "$HOME/airctl-ai-auth/airctl-claude-ds-pro-auto/config/settings.json"'

# OpenCode              —— 指向**文件**
alias airctl-opencode-ds-flash-auto='OPENCODE_CONFIG="$HOME/airctl-ai-auth/airctl-opencode-ds-flash-auto/config/settings.json" opencode'

# Codex                 —— 指向**目录**
alias airctl-codex-ds-pro-auto='CODEX_HOME="$HOME/airctl-ai-auth/airctl-codex-ds-pro-auto/config" codex'

# Cline                 —— 指向**目录**
alias airctl-cline-ds-flash-auto='cline --config "$HOME/airctl-ai-auth/airctl-cline-ds-flash-auto/config"'

# dsh（DeepSeek harness）—— 写法待确认，先按它自己的文档来
alias airctl-dsh-ds-flash-auto='...'
```

**用 `$HOME` 而不是写死的绝对路径**——这样整个 `~/airctl-ai-auth/` 连同别名
可以整体搬到另一台机器（或换个用户）而不用改。

> ⚠️ 参考的 `~/.ai-auth` 那套用的是写死的绝对路径（`/Users/<用户名>/...`）。
> 我们改进这一点：**写 `$HOME`**。

## 4. 手机 App 的界面划分

**两个入口，职责不同——一个管「用」，一个管「管」。**

```
首页
 └─ 抽屉（左上汉堡打开）
      └─ 右上角 [+]  ← 快速启动：列出可用档案，点一下就启动
                        （tmux 新建会话跑那个别名）

设置
 └─ 新增一个折叠区（和「连接服务端」并列）  ← 安装与配置
       ├─ 装了哪些工具 / 缺哪些
       ├─ 装工具
       └─ 配档案（URL / Key / Model）
```

| 入口 | 位置 | 职责 | 频率 |
|---|---|---|---|
| **快速启动** | 抽屉**右上角 `+`** | **用**——列出档案，点击启动 | **高频** |
| **安装与配置** | **设置**里的折叠区 | **管**——装工具、配 Key | 低频 |

**为什么这么分**：高频的（启动）放在顺手的地方；低频的（安装配置）
收进设置，别占首屏。这和现在「连接服务端」在设置里折叠是同一个思路。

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
| **2** | 执行端：工具的检测 / 安装 / 写配置接口 | `~/airctl-ai-auth/` 格式定稿 |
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

`roadmap-review.md` §7 的 Phase 2 里有一条「**一键换脑**」。这份文档是它的扩写：

```
原：「一键换脑」  =  切换已经装好的 CLI
现：「大脑管理」  =  检测 → 安装 → 配置 → 档案管理 → 一键切换 → 别名生成
```

**为什么必须扩写**：原来那条**假设 CLI 已经装好了**。但对真实用户
（教师、职员）来说，**「装 CLI」和「配 API Key」才是真正的门槛**——
跨不过这一步，「一键换脑」根本无从谈起。

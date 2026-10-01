# 配置模板：注释即文档

> 上游：[setup-and-tools.md](setup-and-tools.md) §3.3–§3.6
> 状态：`[规划]`，未实现。本文要解决的是**「官方字段一变就得发版」**这个维护陷阱。

---

## 1. 要解决的问题

Server服务端做可视化配置，字段从哪来？三条路，前两条都是坑：

| 做法 | 问题 |
|---|---|
| ❌ **字段硬编码在 Kotlin 里** | 官方加一个环境变量、改一个模型名，我们就要**发一个新版本**。而 DeepSeek 这类服务商的接入方式**一直在动**——看 §2 就知道 |
| ❌ **UI 里再维护一份字段表** | 等于把官方文档抄一遍，而且**必然与官方文档脱节**（这份项目文档里已经有过好几次这种脱节） |
| ✅ **字段写在配置模板文件里，注释就是说明** | 官方变了**改模板**即可，不用碰代码 |

**用户的原话**：
> 不然后续官方变更我们要维护，太难了。值和值的作用在注释，直接 json 无法写注释。

**JSON 不能写注释**，所以模板**用 TOML**——它能写注释、有层级、比 JSON 好读。

---

## 2. 一个实例：官方接入方式本身就是「一堆环境变量」

DeepSeek 官方文档里 Claude Code 的接法（`api-docs.deepseek.com/zh-cn/quick_start/agent_integrations/claude_code`）：

```bash
export ANTHROPIC_BASE_URL=https://api.deepseek.com/anthropic
export ANTHROPIC_AUTH_TOKEN=<你的 API Key>
export ANTHROPIC_MODEL=deepseek-flash[1m]
export ANTHROPIC_DEFAULT_OPUS_MODEL=deepseek-flash[1m]
export ANTHROPIC_DEFAULT_SONNET_MODEL=deepseek-flash[1m]
export ANTHROPIC_DEFAULT_HAIKU_MODEL=deepseek-flash
export CLAUDE_CODE_SUBAGENT_MODEL=deepseek-flash
export CLAUDE_CODE_EFFORT_LEVEL=max
export CLAUDE_CODE_AUTO_COMPACT_WINDOW=786432
```

**注意这几件事**：

- **一上来就是 9 个变量**，而且其中几个（`CLAUDE_CODE_*`）**是最近才有的**
- 模型名带方括号后缀（`deepseek-flash[1m]`）——**这种细节没人猜得到**
- **官方还在扩**：同目录下已经有 8+ 个工具的接入页

**如果这些字段写死在我们的代码里，官方每加一个我们就得发版一次。**
**如果写在模板里，用户这边改一行就行——甚至用户自己就能改。**

---

## 3. 方案：TOML 模板 → 解析 → 按各 CLI 的格式落地

```
模板文件（TOML，注释即说明）
   templates/claude.toml
        │
        │  ① UI 读取并解析
        ▼
   表单（字段名 + 注释变成 placeholder / 感叹号提示）
        │
        │  ② 用户填值
        ▼
   结构化数据（就是那份 TOML 的键值）
        │
        │  ③ 按目标 CLI 的格式生成
        ▼
   ~/.aircontrol/ai-auth/<档案>/…   实际配置
```

**为什么模板用 TOML、落地用别的格式**：因为**两者目的不同**——
模板要**给人看、给 UI 解析**（所以注释重要）；落地要**给那个 CLI 用**（所以必须是它认的格式）。
**中间那层是我们的，两头的格式都是别人的。**

### 3.1 模板长什么样

```toml
# templates/claude.toml
#
# Claude Code 的配置模板。
#   · 井号开头的行是说明，界面上会显示成「感叹号」提示，点击展开
#   · 字段下方的第一段注释，界面上作为 placeholder
#   · 空字符串 = 不设置这个变量（用官方默认）

# ── 服务地址 ──────────────────────────────────────────────
# 你要接的服务商的 API 地址。
# DeepSeek 填 https://api.deepseek.com/anthropic
# 留空则用 Anthropic 官方地址。
base_url = ""

# ── 认证 ─────────────────────────────────────────────────
# 你的 API Key，从服务商控制台获取。
# ⚠️ 只写进这台机器上的配置文件，不经我们的服务器。
api_key = ""

# ── 模型 ─────────────────────────────────────────────────
# 主模型名。
# DeepSeek 可填 deepseek-flash 或 deepseek-v4-pro
model = ""

# 各档位模型（可留空，留空则跟随主模型）
# Claude Code 会按任务难度选不同的档位。
opus_model   = ""
sonnet_model = ""
haiku_model  = ""

# ── 高级（不确定就别动）──────────────────────────────────
# 推理投入档位。
# 可选：low / medium / high / max
effort_level = ""

# 自动压缩上下文的窗口大小（token 数）。
# 留空用官方默认。
auto_compact_window = ""
```

**关键：这份文件既是「数据」也是「文档」。** 界面读它、人读它，**一份就够**。

### 3.2 注释怎么变成界面提示

解析规则（**这是整个方案的核心，定死了以后不用改**）：

| 模板里的写法 | 界面上呈现 |
|---|---|
| `# ── 服务地址 ──` 这样的分节行 | **分组标题** |
| 字段**上方紧邻**的第一段注释 | **placeholder / 字段说明** |
| 注释里带 `⚠️` 的行 | **感叹号提示**，点击才展开（避免长文糊满界面） |
| 注释里出现「可选：a / b / c」 | **下拉选项**（而不是自由输入） |
| 值的类型（`""` / `0` / `true`） | **输入框类型**（文本 / 数字 / 开关） |
| 值非空 | 视为**默认值**，预填进输入框 |

**也就是说：注释不是"顺便写的说明"，它是界面的一部分。**

### 3.3 落地阶段的翻译表

**落地一律走「配置文件 + 启动参数」，不走环境变量。** 理由见 §3.4。

同一个模板，对不同的 CLI 生成不同格式。**翻译规则由模板旁的元数据描述**，不写死在代码里：

```toml
# templates/claude.meta.toml
[tool]
id = "claude"
display_name = "Claude Code"

# 启动命令
launch = "claude"

# 配置怎么传给这个 CLI：
#   kind = "file"  单文件，用参数指定路径     （claude / opencode）
#   kind = "dir"   整个目录，用环境变量指目录 （codex / cline / dsh）
kind = "file"
param = "--settings"                     # kind=file 时用它传路径
path  = "config/settings.json"           # 在档案目录下放哪儿

# 模板的 key 怎么写进那个文件。
# claude 的 settings.json 支持一个 env 段——**把官方的环境变量名放进去**，
# 但作用是文件级的，不是 shell 会话级的（这就是它和环境变量的本质区别）。
[write.env]
base_url            = "ANTHROPIC_BASE_URL"
api_key             = "ANTHROPIC_AUTH_TOKEN"
model               = "ANTHROPIC_MODEL"
opus_model          = "ANTHROPIC_DEFAULT_OPUS_MODEL"
sonnet_model        = "ANTHROPIC_DEFAULT_SONNET_MODEL"
haiku_model         = "ANTHROPIC_DEFAULT_HAIKU_MODEL"
subagent_model      = "CLAUDE_CODE_SUBAGENT_MODEL"
effort_level        = "CLAUDE_CODE_EFFORT_LEVEL"
auto_compact_window = "CLAUDE_CODE_AUTO_COMPACT_WINDOW"

# 完全权限的开关（已实测）
permission_auto = "--dangerously-skip-permissions"
```

**生成结果**：

`~/.aircontrol/ai-auth/airctl-claude-ds-flash-auto/config/settings.json`

```json
{
  "env": {
    "ANTHROPIC_BASE_URL": "https://api.deepseek.com/anthropic",
    "ANTHROPIC_AUTH_TOKEN": "sk-...",
    "ANTHROPIC_MODEL": "deepseek-flash[1m]",
    "ANTHROPIC_DEFAULT_OPUS_MODEL": "deepseek-flash[1m]",
    "ANTHROPIC_DEFAULT_SONNET_MODEL": "deepseek-flash[1m]",
    "ANTHROPIC_DEFAULT_HAIKU_MODEL": "deepseek-flash",
    "CLAUDE_CODE_SUBAGENT_MODEL": "deepseek-flash",
    "CLAUDE_CODE_EFFORT_LEVEL": "max",
    "CLAUDE_CODE_AUTO_COMPACT_WINDOW": "786432"
  }
}
```

以及一条别名：

```bash
alias airctl-claude-ds-flash-auto='claude --settings "$HOME/.aircontrol/ai-auth/airctl-claude-ds-flash-auto/config/settings.json"'
```

**注意别名很短**——所有配置都在文件里，别名只带一个路径。这本身就是好处（见 §3.4）。

### 3.3.1 一个必须分清的区分：环境变量有两种用法

**这条不写清楚，后面会有人以为要把 `CODEX_HOME` 之类也废掉。**

| | 例子 | 我们 |
|---|---|---|
| **① 把配置值放进环境** | `ANTHROPIC_MODEL=deepseek-flash claude` | ❌ **不采用** |
| **② 用环境变量指明配置文件在哪** | `CODEX_HOME="$HOME/.aircontrol/ai-auth/<档案>/config" codex` | ✅ **采用** |

**差别在于「值在哪」**：

- ① 里，**值就在环境里**——它是会话级的、会串、会污染
- ② 里，**值在文件里**，环境变量只是一个**路径**——
  它指哪儿，CLI 就去哪儿读。这仍然是「配置在文件中」

而 `CODEX_HOME` / `OPENCODE_CONFIG` / `DSH_HOME` **本来就属于 ②**
（都已实测，见 [setup-and-tools.md](setup-and-tools.md) §3.4）——
它们是那几个 CLI **唯一**的"指定配置位置"的方式，**没有别的选择**。

所以规则是一句话：

> **配置的「值」一律进文件；环境变量只允许用来指路。**

### 3.4 为什么一定走配置文件，不走环境变量

**这是个决定性的取向，不能含糊：我们是 CLI 应用的配置面板，配置就该落在文件里。**

| | 环境变量 | **配置文件（我们选的）** |
|---|---|---|
| 作用范围 | **整个 shell 会话** | **只在那次启动** |
| 多档案并存 | ⚠️ **会互相污染**——一旦 `export` 过，后续行为不可预测 | ✅ 各指各的文件，天然隔离 |
| 是否碰用户环境 | ⚠️ 动的是用户的 shell 环境 | ✅ **完全不动** |
| 别名长度 | 9 个变量全塞进 alias，**又长又难读** | ✅ 一个路径 |
| 用户能不能自己看 | ❌ 得 `echo $VAR` 才知道现在是什么 | ✅ 打开文件就行 |
| 卸载干不干净 | ⚠️ 散在环境里 | ✅ 删目录即可 |

**最要紧的是第一行和第二行**：环境变量是**会话级**的。两个档案要是都靠 `export` 区分，
**在同一个 shell 里切换就会串**——这和"一机多智能体、互不影响"的设计直接矛盾。

**而且**：官方文档给"环境变量"，是因为**它要照顾所有接入方式**（有的软件没有配置文件机制）。
**我们有配置文件机制**（`--settings` / `CODEX_HOME` 都实测可用），就没有理由退回去用环境变量。

> 一句话：**官方给的是"把值送到程序里"的其中一种方式；我们有更好的那种，就用更好的那种。**
> 那些 `ANTHROPIC_*` 的名字仍然用——只是写进**文件的 `env` 段**，而不是 shell 环境。

## 3.5 优先级：自定义路径会不会被"别处的配置"盖掉

**这是必须实测的一条，不能靠推理。** 因为如果某个工具是"shell > 文件"，
我们整套方案对它就是无效的——而用户**根本看不出来**，
只会觉得"我明明选了那个档案，怎么还是用旧的"。

### 3.5.1 实测：claude 的配置文件**赢**

**场景**（本机真实环境）：用户的 `~/.claude/settings.json` 里已经有 `"model": "opus[1m]"`，
而我们的档案里写的是 `"model": "deepseek-flash[1m]"`——
**两份都设了同一个键**。这正是"指定了自定义路径但值没生效"的现场。

**验证方法**（用一个**假 key**，这样不会真调 API，但配置加载过程已经完整发生）：

```bash
claude --settings <我们的档案>.json --debug --print "x"
```

`--debug` 会把"它到底用了哪个模型"打出来。

**两轮结果**：

| 场景 | shell 里有没有 export | 实际用的模型 | 谁赢 |
|---|---|---|---|
| 默认配置 + 我们的档案都设 `model` | 无 | 我们的值 | ✅ **文件赢** |
| **再加 shell `export ANTHROPIC_MODEL=...`** | 有 | **仍然是我们的值** | ✅ **文件赢** |

**结论**：claude 上，`--settings` 生效，**而且它 `env` 段里的值会盖住 shell 里 export 的同名变量**。
这与官方文档那句「**此處的值會覆蓋在您的 shell 中匯出的相同變數**」一致。

**所以 claude 这条路上，我们的方案成立。**

> **验证手法值得留住**：跑 `<cmd> --debug` 并把模型名设成一个**独特的探针值**
> （如 `AIRCTL-PROBE-ENV-MODEL`），grep 输出里出现了哪个探针值，就知道它赢了。
> **这比读文档可靠**——文档讲的是通用优先级，实测才是这个版本的真实行为。

### 3.5.1b 完整链路实测：tmux → send-keys → 别名 → 回车

**§3.5.1 是直接敲命令测的，但那不是我们的真实动作。**
我们的快速启动是：**tmux 建交互式会话 → `send-keys` 发别名 → 回车**
（见 `TmuxSession.kt` 的 send-keys 实现）。所以按这个序列又测了一遍。

**动作序列**（和代码里做的一模一样）：

```bash
tmux new-session -d -s $S
tmux send-keys -t $S "source <别名文件>" Enter      # 模拟 .zshrc 已生效
tmux send-keys -t $S "airctl-claude11 --debug --print x" Enter   # 发别名 + 回车
tmux capture-pane -p -t $S | grep -oE "AIRCTL-[A-Z-]+"
```

**结果**：抓屏得到 `AIRCTL-PROBE-ENV-MODEL` —— **正是别名里 `--settings` 指定的那份配置。**

**而且这是在 shell 里已经 `export ANTHROPIC_MODEL=...` 的前提下测的**，配置文件仍然赢。

**所以整条投递链是通的**：

```
快速启动
  → tmux 建会话（交互式 shell，会加载 .zshrc）
  → send-keys 发送别名名 + 回车
  → shell 展开别名 → claude --settings <我们的路径>
  → **读的是我们的配置**   ✅ 实测确认
```

> **这条链路依赖两件事，缺一不可**：
> 1. **那个 shell 是交互式的**（才会加载 `.zshrc`、才会展开别名）
> 2. **别名确实写进了它加载的文件**（ShellConfig 负责，见 setup-and-tools.md §3.8）
>
> 而**恰恰是这两条在不走 shell 的场景里会断**（见 §3.6 的 ACP 那一段）。

### 3.5.2 但这只证明了 claude

**其余四个（codex / opencode / cline / dsh）都要各做一次同样的实测。**
而且要**两种场景都测**：

1. 默认配置里**有**同名键（冲突面）
2. shell 里**也 export 了**同名变量

**只要有任何一个工具是"shell 赢"或者"默认配置赢"，对这个工具就要换策略**
（比如用它自己的 `--config` 之外再加一层，或者干脆引导用户在它内部切换）。

> **⚠️ 已有一个已知的相反信号**：官方文档提到 opencode 靠**环境变量**
> `OPENCODE_CONFIG` 指定配置——**而环境变量是会被 shell 里的同名变量盖掉的**。
> 所以 opencode 必须单独验，不能因为 claude 通过就认为它也行。

### 3.5.3 这也解释了"为什么一定要用配置文件"

如果配置值放在**环境变量**里（见 §3.4 已经否掉的那个方案），
那么"谁赢"就变成了**shell 里先后 export 的顺序问题**——
**同一个 shell 里切换档案就是不可靠的**。

**配置文件方式天然规避了这个**：文件路径由参数决定，**不参与环境变量的竞争**。

## 3.6 参考实现：freely 的 `_apply_tool_alias_settings`

**这件事别人做过，而且做法值得看清楚**（`my-freely` 项目
`docs/system/workspace/scripts/runtime/tool-launchers.sh:358`）。

### 它做什么

```
① 解析 alias          whence -v / type → 拿到 "xxx is an alias for <展开值>"
② 抽取环境变量赋值     把展开值里的 CODEX_HOME=… / OPENCODE_CONFIG=… 逐个 export
③ 抽取 --settings 路径
④ 读那个 settings.json 的 env 段，再逐个 export（连 permissionMode 一并还原）
```

**注意第 ④ 步**：它**从配置文件里读 `env` 段，然后 export 出去**。
也就是说——**那个文件的 `env` 段是权威来源**。这和 §3.3 的落地方案一致。

### 但它和我们的场景不一样

| | freely 的 ACP 模式 | 我们的场景（tmux 里跑 alias） |
|---|---|---|
| 走不走 shell | **不走** | **走** |
| alias 会不会被展开 | ❌ 不会 | ✅ **会** |
| 要不要手动还原 | ✅ **必须** | ❌ **不需要** |

它的注释写得很直白：「**For ACP mode**, this is how per-alias settings are applied.」
**它在"不经过 shell"时手动模拟了 shell 展开 alias 的效果** —— 这就是它那套存在的全部理由。

### 所以我们要不要抄它

**现在不用**——我们的路径是 `手机 → tmux → shell 执行 alias`，**alias 正常展开**，
`CODEX_HOME=…` 之类的赋值会生效（claude 的优先级实测见 §3.5）。

**但下面这几种情况必须照它做**，因为那些场景里 **alias 不会被展开**：

| 场景 | 为什么 alias 不生效 |
|---|---|
| **协议化接入（ACP / app-server）** | CLI 是被当**子进程**拉起来的，不经过 shell —— 而 [roadmap](roadmap.md) 的 Phase B 正要做这个 |
| **直接起进程**（不走 tmux） | 同上 |
| **Windows** | 没有 `.zshrc`，alias 机制本来就残缺（见 [setup-and-tools.md](setup-and-tools.md) §4.2） |

**那时候必须自己把配置文件的 `env` 读出来、设进子进程环境**，否则
`CODEX_HOME` 不生效，CLI 会去读它自己的默认目录 —— **用户会觉得"我明明选了这个档案，怎么没用"**。

> **一句话**：alias 是我们的"投递机制"，但它**依赖 shell**。
> **凡是绕开 shell 的路径，都要自己把环境变量补上。**

## 4. 那"有的工具有多个配置文件"怎么办

用户提到这点。**多文件工具的落地阶段要多写几个文件**，那由元数据描述：

```toml
# templates/codex.meta.toml
[tool]
id = "codex"
display_name = "Codex CLI"

# 这个工具走"配置目录"，不是环境变量
kind = "dir"
env = "CODEX_HOME"            # 这个 CLI 用环境变量指定**目录**（指向我们的目录，不是我们的值）
dir = "config"                # 在档案目录下用哪个子目录

# 目录里放哪些文件（key 从模板取）
[[files]]
path = "config.toml"
template = "config_toml"      # 该文件的片段模板
[[files]]
path = "auth.json"
template = "auth_json"
```

**所以"多文件"不是特殊情况，是元数据的一行。**

---

## 5. 官方变更时，我们要做什么

**这是这个方案最想回答的问题。**

| 官方变了什么 | 我们要做什么 |
|---|---|
| **加了一个环境变量** | 在 `templates/<tool>.toml` 里加一行 + 注释，在 `.meta.toml` 的 `[env]` 里加一行映射。**改两个文件，不发版**（模板走更新通道下发） |
| **改了默认模型名** | 改模板里注释的举例。**改一行** |
| **换了接入方式**（如从环境变量改成配置文件） | 改 `.meta.toml` 的落地段。**改一个文件** |
| **多了一个新工具** | 加一组模板，**不动任何代码** |

**对比原来**（字段硬编码）：上面每一行都是"改 Kotlin → 编译 → 测 → 发版 → 用户更新"。

> **模板从哪来**：随发布包下发，也可在线更新（和 `latest.json` 一样有版本号）。
> 用户本地能覆盖（放在 `~/.aircontrol/ai-auth/templates/` 的优先）。

---

## 6. 界面选型：表单 vs 文本编辑器

用户问"自动渲染还是直接用文本编辑器"。

**我的建议：两者都有，但主次分明。**

| | 主路径：表单 | 备用：文本编辑器 |
|---|---|---|
| 给谁 | 教师、职员这类用户 | 开发者、要填冷门字段的人 |
| 长什么样 | 模板渲染出的字段表单 | 直接编辑落地后的文件 |
| 优势 | 不会填错、能看懂 | 什么都能填 |
| 缺陷 | 冷门字段可能没暴露 | 要懂格式 |

**理由**：这个产品的目标用户是**不会写配置的人**（README 里就是这么定位的）。
**把文本编辑器作为主路径等于前面所有工作白做。**

**但文本编辑器必须留着**——因为：
1. 多文件工具，表单很难覆盖全
2. 出了模板没描述的新字段时，不能把用户堵死
3. 开发者本来就想直接改

**两者的关系**：表单改完 → 写文件；文本编辑器改完 → **下次打开表单时以文件为准**（而不是被表单覆盖掉）。
**这条不能反过来，否则用户手改的东西会被表单静默抹掉。**

---

## 7. 和现有实现的关系

已经做完的 `AiProfile.kt` 现在**把字段和落地都写死在 Kotlin 里**：

```kotlin
Tool.CLAUDE -> "claude --settings \"$base/config/settings.json\"$extra"
```

**这个要改成读模板 + 元数据。** 改动范围：

| 文件 | 改什么 |
|---|---|
| `AiProfile.kt` | 落地部分改成"读元数据 → 按 `[env]`/`[home]`/`[[files]]` 生成"，不再硬编码 |
| 新增 | `templates/*.toml` + `*.meta.toml`（每个工具一组） |
| 新增 | 模板解析器（读 TOML，保留注释与字段的对应关系） |
| 手机 App | 配置表单改成由模板渲染 |

**注意**：`ShellConfig.kt`（安全写 `.zshrc`）**不受影响**——它只管"把别名行安全地搬进去"，
不知道别名内容是什么。**这个分层现在看是对的。**

---

## 8. 待定

| # | 事项 |
|---|---|
| 1 | **模板用哪个 TOML 解析库**（要能拿到注释与键的对应关系，普通解析器只给键值） |
| 2 | 模板更新通道（跟 `latest.json` 一起，还是单独） |
| 3 | 用户本地覆盖模板的优先级规则 |
| 4 | **剩下 7 个工具的官方接入方式**（OpenClaw / Hermes / Reasonix / WorkBuddy / Qoder / dsh / …）——每个都要像 §2 那样**去读官方页**，不猜 |

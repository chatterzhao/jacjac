# 配置模板：注释即文档

> 上游：[setup-and-tools.md](setup-and-tools.md) §3.3–§3.6
> 状态：`[规划]`，未实现。本文要解决的是**「官方字段一变就得发版」**这个维护陷阱。

---

## 1. 要解决的问题

桌面端做可视化配置，字段从哪来？三条路，前两条都是坑：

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

同一个模板，对不同的 CLI 生成不同格式。**翻译规则也由模板旁的元数据描述**，不写死在代码里：

```toml
# templates/claude.meta.toml
# 告诉落地器：这个模板的 key 该怎么变成 claude 认的东西

[tool]
id = "claude"
display_name = "Claude Code"

# 环境变量映射：模板 key → 环境变量名
# 官方接入页给的就是环境变量，所以走 env 而不是改写它的配置文件
[env]
base_url            = "ANTHROPIC_BASE_URL"
api_key             = "ANTHROPIC_AUTH_TOKEN"
model               = "ANTHROPIC_MODEL"
opus_model          = "ANTHROPIC_DEFAULT_OPUS_MODEL"
sonnet_model        = "ANTHROPIC_DEFAULT_SONNET_MODEL"
haiku_model         = "ANTHROPIC_DEFAULT_HAIKU_MODEL"
effort_level        = "CLAUDE_CODE_EFFORT_LEVEL"
auto_compact_window = "CLAUDE_CODE_AUTO_COMPACT_WINDOW"

# 启动命令（aliasLine 用它拼）
launch = "claude"
# 完全权限的开关（已实测）
permission_auto = "--dangerously-skip-permissions"
```

**生成结果**（就是一条别名）：

```bash
alias airctl-claude-ds-flash-auto='ANTHROPIC_BASE_URL="https://api.deepseek.com/anthropic" ANTHROPIC_AUTH_TOKEN="sk-..." ANTHROPIC_MODEL="deepseek-flash" claude --dangerously-skip-permissions'
```

### 3.4 为什么"走环境变量"比"改它的配置文件"好

**这一条是这次看官方文档才想清楚的**：

| | 环境变量（官方文档的方式） | 改它的配置文件 |
|---|---|---|
| 与官方一致 | ✅ 官方就是这么教的 | ❌ 我们自己猜的格式 |
| 会不会碰用户已有配置 | ✅ **完全不碰** | ⚠️ 要看那个工具支不支持换目录 |
| 官方改了字段 | 改模板 | 改模板 + 可能还改解析代码 |
| 多个档案并存 | ✅ 天然支持（不同变量值） | 需要不同配置文件路径 |

**所以对"官方给环境变量"的工具，我们优先走环境变量**——
它更符合官方、也更符合我们"不碰用户东西"的底线。

**而对官方给"配置文件路径"的工具**（codex 的 `CODEX_HOME` 等），才走文件。

**两种都支持，由模板的元数据决定。**

---

## 4. 那"有的工具有多个配置文件"怎么办

用户提到这点。**多文件工具的落地阶段要多写几个文件**，那由元数据描述：

```toml
# templates/codex.meta.toml
[tool]
id = "codex"
display_name = "Codex CLI"

# 这个工具走"配置目录"，不是环境变量
[home]
env = "CODEX_HOME"            # 目录由这个环境变量指定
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

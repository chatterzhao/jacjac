package dev.aircontrol.daemon.setup

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory

/**
 * AI CLI 的「配置档案」管理。
 *
 * ## 一个档案是什么
 *
 * 用户想「用 DeepSeek 的 flash 模型跑 claude，而且完全权限」——
 * 这就是一个档案。它由几段拼出来：
 *
 * ```
 * airctl - claude - ds - flash - auto
 *   │        │       │    │       └─ 权限档位
 *   │        │       │    └───────── 模型
 *   │        │       └────────────── 提供商
 *   │        └────────────────────── 工具（哪个 CLI）
 *   └─────────────────────────────── 固定前缀
 * ```
 *
 * **档案名 = 别名名**，一一对应，用户不用记两套。
 *
 * ## 为什么要分「每个工具一个写入策略」
 *
 * 因为**它们指定配置的方式本来就不一样**（都已实测，见
 * `docs/setup-and-tools.md` §3.4）：
 *
 * | 工具 | 指向 | 形态 |
 * |---|---|---|
 * | claude | `--settings <文件>` | 单文件 |
 * | codex | `CODEX_HOME=<目录>` | 整个目录 |
 * | opencode | `OPENCODE_CONFIG=<文件>` | 单文件 |
 * | cline | `--config <目录>` | 目录 |
 * | dsh | `DSH_HOME=<目录>` + `--profile <名>` | 目录（`profiles/<名>/`） |
 *
 * **我们不发明统一的配置格式**——那样 CLI 一升级我们就得跟着改，
 * 而"不需要适配"正是这个产品的定位。所以这里只做「把用户的输入翻译成
 * 该 CLI 认的形式」。
 *
 * ## 隔离
 *
 * 所有东西都在 `~/.aircontrol/ai-auth/<档案名>/` 下面，
 * **用户的 `~/.claude`、`~/.codex` 一个字节都不碰**。
 * 卸载时删掉 `ai-auth/` 就行。
 */
object AiProfile {

    /** 根目录名（相对 home）。 */
    const val ROOT = ".aircontrol/ai-auth"

    /** 别名强制前缀。 */
    const val PREFIX = "airctl-"

    /** 支持的 AI CLI。 */
    enum class Tool(val segment: String, val displayName: String) {
        CLAUDE("claude", "Claude Code"),
        CODEX("codex", "Codex CLI"),
        OPENCODE("opencode", "OpenCode"),
        CLINE("cline", "Cline"),
        DSH("dsh", "DeepSeek Harness");

        companion object {
            fun of(segment: String): Tool? = entries.firstOrNull { it.segment == segment }
        }
    }

    /**
     * 权限档位。
     *
     * **[AUTO] 是危险档位**——它对应各 CLI 的"跳过权限确认"开关
     * （claude 的 `--dangerously-skip-permissions` 就是这一类）。
     * 所以它**必须在别名里显式可见**，不能藏在配置里——
     * 用户得能一眼看出"我现在开的这个是完全权限"。
     */
    enum class Permission(val segment: String, val displayName: String) {
        /** 每次要动手前都问。 */
        ASK("ask", "每次询问"),

        /** 完全权限，不询问。**危险档位**。 */
        AUTO("auto", "完全权限");

        companion object {
            fun of(segment: String): Permission? = entries.firstOrNull { it.segment == segment }
        }
    }

    /** 一个档案的全部输入。 */
    data class Spec(
        val name: String,
        val tool: Tool,
        val provider: String,
        val model: String,
        val permission: Permission,
        /** API 基址；空表示用该 CLI 的默认。 */
        val baseUrl: String? = null,
        /** API Key；**只写进该 CLI 的配置文件，不落我们的日志、不回显**。 */
        val apiKey: String? = null,
    )

    /** 拼出档案名（= 别名名）。 */
    fun buildName(tool: Tool, provider: String, model: String, permission: Permission): String =
        PREFIX + listOf(tool.segment, provider, model, permission.segment).joinToString("-")

    /**
     * 把用户填的名字规范成合法档案名。
     *
     * - 没写 `airctl-` 前缀就补上（这是 AirControl 生成的，要能一眼认出、
     *   将来也方便批量清理）
     * - 非法字符换成 `-`（它要进路径和别名，不能有空格、`/` 之类）
     */
    fun normalizeName(raw: String): String {
        val cleaned = raw.trim()
            .lowercase()
            .map { c -> if (c.isLetterOrDigit() && c.code < 128 || c == '-' || c == '_') c else '-' }
            .joinToString("")
            .trim('-')
        val withPrefix = if (cleaned.startsWith(PREFIX)) cleaned else PREFIX + cleaned
        // 注意是看**前缀之后**还有没有内容：用户输入全是空白时，
        // withPrefix 会等于 "airctl-"，它非空但**不是一个合法的别名名**。
        // （这个是单测抓出来的：ifEmpty 看的是整个字符串，兜底不会触发。）
        val suffix = withPrefix.removePrefix(PREFIX).trim('-')
        return if (suffix.isEmpty()) PREFIX + "profile" else PREFIX + suffix
    }

    /** 档案目录。 */
    fun dirOf(home: Path, name: String): Path = home.resolve(ROOT).resolve(name)

    /** 该工具的配置落点（相对档案目录）。**每个工具不同**。 */
    fun configPathOf(home: Path, spec: Spec): Path {
        val dir = dirOf(home, spec.name)
        return when (spec.tool) {
            // 单文件型：指向一个 json
            Tool.CLAUDE, Tool.OPENCODE -> dir.resolve("config/settings.json")
            // 目录型：整个目录交给它
            Tool.CODEX, Tool.CLINE -> dir.resolve("config")
            // dsh：它自己的家目录 + profiles/<名字>/
            Tool.DSH -> dir.resolve("dsh")
        }
    }

    /** 生成别名行。**这是一切拼接的唯一出口**，改格式只改这里。 */
    fun aliasLine(home: Path, spec: Spec): String {
        val base = "\$HOME/$ROOT/${spec.name}"
        val extra = permissionArg(spec.tool, spec.permission)
        val cmd = when (spec.tool) {
            Tool.CLAUDE -> "claude --settings \"$base/config/settings.json\"$extra"
            Tool.CODEX -> "CODEX_HOME=\"$base/config\" codex$extra"
            Tool.OPENCODE -> "OPENCODE_CONFIG=\"$base/config/settings.json\" opencode$extra"
            Tool.CLINE -> "cline --config \"$base/config\"$extra"
            Tool.DSH -> "DSH_HOME=\"$base/dsh\" dsh --profile ${spec.name}$extra"
        }
        return "alias ${spec.name}='$cmd'"
    }

    /**
     * 权限在启动参数上的落点。
     *
     * ⚠️ **只知道 claude 和 codex 的确切开关**，其余的先返回空并在文档里标注
     * "待验证"——**不猜**。猜错的后果是"开了完全权限但用户以为没开"。
     */
    private fun permissionArg(tool: Tool, permission: Permission): String = when {
        permission == Permission.ASK -> ""
        tool == Tool.CLAUDE -> " --dangerously-skip-permissions"
        tool == Tool.CODEX -> " --dangerously-bypass-approvals-and-sandbox"
        // **opencode：查过了，ACP 模式下没有这样的命令行开关。**
        //
        // `opencode acp --help` 的选项只有 --print-logs / --log-level / --pure /
        // --port / --hostname / --mdns / --mdns-domain / --cors / --cwd —— **没有 `--auto`**
        //（`--auto` 是 `opencode` 主命令的，不是 `acp` 子命令的）。
        //
        // 它走的是**配置**：`permission` 对象可以按工具分别设 `ask` / `allow` / `deny`
        //（键有 read / edit / bash / webfetch …，对着它的 config schema 抄的）。
        // 而且这条路**实测有效**：用 `OPENCODE_CONFIG` 指一份 `permission.bash = ask`
        // 的配置起 daemon，opencode 真的发了 `session/request_permission`。
        //
        // 所以完全权限对 opencode 要靠**注入配置**（不是加参数）—— 可行，但**还没做**。
        // 没做之前**不要**在这里返回任何东西：写错了比不写危险得多
        //（用户以为开了完全权限、其实没开，或者反过来）。
        //
        // cline / dsh 仍未查证。
        else -> ""
    }

    /**
     * 创建/覆盖一个档案：建目录、按该 CLI 的原生格式写配置。
     *
     * **不碰任何 CLI 的官方默认目录。**
     */
    fun create(home: Path, spec: Spec): Path {
        val dir = dirOf(home, spec.name)
        dir.createDirectories()

        // 我们自己的元数据（不混进 CLI 的配置里）
        writeMeta(dir, spec)

        when (spec.tool) {
            Tool.CLAUDE -> writeClaudeSettings(configPathOf(home, spec), spec)
            Tool.OPENCODE -> writeOpencodeSettings(configPathOf(home, spec), spec)
            Tool.CODEX -> writeCodexConfig(configPathOf(home, spec), spec)
            Tool.CLINE -> writeClineConfig(configPathOf(home, spec), spec)
            Tool.DSH -> writeDshProfile(configPathOf(home, spec), spec)
        }
        return dir
    }

    /** 列出已有档案（读 meta.json，不解析各 CLI 自己的配置——那是它的地盘）。 */
    fun list(home: Path): List<Spec> {
        val root = home.resolve(ROOT)
        if (!root.isDirectory()) return emptyList()
        // 用 newDirectoryStream 而不是 Files.list：前者是 Iterable<Path>，
        // Kotlin 直接可用；后者的 Java Stream 在 lambda 里推不出 it 的类型。
        return Files.newDirectoryStream(root).use { ds ->
            ds.filter { Files.isDirectory(it) }
                .mapNotNull { readMeta(it) }
                .sortedWith(byName)
        }
    }

    /** 删除档案（整个目录）。 */
    fun delete(home: Path, name: String): Boolean {
        val dir = dirOf(home, name)
        if (!dir.exists()) return false
        dir.toFile().deleteRecursively()
        return true
    }

    private val byName = compareBy<Spec> { it.name }

    // ── 各 CLI 的配置写入 ────────────────────────────────────────────────────
    //
    // 原则：**用该 CLI 自己的格式**。我们只填用户明确给的东西，
    // 其余键一概不臆造——多写的键在 CLI 升级后可能变成错误的默认值。

    private fun writeMeta(dir: Path, spec: Spec) {
        dir.createDirectories()
        val json = buildString {
            append("{\n")
            append("  \"name\": \"${esc(spec.name)}\",\n")
            append("  \"tool\": \"${spec.tool.segment}\",\n")
            append("  \"provider\": \"${esc(spec.provider)}\",\n")
            append("  \"model\": \"${esc(spec.model)}\",\n")
            append("  \"permission\": \"${spec.permission.segment}\"\n")
            append("}\n")
        }
        atomicWrite(dir.resolve("meta.json"), json)
    }

    private fun readMeta(dir: Path): Spec? = runCatching {
        val text = Files.readString(dir.resolve("meta.json"))
        Spec(
            name = field(text, "name") ?: return null,
            tool = Tool.of(field(text, "tool") ?: "") ?: return null,
            provider = field(text, "provider") ?: "",
            model = field(text, "model") ?: "",
            permission = Permission.of(field(text, "permission") ?: "") ?: Permission.ASK,
        )
    }.getOrNull()

    /** 极简的字段提取——不引 JSON 库，因为这里只需要读我们自己写的固定结构。 */
    private fun field(json: String, key: String): String? =
        Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)

    private fun writeClaudeSettings(path: Path, spec: Spec) {
        path.parent.createDirectories()
        // Claude Code 的 settings.json：env 里放 base URL 和 key
        val json = buildString {
            append("{\n")
            spec.baseUrl?.let { append("  \"env\": { \"ANTHROPIC_BASE_URL\": \"${esc(it)}\" },\n") }
            if (spec.apiKey != null) {
                if (spec.baseUrl == null) append("  \"env\": {},\n")
                // key 放在 env 里是 claude 认的形式；我们只是搬运，不解析
                append("  \"apiKeyHelper\": \"echo \\\"${esc(spec.apiKey)}\\\"\",\n")
            }
            append("  \"model\": \"${esc(spec.model)}\"\n")
            append("}\n")
        }
        atomicWrite(path, json)
    }

    private fun writeOpencodeSettings(path: Path, spec: Spec) {
        path.parent.createDirectories()
        val json = buildString {
            append("{\n")
            append("  \"\$schema\": \"https://opencode.ai/config.json\",\n")
            append("  \"model\": \"${esc(spec.provider)}/${esc(spec.model)}\"\n")
            append("}\n")
        }
        atomicWrite(path, json)
    }

    private fun writeCodexConfig(dir: Path, spec: Spec) {
        dir.createDirectories()
        // Codex 的 config.toml —— 只写 model/provider，别的不臆造
        val toml = buildString {
            append("model = \"${spec.model}\"\n")
            spec.baseUrl?.let { append("base_url = \"${it}\"\n") }
        }
        atomicWrite(dir.resolve("config.toml"), toml)
        // auth.json：Codex 从这里读 key。空 key 就不写文件（不造空壳）。
        if (spec.apiKey != null) {
            atomicWrite(dir.resolve("auth.json"), "{\n  \"OPENAI_API_KEY\": \"${esc(spec.apiKey)}\"\n}\n")
        }
    }

    private fun writeClineConfig(dir: Path, spec: Spec) {
        dir.createDirectories()
        val json = buildString {
            append("{\n")
            append("  \"model\": \"${esc(spec.model)}\",\n")
            append("  \"provider\": \"${esc(spec.provider)}\"\n")
            append("}\n")
        }
        atomicWrite(dir.resolve("settings.json"), json)
    }

    /**
     * dsh：**profile 放在 `$DSH_HOME/profiles/<名字>/`**（实测确认）。
     * profile 名用档案名本身，别名里 `--profile <档案名>` 正好对上。
     */
    private fun writeDshProfile(dshHome: Path, spec: Spec) {
        val profDir = dshHome.resolve("profiles").resolve(spec.name)
        profDir.createDirectories()
        val json = buildString {
            append("{\n")
            append("  \"provider\": \"${esc(spec.provider)}\",\n")
            append("  \"model\": \"${esc(spec.model)}\"\n")
            append("}\n")
        }
        atomicWrite(profDir.resolve("profile.json"), json)
    }

    // ── 工具函数 ──────────────────────────────────────────────────────────────

    /** 最小 JSON 字符串转义——够用即可，不引库。 */
    private fun esc(s: String): String = s
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")

    /** 原子写（临时文件 + rename），和 ShellConfig 同一套纪律。 */
    private fun atomicWrite(path: Path, content: String) {
        path.parent?.createDirectories()
        val tmp = Files.createTempFile(path.parent, ".airctl-", ".tmp")
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8)
            Files.move(tmp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw t
        }
    }
}

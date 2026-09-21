package dev.aircontrol.daemon.setup

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [AiProfile] 的测试。
 *
 * 同样**全部在临时目录里跑**——这个类会往用户家目录下写东西，
 * 测试碰真的就是自找麻烦。
 */
class AiProfileTest {

    private val temps = mutableListOf<Path>()

    private fun tempHome(): Path =
        createTempDirectory("airctl-aiprofile-").also { temps.add(it) }

    @AfterTest
    fun cleanup() {
        temps.forEach { runCatching { it.toFile().deleteRecursively() } }
    }

    private fun spec(
        tool: AiProfile.Tool = AiProfile.Tool.CLAUDE,
        provider: String = "ds",
        model: String = "flash",
        permission: AiProfile.Permission = AiProfile.Permission.AUTO,
        baseUrl: String? = null,
        apiKey: String? = null,
        name: String? = null,
    ) = AiProfile.Spec(
        name = name ?: AiProfile.buildName(tool, provider, model, permission),
        tool = tool, provider = provider, model = model,
        permission = permission, baseUrl = baseUrl, apiKey = apiKey,
    )

    // ── 命名 ──────────────────────────────────────────────────────────────────

    @Test
    fun `五段式命名`() {
        assertEquals(
            "airctl-dsh-ds-flash-auto",
            AiProfile.buildName(
                AiProfile.Tool.DSH, "ds", "flash", AiProfile.Permission.AUTO,
            ),
        )
    }

    @Test
    fun `normalizeName 没写前缀时补上`() {
        assertEquals("airctl-claude-ds-pro-auto", AiProfile.normalizeName("claude-ds-pro-auto"))
    }

    @Test
    fun `normalizeName 写了前缀就不重复加`() {
        assertEquals("airctl-claude-ds", AiProfile.normalizeName("airctl-claude-ds"))
    }

    @Test
    fun `normalizeName 把非法字符换成横杠`() {
        // 它要进路径和别名，不能有空格 / 斜杠 / 引号
        val n = AiProfile.normalizeName("my claude/v2 'x'")
        assertFalse(n.contains(" "), "不能有空格：$n")
        assertFalse(n.contains("/"), "不能有斜杠：$n")
        assertFalse(n.contains("'"), "不能有引号：$n")
        assertTrue(n.startsWith("airctl-"))
    }

    @Test
    fun `normalizeName 空输入也能得到合法名`() {
        val n = AiProfile.normalizeName("   ")
        assertTrue(n.startsWith("airctl-"))
        assertTrue(n.length > AiProfile.PREFIX.length)
    }

    // ── 别名生成：每个工具一条，形态都不同 ────────────────────────────────────

    @Test
    fun `claude 别名用 --settings 指向文件`() {
        val home = tempHome()
        val line = AiProfile.aliasLine(home, spec(tool = AiProfile.Tool.CLAUDE))
        assertContains(line, "claude --settings")
        assertContains(line, "/config/settings.json")
        assertContains(line, "\$HOME/${AiProfile.ROOT}/")
    }

    @Test
    fun `codex 别名用 CODEX_HOME 指向目录`() {
        val line = AiProfile.aliasLine(tempHome(), spec(tool = AiProfile.Tool.CODEX))
        assertContains(line, "CODEX_HOME=")
        assertContains(line, "/config\"")
        assertFalse(line.contains("config/settings.json"), "codex 是目录型，不该指向具体文件")
    }

    @Test
    fun `opencode 别名用 OPENCODE_CONFIG 指向文件`() {
        val line = AiProfile.aliasLine(tempHome(), spec(tool = AiProfile.Tool.OPENCODE))
        assertContains(line, "OPENCODE_CONFIG=")
        assertContains(line, "/config/settings.json")
    }

    @Test
    fun `cline 别名用 --config 指向目录`() {
        val line = AiProfile.aliasLine(tempHome(), spec(tool = AiProfile.Tool.CLINE))
        assertContains(line, "cline --config")
    }

    @Test
    fun `dsh 别名用 DSH_HOME 加 profile`() {
        val s = spec(tool = AiProfile.Tool.DSH)
        val line = AiProfile.aliasLine(tempHome(), s)
        assertContains(line, "DSH_HOME=")
        assertContains(line, "dsh --profile ${s.name}")
    }

    @Test
    fun `别名用 $HOME 而不是写死绝对路径`() {
        val line = AiProfile.aliasLine(tempHome(), spec())
        assertContains(line, "\$HOME/")
        assertFalse(line.contains("/Users/"), "不能把开发机的绝对路径写进去")
    }

    // ── 权限 ──────────────────────────────────────────────────────────────────

    @Test
    fun `auto 权限在 claude 上加 --dangerously-skip-permissions`() {
        val line = AiProfile.aliasLine(tempHome(), spec(permission = AiProfile.Permission.AUTO))
        assertContains(line, "--dangerously-skip-permissions")
    }

    @Test
    fun `ask 权限不加任何跳过开关`() {
        val line = AiProfile.aliasLine(tempHome(), spec(permission = AiProfile.Permission.ASK))
        assertFalse(line.contains("dangerously"), "ask 档位不能出现任何跳过确认的参数")
    }

    @Test
    fun `未验证完全权限开关的工具不瞎写参数`() {
        // opencode / cline / dsh 的确切开关还没验证——
        // **宁可不写也不能猜**：猜错的后果是"用户以为没开完全权限，实际开了"
        for (t in listOf(AiProfile.Tool.OPENCODE, AiProfile.Tool.CLINE, AiProfile.Tool.DSH)) {
            val line = AiProfile.aliasLine(tempHome(), spec(tool = t))
            assertFalse(
                line.contains("dangerously"),
                "$t 的完全权限开关尚未验证，不该出现 dangerously 参数：$line",
            )
        }
    }

    // ── 创建与落盘 ────────────────────────────────────────────────────────────

    @Test
    fun `创建 claude 档案写出 settings_json`() {
        val home = tempHome()
        val s = spec(tool = AiProfile.Tool.CLAUDE, baseUrl = "https://api.example.com", apiKey = "sk-test")
        AiProfile.create(home, s)

        val f = AiProfile.configPathOf(home, s)
        assertTrue(Files.exists(f), "settings.json 应当被写出来")
        val text = Files.readString(f)
        assertContains(text, "https://api.example.com")
        assertContains(text, "flash")
    }

    @Test
    fun `创建 codex 档案写出 config_toml 到目录`() {
        val home = tempHome()
        val s = spec(tool = AiProfile.Tool.CODEX, apiKey = "sk-test")
        AiProfile.create(home, s)

        val dir = AiProfile.configPathOf(home, s)
        assertTrue(Files.isDirectory(dir), "codex 需要的是一个目录")
        assertTrue(Files.exists(dir.resolve("config.toml")))
    }

    @Test
    fun `创建 dsh 档案写到 profiles 下的档案名`() {
        val home = tempHome()
        val s = spec(tool = AiProfile.Tool.DSH)
        AiProfile.create(home, s)

        // 实测确认：dsh 从 $DSH_HOME/profiles/<name>/ 读
        val profDir = AiProfile.configPathOf(home, s).resolve("profiles").resolve(s.name)
        assertTrue(Files.isDirectory(profDir), "profile 目录应当在 profiles/<档案名>/")
    }

    @Test
    fun `没给 key 就不造空的 auth 文件`() {
        val home = tempHome()
        val s = spec(tool = AiProfile.Tool.CODEX, apiKey = null)
        AiProfile.create(home, s)
        assertFalse(
            Files.exists(AiProfile.configPathOf(home, s).resolve("auth.json")),
            "没有 key 就不该凭空写一个空的 auth.json 出来",
        )
    }

    @Test
    fun `不碰 CLI 的官方默认目录`() {
        val home = tempHome()
        // 先造一份"用户自己的"配置，模拟已有环境
        Files.createDirectories(home.resolve(".claude"))
        Files.writeString(home.resolve(".claude/settings.json"), """{"mine":true}""")

        AiProfile.create(home, spec(tool = AiProfile.Tool.CLAUDE, apiKey = "sk-x"))

        // 用户自己那份必须原样
        assertEquals("""{"mine":true}""", Files.readString(home.resolve(".claude/settings.json")))
        // 我们的东西全在 ai-auth 下
        assertTrue(Files.exists(home.resolve(AiProfile.ROOT)))
    }

    @Test
    fun `档案名里有特殊字符也不会写到目录外`() {
        val home = tempHome()
        val s = spec(name = AiProfile.normalizeName("../../etc/passwd"))
        AiProfile.create(home, s)
        val dir = AiProfile.dirOf(home, s.name)
        // 规范化之后不该有 .. 逃逸
        assertTrue(dir.normalize().startsWith(home.resolve(AiProfile.ROOT).normalize()))
    }

    // ── 列举与删除 ────────────────────────────────────────────────────────────

    @Test
    fun `list 列出已创建的档案`() {
        val home = tempHome()
        val a = spec(tool = AiProfile.Tool.CLAUDE)
        val b = spec(tool = AiProfile.Tool.DSH)
        AiProfile.create(home, a)
        AiProfile.create(home, b)

        val names = AiProfile.list(home).map { it.name }.toSet()
        assertEquals(setOf(a.name, b.name), names)
    }

    @Test
    fun `list 在没有目录时返回空`() {
        assertTrue(AiProfile.list(tempHome()).isEmpty())
    }

    @Test
    fun `delete 删掉整个档案目录`() {
        val home = tempHome()
        val s = spec()
        AiProfile.create(home, s)
        assertTrue(Files.exists(AiProfile.dirOf(home, s.name)))

        assertTrue(AiProfile.delete(home, s.name))
        assertFalse(Files.exists(AiProfile.dirOf(home, s.name)))
    }

    @Test
    fun `delete 不存在的档案返回 false`() {
        assertFalse(AiProfile.delete(tempHome(), "airctl-nope"))
    }

    @Test
    fun `meta 能被读回来`() {
        val home = tempHome()
        val s = spec(tool = AiProfile.Tool.OPENCODE, provider = "ds", model = "pro")
        AiProfile.create(home, s)

        val back = AiProfile.list(home).single()
        assertEquals(s.name, back.name)
        assertEquals(AiProfile.Tool.OPENCODE, back.tool)
        assertEquals("ds", back.provider)
        assertEquals("pro", back.model)
        assertEquals(AiProfile.Permission.AUTO, back.permission)
    }

    // ── 目录常量 ──────────────────────────────────────────────────────────────

    @Test
    fun `根目录在 aircontrol 下面`() {
        // 和 devices.tsv / approve / hook-token 同一个父目录——
        // 用户问"AirControl 把东西放哪了"，答案只有一个
        assertEquals(".aircontrol/ai-auth", AiProfile.ROOT)
    }

    @Test
    fun `Tool 和 Permission 的解析`() {
        assertEquals(AiProfile.Tool.DSH, AiProfile.Tool.of("dsh"))
        assertNull(AiProfile.Tool.of("nonexistent"))
        assertEquals(AiProfile.Permission.AUTO, AiProfile.Permission.of("auto"))
        assertNull(AiProfile.Permission.of("nope"))
    }

    @Test
    fun `四个目标工具都有段名`() {
        // 暂时支持的范围（见 setup-and-tools.md）
        for (seg in listOf("claude", "codex", "opencode", "dsh")) {
            assertNotNull(AiProfile.Tool.of(seg), "$seg 应当在支持列表里")
        }
    }
}

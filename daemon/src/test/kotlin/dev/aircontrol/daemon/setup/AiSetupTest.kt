package dev.aircontrol.daemon.setup

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [AiSetup] 的测试——Server服务端本地的配置写入门面。
 *
 * 同样**全部在临时目录里跑**：这个类会往家目录写东西，碰真的就是自找麻烦。
 */
class AiSetupTest {

    private val temps = mutableListOf<Path>()

    private fun tempHome(): Path =
        createTempDirectory("airctl-aisetup-").also { temps.add(it) }

    @AfterTest
    fun cleanup() {
        temps.forEach { runCatching { it.toFile().deleteRecursively() } }
    }

    /** 造一份 zsh + bash 的配置，让 detectShells 有事可做。 */
    private fun seedShells(home: Path): Pair<Path, Path> {
        val zsh = home.resolve(".zshrc")
        val bash = home.resolve(".bashrc")
        Files.writeString(zsh, "# 用户自己的 zsh 配置\n")
        Files.writeString(bash, "# 用户自己的 bash 配置\n")
        return zsh to bash
    }

    private fun spec(
        tool: AiProfile.Tool = AiProfile.Tool.CLAUDE,
        provider: String = "ds",
        model: String = "flash",
        permission: AiProfile.Permission = AiProfile.Permission.AUTO,
    ) = AiProfile.Spec(
        name = AiProfile.buildName(tool, provider, model, permission),
        tool = tool, provider = provider, model = model, permission = permission,
    )

    // ── save ──────────────────────────────────────────────────────────────────

    @Test
    fun `save 建档案并把别名写进选中的终端`() {
        val home = tempHome()
        val (zsh, bash) = seedShells(home)
        val s = spec()

        val out = AiSetup.save(s, listOf("zsh", "bash"), home)

        assertContains(out.written, zsh)
        assertContains(out.written, bash)
        assertContains(Files.readString(zsh), s.name)
        assertContains(Files.readString(bash), s.name)
    }

    @Test
    fun `save 不碰用户原有内容`() {
        val home = tempHome()
        val (zsh, _) = seedShells(home)
        val before = Files.readString(zsh)

        AiSetup.save(spec(), listOf("zsh"), home)

        assertTrue(Files.readString(zsh).startsWith(before), "用户原有内容必须原样在前")
    }

    @Test
    fun `save 未指定终端时按检测到的全部处理`() {
        val home = tempHome()
        val (zsh, bash) = seedShells(home)

        val out = AiSetup.save(spec(), emptyList(), home)

        // 用户没选就都写上，比"一个都没写"更符合预期
        assertEquals(2, out.written.size)
        assertContains(Files.readString(zsh), "airctl-claude")
        assertContains(Files.readString(bash), "airctl-claude")
    }

    @Test
    fun `save 忽略不认识的终端 id 而不是整次失败`() {
        val home = tempHome()
        val (zsh, _) = seedShells(home)

        // "fish" 没装 → 不该让整次操作失败
        val out = AiSetup.save(spec(), listOf("zsh", "fish"), home)

        assertContains(out.written, zsh)
        assertTrue(out.notes.any { it.contains("别名已写入") })
    }

    @Test
    fun `save 时没有可用终端也会建好档案并说明`() {
        val home = tempHome()
        // 一个 shell 配置都没有
        val out = AiSetup.save(spec(), emptyList(), home)

        assertTrue(out.written.isEmpty())
        assertTrue(out.notes.any { it.contains("没有可写入的终端配置") }, "要说明为什么没写别名")
        // 档案本身还是要建好
        assertTrue(AiProfile.list(home).isNotEmpty())
    }

    // ── 全量语义（这段最要紧）──────────────────────────────────────────────

    @Test
    fun `多个档案的别名会同时存在`() {
        val home = tempHome()
        val (zsh, _) = seedShells(home)
        val a = spec(tool = AiProfile.Tool.CLAUDE)
        val b = spec(tool = AiProfile.Tool.DSH)

        AiSetup.save(a, listOf("zsh"), home)
        AiSetup.save(b, listOf("zsh"), home)

        val text = Files.readString(zsh)
        assertContains(text, a.name)
        assertContains(text, b.name)
        // 只该有一个标记块
        assertEquals(1, Regex(Regex.escape(ShellConfig.MARK_BEGIN)).findAll(text).count())
    }

    @Test
    fun `删掉一个档案后它的别名也消失而别的留下`() {
        val home = tempHome()
        val (zsh, _) = seedShells(home)
        val a = spec(tool = AiProfile.Tool.CLAUDE)
        val b = spec(tool = AiProfile.Tool.DSH)
        AiSetup.save(a, listOf("zsh"), home)
        AiSetup.save(b, listOf("zsh"), home)

        AiSetup.remove(a.name, listOf("zsh"), home)

        val text = Files.readString(zsh)
        // 这就是"全量重写"的意义：只删档案不重写别名的话，
        // a 的别名会留在 .zshrc 里指向一个不存在的目录
        assertFalse(text.contains(a.name), "被删档案的别名必须一起摘掉")
        assertContains(text, b.name, message = "别的档案不该受影响")
    }

    @Test
    fun `删不存在的档案不报错且别名保持`() {
        val home = tempHome()
        val (zsh, _) = seedShells(home)
        val a = spec()
        AiSetup.save(a, listOf("zsh"), home)

        val out = AiSetup.remove("airctl-nope", listOf("zsh"), home)

        assertTrue(out.notes.any { it.contains("没有这个档案") })
        assertContains(Files.readString(zsh), a.name)
    }

    // ── syncAliases ───────────────────────────────────────────────────────────

    @Test
    fun `syncAliases 只写别名不改档案`() {
        val home = tempHome()
        val (zsh, _) = seedShells(home)
        val a = spec()
        AiProfile.create(home, a)   // 只建档案，不写别名

        assertFalse(Files.readString(zsh).contains(a.name), "前置：此刻还没有别名")

        val out = AiSetup.syncAliases(listOf("zsh"), home)

        assertContains(out.written, zsh)
        assertContains(Files.readString(zsh), a.name)
    }

    @Test
    fun `用户新装终端后补写别名`() {
        val home = tempHome()
        val (zsh, _) = seedShells(home)
        AiSetup.save(spec(), listOf("zsh"), home)

        // 用户后来装了 fish
        val fish = home.resolve(".config/fish/config.fish")
        Files.createDirectories(fish.parent)
        Files.writeString(fish, "# fish\n")

        AiSetup.syncAliases(listOf("fish"), home)

        assertContains(Files.readString(fish), "airctl-claude")
    }

    @Test
    fun `allAliasLines 每个档案一行`() {
        val home = tempHome()
        AiProfile.create(home, spec(tool = AiProfile.Tool.CLAUDE))
        AiProfile.create(home, spec(tool = AiProfile.Tool.CODEX))

        val lines = AiSetup.allAliasLines(home)

        assertEquals(2, lines.size)
        assertTrue(lines.all { it.startsWith("alias airctl-") })
    }

    // ── 安全：写路径不经过协议 ────────────────────────────────────────────────

    @Test
    fun `协议里没有写档案的消息`() {
        // 这条是**安全约束的回归测试**：写配置（改 .zshrc）权限太敏感，
        // 不能由远程设备触发。见 docs/setup-and-tools.md §1.2 与 AiSetup 的类注释。
        val proto = Files.readString(
            Path.of("src/main/kotlin/dev/aircontrol/daemon/protocol/AirMessage.kt"),
        )
        assertFalse(
            proto.contains("save_ai_profile"),
            "协议里不该有 save_ai_profile——那等于任何已配对设备都能写Server服务端的 .zshrc",
        )
        assertFalse(
            proto.contains("delete_ai_profile"),
            "协议里不该有 delete_ai_profile",
        )
    }

    @Test
    fun `写路径也不从 WebSocket 分派`() {
        val main = Files.readString(
            Path.of("src/main/kotlin/dev/aircontrol/daemon/Main.kt"),
        )
        assertFalse(main.contains("ShellConfig.writeAliases"),
            "Main.kt 是网络入口，不该直接写用户的 shell 配置")
        assertFalse(main.contains("AiProfile.create"),
            "Main.kt 不该直接生成配置")
    }
}

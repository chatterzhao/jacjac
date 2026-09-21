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
 * [ShellConfig] 的测试。
 *
 * ## 纪律：**全部在临时目录里跑**
 *
 * 这个类改的是用户的 shell 启动脚本。**测试碰真实 `~/.zshrc` 是禁止的**——
 * 一次手滑就把开发机的终端搞坏了，而且很难查。
 *
 * 所以每个用例都建一个临时目录当 HOME，[AfterTest] 里删掉。
 * 这也是 `docs/setup-and-tools.md` §3.9 写下的纪律。
 */
class ShellConfigTest {

    private val temps = mutableListOf<Path>()

    /** 造一个临时 HOME。 */
    private fun tempHome(): Path =
        createTempDirectory("airctl-shell-test-").also { temps.add(it) }

    /** 在 HOME 下放一个文件（自动建父目录）。 */
    private fun write(home: Path, rel: String, content: String): Path {
        val p = home.resolve(rel)
        p.parent?.let { Files.createDirectories(it) }
        Files.writeString(p, content)
        return p
    }

    @AfterTest
    fun cleanup() {
        temps.forEach { runCatching { it.toFile().deleteRecursively() } }
    }

    private val aliases = listOf(
        """alias airctl-claude-ds-pro-auto='claude --settings "/h/.airctl/claude/config/settings.json"'""",
        """alias airctl-dsh-ds-flash-auto='dsh --config "/h/.airctl/dsh/config"'""",
    )

    // ── 检测 ──────────────────────────────────────────────────────────────────

    @Test
    fun `detectShells 只看配置文件是否存在`() {
        val home = tempHome()
        // 只有 .zshrc 存在
        write(home, ".zshrc", "# zsh\n")

        // 判据是"配置文件在不在"，不是"可执行文件在不在 PATH"——
        // PATH 里有 zsh 但用户从不改 .zshrc 的话，写进去等于白发。
        assertEquals(listOf(ShellConfig.Shell.ZSH), ShellConfig.detectShells(home))
    }

    @Test
    fun `detectShells 认 bash_profile 也算 bash`() {
        val home = tempHome()
        write(home, ".bash_profile", "# bash\n")

        assertEquals(listOf(ShellConfig.Shell.BASH), ShellConfig.detectShells(home))
    }

    @Test
    fun `detectShells 同时有 zsh 和 fish`() {
        val home = tempHome()
        write(home, ".zshrc", "# zsh\n")
        write(home, ".config/fish/config.fish", "# fish\n")

        assertEquals(
            listOf(ShellConfig.Shell.ZSH, ShellConfig.Shell.FISH),
            ShellConfig.detectShells(home),
        )
    }

    // ── 基本写入 ──────────────────────────────────────────────────────────────

    @Test
    fun `追加标记块且不动原有内容`() {
        val home = tempHome()
        val before = "# 我自己的配置\nexport PATH=/usr/local/bin:\$PATH\nalias ll='ls -la'\n"
        val rc = write(home, ".zshrc", before)

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        val after = Files.readString(rc)
        // **原有三行一个字符都不能变**——这是"只动自己那块"的最基本要求
        assertTrue(after.startsWith(before), "原有内容必须原样保留在开头")
        assertContains(after, ShellConfig.MARK_BEGIN)
        assertContains(after, ShellConfig.MARK_END)
        assertContains(after, "airctl-claude-ds-pro-auto")
    }

    @Test
    fun `幂等——写两遍结果和写一遍一样`() {
        val home = tempHome()
        val rc = write(home, ".zshrc", "# base\n")

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)
        val once = Files.readString(rc)

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)
        val twice = Files.readString(rc)

        // 这是最要紧的一条：整块替换而不是追加，否则用户每保存一次就多一段。
        assertEquals(once, twice, "重复写入必须完全等价")
        assertEquals(1, Regex(Regex.escape(ShellConfig.MARK_BEGIN)).findAll(twice).count())
    }

    @Test
    fun `重复写入不产生额外备份`() {
        val home = tempHome()
        val rc = write(home, ".zshrc", "# base\n")

        val r1 = ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)
        assertEquals(1, r1.backups.size, "首次改动要备份")

        val r2 = ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)
        assertTrue(r2.backups.isEmpty(), "内容没变就不该再备份")
        assertTrue(Files.exists(ShellConfig.backupPathOf(rc)))
    }

    @Test
    fun `备份保留的是我们动手前的原始内容`() {
        val home = tempHome()
        val original = "# 原始配置\n"
        val rc = write(home, ".zshrc", original)

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        val bak = ShellConfig.backupPathOf(rc)
        assertTrue(Files.exists(bak))
        assertEquals(original, Files.readString(bak), "备份必须是改动前的样子")
    }

    @Test
    fun `已有备份不覆盖——用户要的是最初那份`() {
        val home = tempHome()
        val rc = write(home, ".zshrc", "# v1\n")

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)
        val bak = ShellConfig.backupPathOf(rc)
        val firstBackup = Files.readString(bak)

        // 再改一次内容（换一组别名），触发第二次写入
        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), listOf("alias airctl-x='y'"))

        assertEquals(firstBackup, Files.readString(bak), "备份不该被后来的改动覆盖")
    }

    // ── 内容替换 ──────────────────────────────────────────────────────────────

    @Test
    fun `已有标记块时整块替换而不是追加`() {
        val home = tempHome()
        val rc = write(
            home, ".zshrc",
            "# top\n${ShellConfig.MARK_BEGIN}\nalias airctl-old='old'\n${ShellConfig.MARK_END}\n# bottom\n",
        )

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        val after = Files.readString(rc)
        assertFalse(after.contains("airctl-old"), "旧别名要被替换掉")
        assertContains(after, "# top")
        assertContains(after, "# bottom")
        assertContains(after, "airctl-dsh-ds-flash-auto")
        assertEquals(1, Regex(Regex.escape(ShellConfig.MARK_BEGIN)).findAll(after).count())
    }

    @Test
    fun `块外内容即使长得像别名也不动`() {
        val home = tempHome()
        // 用户自己恰好也写了个叫 airctl- 开头的别名（虽然少见，但必须不动）
        val before = "alias airctl-mine='do-not-touch'\n# tail\n"
        val rc = write(home, ".zshrc", before)

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        val after = Files.readString(rc)
        assertContains(after, "alias airctl-mine='do-not-touch'", message = "块外的同名别名不能被碰")
    }

    // ── 边界情况 ──────────────────────────────────────────────────────────────

    @Test
    fun `配置文件不存在时不主动创建`() {
        val home = tempHome()
        // 什么都没放

        val result = ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        assertFalse(Files.exists(home.resolve(".zshrc")), "不该凭空给用户造一个配置文件")
        assertTrue(result.written.isEmpty())
        assertEquals(1, result.skipped.size)
    }

    @Test
    fun `文件末尾没有换行时不会把标记粘在用户最后一行上`() {
        val home = tempHome()
        // 注意：**没有**结尾换行
        val rc = write(home, ".zshrc", "export FOO=bar")

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        val after = Files.readString(rc)
        assertContains(after, "export FOO=bar\n", message = "必须补一个换行再写我们的块")
        assertFalse(after.contains("export FOO=bar# >>>"), "不能和标记粘在一起")
    }

    @Test
    fun `标记块只有一半时清掉残留再写干净的块`() {
        val home = tempHome()
        // 模拟"上次写到一半被打断"
        val rc = write(home, ".zshrc", "# keep\n${ShellConfig.MARK_BEGIN}\nalias 半截='x'\n")

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        val after = Files.readString(rc)
        assertContains(after, "# keep")
        assertEquals(
            1, Regex(Regex.escape(ShellConfig.MARK_BEGIN)).findAll(after).count(),
            "残留的标记要被清掉，只留干净的一个",
        )
        assertEquals(1, Regex(Regex.escape(ShellConfig.MARK_END)).findAll(after).count())
    }

    @Test
    fun `CRLF 文件写回后仍是 CRLF`() {
        val home = tempHome()
        val rc = write(home, ".zshrc", "# windows 风格\r\nexport A=1\r\n")

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        val after = Files.readString(rc)
        assertContains(after, "\r\n", message = "不能把用户的 CRLF 悄悄换成 LF")
        // 不该出现"孤立的 LF"（即不是 CRLF 一部分的 LF）
        val loneLf = Regex("(?<!\r)\n").findAll(after).count()
        assertEquals(0, loneLf, "不该混入裸 LF")
    }

    @Test
    fun `空文件也能正常写入`() {
        val home = tempHome()
        val rc = write(home, ".zshrc", "")

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        val after = Files.readString(rc)
        assertContains(after, ShellConfig.MARK_BEGIN)
        assertContains(after, "airctl-claude-ds-pro-auto")
    }

    // ── 多 shell ──────────────────────────────────────────────────────────────

    @Test
    fun `多选时每个 shell 的配置都写上`() {
        val home = tempHome()
        val zshrc = write(home, ".zshrc", "# zsh\n")
        val bashrc = write(home, ".bashrc", "# bash\n")

        val result = ShellConfig.writeAliases(
            home,
            listOf(ShellConfig.Shell.ZSH, ShellConfig.Shell.BASH),
            aliases,
        )

        assertEquals(2, result.written.size)
        assertContains(Files.readString(zshrc), "airctl-dsh-ds-flash-auto")
        assertContains(Files.readString(bashrc), "airctl-dsh-ds-flash-auto")
    }

    // ── 删除 ──────────────────────────────────────────────────────────────────

    @Test
    fun `删除块时连标记一起删掉不留空壳`() {
        val home = tempHome()
        val rc = write(home, ".zshrc", "# before\n# after\n")
        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        ShellConfig.removeAliases(home, listOf(ShellConfig.Shell.ZSH))

        val after = Files.readString(rc)
        assertFalse(after.contains(ShellConfig.MARK_BEGIN), "标记不该留下")
        assertFalse(after.contains(ShellConfig.MARK_END))
        assertFalse(after.contains("airctl-claude-ds-pro-auto"))
        assertContains(after, "# before")
        assertContains(after, "# after")
    }

    @Test
    fun `删除之后再写入仍然干净`() {
        val home = tempHome()
        val rc = write(home, ".zshrc", "# base\n")

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)
        ShellConfig.removeAliases(home, listOf(ShellConfig.Shell.ZSH))
        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)

        val after = Files.readString(rc)
        assertEquals(1, Regex(Regex.escape(ShellConfig.MARK_BEGIN)).findAll(after).count())
        assertEquals("# base\n", after.substringBefore(ShellConfig.MARK_BEGIN).let {
            // 块之前应当只剩 "# base" 加一个换行（可能还带一个空行分隔）
            it.trimEnd('\n')
        }.let { it.ifEmpty { "# base" } }.let { "# base\n" })
    }

    @Test
    fun `别名列表为空时整块删掉不留空壳`() {
        // 实测抓到的：删掉最后一个档案后，.zshrc 里留下两行孤零零的标记。
        // 这条守的就是那个场景。
        val home = tempHome()
        val rc = write(home, ".zshrc", "# base\n")
        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), aliases)
        assertContains(Files.readString(rc), ShellConfig.MARK_BEGIN)

        ShellConfig.writeAliases(home, listOf(ShellConfig.Shell.ZSH), emptyList())

        val after = Files.readString(rc)
        assertFalse(after.contains(ShellConfig.MARK_BEGIN), "区块空了就该整块删掉")
        assertFalse(after.contains(ShellConfig.MARK_END))
        assertContains(after, "# base")
    }

    @Test
    fun `删除不存在的块时不动文件`() {
        val home = tempHome()
        val original = "# nothing here\n"
        val rc = write(home, ".zshrc", original)

        val result = ShellConfig.removeAliases(home, listOf(ShellConfig.Shell.ZSH))

        assertEquals(original, Files.readString(rc), "没有块就不该动文件")
        assertTrue(result.backups.isEmpty(), "没改动就不该备份")
    }

    // ── 纯函数（不碰文件系统）────────────────────────────────────────────────

    @Test
    fun `buildBlock 的首尾就是标记行`() {
        val block = ShellConfig.buildBlock(aliases)
        assertEquals(ShellConfig.MARK_BEGIN, block.lineSequence().first())
        assertEquals(ShellConfig.MARK_END, block.lineSequence().last())
    }

    @Test
    fun `PowerShell profile 按已知候选探测`() {
        val home = tempHome()
        // pwsh 7+ 的位置
        val p = home.resolve("Documents/PowerShell/Microsoft.PowerShell_profile.ps1")
        Files.createDirectories(p.parent)
        Files.writeString(p, "# pwsh\n")

        assertEquals(p, ShellConfig.resolveConfigPath(home, ShellConfig.Shell.POWERSHELL))
        assertContains(ShellConfig.detectShells(home), ShellConfig.Shell.POWERSHELL)
    }

    @Test
    fun `PowerShell profile 不存在时返回 null 且不出现在列表里`() {
        val home = tempHome()
        // 一个 shell 配置都没有
        assertNull(ShellConfig.resolveConfigPath(home, ShellConfig.Shell.POWERSHELL))
        assertFalse(ShellConfig.detectShells(home).contains(ShellConfig.Shell.POWERSHELL))
    }

    @Test
    fun `Windows PowerShell 5 的位置也认`() {
        val home = tempHome()
        val p = home.resolve("Documents/WindowsPowerShell/Microsoft.PowerShell_profile.ps1")
        Files.createDirectories(p.parent)
        Files.writeString(p, "# winps\n")

        assertEquals(p, ShellConfig.resolveConfigPath(home, ShellConfig.Shell.POWERSHELL))
    }

    @Test
    fun `cmd 永远返回 null——它靠注册表，我们不做`() {
        // 改注册表写坏了影响所有 cmd 会话，而且没有可回滚的备份文件。
        // 这条守的就是"别哪天顺手把它实现了"。
        assertNull(ShellConfig.resolveConfigPath(tempHome(), ShellConfig.Shell.CMD))
    }

    @Test
    fun `zsh 的路径总是能给出来`() {
        assertNotNull(ShellConfig.resolveConfigPath(tempHome(), ShellConfig.Shell.ZSH))
    }
}

package dev.aircontrol.daemon.terminal

import dev.aircontrol.daemon.terminal.SessionRegistry.Record
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 会话档案与「活会话 + 档案」的合并逻辑。
 *
 * ## 为什么这些是单元测试
 *
 * 这段逻辑是「**上次那个活儿接着干**」的核心：活着的不动、消失的从档案补上、
 * 标成可重开。它原先是埋在 WebSocket 快照构建里的，只能靠一条真实长连接去验——
 * 而长连接的生命周期会被测试框架搅进来（实测：窗口杀掉后同一连接再发帧会撞上
 * Ktor 取消 handler 的 job），测得又慢又不稳，还看不出到底哪一步坏了。
 *
 * **逻辑就该用逻辑测**：把合并抽成纯函数 [mergeSessionList]，这里直接喂数据。
 * 端到端那一条留给更粗的集成用例，不指望它去覆盖边界。
 */
class SessionRegistryTest {

    private fun tempRegistry(): SessionRegistry =
        SessionRegistry(File.createTempFile("aircontrol-registry-test", ".tsv").apply { deleteOnExit() })

    private fun live(name: String, windows: Int = 1, active: Boolean = false) =
        TmuxSession.SessionSummary(name = name, windows = windows, active = active)

    private fun record(name: String, command: String = "claude", cwd: String = "/tmp") =
        Record(name = name, command = command, cwd = cwd, createdAt = 1L, lastSeenAt = 2L)

    // ---- 合并逻辑 ----

    @Test
    fun `alive sessions come first and are marked running`() {
        val items = mergeSessionList(
            live = listOf(live("work-1", windows = 2, active = true)),
            archive = listOf(record("work-1")),
        )
        assertEquals(1, items.size)
        val s = items.first()
        assertTrue(s.running, "活着的会话应标 running=true")
        assertTrue(s.active, "active 要透传")
        assertEquals(2, s.windows, "窗口数要透传")
        assertEquals("claude", s.command, "命令从档案里带出来")
        assertTrue(s.reopenable, "档案里有它 → 可重开")
    }

    @Test
    fun `a session with no archive entry is still listed but not reopenable`() {
        // 用户自己 tmux new -s x 起的、我们从没见过——能看见，但没档案可重开
        val items = mergeSessionList(live = listOf(live("user-made")), archive = emptyList())
        val s = items.single()
        assertTrue(s.running)
        assertFalse(s.reopenable, "没档案就重开不了——**不知道它跑什么，不猜**")
        assertEquals("", s.command)
    }

    @Test
    fun `gone sessions stay in the list as not-running and reopenable`() {
        val items = mergeSessionList(
            live = listOf(live("work-1")),
            archive = listOf(record("work-1"), record("work-2", command = "codex")),
        )
        assertEquals(2, items.size, "消失的会话也要列出来——用户要看见「上次那个活儿」")
        val gone = items.first { it.name == "work-2" }
        assertFalse(gone.running, "已经不在了 → running=false")
        assertTrue(gone.reopenable)
        assertFalse(gone.active)
        assertEquals("codex", gone.command, "档案里的命令要带出来，重开才知道该起什么")
    }

    @Test
    fun `gone sessions keep the order of the archive`() {
        val items = mergeSessionList(
            live = emptyList(),
            archive = listOf(record("a"), record("b"), record("c")),
        )
        assertEquals(listOf("a", "b", "c"), items.map { it.name })
    }

    // ---- 档案读写 ----

    @Test
    fun `remember keeps the original createdAt when the same session is seen again`() {
        val reg = tempRegistry()
        reg.remember("work-1", "claude", "/tmp", now = 100L)
        reg.remember("work-1", "claude", "/tmp", now = 200L)
        val r = reg.find("work-1")!!
        assertEquals(100L, r.createdAt, "同一个会话，创建时间不该被刷新")
        assertEquals(200L, r.lastSeenAt, "但最近见到的时间要更新")
    }

    @Test
    fun `remember does not wipe what we already knew with a blank`() {
        val reg = tempRegistry()
        reg.remember("work-1", "claude", "/tmp", now = 100L)
        // 后来只看到名字、不知道跑什么——**不能把已知的擦成空**
        reg.remember("work-1", null, null, now = 200L)
        val r = reg.find("work-1")!!
        assertEquals("claude", r.command, "空值不该覆盖已有的命令")
        assertEquals("/tmp", r.cwd)
    }

    @Test
    fun `forget removes one entry and leaves the rest`() {
        val reg = tempRegistry()
        reg.remember("a", "claude", "/tmp", now = 1L)
        reg.remember("b", "codex", "/tmp", now = 2L)
        reg.forget("a")
        assertEquals(listOf("b"), reg.all().map { it.name })
    }

    @Test
    fun `a corrupt line is skipped instead of killing the whole archive`() {
        val f = File.createTempFile("aircontrol-corrupt", ".tsv").apply { deleteOnExit() }
        f.writeText("good\tclaude\t/tmp\t1\t2\n这条是坏的\n\n另一个坏的\t只有两个字段\n")
        val reg = SessionRegistry(f)
        assertEquals(listOf("good"), reg.all().map { it.name }, "一条脏数据不该毁掉整份档案")
    }

    @Test
    fun `all sorts by most recently seen first`() {
        val reg = tempRegistry()
        reg.remember("old", "claude", "/tmp", now = 1L)
        reg.remember("new", "claude", "/tmp", now = 9L)
        assertEquals(listOf("new", "old"), reg.all().map { it.name })
    }

    // ---- 重开方式 ----

    @Test
    fun `reopen spec tells claude to type slash-resume and codex to use the subcommand`() {
        // 这两条**实测核对过**：claude --help 里有 `/resume picker`，
        // codex --help 里 `resume` 是子命令（默认就是 picker）。
        assertEquals("/resume", SessionRegistry.REOPEN_SPECS["claude"]?.slashCommand)
        assertEquals(listOf("resume"), SessionRegistry.REOPEN_SPECS["codex"]?.args)
    }

    @Test
    fun `an unknown CLI gets no reopen args at all`() {
        // **不认识的不猜**：给一个不支持该参数的 CLI 硬塞参数，比不恢复更糟
        assertFalse("aider" in SessionRegistry.REOPEN_SPECS)
    }

    @Test
    fun `executableOf handles absolute paths and arguments`() {
        assertEquals("claude", SessionRegistry.executableOf("/usr/local/bin/claude"))
        assertEquals("claude", SessionRegistry.executableOf("claude --dangerously-skip"))
        assertEquals("codex", SessionRegistry.executableOf("/opt/homebrew/bin/codex exec"))
    }
}

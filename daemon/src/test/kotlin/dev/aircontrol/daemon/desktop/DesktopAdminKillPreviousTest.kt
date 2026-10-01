package dev.aircontrol.daemon.desktop

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **"起新的之前，先把旧的关掉"** ✓✓（2026-10-01 加 ✓，用户点名 ✓）。
 *
 * ## 它在验什么 ✗
 *
 * 用户原话 ✓：
 * > **「你看看现在有启动了很多个，按正常逻辑，启动新的应该自动关闭旧的调试进程对吧，
 * >   不然电脑资源很快耗尽」**
 *
 * **实测就是这么漏的** ✗✓（2026-10-01 数出来的 ✓）：
 * ```
 * 3 个进程，全是 `MainKt admin` ✗
 *   --home /Users/…/.aircontrol                         ← 用户自己那个 ✓
 *   --home /var/folders/…/acp-e2e11853295409093949075   ← 测试留的 ✗（24 分钟前 ✓）
 *   --home /var/folders/…/acp-e2e1405991633117595337    ← 测试留的 ✗（16 分钟前 ✓）
 * ```
 * **⇒ E2E 测试起一个 ⇒ 配对门发现没窗口 ⇒ 又自己拉一个 ✗ ⇒ 谁都不关 ✗✓。**
 *
 * ## ⚠️ 为什么这条**必须真起一个进程** ✗
 *
 * **判据是"那个进程真的没了"** ✓ —— **光看 pid 文件被删掉证明不了什么** ✗
 *（**删文件容易 ✓，杀对进程才是要验的那件事 ✓**）。
 * ⇒ 所以这里起一个**真的、活得够久、又会自己退出的**子进程 ✓，
 *   **只借它当一个"可以被杀掉的 pid"** ✓ —— **它跟 AirControl 无关** ✓。
 *
 * ⚠️ **不启 JVM** ✗（那要几百毫秒到几秒 ✓）：**`sleep` 就够** ✓ ——
 * 这里验的是**"记录里的 pid 会不会被动手杀"** ✓，不是"AirControl 能不能跑" ✓。
 */
class DesktopAdminKillPreviousTest {

    private fun newHome(): java.nio.file.Path =
        Files.createTempDirectory("admin-kill-test").also { it.toFile().deleteOnExit() }

    /** 起一个能活一段时间、又会自己退出的替身 ✓（`sleep 30` ✓）。 */
    private fun victim(): Process =
        ProcessBuilder("sleep", "30").redirectErrorStream(true).start()

    @Test
    fun `起新的之前，记录里那个还活着的会被关掉`() {
        val home = newHome()
        val p = victim()
        try {
            ServiceStatus.write(
                DesktopAdmin.adminPidFile(home),
                ServiceStatus.PidRecord(
                    pid = p.pid(),
                    port = 18099,
                    startedAtMs = System.currentTimeMillis(),
                    version = "",
                ),
            )
            assertTrue(p.isAlive, "替身该是活的 ✗（不然这条验不到东西 ✓）")

            val killed = DesktopAdmin.killPreviousAdmin(home, waitMs = 3_000)

            assertTrue(killed, "该报「关掉了一个」✗")
            assertFalse(p.isAlive, "⚠️【那个进程该真的没了】✗ —— 光删 pid 文件不算 ✓")
        } finally {
            p.destroyForcibly()
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `没有记录时什么都不做`() {
        val home = newHome()
        try {
            assertFalse(
                DesktopAdmin.killPreviousAdmin(home, waitMs = 500),
                "没有记录却说关掉了一个 ✗",
            )
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    /**
     * ⚠️ **pid 复用那个坑** ✓ —— 记录里的 pid 现在活着 ✓，**但那个进程不是我们的** ✗。
     *
     * **怎么造的** ✓：写一条 `startedAtMs` 【差得远远的】记录 ✓
     * （说它是**一小时前**起的 ✓，而替身**刚刚**才起 ✓）。
     * ⇒ `ServiceStatus.pidAlive` 会**认出这不是同一个进程** ✓ ⇒ **不许动手** ✗✓。
     *
     * ⚠️ **这条很重要** ✗：**少了它，"关旧窗口"就成了"随机杀一个刚好占了这个 pid 的进程"** ✗✓
     * —— **而那比多留一个窗口糟得多** ✗。
     */
    @Test
    fun `pid 被复用时不许动手`() {
        val home = newHome()
        val p = victim()
        try {
            ServiceStatus.write(
                DesktopAdmin.adminPidFile(home),
                ServiceStatus.PidRecord(
                    pid = p.pid(),
                    port = 18099,
                    // 一小时前 —— 而替身是刚刚起的 ⇒ 时刻对不上 ⇒ 不是同一个进程 ✓
                    startedAtMs = System.currentTimeMillis() - 3_600_000L,
                    version = "",
                ),
            )

            val killed = DesktopAdmin.killPreviousAdmin(home, waitMs = 500)

            assertFalse(killed, "pid 对不上却动手了 ✗ —— 那会杀掉一个无关的进程 ✗")
            assertTrue(p.isAlive, "⚠️【不许杀掉那个无关进程】✗")
        } finally {
            p.destroyForcibly()
            home.toFile().deleteRecursively()
        }
    }

    /**
     * ⚠️ **无论动不动手，记录都要被清掉** ✓ —— 否则**下次还会拿同一条记录来试** ✗。
     */
    @Test
    fun `不管动没动手，记录都会被清掉`() {
        val home = newHome()
        try {
            val f = DesktopAdmin.adminPidFile(home)
            // ① 一个早就不在的 pid ✓
            ServiceStatus.write(
                f,
                ServiceStatus.PidRecord(pid = 999_999_999L, port = 18099, startedAtMs = 0L, version = ""),
            )
            assertFalse(DesktopAdmin.killPreviousAdmin(home, waitMs = 200), "死 pid 不该说关掉了 ✗")
            assertFalse(f.isFile, "记录该被清掉 ✗")
            assertEquals(0, home.toFile().listFiles()?.size ?: 0, "家目录里不该留下东西 ✗")
        } finally {
            home.toFile().deleteRecursively()
        }
    }
}

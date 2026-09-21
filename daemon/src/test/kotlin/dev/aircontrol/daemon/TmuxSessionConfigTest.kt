package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.TmuxSession
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 「把一个会话配成给手机用的样子」。
 *
 * ## 这组测试守的是什么
 *
 * 这些设置全是**会话级**的，而会话级正是关键：AirControl 的会话和用户自己手建的
 * tmux 会话**共用同一个 tmux server**，所以任何 `-g`（全局）设置都会波及他自己的
 * 会话。这组测试同时也是"我们只动会话级"这条边界的看门人 ——
 * 一旦有人把哪一项改成 `set-option -g`，这里读**会话级**的值就会读不到而失败。
 *
 * ## 为什么值得测
 *
 * 这些选项**不设也不会报错**，只是行为悄悄变差（历史只有 2000 行、状态栏漏到
 * 手机界面上）。属于最难发现的那一类，所以要有断言盯着。
 */
class TmuxSessionConfigTest {

    private val sessionName = "airctl-cfg-${ProcessHandle.current().pid()}-${System.nanoTime()}"

    @AfterTest
    fun tearDown() {
        runCatching {
            ProcessBuilder("tmux", "kill-session", "-t", sessionName).start().waitFor()
        }
    }

    /** 本机没装 tmux 就跳过 —— 不该因此假失败（Windows 上必然没有）。 */
    private fun hasTmux(): Boolean = runCatching {
        ProcessBuilder("tmux", "-V").redirectErrorStream(true).start().waitFor() == 0
    }.getOrDefault(false)

    /** 读**会话级**的某个选项；没显式设过则返回 null（继承全局）。 */
    private fun sessionOption(name: String, key: String): String? {
        val p = ProcessBuilder("tmux", "show-options", "-t", name, "-v", key)
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        return if (p.waitFor() == 0 && out.isNotEmpty()) out else null
    }

    /**
     * 新建会话时必须把三项都设上。
     *
     * 逐项的理由见 [TmuxSession] 里 `configureSession` 的注释：
     * mouse（手机能翻历史）、status（别把 tmux 的 UI 漏到手机上）、
     * history-limit（默认 2000 行太少）。
     */
    @Test
    fun `ensureSession 会把会话配成给手机用的样子`() {
        if (!hasTmux()) {
            println("[skip] 本机没有 tmux")
            return
        }

        val tmux = TmuxSession(sessionName)
        tmux.ensureSession()

        assertTrue(
            ProcessBuilder("tmux", "has-session", "-t", sessionName).start().waitFor() == 0,
            "会话应该建出来了",
        )
        assertEquals("on", sessionOption(sessionName, "mouse"), "手机上的滑动要点按要靠 mouse on")
        assertEquals("off", sessionOption(sessionName, "status"), "状态栏不能漏到手机界面上")
        assertEquals(
            "50000",
            sessionOption(sessionName, "history-limit"),
            "回滚行数要调大——tmux 默认才 2000，手机上翻两下就到底",
        )
    }

    /**
     * **边界：只动会话级，不动全局。**
     *
     * 这条是这组测试里最要紧的：全局设置会改到用户自己那些 tmux 会话。
     * 做法是**同时看全局值有没有被我们改掉** —— 我们只 `set-option -t <会话>`，
     * 所以全局那份必须还是用户原样（或未设置）。
     */
    @Test
    fun `配置只落在会话上 不碰全局`() {
        if (!hasTmux()) {
            println("[skip] 本机没有 tmux")
            return
        }

        // 先记下全局值（可能是未设置）
        fun globalOption(key: String): String? = runCatching {
            val p = ProcessBuilder("tmux", "show-options", "-g", "-v", key)
                .redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            if (p.waitFor() == 0 && out.isNotEmpty()) out else null
        }.getOrDefault(null)

        val before = listOf("mouse", "status", "history-limit").associateWith { globalOption(it) }

        TmuxSession(sessionName).ensureSession()

        val after = listOf("mouse", "status", "history-limit").associateWith { globalOption(it) }
        assertEquals(before, after, "配置**不许**动到全局选项——那会改到用户自己的 tmux 会话")
    }
}

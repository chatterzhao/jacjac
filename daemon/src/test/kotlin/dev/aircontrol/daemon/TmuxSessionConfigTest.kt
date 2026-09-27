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
            ProcessBuilder(tmuxCli(), "kill-session", "-t", sessionName).start().waitFor()
        }
    }

    /**
     * 本机有没有可用的多路复用器就跳过 —— 不该因此假失败（Windows 上没有真 tmux）✓。
     *
     * ⚠️ **判据是"能不能真的跑起来"，不是"这个名字存不存在"** ✗✓（2026-09-27 改 ✓）：
     * 原来判的是裸 `ProcessBuilder("tmux","-V")` ✗ —— 两个毛病叠一起 ✓：
     * ① 裸名字在"只有托管那份、目录不在 PATH"的机器上起不来 ✓；
     * ② **Windows 上那个 `tmux` 其实是 psmux** ✓（`-V` 也返回 0 ✓）。
     * 现在直接问**产品那份**解析结果 ✓（`Tmux.executable()` ✓，与 `TmuxSession` 同一套 ✓）。
     */
    private fun hasTmux(): Boolean = runCatching {
        val exe = dev.aircontrol.daemon.terminal.Tmux.executable() ?: return@runCatching false
        ProcessBuilder(exe, "-V").redirectErrorStream(true).start().waitFor() == 0
    }.getOrDefault(false)

    /** 读**会话级**的某个选项；没显式设过则返回 null（继承全局）。 */
    private fun sessionOption(name: String, key: String): String? {
        val p = ProcessBuilder(tmuxCli(), "show-options", "-t", name, "-v", key)
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        return if (p.waitFor() == 0 && out.isNotEmpty()) out else null
    }

    /**
     * 读**全局**的某个选项 ✓。
     *
     * ⚠️ **没有 server 时它返回 null** ✗✓（`show-options -g` 会报
     * `no server running on session 'default'` 并退出 ✓）—— 这正是原来那条用例
     * "两次读取前提不同"的根源 ✓，所以调用方必须**先确保 server 在** ✓（见那条的 KDoc ✓）。
     */
    private fun globalOption(key: String): String? = runCatching {
        val p = ProcessBuilder(tmuxCli(), "show-options", "-g", "-v", key)
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        if (p.waitFor() == 0 && out.isNotEmpty()) out else null
    }.getOrDefault(null)

    /**
     * 用哪个可执行文件跑 tmux ✓。
     *
     * ⚠️ **不能裸写 `"tmux"`** ✗✓（与 `TmuxSession` 里那四处的账同源 ✓）：
     * 我们**可能自己往 `~/.aircontrol/bin/` 装了一份 psmux** ✓，而那个目录
     * **刻意不在 PATH 上** ✓（见 `Tmux.executable` ✓）——
     * 于是裸名字在"只有托管那份"的机器上**根本起不来** ✓，
     * 而这些辅助调用会把失败**静默吞成 null** ✓（看起来像"选项没设"✗）。
     * 统一走 `Tmux.executable()` 解析出来的那份 ✓。
     */
    private fun tmuxCli(): String =
        dev.aircontrol.daemon.terminal.Tmux.executable() ?: "tmux"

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
            ProcessBuilder(tmuxCli(), "has-session", "-t", sessionName).start().waitFor() == 0,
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
    /**
     * **配置只落在会话上，不碰全局** —— 但这条的判据**必须在一个已经存在的 server 上量** ✗✓
     *（2026-09-27 修 ✓）。
     *
     * ## 原来为什么会红（而且与 psmux 无关 ✗）
     *
     * 原写法是：先读一次全局 → `ensureSession()` → 再读一次全局 → 两者必须相等 ✗。
     * 看着对，但**第一次读的时候 tmux server 还不存在** ✓ —— 而 `show-options -g`
     * 在没有 server 时的行为是**报错退出、没有输出** ✓（实测原话：
     * `psmux: no server running on session 'default'` ✓）⇒ 于是 `before` 记成
     * `{mouse=null, status=null, history-limit=null}` ✗；
     * 而 `ensureSession()` **把 server 建起来了** ✓ ⇒ `after` 读到的是真值
     * `{mouse=on, status=off, history-limit=50000}` ✓✓ ⇒ **两者必然不等 → 永远红** ✗。
     * 报错信息还特别容易把人带偏 ✓：*"配置不许动到全局选项"* ✓ ——
     * 而真相是**我们一次全局都没写过** ✓（`configureSession` 里全是 `set-option -t <会话>` ✓）。
     *
     * 以前它偶尔能过 ✓，只是因为那台机器上**恰好已经有一个 tmux server 在跑** ✓✓
     *（那时第一次读也能拿到值 ✓）—— 典型的"靠环境巧合通过的用例" ✗。
     *
     * ## 改法
     *
     * 把 server **先建出来**，再取基线 ✓ —— 这样两次读的是**同一个前提** ✓，
     * "有没有被动过全局"才真的在被测 ✓。顺带 `show-options` 统一走 `tmuxCli()` ✓
     *（原来写的是裸 `"tmux"` ✗，与 `TmuxSessionConfigTest` 上面那条实测的账同源 ✓）。
     */
    @Test
    fun `配置只落在会话上 不碰全局`() {
        if (!hasTmux()) {
            println("[skip] 本机没有 tmux")
            return
        }

        // ① **先把 server 建起来**（`ensureSession` 会 new-session + 配会话级选项 ✓），
        //    这样下面的两次全局读取前提一致 ✓ —— 顺序反过来就是上面 KDoc 里那个 bug ✗。
        TmuxSession(sessionName).ensureSession()

        // ② server 已在 ⇒ 现在读到的全局值是**真的全局值** ✓（可能是用户 ~/.tmux.conf 里的 ✓）。
        val before = GLOBAL_KEYS.associateWith { globalOption(it) }
        assertTrue(
            before.values.any { it != null },
            "server 都起来了，全局选项却一个都读不到 —— 那这条用例量不到任何东西，别当它通过：$before",
        )

        // ③ 再配一次（`ensureSession` 是幂等的 ✓）—— 这一步就是我们"可能污染全局"的机会点 ✓。
        TmuxSession(sessionName).ensureSession()

        val after = GLOBAL_KEYS.associateWith { globalOption(it) }
        assertEquals(before, after, "配置**不许**动到全局选项——那会改到用户自己的 tmux 会话")
    }

    private companion object {
        val GLOBAL_KEYS = listOf("mouse", "status", "history-limit")
    }
}

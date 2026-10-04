package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.Tmux

/**
 * **测试里跑 tmux 命令的唯一入口** ✓✓（2026-10-03 加 ✓）。
 *
 * ## 为什么要有它 ✗✓（用户点名过的那条 ✓）
 *
 * tmux 默认是「**一个 server 管所有会话**」✓ ⇒ **用户自己开的 `work-1` 那些也在里面** ✓。
 * 而测试干的活里有**破坏性的**（建会话、杀会话 ✓）⇒ 一旦和用户共用 server：
 * ```
 *   SessionPanelClickTest 里 findButton(…, "结束") 取的是【第一个】按钮 ✗
 *   ⇒ 它杀掉的不是自己造的受害者 ✓
 *   ⇒ 日志铁证：[admin] 结束了终端会话「aircontrol-list-e2e-21583」✗
 *   ⇒ ★ 那【可能是用户正在干活的会话】✗✓
 * ```
 *
 * ## 怎么隔离 ✓
 *
 * 产品那边（[dev.aircontrol.daemon.terminal.TmuxSession]）已经支持
 * `-Daircontrol.tmuxSocket=<名字>` ⇒ 走 `tmux -L <名字>` ✓；
 * `daemon/build.gradle.kts` 给**所有测试 JVM** 设了这个属性 ✓。
 * ⇒ 测试这边**也必须走同一个 server** ✗✓ —— 否则就是"**建在一处、查在另一处**"✓：
 *   产品建到私有 server ✓，而裸 `ProcessBuilder("tmux", …)` 查的是默认 server ✗ ⇒ 查不到 ⇒ 假红 ✓。
 *   （实测就是这么中的：一次全量多了 3 条红，全是这个原因 ✓。）
 *
 * ## 用法 ✓
 *
 * ```kotlin
 * if (!TestTmux.available()) return          // 没 tmux 就 skip ✓
 * TestTmux.run("kill-session", "-t", name)   // 不用再关心 socket ✓
 * val out = TestTmux.out("show-options", "-t", name, "-v", key)
 * ```
 *
 * ⚠️ **别再写裸的 `ProcessBuilder("tmux", …)`** ✗ —— 那会把测试和用户的会话混在一起 ✓
 *（守卫：`scripts/check-no-raw-tmux-in-tests.sh`，若已加 ✓）。
 */
internal object TestTmux {

    /** 测试用的私有 server 名 ✓（没设 ⇒ `null` ⇒ 退回默认行为 ✓）。 */
    private val socket: String? =
        // ⚠️ 与产品那份【同一套判据】✓（环境变量优先 ✓、系统属性兜底 ✓）——
        //   两边不一样的话，就又会变成"建在一处、查在另一处"✗。
        System.getenv("AIRCONTROL_TMUX_SOCKET")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("aircontrol.tmuxSocket")?.takeIf { it.isNotBlank() }

    /** tmux 可执行文件 ✓ —— **问产品那份**（`Tmux.executable()` ✓），别自己猜 PATH ✓。 */
    private fun exe(): String = Tmux.executable() ?: "tmux"

    /** **拼一条命令** ✓ —— 设了私有 socket 就带上 `-L` ✓（这是本类存在的全部理由 ✓）。 */
    fun args(vararg a: String): List<String> =
        if (socket == null) listOf(exe(), *a) else listOf(exe(), "-L", socket, *a)

    /**
     * 跑一条命令，只要成败 ✓。
     *
     * ⚠️ 命令不存在 / 起不来 ⇒ **false** ✓（不抛 ✓ —— 测试里"没 tmux"是 skip，不是崩 ✓）。
     */
    fun run(vararg a: String): Boolean = runCatching {
        ProcessBuilder(args(*a)).redirectErrorStream(true).start().waitFor() == 0
    }.getOrDefault(false)

    /** 跑一条命令，要它打印的东西 ✓（起不来 ⇒ 空串 ✓）。 */
    fun out(vararg a: String): String = runCatching {
        val p = ProcessBuilder(args(*a)).redirectErrorStream(true).start()
        val s = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        s
    }.getOrDefault("")

    /** 这台机器上有没有 tmux ✓ —— 用产品那份探测 ✓（和 [dev.aircontrol.daemon.terminal.TmuxSession] 同一套 ✓）。 */
    fun available(): Boolean = runCatching {
        val e = Tmux.executable() ?: return@runCatching false
        ProcessBuilder(e, "-V").redirectErrorStream(true).start().waitFor() == 0
    }.getOrDefault(false)
}

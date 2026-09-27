package dev.aircontrol.daemon.terminal

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 把「**不许再把裸名字交给 `ProcessBuilder`**」钉成一条会响的规矩 ✓✓（2026-09-27 加 ✓）。
 *
 * ## 为什么值得专门写一条测试 ✗✓
 *
 * 2026-09-27 在 `TmuxSession` 里发现四处 **`run("tmux", …)`** ✗ ——
 * 它们**绕过了** `tmuxBin`（也就是 [Tmux.executable] 解析出来的那份 ✓）。
 *
 * 后果分平台 ✗✓，而且**只在一个平台上坏**：
 * * macOS / Linux：裸 `tmux` 通常在 PATH 上 ✓ → 看起来一切正常 ✓（所以本地开发不会发现 ✗）；
 * * Windows：我们**故意不把托管目录加进 PATH** ✓（改 PATH 会污染用户所有终端 ✓）——
 *   于是托管安装的用户那儿，`ProcessBuilder("tmux", …)` **找不到文件** ✗ →
 *   `run` 把异常吞成 `exitCode = -1` ✓ → `listSessions()` 返回**空清单** ✗✓。
 *
 * 最要命的是**失败的样子** ✗✓：手机上看到的是"一个会话都没有"，
 * 而**没有任何一行日志说哪里错了** ✓ —— 和"用户确实没建会话"长得一模一样 ✓。
 * 这正是本项目反复吃过的那一类："看起来成功了" / "看起来什么都没发生" ✗。
 *
 * ## 这条测试管什么、不管什么
 *
 * 管：`daemon/src/main` 里**不许出现把 `"tmux"` 两个字面量当命令名**交给进程调用的写法 ✓。
 * 不管：注释、文档、以及"给用户看的文案"里的 `tmux` ✓（那些本来就不该改 ✓）——
 * 所以匹配的是**具体的坏写法**，不是"出现过 tmux 这个词" ✗✓
 *（不然这条测试会因为一句注释就红 ✓，然后被人加 `@Ignore` 掉 ✗ —— 那还不如不写 ✓）。
 */
class TmuxNoBareNameTest {

    /** `run("tmux", …)` / `ProcessBuilder("tmux", …)` —— 这两种都是"把裸名字当命令" ✗。 */
    private val badPatterns = listOf(
        Regex("""\brun\(\s*"tmux"\s*,"""),
        Regex("""ProcessBuilder\(\s*"tmux"\s*,"""),
        Regex("""\bProcessBuilder\(\s*"tmux"\s*\)"""),
    )

    @Test
    fun `生产代码不许把裸 tmux 当命令名`() {
        val roots = listOf(
            File("src/main/kotlin"),
            File("daemon/src/main/kotlin"),
        ).filter { it.isDirectory }
        assertTrue(
            roots.isNotEmpty(),
            "找不到源码目录（工作目录是 ${File(".").absolutePath}）—— 这条测试得能看见源码才有意义",
        )

        val offenders = mutableListOf<String>()
        roots.forEach { root ->
            root.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".kt") }
                .forEach { file ->
                    file.readLines().forEachIndexed { index, raw ->
                        // 注释行不算 ✗ —— 见 KDoc「不管什么」✓
                        val line = raw.trim()
                        if (line.startsWith("//") || line.startsWith("*") || line.startsWith("/*")) return@forEachIndexed
                        if (badPatterns.any { it.containsMatchIn(raw) }) {
                            offenders += "${file.path}:${index + 1}: $line"
                        }
                    }
                }
        }

        assertTrue(
            offenders.isEmpty(),
            "这些地方把**裸 `tmux`** 当命令名用了 —— 必须换成 `tmuxBin` / Tmux.executable() 解析出来的那份，\n" +
                "否则 Windows 上（托管目录刻意不在 PATH 上）会静默失败成\"一个会话都没有\"：\n" +
                offenders.joinToString("\n") { "  $it" },
        )
    }
}

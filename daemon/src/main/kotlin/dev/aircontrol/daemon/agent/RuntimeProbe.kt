package dev.aircontrol.daemon.agent

import dev.aircontrol.daemon.CommandLookup
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * **真的去探一探运行时装没装** ✓（2026-10-30 加 ✓）。
 *
 * ## 为什么非有它不可 ✗✓
 *
 * 之前 `HostTaskService` 的默认 probe 是 `{ null }` ✓ ⇒ 界面上**五个运行时全是"不可用"** ✗，
 * 于是「+ 新建任务」永远走不通 ✓ —— 用户看到的是"点了没反应"✗（截图里那一屏 ✓）。
 *
 * ## 判据（都在这里，别再散出去 ✓）
 *
 * 1. **在 PATH 里能找到** ⇒ 继续探 ✓；找不到 ⇒ `null`（= 没装 ✓）；
 * 2. 找到之后跑一次 `--version` ✓（3 秒超时 ✓）：
 *    · 正常退出（0）⇒ `OK` ✓
 *    · 超时 ⇒ `UNKNOWN`（"3 秒没回应" ✓，界面上说得清 ✓）
 *    · 起不来 / 非 0 ⇒ `FAILED`（"命令在，但起不来" ✓）
 *
 * ⚠️ **应用目录里那些 GUI/IDE 插件不在这里探** ✗ —— 我们只认"命令行能说 ACP 的" ✓
 * （见 `docs/three-views-and-task-model.md` §4 ✓）。
 */
object RuntimeProbe {

    /** 目录里的 id → 真实命令名 ✓（有的名字和 id 不一样 ✓）。 */
    private val commands = mapOf(
        "opencode" to "opencode",
        "claude-code" to "claude",
        "codex" to "codex",
        "dsh" to "dsh",
        "qwen-code" to "qwen",
    )

    fun probe(id: String): RuntimeHealth? {
        val cmd = commands[id] ?: id
        val path = onPath(cmd) ?: return null
        return runVersion(path)
    }

    /** 在 PATH 里找一个可执行文件 ✓（找不到就是"没装" ✓）。 */
    fun onPath(cmd: String, pathVar: String = System.getenv("PATH") ?: ""): String? {
        val resolved = CommandLookup.find(cmd, path = pathVar) ?: return null
        val runnable = File(resolved).canExecute() ||
            resolved.endsWith(".cmd", true) || resolved.endsWith(".bat", true) || resolved.endsWith(".ps1", true)
        return resolved.takeIf { runnable }
    }

    private fun runVersion(path: String): RuntimeHealth = runCatching {
        val p = ProcessBuilder(CommandLookup.toSpawnCommand(path, listOf("--version")))
            .redirectErrorStream(true)
            .start()
        val done = p.waitFor(3, TimeUnit.SECONDS)
        if (!done) {
            p.destroyForcibly()
            return RuntimeHealth.UNKNOWN          // "3 秒没回应" ✓
        }
        if (p.exitValue() == 0) RuntimeHealth.OK else RuntimeHealth.FAILED
    }.getOrDefault(RuntimeHealth.FAILED)
}

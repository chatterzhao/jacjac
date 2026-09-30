package dev.aircontrol.daemon.desktop

import java.io.File

/**
 * **输入能力位**落成一个文件，好让Server服务端窗口读得到 ✓。
 *
 * ## 为什么要有它
 *
 * Server服务端窗口可能是个**独立进程**（接管模式 ✓），它根本没有 `HostInput` ✗ ——
 * 而能力位（屏幕控制 / 文字输入能不能用、缺哪个权限 ✓）恰恰是用户最需要看到的东西 ✓
 *（项目规矩：**能力必须可见** ✓，缺权限时要说清缺什么 ✓，不能"点了没反应" ✗）。
 *
 * 所以由**服务**写下来 ✓、窗口读 ✓ —— 和连接卡（[ConnectCardFile]）同一个路子 ✓。
 * 顺带还有第二个好处 ✓：用户不打开窗口也能 `cat ~/.aircontrol/input.txt` 看明白 ✓。
 *
 * ## 格式
 *
 * `键\t值` 一行一条 ✓（人能读 ✓，机器也好解 ✓）；坏行一律当**未知** ✓ ——
 * 宁可显示"还不知道" ✓，也不要显示一个猜的能力位 ✗。
 */
object InputStateFile {

    const val FILE_NAME: String = "input.txt"

    /** 一次快照 ✓（[settingsUrl] 是"缺权限时该跳去哪一页" ✓，可能为 null ✓）。 */
    data class InputState(
        val clickOk: Boolean,
        val clickReason: String,
        val textOk: Boolean,
        val textReason: String,
        val settingsUrl: String?,
        /**
         * **能不能看到画面**（= 「屏幕录制」权限 ✓，**和上面那个不是同一个** ✗✓）。
         *
         * 为什么要单独一栏 ✓（2026-09-25 加，用户实测反馈 ✓）：管理员窗口原来只显示
         * "屏幕控制 / 文字输入" ✓ —— 这两个**都是「辅助功能」** ✓，而**「屏幕录制」从来没露过面** ✗✓ →
         * 用户在系统设置里看到"AirControl 亮着" ✓，就以为那个开关管画面 ✗ → **怎么对都对不上** ✓。
         * 现在两条权限**并排显示** ✓，各自说清自己缺不缺 ✓。
         */
        val screenOk: Boolean = true,
        val screenReason: String = "",
        val screenSettingsUrl: String? = null,
    ) {
        val allOk: Boolean get() = clickOk && textOk
    }

    fun render(s: InputState): String = buildString {
        appendLine("click\t${if (s.clickOk) "ok" else "no"}\t${s.clickReason}")
        appendLine("text\t${if (s.textOk) "ok" else "no"}\t${s.textReason}")
        s.settingsUrl?.let { appendLine("settings\t$it") }
        appendLine("screen\t${if (s.screenOk) "ok" else "no"}\t${s.screenReason}")
        s.screenSettingsUrl?.let { appendLine("screen-settings\t$it") }
    }

    fun parse(text: String): InputState? {
        var click: Pair<Boolean, String>? = null
        var textCap: Pair<Boolean, String>? = null
        var settings: String? = null
        text.trim().lines().forEach { line ->
            val f = line.split('\t')
            when (f.getOrNull(0)) {
                "click" -> f.getOrNull(1)?.let { click = (it == "ok") to f.getOrNull(2).orEmpty() }
                "text" -> f.getOrNull(1)?.let { textCap = (it == "ok") to f.getOrNull(2).orEmpty() }
                "settings" -> settings = f.getOrNull(1)
            }
        }
        val c = click ?: return null
        val t = textCap ?: return null
        return InputState(c.first, c.second, t.first, t.second, settings)
    }

    fun write(file: File, state: InputState) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(render(state))
        }.onFailure { println("[daemon] 输入能力位没写成（不影响服务）：${it.message}") }
    }

    fun read(file: File): InputState? =
        runCatching { if (file.isFile) parse(file.readText()) else null }.getOrNull()
}

/**
 * 「权限一给齐就自动重启」这条规矩 —— **纯判据，放这儿能被单测钉住** ✓。
 *
 * ## 为什么要留在**服务进程**里（而不是窗口里）
 *
 * 旧实现里这个判断在状态窗口的定时器里 ✓ —— 而窗口可能**根本没开** ✗
 *（双击就退、或用户从不打开Server服务端窗口 ✓）。于是"我授权了，它还是不干活"就会复现 ✗✓ ——
 * 那正是用户当初实测反馈的那句 ✓。所以规矩必须在服务里 ✓，窗口只负责**显示** ✓。
 *
 * ## 判据
 *
 * 三个条件同时成立才重启 ✓：
 * 1. **启动时不全好** ✓（本来就好的，没必要重启 ✗ —— 无谓重启会断掉正在用的连接 ✗）；
 * 2. **这是第一次变全好** ✓（重启一次就够 ✓，否则会反复重启死循环 ✗）；
 * 3. **现在全好** ✓。
 */
object PermissionWatch {

    fun shouldRestart(initialAllOk: Boolean, alreadyRestarted: Boolean, allOkNow: Boolean): Boolean =
        !initialAllOk && !alreadyRestarted && allOkNow
}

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
        /**
         * **这台机器是什么系统** ✓✓（2026-10-01 加，**用户点名** ✓）。
         *
         * ## 用户原话 ✓
         * > **「还有权限，没有根据操作系统变，比如 windows 好像没有辅助功能什么的，
         * >   它的权限是什么型应该对应」**
         *
         * **他对** ✓ —— **"要什么权限"这件事【每个系统根本不是一套东西** ✗✓**】** ✓：
         * · **macOS** ✓：**两道 TCC 授权**（屏幕录制 ✓／辅助功能 ✓），
         *   **而且各自要去系统设置里打勾** ✓ ⇒ **那一栏该显示两行 ＋ 两颗「去开权限」** ✓；
         * · **Windows** ✓：**没有"辅助功能"这个授权** ✗ ——
         *   采集走 **Desktop Duplication** ✓、注入走 **`SendInput`** ✓，
         *   **两者都在当前用户的桌面会话里，不需要额外授权** ✓
         *   （**只有"服务装在 Session 0 里"那种装法才会看不见桌面** ✗ —— 那是装法问题 ✓，不是权限 ✓）；
         * · **Linux** ✓：X11 下**没有授权这一说** ✓；Wayland 要看合成器给不给 ✓。
         *
         * ## 为什么让【服务】说，而不是窗口自己判断 ✗
         *
         * **因为"要不要权限"是【服务那边的事实** ✓**】** ✓ ——
         * 它才是**真去采集、真去注入**的那个 ✓；**窗口只是把它画出来** ✓。
         * ⚠️ **窗口自己 `System.getProperty("os.name")` 也能拿到** ✓ ——
         * 但那样**同一件事就有了两份判断** ✗，迟早分叉 ✓
         *（**本仓在这类"两份判断"上栽过不止一次** ✓）。
         *
         * ⚠️ **取值**：`"macos"` ／ `"windows"` ／ `"linux"` ／ **其它原样小写** ✓。
         * ⚠️ **老版本的文件里没有这一行** ✓ ⇒ **解析出来是空串** ✓ ⇒
         * **界面按"不认识这个系统"处理** ✓（**只显示能力、不显示系统专属的措辞** ✓）——
         * **而不是默认当成 macOS** ✗（**那正是这次要修的毛病** ✗）。
         */
        val platform: String = "",
    ) {
        val allOk: Boolean get() = clickOk && textOk
    }

    fun render(s: InputState): String = buildString {
        appendLine("click\t${if (s.clickOk) "ok" else "no"}\t${s.clickReason}")
        appendLine("text\t${if (s.textOk) "ok" else "no"}\t${s.textReason}")
        s.settingsUrl?.let { appendLine("settings\t$it") }
        appendLine("screen\t${if (s.screenOk) "ok" else "no"}\t${s.screenReason}")
        s.screenSettingsUrl?.let { appendLine("screen-settings\t$it") }
        if (s.platform.isNotBlank()) appendLine("platform\t${s.platform}")
    }

    fun parse(text: String): InputState? {
        var click: Pair<Boolean, String>? = null
        var textCap: Pair<Boolean, String>? = null
        var settings: String? = null
        // ⚠️⚠️ **这三项原来是【漏读的** ✗✓**】** ✓（2026-10-01 修 ✓）——
        // [render] **一直在写** ✓ `screen` ／ `screen-settings` ✓，
        // **而这里【一个都没读** ✗**】** ⇒ **界面拿到的永远是默认值** ✓：
        // `screenOk = true` ✗（**那一行永远是 ✅ ✗**）、`screenReason = ""` ✗。
        //
        // ⚠️ **这正是用户抱怨的那类事** ✓：「**没授权，而 Server服务端显示录屏授权了**」✗ ——
        // 查了半天疑心是 preflight 查询不准 ✓，**而这半边的病灶【压根是"写出去没读回来** ✗**】** ✓。
        // ⇒ **教训**：**一份文件"写"和"读"要对着看** ✓ ——
        //   **只测 `render` 不测 `parse` 的话，这个洞能一直躺着** ✗✓。
        var screen: Pair<Boolean, String>? = null
        var screenSettings: String? = null
        var platform = ""
        text.trim().lines().forEach { line ->
            val f = line.split('\t')
            when (f.getOrNull(0)) {
                "click" -> f.getOrNull(1)?.let { click = (it == "ok") to f.getOrNull(2).orEmpty() }
                "text" -> f.getOrNull(1)?.let { textCap = (it == "ok") to f.getOrNull(2).orEmpty() }
                "settings" -> settings = f.getOrNull(1)
                "screen" -> f.getOrNull(1)?.let { screen = (it == "ok") to f.getOrNull(2).orEmpty() }
                "screen-settings" -> screenSettings = f.getOrNull(1)
                "platform" -> platform = f.getOrNull(1).orEmpty()
            }
        }
        val c = click ?: return null
        val t = textCap ?: return null
        return InputState(
            c.first, c.second, t.first, t.second, settings,
            // ⚠️ **`screen` 缺了就当"不知道"** ✗✓ —— **不许默认成"已授权"** ✗
            //（**和上面那条老注释同一条规矩** ✓：「不知道不许算成已授权」✓）。
            screenOk = screen?.first ?: false,
            screenReason = screen?.second.orEmpty(),
            screenSettingsUrl = screenSettings,
            platform = platform,
        )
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

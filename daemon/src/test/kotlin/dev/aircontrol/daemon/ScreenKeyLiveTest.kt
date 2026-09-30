package dev.aircontrol.daemon

import dev.aircontrol.client.screen.ScreenClient
import dev.aircontrol.daemon.terminal.SessionRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * **手机上那个按键条，按下去到底有没有到那台机器** —— 用"目标应用自己报出来的字节"当判据。
 *
 * ## 为什么不能只看"Server服务端说它发了"
 *
 * Server服务端说"我发了 TAB"证明不了**焦点那头的程序收到了 TAB**：
 * 焦点可能在别的窗口、事件可能被输入法吃掉、键码可能错一位 ✗。
 * 所以这条测试把判据放在**Client客户端**：一个跑在终端里的记录器
 * （`stty raw` 逐字节写文件），它收到什么就写什么 ✓。
 *
 * 需要先手工准备那个记录器（脚本已入库：`scripts/key-reporter.sh`）：
 * ```
 * open -a Terminal scripts/key-reporter.sh   # 跑起来后确认它是**前台应用**
 * ```
 * 然后：
 * ```
 * ```
 * AIRCONTROL_LIVE_KEY=1 ./gradlew :daemon:test --tests '*ScreenKeyLiveTest'
 * ```
 * 没设环境变量就跳过（默认不会往用户的真实焦点里打字 ✗ —— 这是这条测试最该守的礼貌）。
 */
class ScreenKeyLiveTest {

    @Test
    fun `按键真的落到了当前焦点（判据是Client客户端写出来的字节）`() = runBlocking {
        if (System.getenv("AIRCONTROL_LIVE_KEY") != "1") {
            println("[skip] 真机按键检查默认不跑（会往当前焦点注入真实按键）。见 KDoc")
            return@runBlocking
        }
        val reporter = File(System.getenv("AIRCONTROL_KEY_REPORTER") ?: "/tmp/ac-key-out.txt")
        assertTrue(reporter.isFile, "记录器文件不存在：${reporter.path}（先按 KDoc 把记录器跑起来）")
        val before = reporter.readBytes().size

        val engine = DaemonServer(
            gate = testGate.gate,
            port = 0,
            pin = PinCode(fixed = PIN),
            registry = SessionRegistry(
                File.createTempFile("aircontrol-key-sessions", ".tsv").apply { deleteOnExit() },
            ),
        ).start(wait = false)

        // 每个键单独发、单独读：**哪个到了、哪个没到**要能一眼看出来
        //（"发送失败"和"某个键的键码不对"是两回事，混在一起查不动 ✗）。
        val results = LinkedHashMap<String, String>()
        try {
            val port = engine.resolvedConnectors().first().port
            ScreenClient(host = "127.0.0.1", port = port, pin = PIN, maxWidth = 320, maxFps = 2).use { client ->
                client.connect()
                client.awaitFrame(timeoutMs = 10_000)
                var cursor = reporter.readBytes().size
                for (name in KEYS) {
                    client.sendKey(name)
                    val fresh = awaitFreshBytes(reporter, cursor)
                    cursor = reporter.readBytes().size
                    results[name] = fresh
                    println("[带外] $name → ${if (fresh.isEmpty()) "（什么都没到 ✗）" else fresh}")
                }
            }
        } finally {
            runCatching { engine.stop(500, 2_000) }
        }

        // 判据一：**这些键必须原样到达Client客户端**（形状逐字节对）✓
        // 终端 raw 模式下：TAB=`b'\t'`、回车=`b'\r'`（不是我一开始猜的 `\n`，实测纠正 ✓）、
        // 空格=`b' '`、退格=`b'\x7f'`、ESC=`b'\x1b'`
        //
        // ⚠️ **唯一的平台差异是退格** ✗✓（2026-09-27 在 Windows 上实测出来的 ✓）：
        // Windows 控制台在 raw 模式下回的是 **`b'\x08'`（BS / ^H）** ✓，
        // 而 macOS/Linux 的终端回的是 **`b'\x7f'`（DEL）** ✓。
        // 这不是Server服务端的问题 —— 它两边都老老实实发了 `VK_BACK`（0x08）✓，
        // 是**终端自己**把它编码成了不同的字节 ✓（`HostInput` 的键码表里 `BACKSPACE` 就是 0x08 ✓）。
        // 所以这里按平台取期望值 ✓，而不是把某一端的形状当成"正确"去要求另一端 ✗。
        val backspaceByte = if (isWindows) "b'\\x08'" else "b'\\x7f'"
        assertTrue(results.getValue("TAB").contains("b'\\t'"), "TAB 形状不对：${results["TAB"]}")
        assertTrue(results.getValue("ENTER").contains("b'\\r'"), "回车形状不对：${results["ENTER"]}")
        assertTrue(results.getValue("SPACE").contains("b' '"), "空格形状不对：${results["SPACE"]}")
        assertTrue(
            results.getValue("BACKSPACE").contains(backspaceByte),
            "退格形状不对（这台上该是 $backspaceByte）：${results["BACKSPACE"]}",
        )
        assertTrue(results.getValue("ESC").contains("b'\\x1b'"), "ESC 形状不对：${results["ESC"]}")

        // 判据二：**方向键必须是完整的三段转义序列** ✓
        //
        // ⚠️ 这条断言差点被我写反：第一版把每个键的读数窗口设成 500ms，
        // 结果方向键**只读到 `b'\x1b'`** —— 我据此判断"方向键坏了、TUI 里会当成 ESC" ✗，
        // 还差点为此改生产代码 ✗。
        // 真相是**我的窗口太短**：终端把 `ESC [ A` 分几次送出来，500ms 的窗口正好把它切成两半 ✗。
        // 把每个窗口的内容**按分隔符整行打出来**之后，一眼就看到 UP 那一格其实是
        // `b'\x1b' | b'[' | b'A'` ✓✓。
        // **教训：判据是字节流时，测量窗口要patient —— 宁可多等，不要切序列。**
        val arrows = mapOf(
            "UP" to "A", "DOWN" to "B", "LEFT" to "D", "RIGHT" to "C",
        )
        for ((arrow, tail) in arrows) {
            val got = results.getValue(arrow)
            assertTrue(got.contains("b'\\x1b'"), "$arrow 少了 ESC：$got")
            assertTrue(got.contains("b'['"), "$arrow 少了 `[`：$got")
            assertTrue(got.contains("b'$tail'"), "$arrow 的结尾字节该是 $tail：$got")
        }
    }

    /**
     * **修饰键**：`Shift+Tab` 必须变成 `ESC [ Z`（不是 `\t` ✓）。
     *
     * 为什么这条比"位算对了"更重要：位算错**不会报错**，只会让对面做**另一件事** ✗ ——
     * `Tab` 与 `Shift+Tab` 在 TUI 里常常是相反方向，`Ctrl+C` 更是完全不同的命令 ✗。
     * 所以判据只能是**Client客户端收到的字节** ✓。
     */
    @Test
    fun `修饰键真的改变了Client客户端收到的字节`() = runBlocking {
        if (System.getenv("AIRCONTROL_LIVE_KEY") != "1") {
            println("[skip] 真机修饰键检查默认不跑。见 KDoc")
            return@runBlocking
        }
        val reporter = File(System.getenv("AIRCONTROL_KEY_REPORTER") ?: "/tmp/ac-key-out.txt")
        assertTrue(reporter.isFile, "记录器文件不存在：${reporter.path}")

        val engine = DaemonServer(
            gate = testGate.gate,
            port = 0,
            pin = PinCode(fixed = PIN),
            registry = SessionRegistry(
                File.createTempFile("aircontrol-mod-sessions", ".tsv").apply { deleteOnExit() },
            ),
        ).start(wait = false)
        val got = LinkedHashMap<String, String>()
        try {
            val port = engine.resolvedConnectors().first().port
            ScreenClient(host = "127.0.0.1", port = port, pin = PIN, maxWidth = 320, maxFps = 2).use { client ->
                client.connect()
                client.awaitFrame(timeoutMs = 10_000)
                var cursor = reporter.readBytes().size
                // 三组对照：光 TAB / Shift+TAB / Ctrl+C
                for ((label, name, mods) in listOf(
                    Triple("TAB", "TAB", emptyList()),
                    Triple("Shift+TAB", "TAB", listOf("shift")),
                    Triple("Ctrl+C", "C", listOf("ctrl")),
                )) {
                    client.sendKey(name, mods)
                    got[label] = awaitFreshBytes(reporter, cursor)
                    cursor = reporter.readBytes().size
                    println("[带外] $label → ${got[label]}")
                }
            }
        } finally {
            runCatching { engine.stop(500, 2_000) }
        }

        // ⚠️ 跑之前**先把记录器重启一次**（它会把文件覆盖成 READY）——
        // 否则上一次运行的尾巴会被算进这一轮的窗口里 ✗（实测踩到：上一次的 `ESC[Z`
        // 被当成了"光 TAB 的结果"，看起来像"TAB 变成了 Shift+TAB" ✗）。
        assertTrue(got.getValue("TAB").contains("b'\\t'"), "光 TAB 该是制表符：${got["TAB"]}")
        // ★ 关键：加了 shift 之后**不能再是 Tab**，而要变成 ESC [ Z
        assertTrue(
            got.getValue("Shift+TAB").contains("b'Z'"),
            "Shift+TAB 没变成 ESC[Z —— 说明修饰键没送到（目前只到了：${got["Shift+TAB"]}）",
        )
        assertTrue(!got.getValue("Shift+TAB").contains("b'\\t'"), "Shift+TAB 不该还是制表符：${got["Shift+TAB"]}")
        // Ctrl+C 到达终端的是 0x03（ETX）—— TUI 里最常用的那个中断键 ✓
        assertTrue(
            got.getValue("Ctrl+C").contains("b'\\x03'"),
            "Ctrl+C 该到 0x03（ETX）：${got["Ctrl+C"]}",
        )
    }

    /**
     * 等**新字节**出现，最多 [timeoutMs]；等到了就返回这一段的可读形状 ✓。
     *
     * ## 为什么不能只 `delay(500)` 然后读一次 ✗✓（2026-09-27 改）
     *
     * 原来每个键固定等 500ms 就读 ✓。在 Windows 上实测：**同一批按键**里
     * TAB/回车/空格/退格都读到了 ✓，而 ESC 与四个方向键读成了空 ✗ ——
     * 看起来像"这几个键没送到" ✗，其实多半只是**读得太早** ✗
     *（这条测试自己的注释里早就记过一次同类教训：*"判据是字节流时，测量窗口要 patient"* ✓，
     * 那次是方向键被 500ms 的窗口**切成两半** ✓）。
     *
     * 所以这里改成**轮询**：新字节一到就走 ✓（快的情况不用白等 ✓），
     * 没到就最多等 [timeoutMs] ✓ —— 这样"空"才真的等于"没送到" ✓✓。
     *
     * ⚠️ 轮询**不是放宽**：超时仍然是失败 ✓（空字符串照样过不了断言 ✓）。
     */
    private suspend fun awaitFreshBytes(reporter: File, cursor: Int, timeoutMs: Long = 3_000): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val now = reporter.readBytes()
            if (now.size > cursor) {
                return String(now.copyOfRange(cursor, now.size), Charsets.UTF_8)
                    .trim().replace("\n", " | ")
            }
            if (System.currentTimeMillis() >= deadline) return ""
            delay(30)
        }
    }

    private val testGate = TestGate()

    private companion object {
        const val PIN = "7777"

        /** Client客户端的**控制台/终端**把退格编码成什么 —— 见判据一那里的长注释 ✓。 */
        val isWindows: Boolean =
            System.getProperty("os.name").orEmpty().lowercase().contains("win")

        /** 要逐个验的键。覆盖：普通键（TAB/回车/空格/退格）、控制键（ESC）、修饰区（方向键）。 */
        val KEYS = listOf("TAB", "ENTER", "SPACE", "BACKSPACE", "ESC", "UP", "DOWN", "LEFT", "RIGHT")
    }
}

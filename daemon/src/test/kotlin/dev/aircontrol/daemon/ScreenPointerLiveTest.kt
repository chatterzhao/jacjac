package dev.aircontrol.daemon

import dev.aircontrol.client.screen.ScreenClient
import dev.aircontrol.daemon.terminal.SessionRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * **点 / 拖 / 滚**到底有没有落到那台机器上 —— 判据是**Client客户端自己报出来的字节**。
 *
 * ## 为什么要这么验
 *
 * "滚没滚"在屏幕镜像上**肉眼很容易看错**（尤其是滚了一点点、或者滚到了别的窗口 ✗）。
 * 这里让靶子自己说话：一个开着**鼠标追踪**（SGR 编码）的终端，会把
 *   按下 `\x1b[<0;X;YM` · 拖动 `\x1b[<32;X;YM` · 松开 `\x1b[<0;X;Ym` · 滚轮 `\x1b[<64/65;X;YM`
 * 逐字节写进文件 ✓ —— 于是"点在哪、拖了几段、往哪滚"全都能对 ✓。
 *
 * 记录器：`scripts/pointer-reporter.sh`（跑在终端窗口里、并确认它是**前台应用**）。
 * 默认跳过（没设 `AIRCONTROL_LIVE_KEY=1` 时不动用户当前焦点 ✓）。
 */
class ScreenPointerLiveTest {

    @Test
    fun `滚轮与拖拽都真的到了Client客户端（判据是Client客户端写出来的字节）`() = runBlocking {
        if (System.getenv("AIRCONTROL_LIVE_KEY") != "1") {
            println("[skip] 真机指针检查默认不跑（会往当前焦点注入真实鼠标事件）。见 KDoc")
            return@runBlocking
        }
        val reporter = File(System.getenv("AIRCONTROL_POINTER_REPORTER") ?: "/tmp/ac-pointer-out.txt")
        // ⚠️ **鼠标事件落在哪个窗口，由坐标决定**（键盘是送给当前焦点，两者不一样 ✗）。
        // 所以坐标必须对着记录器那个窗口 —— 默认值是按"终端窗口在屏幕左上偏中"给的，
        // 换机器/换窗口位置就要用环境变量覆盖 ✓。
        fun env(k: String, d: Double) = System.getenv(k)?.toDoubleOrNull() ?: d
        val cx = env("AIRCONTROL_POINTER_X", 0.24)
        val cy = env("AIRCONTROL_POINTER_Y", 0.43)
        assertTrue(reporter.isFile, "记录器文件不存在：${reporter.path}（先跑 scripts/pointer-reporter.sh）")
        // ⚠️⚠️ **坐标不对，症状和"功能坏了"一模一样** ✗✓（2026-09-25 实测栽过一次 ✓）：
        // 默认值是按"终端窗口在屏幕左上偏中"给的 ✓ —— 而那次记录器窗口在别处 ✓，
        // 于是滚轮**打到了 AirControl Server服务端窗口上** ✓，记录器一个字节都没收到 ✗ →
        // 报错长这样：`没收到「向下滚」事件（65）` ✓，看着**完全像产品坏了** ✗。
        // 量法 ✓（用窗口服务器问，别用 System Events —— 后者可能没授权 ✓）：
        //     swift -e 'import CoreGraphics; …' 或见 roadmap #311 里的那段 Swift ✓
        // 拿到记录器窗口的 (x, y, w, h) 之后：
        //     nx = (x + w/2) / 屏幕宽   ny = (y + h/2) / 屏幕高     ← 都是**点**，不是像素 ✓
        println(
            "[pointer] 本次落点 = 归一化 ($cx, $cy)；若报「没收到滚轮事件」，" +
                "先量记录器窗口中心并用 AIRCONTROL_POINTER_X/Y 覆盖 ✓（默认值只对「左上偏中」那个布局有效 ✓）",
        )

        val engine = DaemonServer(
            gate = testGate.gate,
            port = 0,
            pin = PinCode(fixed = PIN),
            registry = SessionRegistry(
                File.createTempFile("aircontrol-pointer-sessions", ".tsv").apply { deleteOnExit() },
            ),
        ).start(wait = false)
        try {
            val port = engine.resolvedConnectors().first().port
            ScreenClient(host = "127.0.0.1", port = port, pin = PIN, maxWidth = 320, maxFps = 2).use { client ->
                client.connect()
                client.awaitFrame(timeoutMs = 10_000)

                // ① 滚轮：在画面中间往下滚（dy 正数 = 向下）
                client.scroll(cx, cy, 0.6)
                delay(700)

                // ② 拖拽：四段（两段 move，验证"中间过程"真的发出去了 ✓）
                client.drag("down", cx - 0.03, cy - 0.05)
                delay(250)
                client.drag("move", cx, cy)
                delay(250)
                client.drag("move", cx + 0.03, cy + 0.05)
                delay(250)
                client.drag("up", cx + 0.06, cy + 0.10)
                delay(600)
            }
        } finally {
            runCatching { engine.stop(500, 2_000) }
        }

        val decoded = decodeTtyBytes(reporter.readText())
        println("[带外] Client客户端收到的序列（可读）：${decoded.replace("\u001b", "ESC")}")

        // 滚轮：SGR 里 64=上滚、65=下滚 —— 我们发的是 dy>0（向下），所以必须看到 **65** ✓
        //（"方向反了"是这类注入最典型的错法，而且肉眼极难发现 —— 滚一点点谁看得出来 ✗）
        assertTrue(decoded.contains("\u001b[<65;"), "没收到「向下滚」事件（65）：$decoded")
        assertTrue(!decoded.contains("\u001b[<64;"), "收到了「向上滚」（64）—— 方向反了 ✗：$decoded")

        // 拖拽四段：按下(0) → 移动(32) ×2 → 松开(0，小写 m) ✓
        assertTrue(decoded.contains("\u001b[<0;"), "没收到按下：$decoded")
        assertTrue(
            Regex("\\u001b\\[<32;").findAll(decoded).count() >= 2,
            "**两次 move 都要到**（很多控件靠「移动事件」判断用户在拖 ✗）：$decoded",
        )
        assertTrue(decoded.contains("m"), "没收到松开（SGR 以小写 m 结尾）：$decoded")
    }

    private val testGate = TestGate()

    private companion object {
        const val PIN = "7777"
    }
}

/**
 * 把记录器写的"一字节一行"（`b'\x1b'` 这种 repr）**拼回成可读字符串**。
 *
 * 有了它，断言就能写成 `decoded.contains("\u001b[<65;")`（= 滚轮向下 ✓）这种
 * **一眼能看懂、且指向协议本身**的形式，而不是去数一堆 `b'6'` `b'5'` ✗。
 */
internal fun decodeTtyBytes(raw: String): String {
    val sb = StringBuilder()
    for (line in raw.lines()) {
        val t = line.trim()
        if (!t.startsWith("b'") || !t.endsWith("'")) continue
        val body = t.substring(2, t.length - 1)
        sb.append(
            when (body) {
                "\\x1b" -> "\u001b"
                "\\t" -> "\t"
                "\\r" -> "\r"
                "\\n" -> "\n"
                "\\x7f" -> "\u007f"
                else -> body
            },
        )
    }
    return sb.toString()
}

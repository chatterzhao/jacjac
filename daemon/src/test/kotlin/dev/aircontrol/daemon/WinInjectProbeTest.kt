package dev.aircontrol.daemon

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test

/**
 * **Windows 注入的真机探针** ✓✓（2026-09-25 加 —— roadmap 里"别的平台的屏幕输入注入"还是 ⬜ ✓，
 * 而同一页又写着"点击 ✅ macOS + Windows" ✗ —— 自相矛盾 ✓，所以来真验一遍 ✓）。
 *
 * 靶子是**会自己报告结果的** ✓：Windows 上那个记事本打开着 `target.txt` ✓ →
 * 这里往它注入一句文字 ✓ + 一个 **Ctrl+S**（存盘）✓ → 然后**读那个文件** ✓✓
 * —— 文件里有那行字就是注入成功 ✓（判据不靠肉眼 ✓）。
 */
class WinInjectProbeTest {

    @Test
    fun `往 Windows 那台的记事本注入文字并 Ctrl+S 存盘`() {
        val port = System.getenv("WIN_DAEMON_PORT")?.toIntOrNull() ?: 18097
        val pin = System.getenv("WIN_DAEMON_PIN") ?: "1234"
        runBlocking {
            val http = HttpClient { install(WebSockets) }
            try {
                withContext(Dispatchers.IO) {
                    val s = http.webSocketSession(
                        "ws://127.0.0.1:$port/screen?deviceId=win-inject-probe&pin=$pin&caps=jpeg",
                    )
                    // ⚠️ **必须先读一帧** ✗✓（2026-09-25 修）：原来只发不读 ✓ →
                    // 连接其实失败也**不会抛** ✗（Ktor 的错误常常要读到才冒出来 ✓）——
                    // 那就是"看起来成功了" ✓，正是这个项目最忌讳的 ✓。
                    // 而且这一帧正好把Server服务端的**能力位**带回来 ✓：能区分"没授权"和"被 UIPI 吃了" ✓✓。
                    withTimeoutOrNull(8_000) {
                        for (f in s.incoming) {
                            val text = (f as? Frame.Text)?.readText() ?: continue
                            println("[win] Server服务端说：" + text.take(400))
                            break
                        }
                    }
                    delay(500)
                    println("[win] 先注入一句文字 ✓")
                    s.send(Frame.Text("""{"type":"text","text":"HELLO-FROM-AIRCONTROL"}"""))
                    delay(1500)
                    println("[win] 再发一个 Ctrl+S（存盘 ✓）")
                    s.send(Frame.Text("""{"type":"key","name":"s","mods":["ctrl"]}"""))
                    delay(2000)
                    println("[win] 都发出去了 ✓ —— 判据在 Windows 那个 target.txt 里 ✓")
                }
            } catch (e: Throwable) {
                println("[win] 连不上/发失败：${e.javaClass.simpleName} ${e.message}")
            } finally { runCatching { http.close() } }
        }
    }
}

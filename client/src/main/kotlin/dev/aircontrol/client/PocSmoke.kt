package dev.aircontrol.client

import dev.aircontrol.app.protocol.Output
import dev.aircontrol.client.session.AirSession
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Base64
import kotlin.system.exitProcess

/**
 * Phase 0 冒烟Client客户端：对真 daemon 跑完整链路，验收「一条命令回显 + 一张截图」。
 * Kuikly Client客户端落地前，用它做双端/跨机（Linux/Docker）连通性验证。
 *
 * 用法：
 *   ./gradlew :client:run --args="--host 127.0.0.1 --port 8080 --pin 1234 --prompt 'ls -la'"
 * 截图默认写 ./aircontrol-poc.png，可用 --screenshot 指定。
 */
/** 命令回显后等待画面稳定的时间，用于收齐 shell 输出行。 */
private const val SETTLE_MS = 1_500L

fun main(args: Array<String>) = runBlocking {
    val host = args.option("--host") ?: "127.0.0.1"
    val port = args.option("--port")?.toIntOrNull() ?: 8080
    val pin = args.option("--pin") ?: error("missing --pin")
    val prompt = args.option("--prompt")
    val shotPath = args.option("--screenshot") ?: "aircontrol-poc.png"
    val waitMs = args.option("--wait")?.toLongOrNull() ?: 5_000L

    val session = AirSession(host, port, pin)
    try {
        session.connect()
        println("[poc] connected: ${session.state.value}")

        if (prompt != null) {
            // 先订阅再发指令：SharedFlow 无 replay，晚订阅会丢帧
            val frames = mutableListOf<Output>()
            val collector = launch { session.messages.collect { if (it is Output) frames += it } }
            session.sendPrompt(prompt)
            // 先等命令本身回显，再等画面稳定，把 shell 输出一并收进来
            withTimeoutOrNull(waitMs) {
                while (frames.none { it.data.contains(prompt) }) delay(50)
            }
            delay(SETTLE_MS)
            collector.cancelAndJoin()

            val pane = frames.lastOrNull()
            if (pane == null) {
                println("[poc] FAIL no terminal frame within ${waitMs}ms")
                exitProcess(1)
            }
            println("[poc] terminal after prompt:")
            println(pane.data.trimEnd())
        }

        val b64 = session.requestScreenshot()
        if (b64 == null) {
            // 无桌面环境（Linux 容器/云主机）按架构约定降级为 E_SCREENSHOT，不是失败
            println("[poc] WARN screenshot unavailable (E_SCREENSHOT / timeout) — 无桌面环境属预期降级")
        } else {
            val bytes = Base64.getDecoder().decode(b64)
            File(shotPath).writeBytes(bytes)
            println("[poc] OK screenshot: $shotPath (${bytes.size} bytes)")
        }
    } catch (e: Exception) {
        println("[poc] FAIL ${e.message}")
        exitProcess(1)
    } finally {
        session.close()
    }
}

private fun Array<String>.option(name: String): String? {
    val idx = indexOf(name)
    return if (idx >= 0 && idx + 1 < size) this[idx + 1] else null
}

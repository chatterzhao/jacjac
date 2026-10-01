package dev.aircontrol.client

import dev.aircontrol.client.session.AirSession
import dev.aircontrol.client.session.SessionState
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * **长驻连接探针** —— 两个模式，各盯一条真机上出过问题的通道。
 *
 * ## 为什么要它（`PocSmoke` 不够）
 *
 * `PocSmoke` 是**一次性**的：连上、取一张截图、退出。而用户报的两条
 *（「屏幕视图总是连不上、点了能看一会儿又断」、「整体连接不稳定、经常停在断开自动重连中」）
 * **都是"时间维度"的** —— 一次性工具**根本观察不到**。
 * 排查"多久断一次 / 帧多久没来"必须有个**一直挂着**的东西，而且要**把间隔量出来**。
 *
 * ## 用法
 *
 * ```
 * # ① 主通道：连 /ws，挂着，报每次断线与"上一次活了多久"
 * ./gradlew :client:run --args="--host 127.0.0.1 --port 8080 --pin 1234 --hold 180"
 *
 * # ② 屏幕通道：连 /screen，**数帧** —— 用来验"画面静止时还会不会断开"
 * ./gradlew :client:run --args="--mode screen --host 127.0.0.1 --port 8080 --pin 1234 --hold 30"
 * ```
 *
 * ## 屏幕模式怎么判读（它修的就是这条）
 *
 * `ScreenStreamer.next()` 在**画面没变化**时返回 `null` ⇒ Server服务端**一个字节都不发**。
 * 而Client客户端的看门狗是"**新帧迟到超过 6 秒**就自动重连"（`AirScreenRenderView.STALL_MS`）
 * ⇒ **屏幕一静止就误判成掉线** ⇒ 用户看到「过一会又断开」。
 * ⇒ 修法：Server服务端静止时也每 `KEEPALIVE_MS`（3 秒）发一个**空帧**报活。
 * ⇒ **判据就在这个模式的输出里**：把屏幕放着别动 ✓，
 *   `帧/秒` 那一栏**不该掉到 0** ✓（3 秒内**必有一帧** ✓）。修之前它是 **0.0** ✗。
 */
fun main(args: Array<String>) = runBlocking {
    val host = args.option("--host") ?: "127.0.0.1"
    val port = args.option("--port")?.toIntOrNull() ?: 8080
    val pin = args.option("--pin") ?: error("missing --pin")
    val holdSec = args.option("--hold")?.toLongOrNull() ?: 120L

    if (args.option("--mode") == "screen") {
        screenProbe(host, port, pin, holdSec)
        return@runBlocking
    }
    sessionProbe(host, port, pin, holdSec)
}

/**
 * 模式①：`/ws` 主通道 —— 挂着，报每次断线与"上一次 Ready 活了多久"。
 *
 * 「上一次 Ready 活了 N 秒」那一栏是关键：
 *   25 秒上下 ⇒ 撞上Client客户端心跳看门狗的判据；10 秒上下 ⇒ 撞上心跳发送周期；
 *   毫无规律 ⇒ 多半是网络/Server服务端那边的事。
 */
private suspend fun sessionProbe(host: String, port: Int, pin: String, holdSec: Long) = runBlocking {
    val t0 = System.currentTimeMillis()
    fun stamp(): String = "+%7.1fs".format((System.currentTimeMillis() - t0) / 1000.0)

    val session = AirSession(host, port, pin)
    var drops = 0
    var lastReadyAt = 0L

    val watcher = launch {
        session.state.collect { st ->
            val now = System.currentTimeMillis()
            when (st) {
                is SessionState.Ready -> {
                    lastReadyAt = now
                    println("${stamp()}  Ready")
                }
                is SessionState.Reconnecting -> {
                    drops++
                    val lived = if (lastReadyAt > 0) {
                        "（上一次 Ready 活了 ${(now - lastReadyAt) / 1000} 秒）"
                    } else {
                        "（还没 Ready 过）"
                    }
                    println("${stamp()}  重连中 attempt=${st.attempt}：${st.reason} $lived")
                }
                is SessionState.Closed -> println("${stamp()}  已关闭：${st.reason}")
                else -> println("${stamp()}  $st")
            }
        }
    }
    try {
        session.connect()
    } catch (e: Exception) {
        println("${stamp()}  连不上：${e.message}")
        watcher.cancel(); session.close(); return@runBlocking
    }
    println("${stamp()}  开始观察 ${holdSec} 秒（每 10 秒报一次存活）…")
    val until = System.currentTimeMillis() + holdSec * 1000
    while (System.currentTimeMillis() < until) {
        delay(10_000)
        println("${stamp()}  … 存活中（累计断开 $drops 次）")
    }
    watcher.cancel(); session.close()
    println("${stamp()}  ── 结束：观察 ${holdSec} 秒，共断开 $drops 次 ──")
}

/**
 * 模式②：`/screen` 画面通道 —— **数帧**。
 *
 * ⚠️ 它走的是**一次性码**（`pin=`）✓：`/screen` **不认永久码** ✗（永久码在 `/ws` 上要过
 * Server服务端点头，这两个数据通道直接认它就等于绕过那个点头 ✓ —— 那是对的设计 ✓）。
 * 第一次连必然要被拒一次 ✓，**要在Server服务端那边点同意（或 `echo y > <home>/approve`）** ✓。
 */
private suspend fun screenProbe(host: String, port: Int, pin: String, holdSec: Long) = runBlocking {
    val t0 = System.currentTimeMillis()
    fun stamp(): String = "+%7.1fs".format((System.currentTimeMillis() - t0) / 1000.0)

    val http = HttpClient(CIO) { install(WebSockets) { maxFrameSize = Long.MAX_VALUE } }
    val path = "/screen?pin=$pin&caps=jpeg&maxWidth=800&maxFps=5&q=0.5" +
        "&deviceId=session-probe&token="
    println("${stamp()}  连 /screen（凭证：一次性码）…")
    val ws = try {
        http.webSocketSession(host = host, port = port, path = path)
    } catch (e: Exception) {
        println("${stamp()}  连不上：${e.message}")
        http.close(); return@runBlocking
    }
    println("${stamp()}  连上了 ✓（若立刻断开 ⇒ 还没批准 / 码不对）")

    var frames = 0
    var bytes = 0L
    var lastAt = System.currentTimeMillis()
    var maxGapMs = 0L
    val deadline = System.currentTimeMillis() + holdSec * 1000

    val reader = launch {
        try {
            for (f in ws.incoming) {
                if (f !is Frame.Binary) continue
                val n = f.readBytes().size
                val now = System.currentTimeMillis()
                val gap = now - lastAt
                if (gap > maxGapMs) maxGapMs = gap
                lastAt = now
                frames++
                bytes += n
                println("${stamp()}  第 $frames 帧：$n 字节（距上一帧 ${gap}ms）")
            }
            println("${stamp()}  通道结束（Server服务端关了）")
        } catch (e: Exception) {
            println("${stamp()}  读取中断：${e::class.simpleName}: ${e.message}")
        }
    }

    // 期间**别动鼠标键盘** —— 画面越静止，越能看出"报活帧"在不在 ✓
    while (System.currentTimeMillis() < deadline) {
        delay(5_000)
        val secs = (System.currentTimeMillis() - t0) / 1000.0
        println("${stamp()}  … 共 $frames 帧，${"%.1f".format(frames / secs)} 帧/秒，最长间隔 ${maxGapMs}ms")
    }
    reader.cancel()
    runCatching { ws.close() }
    http.close()
    val secs = (System.currentTimeMillis() - t0) / 1000.0
    println(
        "${stamp()}  ── 结束：${holdSec} 秒内 $frames 帧 / ${bytes} 字节 " +
            "= ${"%.1f".format(frames / secs)} 帧/秒，最长帧间隔 ${maxGapMs}ms ──",
    )
    println("   判据：画面静止时【最长帧间隔】应当 < 7000ms（Client客户端看门狗是 6000ms）")
}

private fun Array<String>.option(name: String): String? {
    val idx = indexOf(name)
    return if (idx >= 0 && idx + 1 < size) this[idx + 1] else null
}

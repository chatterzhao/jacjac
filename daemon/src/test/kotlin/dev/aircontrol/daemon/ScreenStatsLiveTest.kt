package dev.aircontrol.daemon

import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.Pong
import dev.aircontrol.client.session.AirSession
import dev.aircontrol.client.screen.ScreenClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **心跳里真的带着屏幕流状态** —— 手机那行「画面 3fps · 省流量画质（网慢，Server服务端自动降的）」
 * 靠的就是这几个字段 ✓。
 *
 * ## 为什么值得验（而不是只信"我加了个字段"）
 *
 * 这条链有三段 ✓：发送循环 → `ScreenStats` → 心跳（Pong）✓。
 * 中间任何一段没接上，界面上就是**一直空着** ✗ —— 而"空着"跟"没在看屏幕"
 * 长得一模一样 ✗，光看界面分不出来 ✓。
 *
 * 默认跳过；跑法（要一台**固定连接码**的Server服务端，见 KDoc 下方）：
 * ```
 * daemon/build/install/daemon/bin/daemon --ws-port 8099 --pin 4242 --home /tmp/ac-stats &
 * AIRCONTROL_LIVE_STATS=1 AIRCONTROL_DAEMON_PORT=8099 AIRCONTROL_STATS_PIN=4242 \
 *   ./gradlew :daemon:test --tests '*ScreenStatsLiveTest'
 * ```
 */
class ScreenStatsLiveTest {

    @Test
    fun `开着屏幕流时心跳带着帧率与画质`() = runBlocking {
        if (System.getenv("AIRCONTROL_LIVE_STATS") != "1") {
            println("[skip] 屏幕状态心跳检查默认不跑。见 KDoc")
            return@runBlocking
        }
        val port = System.getenv("AIRCONTROL_DAEMON_PORT")?.toIntOrNull() ?: 8099
        val pin = System.getenv("AIRCONTROL_STATS_PIN").orEmpty()

        // ① 先连上屏幕通道（不然Server服务端根本没在推流 ✓，心跳里的数就该是 0 ✓）
        ScreenClient(host = "127.0.0.1", port = port, pin = pin, maxWidth = 640, maxFps = 5).use { screen ->
            screen.connect()
            assertTrue(screen.awaitFrame(timeoutMs = 15_000) != null, "该收到第一帧")
            delay(1_500)   // 让它跑几帧，统计才有值

            // ② 用会话通道 ping，读 Pong ✓
            // 会话通道可能要**已配对的设备**（新设备要走 y/n 审批 ✓，而无终端时
            // 得靠 approve 文件 ✗ —— 这里直接带上已配对凭据，少一层不确定性 ✓）
            val session = AirSession(
                "127.0.0.1", port, pin = pin,
                deviceId = System.getenv("AIRCONTROL_DEVICE_ID").orEmpty(),
                deviceToken = System.getenv("AIRCONTROL_DEVICE_TOKEN").orEmpty(),
            )
            val seen = java.util.concurrent.CopyOnWriteArrayList<AirMessage>()
            try {
                val collector = launch { session.messages.collect { seen.add(it) } }
                try {
                    session.connect()
                    val ready = System.currentTimeMillis() + 15_000
                    while (session.state.value !is dev.aircontrol.client.session.SessionState.Ready &&
                        System.currentTimeMillis() < ready
                    ) {
                        delay(100)
                    }
                    session.ping()
                    val deadline = System.currentTimeMillis() + 10_000
                    var pong: Pong? = null
                    while (pong == null && System.currentTimeMillis() < deadline) {
                        pong = seen.filterIsInstance<Pong>().lastOrNull()
                        if (pong == null) delay(100)
                    }
                    assertTrue(pong != null, "该收到 Pong")
                    println("[带外] 心跳里的屏幕状态：fps=${pong.screenFps} 画质=${pong.screenQuality} 发包=${pong.screenSendMs}ms")
                    assertTrue(pong.screenFps > 0, "开着屏幕流时 fps 该 > 0（实际 ${pong.screenFps}）—— 0 说明中间某段没接上 ✗")
                    assertEquals("normal", pong.screenQuality, "没带 q 参数时该报 normal")
                    assertTrue(pong.screenSendMs >= 0, "发包耗时该有值")
                } finally {
                    collector.cancel()
                }
            } finally {
                runCatching { session.close() }
            }
        }
    }
}

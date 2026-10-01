package dev.aircontrol.daemon

import dev.aircontrol.app.protocol.Paired
import dev.aircontrol.client.session.AirSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test

/**
 * **配一次对，把明文令牌拿回来** ✓✓（2026-09-25 加）。
 *
 * ## 为什么需要它
 *
 * 文件类的真机探针（`FileSearchLiveTest` / `FileWriteLiveTest` ✓）要一个
 * **已配对设备的凭据** ✓ —— 而我一直从 `devices.tsv` 里抄第 2 列 ✗，
 * 那其实是 **`hash(token)`** ✗✓（`DeviceTokens.pair()` 只在**配对那一刻**返回明文 ✓，
 * 之后只存哈希 ✓，见它的类注释 ✓）→ 于是 `verify` 必然失败 ✓，
 * 报出来还是"连接码不对或已失效" ✓（把人往"PIN 过期"上带 ✗）。
 *
 * → 正解：**自己配一次** ✓ —— 走 PIN + 审批门 ✓，Server服务端会把明文放进 `Paired` 消息 ✓
 *（`Main.kt` 里 `val token = devices.pair(...)` → `sendJson(Paired(...))` ✓）。
 *
 * ## 怎么跑
 *
 * ```
 * AIRCONTROL_LIVE_PAIR=1 AIRCONTROL_PAIR_PIN=<连接卡上的码> \
 *   AIRCONTROL_DAEMON_PORT=8080 ./gradlew :daemon:test --tests '*PairProbeTest*'
 * ```
 * ⚠️ 审批门 ✓：服务没有终端时，先 `printf y > ~/.aircontrol/approve` ✓
 *（新设备首次连接要在这台机器的终端按 y ✓）。
 */
class PairProbeTest {

    @Test
    fun `配对一次并打印明文令牌`() = runBlocking {
        val pin = System.getenv("AIRCONTROL_PAIR_PIN").orEmpty()
        if (System.getenv("AIRCONTROL_LIVE_PAIR") != "1" || pin.isBlank()) {
            println("[skip] 配对探针默认不跑（要一个在跑的Server服务端 + 当前连接码）。见 KDoc")
            return@runBlocking
        }
        val port = System.getenv("AIRCONTROL_DAEMON_PORT")?.toIntOrNull() ?: 8080
        val id = "pair-probe-" + System.currentTimeMillis().toString().takeLast(8)
        var got: Paired? = null
        val session = AirSession("127.0.0.1", port, pin = pin, deviceId = id, clientName = "pair-probe")
        val watcher = launch {
            session.messages.collect { msg -> if (msg is Paired && got == null) got = msg }
        }
        try {
            runCatching { session.connect() }
            withTimeoutOrNull(25_000) { while (got == null) delay(150) }
            val p = got
            if (p == null) {
                println("[pair] ❌ 25 秒内没等到 Paired —— 多半是审批门没过 ✓（无终端就 printf y > ~/.aircontrol/approve ✓）")
            } else {
                println("[pair] ✅ 配对成功")
                println("[pair] DEVICE_ID=${p.deviceId}")
                println("[pair] DEVICE_TOKEN=${p.token}")
            }
        } finally {
            watcher.cancel()
            runCatching { session.close() }
        }
    }
}

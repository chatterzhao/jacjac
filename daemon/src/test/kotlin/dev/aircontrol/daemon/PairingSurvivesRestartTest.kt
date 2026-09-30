package dev.aircontrol.daemon

import dev.aircontrol.client.session.AirSession
import dev.aircontrol.client.session.SessionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **配对在升级/重启之后还在吗** —— 这条问的是用户最怕的那件事：
 * "我升级一下、或者对面重启一下，是不是就得重新配对？"
 *
 * ## 为什么值得单独一条
 *
 * 手机 App 里存着**两样东西**：连接码（一次性、会过期）和 **设备令牌**（长期、授权用）。
 * 它们坏起来的样子完全不同：
 * · 连接码过期 → 只是"不能再拿它新建配对"，**对已配好的设备毫无影响**；
 * · 令牌失效 → 才真的要重新配对。
 *
 * 实测（2026-09-23，真机升级 0.1.57 → 0.1.58）：升级后 App 的界面上写着
 * **"连接码已失效，请修改后连接"** ✗ —— 而**令牌好好地还在**（升级不动 App 数据）✓。
 * 也就是说：**Server服务端这条链路没问题，是界面上把"连接码过期"说成了"连不上"** ✗。
 * 这条测试钉住前半句（Server服务端事实）：**拿设备令牌直接连，必须能 Ready** ✓。
 *
 * 真机取证（默认跳过；要一个在跑的 daemon + 那台手机存的凭据）：
 * ```
 * AIRCONTROL_LIVE_PAIR=1 AIRCONTROL_DEVICE_ID=… AIRCONTROL_DEVICE_TOKEN=… \
 *   AIRCONTROL_DAEMON_PORT=8080 ./gradlew :daemon:test --tests '*PairingSurvivesRestartTest'
 * ```
 */
class PairingSurvivesRestartTest {

    @Test
    fun `已配对的设备只用令牌就能连上（不需要连接码）`() = runBlocking {
        val enabled = System.getenv("AIRCONTROL_LIVE_PAIR") == "1"
        val id = System.getenv("AIRCONTROL_DEVICE_ID").orEmpty()
        val token = System.getenv("AIRCONTROL_DEVICE_TOKEN").orEmpty()
        val port = System.getenv("AIRCONTROL_DAEMON_PORT")?.toIntOrNull() ?: 8080
        if (!enabled || id.isBlank() || token.isBlank()) {
            println("[skip] 真机配对检查默认不跑（要一个在跑的 daemon + 手机存的 token）。见本类 KDoc")
            return@runBlocking
        }

        // ⚠️ 连接码传空串：**要验的就是"没有连接码也能连"** ——
        // 传一个真码就把这条测试的意义抹掉了（那样走的是配对流程，不是令牌流程）。
        val session = AirSession("127.0.0.1", port, pin = "", deviceId = id, deviceToken = token)
        try {
            session.connect()
            // 状态机可能有几拍（连接 → 握手 → Ready）
            val deadline = System.currentTimeMillis() + 15_000
            while (session.state.value !is SessionState.Ready && System.currentTimeMillis() < deadline) {
                delay(100)
            }
            val st = session.state.value
            assertTrue(
                st is SessionState.Ready,
                "存着令牌的已配对设备必须能直接连上（实际状态：$st）—— " +
                    "如果这里挂了，说明**Server服务端**的配对真的丢了，那才是需要重新配对",
            )
        } finally {
            runCatching { session.close() }
        }
    }
}

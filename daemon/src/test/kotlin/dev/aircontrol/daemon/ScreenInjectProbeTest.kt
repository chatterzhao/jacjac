package dev.aircontrol.daemon

import dev.aircontrol.client.session.AirSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.test.Test

/**
 * **真机注入探针** ✓✓：往一台**正在跑的**执行端点一下，然后由**那台机器自己**作证。
 *
 * ## 为什么要它
 *
 * Windows 的注入（[dev.aircontrol.daemon.input.WindowsHostInput]）能在 Mac 上确定性测的
 * 只有"结构尺寸 / 键名映射 / 能力位怎么说" ✓（见 `WindowsHostInputTest` ✓）；
 * "**这一下到底有没有点到那台机器的桌面上**" ✗ 只能在真机上验 ✓。
 *
 * ## 怎么用（本机没有服务时**自己跳过** ✓，所以 CI 上安全 ✓）
 *
 * ```
 * # 1) 把对面的端口隧道过来
 * ssh -L 18099:127.0.0.1:18099 -N -f winos-c
 * # 2) 在对面预批准新设备（无终端也能批 ✓）：echo y > <daemon home>\approve
 * # 3) 跑探针
 * ./gradlew :daemon:test --tests '*ScreenInjectProbeTest*' --info -p .
 * ```
 *
 * 判据**不在这个进程里** ✓ —— 它只负责"把这一下发出去" ✓；真正的证据是**对面执行端的日志**
 *（`/screen 点击 归一化=(…) → 屏幕点=(…)（本机 WxH）` ✓）和**对面光标真的挪了** ✓（`GetCursorPos` ✓）。
 */
class ScreenInjectProbeTest {

    private fun somethingListening(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 800) }
    }.isSuccess

    @Test
    fun `往 127_0_0_1_18099 点一下（没服务就跳过）`() {
        val port = 18099
        if (!somethingListening(port)) {
            println("[probe] 127.0.0.1:$port 上没有东西在听 —— 跳过 ✓（CI 上就是这样 ✓）")
            return
        }
        println("[probe] 往 127.0.0.1:$port 发一个点击（归一化 0.25, 0.25 ✓）")
        // ⚠️ 上一版这条探针**只打印不判断** ✗ —— 那本身就是个坏味道 ✓（"跑完了"不等于"发出去了" ✓）。
        // 现在：连接失败、发送失败都要**明明白白地红** ✓，而不是留一句"发出去了"就完事 ✓。
        val sent = runBlocking {
            val session = AirSession("127.0.0.1", port, "1234", deviceId = "probe-device")
            withContext(Dispatchers.Default) {
                try {
                    session.connect()
                    delay(500)
                    session.screenTap(0.25, 0.25, "left")
                    println("[probe] 发出去了 ✓ —— 现在去看**对面**的两份证据：")
                    println("[probe]   ① 执行端日志里的「/screen 点击 归一化=(0.25, 0.25) → 屏幕点=(…, …)」")
                    println("[probe]   ② 对面光标位置是不是那个「屏幕点」（要在**交互式会话**里读 ✓）")
                    delay(1500)
                    true
                } catch (e: Exception) {
                    println("[probe] ❌ 连不上或发不出去：${e::class.simpleName}: ${e.message}")
                    false
                } finally {
                    runCatching { session.close() }
                }
            }
        }
        kotlin.test.assertTrue(sent, "探针要的是「把这一下发出去」✓ —— 连不上/发失败就必须红 ✗，不能只打印一句成功 ✓")
    }
}

package dev.aircontrol.daemon

/**
 * 测试用的自动批准门。
 *
 * 为什么需要它：安全修复之后，**带 deviceId 的首次配对一定会触发人工审批门**
 * —— 以前发一个空 deviceId 就能绕过它，那正是被修掉的 high 级问题
 * （`/ws` 的审批门曾经整块包在 deviceId 非空的判断里）。
 *
 * E2E 测试里没有人坐在Server服务端终端前按 `y`，所以这里用一个受控的 [PairingGate]，
 * 由后台线程持续代答"允许"。测试因此仍能覆盖**认证之后**的真实行为，
 * 而审批门本身由 `PairingGateTest` 单独验证。
 *
 * 用法：
 * ```
 * private val testGate = TestGate()
 * ...
 * DaemonServer(..., gate = testGate.gate)
 * ...
 * @AfterTest fun tearDown() { testGate.stop() }
 * ```
 */
class TestGate {

    val gate = PairingGate()

    private val thread = Thread({
        while (!Thread.currentThread().isInterrupted) {
            // 没有待批项时 decide() 返回 false，是无害的空转；
            // 有的话就立刻批准。50ms 远小于审批门的超时。
            runCatching { gate.decide(true) }
            try {
                Thread.sleep(50)
            } catch (_: InterruptedException) {
                return@Thread
            }
        }
    }, "aircontrol-test-gate").apply { isDaemon = true; start() }

    fun stop() {
        thread.interrupt()
    }
}

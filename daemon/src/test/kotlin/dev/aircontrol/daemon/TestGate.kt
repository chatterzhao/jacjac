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

    /**
     * 自动代答开关 ✓✓（2026-09-30 加 ✓，**Windows 上逮到的** ✓）。
     *
     * ## 为什么需要它（这是**测试自己**的竞态，不是产品的问题 ✗）
     *
     * 这个替身**每 50ms** 就 `decide(true)` 一次 ✓ —— 于是"待批"这个状态只存在**不到 50ms** ✓。
     * 而 `ApprovalRoundTripTest` 里有一条用例**要亲眼看到**"执行端正在问"这个瞬间
     * （它轮询 `gate.awaiting`，每 20ms 看一眼 ✓）⇒ 两个循环**抢** ✓：
     * 快机器上偶尔抢得到 ✓，**2 核的 Windows 上每次必输** ✗✓（实测：`Timed out waiting for 20000 ms`，
     * 而且是稳定复现 ✗）。那条用例的**判据本身是对的** ✓（"连接时必须问一次" ✓）——
     * 错的是"替身在旁边偷偷替人答了" ✗。
     *
     * ⇒ 要观察那一刻的用例先叫 [hold] ✓，看清楚了再自己 `gate.decide(...)` ✓。
     */
    @Volatile
    private var auto = true

    /** 让自动代答**停手** ✓ —— 由用例自己决定什么时候批（见上面那段 ✓）。 */
    fun hold() { auto = false }

    private val thread = Thread({
        while (!Thread.currentThread().isInterrupted) {
            // 没有待批项时 decide() 返回 false，是无害的空转；
            // 有的话就立刻批准。50ms 远小于审批门的超时。
            // ⚠️ 但**别抢那些要观察待批状态的用例** ✗ —— 见 [hold] ✓。
            if (auto) runCatching { gate.decide(true) }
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

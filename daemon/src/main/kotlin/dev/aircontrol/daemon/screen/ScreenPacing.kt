package dev.aircontrol.daemon.screen

/**
 * 屏幕流的**自适应节奏**：链路慢下来就自己降帧率，缓过来再升回去。
 *
 * ## 为什么需要它（设计文档 §8.1 把这块标成"最值钱的一块"）
 *
 * 固定帧率在两种链路上都不合适 ✗：
 * · 链路**慢**（手机 4G、弱 wifi）时，每帧都发不完 → 越堆越多 →
 *   手机看到的画面越来越"旧"，而用户只会觉得"卡死了"，不知道为什么 ✗；
 * · 链路**快**时又白白压着帧率，本来可以更跟手 ✗。
 *
 * ## 唯一的输入：**发一帧花了多久**
 *
 * Server服务端**不需要Client客户端上报**任何东西 ✓ —— "把这一帧写进 socket 花了多少毫秒"
 * 本身就是链路与对面消费速度的合成信号 ✓：
 * 链路慢 / 对面处理不过来 → 写操作阻塞 → 这个数变大 ✓。
 *
 * ## 规矩（每条都对应一种"自适应反而更糟"的错法）
 *
 * | 规矩 | 不这么做会怎样 |
 * |---|---|
 * | **只降不升过上限** | 自适应把帧率升过Client客户端要的上限 ✗（省电模式被"自适应"顶回 5fps） |
 * | **连续多次才动一次（滞回）** | 一次抖动就降档、下一次就升回来 —— **来回抖**比固定还糟 ✗ |
 * | **升要慢、降要快** | 降慢了：卡住的那几秒用户全看在眼里 ✗；升快了：刚缓过来就又压垮 ✗ |
 * | **下限兜底** | 降到 0 就等于"画面不动了"，而用户还以为在连着 ✗ |
 *
 * 纯状态机，**没有时钟、没有 IO** —— 所以能单测 ✓（见 `ScreenPacingTest`）。
 */
class ScreenPacing(
    /** Client客户端要的帧率上限。自适应**只在这个上限之下**调整 ✓。 */
    private val capFps: Int,
    /** 降到最低也不低于这个（1 = 每秒至少给一帧，画面不会"死住" ✓）。 */
    private val minFps: Int = 1,
) {
    /** 当前生效的帧率。 */
    var fps: Int = capFps.coerceAtLeast(minFps)
        private set

    /** 发送耗时的滑动估计（指数平均）。 */
    private var emaMs: Double = 0.0

    /** 连续判"慢"的次数；够 [SLOW_STREAK] 才真降一档 ✓（滞回）。 */
    private var slowStreak = 0

    /** 连续判"快"的次数；够 [FAST_STREAK] 才升一档 ✓（升得比降慢）。 */
    private var fastStreak = 0

    /** 一帧的预算：按当前帧率算。 */
    private val budgetMs: Double get() = 1000.0 / fps

    /**
     * 记一次发送耗时，必要时调档。返回**是否发生了调整**（调用方据此打日志 ✓）。
     *
     * @param sendMs 这一帧的发送耗时（毫秒）
     */
    fun recordSend(sendMs: Long): Boolean {
        emaMs = if (emaMs == 0.0) sendMs.toDouble() else emaMs * (1 - ALPHA) + sendMs * ALPHA
        // "慢"：这一帧的发送就吃掉了预算的一大半 —— 再这么下去必然堆积 ✗
        val slow = emaMs > budgetMs * SLOW_RATIO
        // "快"：发送耗时不到预算的两成 —— 说明还有余量 ✓
        val fast = emaMs < budgetMs * FAST_RATIO

        slowStreak = if (slow) slowStreak + 1 else 0
        fastStreak = if (fast) fastStreak + 1 else 0

        if (slowStreak >= SLOW_STREAK && fps > minFps) {
            fps = (fps - 1).coerceAtLeast(minFps)
            slowStreak = 0
            fastStreak = 0
            return true
        }
        if (fastStreak >= FAST_STREAK && fps < capFps) {
            fps = (fps + 1).coerceAtMost(capFps)
            fastStreak = 0
            slowStreak = 0
            return true
        }
        return false
    }

    /** 发包耗时的滑动估计（只读，给日志用 ✓）。 */
    val emaMsForLog: Double get() = emaMs

    /** 给日志用的一句话（"现在几 fps、为什么"）。 */
    fun describe(): String = "自适应 ${fps}fps（上限 ${capFps}fps，发包耗时约 ${"%.1f".format(emaMs)}ms）"

    companion object {
        /** 指数平均的权重：越小越平滑（一次抖动不该改变判断 ✓）。 */
        const val ALPHA = 0.25

        /** 发送耗时超过预算的这个比例 → 判"慢"。 */
        const val SLOW_RATIO = 0.6

        /** 低于预算的这个比例 → 判"快"。 */
        const val FAST_RATIO = 0.2

        /** 连续几次"慢"才降一档（降得快 ✓）。 */
        const val SLOW_STREAK = 2

        /** 连续几次"快"才升一档（升得慢 ✓ —— 免得刚缓过来又被压垮）。 */
        const val FAST_STREAK = 6
    }
}

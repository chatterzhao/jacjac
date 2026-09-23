package dev.aircontrol.daemon.screen

/**
 * **测试钩子**：让发送"故意慢下来"，用来验证自适应帧率真的会降档与回升。
 *
 * ## 为什么需要一个钩子（而不是继续拿真网去试）
 *
 * 自适应帧率唯一的输入是"发送一帧花了多久" ✓。而**本机回环根本没有瓶颈** ✗ ——
 * 实测：把模拟器进程 `kill -STOP` 冻结 25~30 秒、甚至把码率拉到 14 KB/秒，
 * 那点数据全被 socket 缓冲区吃掉 ✓，发送**一次都没阻塞过** ✗。
 * 于是"策略有单测、真机没验过"—— 那种状态最容易被当成"验过了" ✗。
 *
 * ## 安全规矩（这条钩子必须**不可能**在正常运行时生效）
 *
 * | 规矩 | 不这么做会怎样 |
 * |---|---|
 * | **默认关闭**，必须显式给环境变量 | 一个没注意的默认慢发送 = 所有用户的屏幕都变卡 ✗✗ |
 * | **时间窗有限**（到点自动失效） | 开着忘了关，排障时会把"配置错误"当成"网络问题" ✗ |
 * | **启动时明确喊一声** | 日志里的慢帧会被误读成真实链路问题 ✗ |
 *
 * 环境变量：`AIRCONTROL_SCREEN_SEND_DELAY_MS`（每次发送前额外睡多少毫秒）、
 * `AIRCONTROL_SCREEN_SEND_DELAY_SECONDS`（这个效果持续多少秒，默认 15）。
 *
 * 纯函数 [delayAt] 能单测 ✓（不看时钟、不读环境）。
 */
object ScreenSendDelay {
    /** 从环境变量读；没配就是 0（关闭 ✓）。 */
    val configuredMs: Long =
        System.getenv("AIRCONTROL_SCREEN_SEND_DELAY_MS")?.toLongOrNull()?.coerceIn(0, 5_000) ?: 0

    /** 效果持续多久（毫秒）。 */
    val windowMs: Long =
        (System.getenv("AIRCONTROL_SCREEN_SEND_DELAY_SECONDS")?.toLongOrNull()?.coerceIn(1, 600) ?: 15) * 1000

    /** 钩子开着吗。 */
    val active: Boolean get() = configuredMs > 0

    /**
     * 在"已经跑了 [elapsedMs] 毫秒"这一刻，该额外睡多少。
     * 时间窗过了就返回 0 ✓（钩子自动失效，不会一直拖着）。
     */
    fun delayAt(elapsedMs: Long): Long =
        if (!active || elapsedMs >= windowMs) 0 else configuredMs

    /** 启动时喊一句（只在真开着的时候喊 ✓）。 */
    fun announceIfActive() {
        if (active) {
            println(
                "[daemon] ⚠️ 测试钩子已开：屏幕发送前额外等 ${configuredMs}ms，" +
                    "持续 ${windowMs / 1000}s —— **这不是真实链路** ✓，" +
                    "只是为了验证自适应帧率会降档与回升（见 ScreenSendDelay 的 KDoc）",
            )
        }
    }
}

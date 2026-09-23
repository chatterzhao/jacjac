package dev.aircontrol.daemon.screen

/**
 * 屏幕流**当前状态**的快照（给心跳用 ✓）。
 *
 * ## 为什么要有它（而不是让心跳直接去问那个发送循环）
 *
 * 屏幕发送循环是**每条连接一个**协程 ✓，而心跳由完全另一处（连接的主循环 ✓）发出 ✓ ——
 * 两者之间没有现成的引用 ✗。这里放一个**进程级的最新值** ✓：
 * 发送循环每帧更新一次 ✓，心跳读一次 ✓。
 *
 * ⚠️ 每个字段都是 `@Volatile` ✓：跨线程读写、而且**读到旧值也无所谓** ✓
 * （它只是给用户看的一句话，不是判据 ✗）—— 但**必须不会读到半更新的对象** ✗，
 * 所以只存**不可变的 [Snapshot]** ✓（换整个对象，不逐个改字段 ✓）。
 */
object ScreenStats {

    /** 一份快照。没在看屏幕时是 [IDLE] ✓。 */
    data class Snapshot(
        val fps: Int = 0,
        val quality: String = "",
        val sendMs: Int = 0,
    )

    val IDLE = Snapshot()

    @Volatile
    private var current: Snapshot = IDLE

    /** 发送循环每帧/每次调档后调一次 ✓。 */
    fun update(fps: Int, quality: String, sendMs: Int) {
        current = Snapshot(fps = fps, quality = quality, sendMs = sendMs)
    }

    /** 屏幕流结束了 → 回到 [IDLE] ✓（否则手机会一直显示"上次那个 3fps" ✗）。 */
    fun clear() {
        current = IDLE
    }

    fun snapshot(): Snapshot = current
}

package dev.aircontrol.daemon

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * **配对审批** —— 新设备拿对码也进不来，得**服务端这边点一下同意**。
 *
 * ## 为什么必须有这个
 *
 * 只有"对码"的话，码就是唯一的门。永久码是 6 位数字——**100 万种组合**，
 * 局域网里能枚举。限速能把成本抬上去，但那是"抬上去"，不是"挡住"。
 *
 * 加了这一层之后，**爆破成功也没用** ✗ —— 攻击者连上来只会触发一次
 * "设备 X 想连接，允许吗？"，而那个提示出在**执行端的终端上**，
 * 只有本人能看到和回答。**没点同意，什么都不会发生。**
 *
 * 这就是蓝牙配对、AirDrop、SSH 首次连接的做法：
 * **码不是通行证，人点的那一下才是。**
 *
 * ## 跟 [ApprovalBroker] 的区别
 *
 * 那个是 CLI（大脑）请求**执行某个工具**的许可，提示推给**手机**；
 * 这个是**新设备请求接入**，提示出在**执行端**。
 * 方向正好相反，所以不能复用同一套——**审批者必须是握有服务端的那个人**，
 * 否则等于让新人自己批自己。
 */
class PairingGate(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** 待批的设备名 + 它的答复通道。同时只允许一个待批，见 [requestApproval]。 */
    private class Pending(val name: String, val deferred: CompletableDeferred<Boolean?>)

    @Volatile
    private var pending: Pending? = null

    /**
     * 请求批准一个设备的接入。
     *
     * **同一时刻只允许一个待批**：并发来两个请求、终端上先后打两行
     * "允许吗"，用户根本分不清哪个 y 是回答谁的——**分辨不清的确认
     * 比没有确认更危险**（用户会以为自己批了 A，其实批了 B）。
     * 后来的请求直接拒绝，让攻击者排队等时间窗口。
     *
     * @param onAsk 把提示写到**执行端**（终端）。
     * @return true 批准 / false 拒绝 / null 超时或没人回答
     */
    suspend fun requestApproval(name: String, onAsk: (String) -> Unit): Boolean? {
        synchronized(this) {
            if (pending != null) return false      // 有别的在等 → 直接拒，不排队
            pending = Pending(name, CompletableDeferred())
        }
        val p = pending!!
        return try {
            onAsk(name)
            withTimeoutOrNull(timeoutMs) { p.deferred.await() }
        } finally {
            synchronized(this) { if (pending === p) pending = null }
        }
    }

    /**
     * 终端上敲了 y / n。返回是否命中一个真的待批项（幂等）。
     */
    fun decide(allow: Boolean): Boolean {
        val p = synchronized(this) { pending } ?: return false
        // 只 complete 一次：重复敲 y 不该重复生效
        return p.deferred.complete(allow)
    }

    /** 有没有正在等回答的。终端用它决定"这一行 y/n 是回答谁"。 */
    val awaiting: Boolean get() = pending != null

    /** 关掉时把在途的作废（不当作拒绝——连接断了不等于用户拒绝）。 */
    fun cancelAll() {
        pending?.deferred?.complete(null)
        pending = null
    }

    companion object {
        /**
         * 等待时限。
         *
         * 60 秒：够用户从手机看到提示、走到电脑前按下 y；
         * 又不至于让攻击者占着这一个待批位太久（一次只能一个，等于把
         * "爆破"变成了"每次都要等 60 秒"）。
         */
        const val DEFAULT_TIMEOUT_MS = 60_000L
    }
}

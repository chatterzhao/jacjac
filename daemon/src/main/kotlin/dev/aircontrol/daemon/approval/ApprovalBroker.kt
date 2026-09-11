package dev.aircontrol.daemon.approval

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * 待决审批的持有者。
 *
 * daemon 侧**阻塞**等手机决定；**超时、无客户端、或断线**都返回 null——
 * 表示「管道没意见」，交给 CLI 自身的默认策略（通常是它自己弹确认）。
 *
 * 这是边界纪律：**裁决权在 CLI，管道只负责把请求递到人面前**
 * （见 [docs/scope-and-differentiation.md](../../../../../../../docs/scope-and-differentiation.md) §4.2）。
 */
class ApprovalBroker(private val timeoutMs: Long = DEFAULT_TIMEOUT_MS) {

    /** null 值表示「作废」，与超时同义：都交给 CLI 自己处理。 */
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean?>>()

    /**
     * 登记一个待决审批并等待决定。
     *
     * @param publish 把请求推给手机的动作；仅在登记之后调用。
     * @return `true` 批准 / `false` 拒绝 / `null` 超时、无客户端或连接断开
     */
    suspend fun awaitDecision(id: String, publish: suspend () -> Unit): Boolean? {
        val deferred = CompletableDeferred<Boolean?>()
        pending[id] = deferred
        return try {
            publish()
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(id)
        }
    }

    /**
     * 客户端给出决定。
     * @return 是否命中一个真的待决项（幂等：重复决定不会重复生效）
     */
    fun decide(id: String, allow: Boolean): Boolean {
        val deferred = pending.remove(id) ?: return false
        deferred.complete(allow)
        return true
    }

    /** 连接断开：在途审批随世代作废（对应 E006 语义），不当作「拒绝」。 */
    fun cancelAll() {
        val ids = pending.keys.toList()
        ids.forEach { pending.remove(it)?.complete(null) }
    }

    val pendingCount: Int get() = pending.size

    companion object {
        /** 兜底：钩子侧通常有自己的超时，daemon 略短一点以便先给出「没意见」。 */
        const val DEFAULT_TIMEOUT_MS = 45_000L
    }
}

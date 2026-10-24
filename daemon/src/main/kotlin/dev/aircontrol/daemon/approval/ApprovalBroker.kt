package dev.aircontrol.daemon.approval

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * 待决审批的持有者。
 *
 * daemon 侧**阻塞**等手机决定；**超时、无Client客户端、或断线**都返回 null——
 * 表示「管道没意见」，交给 CLI 自身的默认策略（通常是它自己弹确认）。
 *
 * 这是边界纪律：**裁决权在 CLI，管道只负责把请求递到人面前**
 * （见 [docs/scope-and-differentiation.md](../../../../../../../docs/scope-and-differentiation.md) §4.2）。
 */
class ApprovalBroker(private val timeoutMs: Long = DEFAULT_TIMEOUT_MS) {

    /**
     * 用户的选择。`optionId` 是 ACP agent 给的原始 id；
     * 旧路径（Claude hook / 旧客户端）只填 `allow`。
     */
    data class Answer(val allow: Boolean, val optionId: String? = null)

    /** null 值表示「作废」，与超时同义：都交给 CLI 自己处理。 */
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Answer?>>()

    /**
     * 登记一个待决审批并等待决定。
     *
     * ⚠️ **同一时刻只允许一个待批。**
     *
     * Client客户端只有一个审批卡槽（后到的直接覆盖），而「批准」是按 **id** 回传的、
     * 且 id 是在**点击那一刻**才取的。两条 hook 调用重叠时，用户读到的是 A、
     * 点下去时卡上已经是 B —— 结果是他为一条**从没看过**的命令按了批准。
     *
     * 这正是 [PairingGate] 对设备配对已经写明的原则："分辨不清的确认比没有确认
     * 更危险（用户会以为自己批了 A，其实批了 B）"。工具审批同样适用，
     * 所以这里用同一套规则：**来的第二条直接拒绝，不排队**。
     * 拒绝退回给 CLI 自己的确认流程，不会让谁悬着。
     *
     * @param publish 把请求推给手机的动作；仅在登记之后调用。
     * @return `true` 批准 / `false` 拒绝 / `null` 超时、无Client客户端、连接断开或已有待批
     */
    suspend fun awaitDecision(id: String, publish: suspend () -> Unit): Answer? {
        val deferred = CompletableDeferred<Answer?>()
        // putIfAbsent 一次判完"有没有别的在等"，避免 check-then-act 的竞态
        if (pendingCount > 0) {
            println("[approval] await $id：已有待批，直接交还 CLI")
            return null
        }
        val prev = pending.putIfAbsent(id, deferred)
        if (prev != null) return null
        return try {
            println("[approval] await $id：推给手机，等 ${timeoutMs}ms")
            publish()
            val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
            println("[approval] await $id：结果=${result ?: "null（超时/取消）"}")
            result
        } finally {
            pending.remove(id)
        }
    }

    /**
     * Client客户端给出决定。
     * @return 是否命中一个真的待决项（幂等：重复决定不会重复生效）
     */
    fun decide(id: String, allow: Boolean, optionId: String? = null): Boolean {
        val deferred = pending.remove(id)
        println("[approval] decide $id allow=$allow option=$optionId hit=${deferred != null}")
        if (deferred == null) return false
        deferred.complete(Answer(allow, optionId))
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

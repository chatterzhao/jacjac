package dev.aircontrol.app.deeplink

/**
 * 深链：`aircontrol://…`。
 *
 * ## 支持两种
 *
 * | 链接 | 行为 |
 * |---|---|
 * | `aircontrol://connect?host=…&port=…#pin=…` | 打开 App 并**直接连上**这台机器 |
 * | `aircontrol://approval` | 打开 App（审批卡就在主页，有就看得见） |
 *
 * ## 为什么用「持有者」而不是页面参数
 *
 * 冷启动可以从页面参数传进来，但**应用已经在跑时**（通知点开、从聊天里点链接）
 * 走的是 `onNewIntent`——那时页面早就建好了，参数传不进去。
 *
 * 所以分两条路：
 * - **冷启动**：宿主把 URI 放进 [pending]，页面 `created()` 时取走
 * - **热启动**：宿主调 [deliver]，[onArrive] 直接回调到还活着的页面
 *
 * ## 为什么审批那条不带参数
 *
 * 因为审批卡是**主页内联**的（`pendingApproval != null` 就显示），不是独立页面。
 * 与其编一个"滚到某处"的语义，不如老老实实：打开应用就能看见。
 * **没有对应语义的链接不该硬造**——造了就是个永远不生效的参数。
 */
object DeepLink {

    /** 冷启动时宿主塞进来的 URI；页面取走后置空，避免重复处理。 */
    var pending: String? = null

    /** 热启动：页面活着时注册，URI 到了直接回调。 */
    var onArrive: ((String) -> Unit)? = null

    /** 宿主在 onCreate / onNewIntent 里调。 */
    fun deliver(uri: String?) {
        val value = uri?.takeIf { it.isNotBlank() } ?: return
        val listener = onArrive
        if (listener != null) {
            listener(value)
        } else {
            // 页面还没建好（冷启动）——存着，等它 created()
            pending = value
        }
    }

    /** 页面创建时取走冷启动留下的 URI。 */
    fun consumePending(): String? = pending?.also { pending = null }
}

/** 解析出来的深链意图。 */
sealed interface DeepLinkAction {
    /** 要连上这台机器。 */
    data class Connect(val uri: String) : DeepLinkAction

    /** 只是打开应用（比如来看审批）。 */
    data object Open : DeepLinkAction

    /** 认不出来。 */
    data object Unknown : DeepLinkAction
}

/**
 * 把 `aircontrol://…` 认成上面几种意图。
 *
 * 只认两种，其余一律 [DeepLinkAction.Unknown]——**不认识的就别猜**，
 * 猜错了会做出用户没要求的事（比如把一段莫名其妙的串当地址去连）。
 */
fun parseDeepLink(raw: String): DeepLinkAction {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("aircontrol://", ignoreCase = true)) return DeepLinkAction.Unknown
    val rest = trimmed.substringAfter("://").substringBefore('?').trimEnd('/').lowercase()
    return when (rest) {
        "connect" -> DeepLinkAction.Connect(trimmed)
        "approval", "" -> DeepLinkAction.Open
        else -> DeepLinkAction.Unknown
    }
}

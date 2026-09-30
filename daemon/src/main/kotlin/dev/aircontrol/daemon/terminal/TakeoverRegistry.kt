package dev.aircontrol.daemon.terminal

import java.util.concurrent.ConcurrentHashMap

/**
 * **"同一个键只留一个"的登记表** —— 新的进来时，把旧的那个**交出来**。
 *
 * ## 为什么需要它（2026-09-28 ✓，用户要求查进程泄露时钉死的 ✓）
 *
 * 有两种资源都是「**每个连接一条** ✓ ÷ **清理挂在 `finally` ✗**」：
 * `/screen` 的采集流 ✓ 与 `/term` 的 [PtySession] ✓。
 *
 * ⚠️ **而 `finally` 不一定跑得到** ✗：如果那条 WebSocket 在 daemon 看来还活着
 *（**而Client客户端其实已经换了新连接** ✗ —— 手机上「重启 app」就是这个形状 ✓），
 * 旧连接那条就**永远不会被关** ✗ ⇒ **资源泄漏** ✗✗。
 *
 * **实测证据**（不是推测 ✓）：`/term attach` = 259 ÷ `/term detach` = 257 ⇒ **差 2** ✓，
 * 而 `tmux list-clients` 里**正好**多出两个没人要的Client客户端 ✓。
 *
 * ## 用法（**两步，缺一不可** ✓）
 *
 * ```
 * registry.takeOver(key, next)?.let { stale -> stale.close() }   // 新连接接管旧的
 * …
 * registry.release(key, mine)                                    // 收尾时**只摘自己**
 * ```
 *
 * ⚠️ [release] **必须是"两参"语义** ✗✓：**只在自己还是当前那一条时才摘** ✓ ——
 * 否则**旧连接的收尾会把新连接刚登记的那条顶掉** ✓（竞态 ✓）。
 * 这正是 [ConcurrentHashMap.remove] 的两参重载给的保证 ✓，别用单参那个 ✗。
 *
 * 泛型是为了**单测**：拿 `String` 就能把两条语义都钉住 ✓，不必起真 tmux ✓。
 */
class TakeoverRegistry<T : Any> {
    private val byKey = ConcurrentHashMap<String, T>()

    /** 接管：把 [next] 登记为这个键当前那一条，**并返回被顶掉的那条**（调用方负责关它）。 */
    fun takeOver(key: String, next: T): T? = byKey.put(key, next)

    /**
     * 收尾：**只在自己还是当前那一条时**才摘 ✓。
     *
     * @return 真的摘掉了才 true；**说明"我已经不是当前那条了"**（被新的顶掉了）。
     */
    fun release(key: String, mine: T): Boolean = byKey.remove(key, mine)

    /** 现在这个键上是哪一条（没有则 null）。**只给测试和诊断用** ✓。 */
    fun current(key: String): T? = byKey[key]

    /** 现在登记着几条（诊断用 ✓）。 */
    fun size(): Int = byKey.size
}

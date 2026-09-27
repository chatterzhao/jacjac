package dev.aircontrol.daemon

import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference

/**
 * 一次性连接码——**照远程桌面软件那套做**。
 *
 * ## 为什么不能是一个固定的 4 位数
 *
 * 4 位数只有 1 万种可能。固定不变的话，任何能连到这台机器的人
 * ——同一个 Wi-Fi 下的、同一个 Tailscale 网络里的——**暴力枚举几分钟就进来了**。
 * 而且它一旦泄露（截图、肩窥、被人瞄一眼终端）就永久有效。
 *
 * 远程桌面软件（AnyDesk / TeamViewer 的一次性密码）早就不这么做了：
 * **每次随机、短有效期、用过即废**。这里照搬这一套。
 *
 * ## 三条规则
 *
 * 1. **随机**：`SecureRandom`，不是 `Random`——后者可预测，等于自己把门留了缝。
 * 2. **短有效期**：默认 3 分钟。过期即废，且**自动换一个新的**（不然用户要去重开服务）。
 * 3. **一次性**：验证成功就**立即作废**。同一串码不能被用第二次，
 *    所以"截获了旧码"这件事在时间上没有意义。
 *
 * ## 为什么 `--pin` 那条老路还留着
 *
 * 显式传 `--pin 1234` 时退回"固定、不过期、可重复用"——**开发和自动化测试要用**，
 * 不然每跑一次都得先人肉读一遍终端上的随机码。
 * 但那条路**必须显式选择**，不传就是安全默认值——**默认值才是绝大多数人实际用的那个**。
 */
class PinCode(
    /** 有效期。0 或负数表示不过期（只在 fixed 模式下有意义）。 */
    private val ttlMs: Long = DEFAULT_TTL_MS,
    /** 固定码。非空时退回"固定不过期可重复"的老行为。 */
    fixed: String? = null,
) {
    companion object {
        /** 默认有效期：3 分钟。 */
        const val DEFAULT_TTL_MS: Long = 3 * 60 * 1000L

        private val random = SecureRandom()

        /** 生成 4 位随机码。用 SecureRandom——`Random` 可预测，等于没设防。 */
        fun randomPin(): String = "%04d".format(random.nextInt(10_000))
    }

    /** 固定模式（显式传了 --pin）。 */
    private val fixedCode: String? = fixed?.takeIf { it.isNotBlank() }

    /**
     * 换码时的回调。
     *
     * 为什么需要它：终端上那串是用户**唯一**的信息来源。
     * 连接成功会用掉当前码、过期会自动轮换——这两处都必须**重新打印**，
     * 否则屏幕上留着的是个已经作废的码，用户照着输只会失败
     * （实测踩到：连上之后屏幕上还是旧码，不知道下一串是什么）。
     */
    var onRotate: ((PinCode) -> Unit)? = null

    private class State(val code: String, val issuedAt: Long)

    private val state = AtomicReference(State(fixedCode ?: randomPin(), System.currentTimeMillis()))

    /** 当前码（固定模式下就是那个固定值）。 */
    val code: String get() = state.get().code

    /**
     * 生成时刻。**固定模式返回 0**，调用方据此知道"不过期"。
     */
    val issuedAt: Long get() = if (isFixed) 0L else state.get().issuedAt

    val isFixed: Boolean get() = fixedCode != null

    /**
     * **这张码是不是"一次性"的** ✓✓（2026-09-26 加，用户定的策略要用 ✓）。
     *
     * 用户原话 ✓：「**永久码就不要同意就直接连接** ✓，**一次性的就每次连接都要同意** ✓」。
     * 判据就在这儿 ✓：`--pin` 指定的是**永久码**（`isFixed=true` ✓，永不过期 ✓）；
     * 随机生成的那种 **3 分钟过期** ✓（`isFixed=false` = 一次性 ✓✓）。
     */
    val isOneTime: Boolean get() = !isFixed

    /** 还剩多少毫秒；固定模式返回 [Long.MAX_VALUE]。 */
    fun remainingMs(now: Long = System.currentTimeMillis()): Long =
        if (isFixed) Long.MAX_VALUE else (state.get().issuedAt + ttlMs - now).coerceAtLeast(0L)

    fun isExpired(now: Long = System.currentTimeMillis()): Boolean = !isFixed && remainingMs(now) <= 0L

    /**
     * 换一个新码。
     *
     * @return 新码；固定模式下返回原值（没得换）。
     */
    fun refresh(): String {
        if (isFixed) return fixedCode!!
        val next = State(randomPin(), System.currentTimeMillis())
        state.set(next)
        onRotate?.invoke(this)
        return next.code
    }

    /** 过期就自动换一个。返回是否换了。 */
    fun refreshIfExpired(now: Long = System.currentTimeMillis()): Boolean {
        if (isFixed || !isExpired(now)) return false
        refresh()
        return true
    }

    /**
     * 验证一个码。
     *
     * **成功即作废**（一次性）——除非是固定模式。
     * 比较用 `MessageDigest.isEqual` 做**定长比较**：普通的 `==`
     * 会在第一个不同的字符处短路返回，理论上能被逐位试出来。
     */
    fun verify(candidate: String): Boolean {
        val cur = state.get()
        val expected = cur.code
        if (isFixed) return constantTimeEquals(expected, candidate)
        val ok = constantTimeEquals(expected, candidate) && !isExpired()
        if (ok) {
            // 用过即废，并立刻换一个新的，让人可以马上用下一串连第二台设备。
            refresh()
        }
        return ok
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val x = a.toByteArray()
        val y = b.toByteArray()
        // 长度不同也算一次完整比较，避免"长度不对就早退"泄露长度信息
        if (x.size != y.size) {
            java.security.MessageDigest.isEqual(x, x)
            return false
        }
        return java.security.MessageDigest.isEqual(x, y)
    }
}

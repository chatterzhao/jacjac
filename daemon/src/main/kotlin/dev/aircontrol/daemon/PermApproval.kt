package dev.aircontrol.daemon

/**
 * **这一次连接要不要弹窗 / 在终端按 y 确认** ✓✓（2026-09-29 抽出来，纯函数好单测 ✓）。
 *
 * ## 规矩（用户 2026-09-29 定的新策略 ✓）
 *
 * ```
 * · 一次性码 ⇒ **每次连接都要确认** ✓（它是"当面给的一次机会" ✓，用完/过期就没了 ✓）
 * · 永久码   ⇒ **每个码的第一次连接也要确认** ✓✓
 *              —— 以前是"永久码一律直接放行" ✗，用户的原话是
 *                 「永久码也是一样的，每个码第一次连接也弹窗」✓
 *   同一个码已经确认过 ⇒ 不再打扰 ✓；换码 / 重启 ⇒ 记录清空 ⇒ 重新确认 ✓
 * ```
 *
 * ⚠️ 为什么抽成**顶层**函数 ✗✓：第一版我把它插在 `Main.kt` 的类体里 ✗ ⇒ 成了成员函数 ✗
 * ⇒ 单测根本调不到（`Unresolved reference` ✓，实测编译失败 ✓）。
 * 纯规则就该在**没有接收者**的地方 ✓ —— 这样它既好调、也不会偷偷依赖类的状态 ✓。
 */
internal fun permNeedsApproval(isOneTime: Boolean, currentCode: String, approvedCode: String?): Boolean =
    isOneTime || approvedCode != currentCode

/** 只有真批准才记住永久码；拒绝/超时必须保持原来的确认状态。 */
internal fun nextPermApprovedCode(
    isOneTime: Boolean,
    currentCode: String,
    approved: Boolean?,
    approvedCode: String?,
): String? = if (!isOneTime && approved == true) currentCode else approvedCode

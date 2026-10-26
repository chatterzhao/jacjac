package dev.aircontrol.app.notify

/**
 * 通知与前台保活。
 *
 * 为什么通知是刚需：产品哲学要的是「人只在任务节点上给意图、做判断」，
 * 但如果人必须一直盯着屏幕才知道智能体卡住了，这条哲学就没兑现。
 * 通知是「摇醒人」的通道——管道只报告事实（有人在等你 / 智能体退出了），不替人做判断。
 *
 * 前台保活对应 protocol.md 第 4.4 节：锁屏、切网、切后台都会断流，
 * 需要一个前台服务把连接保住。
 */

/** 智能体在等批准——最高优先级，点开直接回到 App 的审批卡片。 */
expect fun postApprovalNotification(tool: String, detail: String)

/** 智能体退出了（跑完或异常），只报告事实，不判断成败。 */
expect fun postAgentExitedNotification(command: String)

/** 起前台服务保住连接；[status] 会显示在常驻通知里。 */
expect fun startKeepAlive(status: String)

/** 断开时收掉前台服务。 */
expect fun stopKeepAlive()

/**
 * 通知到底允没允许。
 *
 * ⚠️ **为什么必须有这一条**：上面那些都是"发了就不管"的。被系统拒了之后，
 * 通知会**静默消失** —— 界面上看不出任何差别，而"智能体卡住了叫醒你"这件事
 * 就再也不发生了。那正是本产品最痛的"看不见"。
 *
 * 所以界面要能问出来，并在被关掉时**明说**，还要给一条能照着做的路。
 */
expect fun isNotifyAllowed(): Boolean

/**
 * **"问过了没有"** —— 通知状态是不是已经真的查过一次了 ✓✓（2026-10-25 加 ✓）。
 *
 * ## 为什么需要第三个状态 ✗✓（E2E 第一次跑就抓到的假警报 ✓）
 *
 * iOS 的 `isNotifyAllowed()` 是**同步**签名、而系统查询是**异步**的 ✓
 * ⇒ 第一次问永远只能答 `false` ✗ ⇒ 界面在**每次启动的头 5 秒**都会显示
 * 「通知被关了，智能体卡住时叫不醒你」✗ —— 而权限明明是开的 ✓
 * （实测：模拟器授权后重启，横幅仍在；过一会儿自己消失 ✓）。
 *
 * 这正是当年那条「权限明明开了还一直提醒」的同族问题 ✓ ——
 * **把"还不知道"说成"被关了"** ✗。⇒ 界面在 `known` 之前**什么都不说** ✓。
 *
 * Android 那边是同步查询、一上来就知道 ✓ ⇒ 它恒为 `true` ✓。
 */
expect fun isNotifyStateKnown(): Boolean

/** 跳到系统的「本应用通知设置」，让用户自己开。 */
expect fun openNotifySettings()

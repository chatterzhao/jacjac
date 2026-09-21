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

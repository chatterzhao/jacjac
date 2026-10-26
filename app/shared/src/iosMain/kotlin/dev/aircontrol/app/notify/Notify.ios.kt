package dev.aircontrol.app.notify

import dev.aircontrol.app.update.openAppSettings
import dev.aircontrol.app.util.onMainThread
import platform.Foundation.NSUUID
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNUserNotificationCenter

/**
 * 通知与保活的 iOS 侧。
 *
 * ## 与 Android 那份的**根本差别**（如实记 ✓，别指望两边一样 ✗）
 *
 * | | Android | iOS |
 * |---|---|---|
 * | 发通知 | `NotificationManager` ＋ 自建渠道 ✓ | `UNUserNotificationCenter` ✓ |
 * | 「保活」 | **前台服务** ✓（能长期跑 ✓） | **没有这种东西** ✗（只能 `beginBackgroundTask` 续 ~30 秒 ✓） |
 * | 通知权限 | 运行时 `requestPermissions` ✓ | 请求一次、**系统只弹一次** ✓ |
 *
 * ⚠️ **`startKeepAlive` 在 iOS 上做不到 Android 那样的"一直活着"** ✗✓：
 * iOS 不允许普通 App 长期占用后台 ✗（真要长连得走 VoIP / 推送 / 后台模式 ✓，那些各有各的代价 ✓）。
 * ⇒ 这里**只争取那 ~30 秒** ✓，并且**在界面上不许承诺"后台也不会断"** ✗ ——
 * 宁可让用户知道"切后台久了会掉线、回来会重连" ✓，也别让他以为消息一定会到 ✗。
 * 这条限制比"少个功能"重要 ✓：**它决定了用户能不能信任这个管道** ✓。
 */

/** 上一次问到的授权状态（`isNotifyAllowed` 是同步签名 ✓，而系统那个查询是异步的 ✓ ⇒ 缓存 ✓）。 */
private var notifyAllowed = false

/** 已经问过系统至少一次没有 ✓（没问过时返回 false，而不是假装允许 ✓）。 */
private var everRefreshed = false

actual fun postApprovalNotification(tool: String, detail: String) {
    postLocal(title = "智能体在等你批准", body = "$tool：$detail")
}

actual fun postAgentExitedNotification(command: String) {
    postLocal(title = "智能体已退出", body = "「$command」已结束——跑完了还是出错，回 App 看一眼")
}

/**
 * 争取一段后台时间 ✓（iOS 上最接近"保活"的东西 ✓，见文件头 ✓）。
 *
 * ⚠️ 名字里带上 [status] ✓：系统在"后台时间快用完"时会把它显示给用户 ✓，
 * 那就是用户唯一能看到的线索 ✓（Android 那份是常驻通知里的文字 ✓，这边是任务名 ✓）。
 */
private var backgroundTask: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid

actual fun startKeepAlive(status: String) {
    onMainThread {
        if (backgroundTask != UIBackgroundTaskInvalid) return@onMainThread
        backgroundTask = UIApplication.sharedApplication.beginBackgroundTaskWithName(
            taskName = "AirControl：$status",
            expirationHandler = {
                // 时间到了：**自己收掉** ✓。不收的话系统会强杀进程 ✗✓
                //（那比"断线重连"严重得多 ✓ —— 用户看到的是 App 直接没了 ✓）。
                stopKeepAlive()
            },
        )
    }
}

actual fun stopKeepAlive() {
    onMainThread {
        if (backgroundTask != UIBackgroundTaskInvalid) {
            UIApplication.sharedApplication.endBackgroundTask(backgroundTask)
            backgroundTask = UIBackgroundTaskInvalid
        }
    }
}

/**
 * 通知到底允没允许 ✓。
 *
 * ⚠️ **为什么要缓存** ✗✓：这个 expect 是**同步**返回 `Boolean` ✓（界面直接拿它画 ✓），
 * 而系统的 `getNotificationSettings` 是**异步**的 ✓ ⇒ 只能"**返回上次问到的** ＋
 * 顺手再问一次" ✓。代价是**第一次问永远是 false** ✓（界面上会短暂显示"没允许" ✓）——
 * 这比"假装允许、然后悄悄不弹"好得多 ✓（那正是这条 API 存在的理由 ✓，见 common 侧的 KDoc ✓）。
 */
actual fun isNotifyAllowed(): Boolean {
    UNUserNotificationCenter.currentNotificationCenter()
        .getNotificationSettingsWithCompletionHandler { settings ->
            val s = settings?.authorizationStatus
            notifyAllowed = s == UNAuthorizationStatusAuthorized || s == UNAuthorizationStatusProvisional
            everRefreshed = true
        }
    return everRefreshed && notifyAllowed
}

/** 见 common 里 [isNotifyStateKnown] 的注释：iOS 的查询是异步的，第一次问不算数 ✓。 */
actual fun isNotifyStateKnown(): Boolean = everRefreshed

actual fun openNotifySettings() {
    // ⚠️ iOS 上**没有**"本应用的通知设置"这种独立深链 ✗ —— 只能跳到本应用的设置页 ✓
    //（通知开关就在那一页里 ✓）。Android 那边能直接跳到通知渠道 ✓，这边到不了那么细 ✓。
    openAppSettings()
}

/** 发一条本地通知 ✓（标题 ＋ 正文 ＋ **立刻** ✓，不做延时/重复 ✓ —— 我们只报告事实 ✓）。 */
private fun postLocal(title: String, body: String) {
    onMainThread {
        val content = UNMutableNotificationContent().apply {
            setTitle(title)
            setBody(body)
        }
        val request = UNNotificationRequest.requestWithIdentifier(
            identifier = NSUUID().UUIDString,
            content = content,
            trigger = null,
        )
        UNUserNotificationCenter.currentNotificationCenter()
            .addNotificationRequest(request, withCompletionHandler = null)
    }
}

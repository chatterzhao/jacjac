package dev.aircontrol.app.notify

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

/**
 * 应用上下文持有者。
 *
 * 通知与前台服务都发生在会话回调里（不在 Activity 的作用域内），
 * 需要一个 app 级 Context。宿主 Application 在 onCreate 里注入——
 * 这样库模块不必依赖宿主的类。
 */
object AirAndroidContext {
    private var appContext: Context? = null

    fun install(context: Context) {
        appContext = context.applicationContext
    }

    fun require(): Context? = appContext
}

actual fun postApprovalNotification(tool: String, detail: String) {
    val context = AirAndroidContext.require() ?: return
    AirNotifier.post(
        context = context,
        id = AirNotifier.APPROVAL_ID,
        title = "智能体在等你批准",
        text = "$tool：$detail",
        priority = NotificationCompat.PRIORITY_HIGH,
        // 点通知直达审批，而不是"打开应用然后你自己找"
        deepLink = DEEP_LINK_APPROVAL,
    )
}

actual fun postAgentExitedNotification(command: String) {
    val context = AirAndroidContext.require() ?: return
    AirNotifier.post(
        context = context,
        id = AirNotifier.BRAIN_EXIT_ID,
        title = "智能体已退出",
        text = "「$command」已结束——跑完了还是出错，回 App 看一眼",
        priority = NotificationCompat.PRIORITY_DEFAULT,
    )
}

actual fun startKeepAlive(status: String) {
    val context = AirAndroidContext.require() ?: return
    // 通道先于 startForeground，否则前台服务会被判「坏通知」直接崩
    AirNotifier.ensureChannels(context)
    val intent = Intent(context, AirControlService::class.java).putExtra(AirControlService.EXTRA_STATUS, status)
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }
}

actual fun stopKeepAlive() {
    val context = AirAndroidContext.require() ?: return
    runCatching { context.stopService(Intent(context, AirControlService::class.java)) }
}

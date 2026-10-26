package dev.aircontrol.app.notify

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

import android.content.Context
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

/**
 * 通知允没允许。
 *
 * Android 13+ 有运行时权限 `POST_NOTIFICATIONS`；更早的版本看
 * `areNotificationsEnabled()`（用户可能在系统设置里关掉）。
 * **两个都查**：低版本没有那个权限，而高版本即使用户授了权也可能在设置里关掉。
 */
/** Android 是同步查询：第一次问就是准的 ✓（见 common 里 [isNotifyStateKnown]）。 */
actual fun isNotifyStateKnown(): Boolean = true

actual fun isNotifyAllowed(): Boolean {
    val context = AirAndroidContext.require() ?: return true   // 拿不到上下文就别吓唬人
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return false
    }
    return NotificationManagerCompat.from(context).areNotificationsEnabled()
}

/**
 * 跳到本应用的通知设置页。
 *
 * 和 `openUrl` 同一个路子：`FLAG_ACTIVITY_NEW_TASK`（调用方不在 Activity 上下文里）
 * + `runCatching`（精简 ROM 上可能没有这个设置页，那种情况**打不开就打不开**，
 * 不该把 App 带崩）。
 */
actual fun openNotifySettings() {
    // ⚠️ **失败必须说出来。**
    //
    // 原来这里是 `val context = require() ?: return` + 空 `runCatching` —— 两条
    // 静默路径：上下文拿不到就直接返回，startActivity 抛了就被吞掉。
    // 结果实测点「去开启」**什么都不发生**，而日志里一个字都没有，
    // 只能靠 adb 一条条试才定位得到。这和这个项目里反复修过的那些静默失败是同一类。
    val context = AirAndroidContext.require()
    if (context == null) {
        Log.w(TAG, "打不开通知设置：拿不到 Android 上下文（AirAndroidContext 没安装？）")
        return
    }
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { Log.w(TAG, "打不开通知设置页（${context.packageName}）", it) }
}

private const val TAG = "AirNotify"

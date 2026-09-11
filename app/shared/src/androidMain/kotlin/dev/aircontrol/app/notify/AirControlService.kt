package dev.aircontrol.app.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * 前台服务：锁屏/切后台时保住 WS 连接（protocol.md §4.4）。
 *
 * 只做「让进程活着」这一件事——会话本身仍归页面持有，
 * 页面被系统销毁时连接照旧断，重连由会话状态机负责。
 */
class AirControlService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val status = intent?.getStringExtra(EXTRA_STATUS) ?: "已连接"
        // 通道必须先建好再 startForeground，否则系统判为「坏通知」直接崩
        // （CannotPostForegroundServiceNotificationException）。
        // 服务可能被系统单独拉起，所以在这里也建一次，不只依赖启动路径。
        AirNotifier.ensureChannels(this)
        startForeground(KEEPALIVE_ID, buildKeepAliveNotification(this, status))
        return START_STICKY
    }

    companion object {
        const val EXTRA_STATUS = "status"
    }
}

internal const val KEEPALIVE_ID = 1001

/** 常驻通知：告诉用户在连着，也满足前台服务的可见性要求。 */
private fun buildKeepAliveNotification(context: Context, status: String): Notification =
    NotificationCompat.Builder(context, AirNotifier.CHANNEL_KEEPALIVE)
        .setContentTitle("AirControl 正在连接执行端")
        .setContentText(status)
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(launchIntent(context))
        .build()

/** 点通知回到 App：用启动 Intent，库模块不必知道宿主的 Activity 类名。 */
internal fun launchIntent(context: Context): PendingIntent? {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    return PendingIntent.getActivity(
        context,
        0,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** 通知通道与发送。 */
internal object AirNotifier {

    const val CHANNEL_KEEPALIVE = "aircontrol.keepalive"
    const val CHANNEL_ATTENTION = "aircontrol.attention"

    const val APPROVAL_ID = 1002
    const val BRAIN_EXIT_ID = 1003

    /** 每条通知都带启动 Intent，点哪条都回到 App（审批卡片就在首页）。 */
    fun post(context: Context, id: Int, title: String, text: String, priority: Int) {
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ATTENTION)
            .setContentTitle(title)
            .setContentText(text)
            // 完整命令放在展开视图里——审批前要能看全，不能截断
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setPriority(priority)
            .setAutoCancel(true)
            .setContentIntent(
                launchIntent(context) ?: return,
            )
            .build()
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.notify(id, notification)
        }
    }

    /** 幂等：重复调用只是覆盖同名通道。 */
    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_KEEPALIVE,
                "连接保活",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "保持与执行端的连接" },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ATTENTION,
                "需要你处理",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = "大脑在等你批准，或已经退出" },
        )
    }
}

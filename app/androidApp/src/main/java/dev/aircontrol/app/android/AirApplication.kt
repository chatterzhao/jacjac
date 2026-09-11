package dev.aircontrol.app.android

import android.app.Application
import dev.aircontrol.app.notify.AirAndroidContext

/**
 * 宿主 Application：把 app 级 Context 交给 shared 的通知/前台服务用。
 * 会话回调不在 Activity 作用域内，拿不到 Context。
 */
class AirApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AirAndroidContext.install(this)
    }
}

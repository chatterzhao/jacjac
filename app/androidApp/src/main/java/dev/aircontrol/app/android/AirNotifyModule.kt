package dev.aircontrol.app.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.tencent.kuikly.core.render.android.export.KuiklyRenderBaseModule

/**
 * ⚠️⚠️ **`AirNotifyModule` 的 Android 实现** ✗✓（2026-10-01 新建 ✓）。
 *
 * ## 它替掉了什么 ✗
 *
 * 原来这条路上是一对「自创的桥」✗：
 * ```kotlin
 * // Kuikly 侧
 * object NotifyBridge { var ask: () -> Unit = {} }
 * // 宿主里手动挂上
 * NotifyBridge.ask = { requestNotificationPermission() }
 * ```
 * **⇒ `kuikly-architecture` 第四节点名的就是它** ✓：
 * **没有 `moduleName` 契约 ⇒ 宿主漏注册就【静默无效】** ✗✓。
 *
 * ## ⚠️ 类名【必须】和 Kuikly 侧的 `moduleName()` 一模一样 ✗✓
 *
 * ```kotlin
 * // Kuikly 侧
 * const val MODULE_NAME = "AirNotifyModule"
 * ```
 * **⇒ 改一边就得改另一边** ✓。名字对不上时**行为是"什么都不发生"** ✗ ——
 * 那正是这座桥原来的病 ✓，**所以本仓在 Kuikly 侧加了一句"拿不到就喊一声"** ✓
 *（`ConsolePage` 那个 `askNotify` 回调里 ✓）。
 *
 * ## 为什么用 `asyncToNativeMethod` ✗
 *
 * **`requestPermissions` 要一个 Activity** ✓ —— 那是 **UI 框架的东西** ✓，
 * 只能在**主线程**碰 ✓。官方那张表写着 ✓：
 * `syncToNativeMethod` 在 **Kuikly 线程** ✓、`asyncToNativeMethod` 在**主线程** ✓。
 * ⇒ **Kuikly 侧用的就是 `asyncToNativeMethod`** ✓，两端对齐 ✓。
 *
 * ## ⚠️ 这里**不做**"读权限状态" ✗
 *
 * 「通知有没有被系统关掉」是**另一件事** ✓（低频查一次 ✓，见 `Notify.kt` ✓）。
 * **这个模块只有一个职责：去要一次权限** ✓。混在一起会让两边的语义都变糊 ✓。
 */
class AirNotifyModule : KuiklyRenderBaseModule() {

    /**
     * @param method Kuikly 侧的 `methodName` ✓（目前只有 `askPermission` ✓）
     * @param params Kuikly 侧传的 `JSONObject` 序列化成的字符串 ✓
     *               —— **这个模块不看参数** ✓（要权限不需要参数 ✓）
     * @param callback Kuikly 侧的回调 ✓ —— **这个模块不回结果** ✗（见 KDoc 最后一段 ✓）
     */
    override fun call(method: String, params: String?, callback: ((Any?) -> Unit)?): Any? {
        when (method) {
            METHOD_ASK -> askPermission()
            // ⚠️ **不认识的 method 要【说出来】** ✗✓ ——
            // 两端名字写岔了的话，这里就是唯一会响的地方 ✓（静默吃掉 = 又变回桥 ✗）。
            else -> android.util.Log.w(TAG, "收到不认识的 method「$method」—— 两端名字是不是写岔了？")
        }
        return null
    }

    private fun askPermission() {
        val activity = activity
        if (activity == null) {
            android.util.Log.w(TAG, "拿不到 Activity，这次要权限跳过了")
            return
        }
        // Android 13（API 33）起通知是要申请的运行时权限；之前版本装了就是有。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            android.util.Log.i(TAG, "系统版本低于 33，通知权限不需要申请")
            return
        }
        val granted = ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            android.util.Log.i(TAG, "通知权限已经有了")
            return
        }
        ActivityCompat.requestPermissions(
            activity,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            REQUEST_CODE,
        )
    }

    companion object {
        /** ⚠️ **和 Kuikly 侧 `NotifyModule.MODULE_NAME` 一字不差** ✓。 */
        const val MODULE_NAME = "AirNotifyModule"

        /** ⚠️ **和 Kuikly 侧 `NotifyModule.METHOD_ASK` 一字不差** ✓。 */
        const val METHOD_ASK = "askPermission"

        private const val TAG = "AirControl/NotifyModule"
        private const val REQUEST_CODE = 0x4E4F5449 // "NOTI"
    }
}

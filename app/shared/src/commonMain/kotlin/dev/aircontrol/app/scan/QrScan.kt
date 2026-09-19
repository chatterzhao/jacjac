package dev.aircontrol.app.scan

/**
 * 扫码配对：调起相机扫执行端的二维码，把连接串拿回来。
 *
 * ## 为什么是 expect/actual
 *
 * **相机是平台能力**。Kuikly 的 UI 层跨端，但它的 18 个官方模块里
 * **没有相机/扫码**（那几个 `WX*` 是微信小程序环境的 API，Android 上用不了）。
 * 所以这一条和 `openUrl` 一样，必须每端自己实现。
 *
 * ## 为什么用「桥」而不是直接调
 *
 * 扫码要一个 **Activity**（结果回调挂在它身上），而 Kuikly 页面回调里
 * 拿不到 Activity——只能拿到 Application context。所以：
 *
 * ```
 * Kuikly 页面 ──startScan()──▶ ScanBridge ──▶ 宿主 Activity 的启动器 ──▶ 相机
 *          ◀────onResult────  ScanBridge ◀──── Activity 结果回调 ◀────┘
 * ```
 *
 * 宿主（`KuiklyRenderActivity`）在 onCreate 时把启动器注册进来；
 * 没注册就直接回 null——**不崩，只是这次扫不了**。
 */
object ScanBridge {

    /**
     * 宿主注册的启动器：真正去调起扫码界面。
     *
     * 返回结果由宿主在拿到 Activity 回调后调 [deliver] 送回来。
     */
    var launcher: (() -> Unit)? = null

    private var pending: ((String?) -> Unit)? = null

    /** Kuikly 侧发起一次扫码。 */
    fun start(onResult: (String?) -> Unit) {
        val launch = launcher
        if (launch == null) {
            onResult(null) // 宿主没注册（理论上不会）：当作取消
            return
        }
        pending = onResult
        launch()
    }

    /** 宿主送回结果。内容为 null＝用户取消或识别失败。 */
    fun deliver(result: String?) {
        val callback = pending ?: return
        pending = null
        callback(result)
    }
}

/**
 * 打开相机扫码，把扫到的字符串回调回来。
 *
 * [onResult] 收到 null 表示**取消或失败**——调用方不用区分原因，
 * 都是「这次没扫到」。
 */
expect fun scanQrCode(onResult: (String?) -> Unit)

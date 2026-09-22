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

    /** 宿主注册的启动器：真正去调起扫码界面。 */
    var launcher: (() -> Unit)? = null

    @Volatile
    private var result: String? = null

    @Volatile
    private var landed = false

    /** Kuikly 侧发起一次扫码（只负责**调起**，不等结果）。 */
    fun start() {
        result = null
        landed = false
        val launch = launcher
        if (launch == null) {
            landed = true   // 宿主没注册：当作"这次没扫到"，别让调用方一直等
            return
        }
        launch()
    }

    /**
     * 宿主送回结果。**只存下来，不回调 Kuikly。**
     *
     * ⚠️ 与 `ImageBridge.deliver` 同一条纪律，理由也一样：
     *
     * 扫码界面是全屏的，返回时我们的 Activity 处于"还没重新可见"的窗口里
     *（实测：进程没杀、Activity 还在，只是 `visible=false`）。
     * **Kuikly 的渲染面在未重新挂上的那段时间里，桥 API 会断言失败直接 FATAL**
     * —— 连 `setTimeout` 都算。传图那条路就是这么崩的（栈顶 `BridgeManager.setTimeout`），
     * 而且换成 `onPostResume` 交付**也**崩：那个点太早，渲染面还没挂回来。
     *
     * 所以平台侧只负责把结果放进槽里，Kuikly 侧用自己的 `setTimeout` 轮询去取。
     * 这样**平台回调里一个 Kuikly API 都不碰** —— 它不可能再引入那个崩溃。
     */
    fun deliver(scanned: String?) {
        result = scanned
        landed = true
    }

    /** 结果到了没有（Kuikly 侧轮询用）。 */
    fun hasResult(): Boolean = landed

    /** 取走结果并清空（取过一次就没了，避免重复处理同一次扫码）。 */
    fun takeResult(): String? {
        if (!landed) return null
        landed = false
        val r = result
        result = null
        return r
    }
}

/**
 * 调起相机扫码（不等结果，结果由调用方轮询 [ScanBridge] 取）。
 */
expect fun startQrScan()

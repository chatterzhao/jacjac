package dev.aircontrol.app.files

/**
 * **上传（手机 → 那台机器）** 的平台入口。
 *
 * 形状照抄扫码那套（`ScanBridge` ✓）：shared 只负责"**调起**"与"**收结果**" ✓，
 * 真正的文件选择器与读字节留在 app 模块 ✓（只有那里拿得到 Activity 与 ContentResolver ✓，
 * shared 保持平台无关 ✓，将来 iOS / 鸿蒙各写各的 ✓）。
 */
object UploadBridge {

    /** 宿主注册的启动器：真正去弹出系统文件选择器。 */
    var launcher: (() -> Unit)? = null

    /**
     * 选好的文件放这儿，**等 Kuikly 侧来取** ✓。
     *
     * ⚠️⚠️ **不能让宿主直接回调进 Kuikly** ✗✗ —— 亲测：Activity 的回调跑在 **Android 主线程** ✓，
     * 而本项目有一条硬纪律：**不要在 Android 主线程上碰 Kuikly 的状态** ✗（改了会被丢掉 ✓，
     * 表现就是"什么都发生了、界面一点没动" ✗✓ —— 这轮就在这里耗了好几轮 ✓）。
     * 相册那条路（`ImageBridge`）早就用"宿主只放槽里 + Kuikly 侧轮询取"解决过同一个问题 ✓，
     * 这里照抄 ✓。
     */
    @Volatile
    private var pending: Pair<String, ByteArray>? = null

    @Volatile
    private var cancelled = false

    fun hasResult(): Boolean = pending != null || cancelled

    /** Kuikly 侧取走（取完就清 ✓，取到 null = 用户取消 ✓）。 */
    fun takeResult(): Pair<String, ByteArray>? {
        val p = pending
        pending = null
        cancelled = false
        return p
    }

    /** 宿主那边的失败原因（读不到文件之类 ✓）：放在槽里让 Kuikly 侧取 ✓（同上，不能直接回调 ✗）。 */
    @Volatile
    var hostNote: String? = null

    /**
     * 发起一次选择。
     *
     * 宿主没注册启动器时**明确报错** ✓ —— 悄悄什么都不做的话，用户点了按钮
     * 却什么都没发生，只会以为 App 坏了 ✗（扫码那边踩过同一个坑 ✓）。
     */
    fun start(): String? {
        val launch = launcher ?: return "这台设备上还没有接上文件选择器（宿主没注册）"
        pending = null
        cancelled = false
        launch()
        return null
    }

    /** 宿主选完文件后调这个 ✓（[bytes] 是文件真实内容 ✓）。**只放槽里** ✓。 */
    fun deliver(name: String, bytes: ByteArray) {
        pending = name to bytes
    }

    /** 用户取消了（宿主回调 uri == null 时调 ✓）—— 让轮询早点收工 ✓。 */
    fun deliverCancelled() {
        cancelled = true
    }
}

package dev.aircontrol.app.image

import kotlin.concurrent.Volatile

/**
 * 选一张图片，把**已经缩过、编好 base64** 的结果回调回来。
 *
 * ## 为什么是 expect/actual
 *
 * 相册是平台能力。和 [dev.aircontrol.app.scan.scanQrCode] 一样，
 * Kuikly 的 UI 层跨平台，但选图必须每端自己实现。
 *
 * ## 为什么在**这一侧**就缩图
 *
 * 相册原图动辄 3–8MB，base64 之后还要再涨三分之一。
 * 而 daemon 的入站帧上限是 16MB —— 不缩的话**一条带图的消息就可能把上限顶穿**，
 * 表现是"发出去没反应"（连接被Server服务端掐了）。
 * 所以缩图放在最靠近图片的地方（拿到字节的那一端），而不是传到一半再缩。
 *
 * ## 桥的形状
 *
 * 和扫码**完全一样**：结果回调挂在 Activity 上，而 Kuikly 页面拿不到 Activity。
 *
 * ```
 * Kuikly 页面 ──pickImage()──▶ ImageBridge ──▶ 宿主 Activity 的启动器 ──▶ 相册
 *            ◀────onResult────  ImageBridge ◀──── Activity 结果回调 ◀────┘
 * ```
 */
object ImageBridge {

    /** 宿主注册的启动器：真正去调起相册。 */
    var launcher: (() -> Unit)? = null

    @Volatile
    private var result: PickedImage? = null

    @Volatile
    private var landed = false

    /**
     * ⚠️ **这台设备上接没接上相册** ✗✓（2026-10-01 加 ✓）。
     *
     * ## 为什么必须有它 ✗
     *
     * [start] 里原来是这么写的 ✓：
     * ```kotlin
     * if (launch == null) {
     *     landed = true   // 宿主没注册：当作"这次没选到"，别让调用方一直等
     *     return
     * }
     * ```
     * **⇒ "宿主没注册"被【当成了"用户没选"** ✗**】** ✓ ——
     * 而这两件事**在界面上长得一模一样** ✗✓：
     * 用户点「图片」，**什么都没发生** ✓，和"我点了、但没选"分不出来 ✓。
     * **⇒ 那正是本仓反复吃过的那一类亏** ✓（`docs/testing.md` 里记着好几笔 ✓）。
     *
     * ⚠️ **`ScanBridge` 早就有这个判断了** ✓（`hasLauncher()` ✓，为同一件事加的 ✓）——
     * **图片这条路当时漏了** ✗。现在补齐 ✓。
     *
     * ⇒ **调用方先问一句，没接上就明说** ✓（见 `ConsoleCtx.addAcpImage` ✓），
     * **别让它静默地空转到超时** ✗。
     */
    fun hasLauncher(): Boolean = launcher != null

    /** Kuikly 侧发起一次选图（只负责**调起**，不等结果）。 */
    fun start() {
        result = null
        landed = false
        val launch = launcher
        if (launch == null) {
            // ⚠️ **这一句【保留】✗✓** —— 它保证"调用方不会一直等" ✓，
            // 但它**说明不了任何事** ✗（"没注册"和"没选"都长这样 ✓）。
            // ⇒ **要判断"到底有没有接上"，用 [hasLauncher] 先问** ✓。
            landed = true
            return
        }
        launch()
    }

    /**
     * 宿主送回结果。**只存下来，不回调 Kuikly。**
     *
     * ⚠️ 这是这一版最关键的一处改动。
     *
     * 原来这里是"直接调 Kuikly 侧传进来的回调"，于是 Kuikly 的代码跑在
     * **Activity 的结果回调那条调用栈**上 —— 实测那会断言失败直接 FATAL，
     * **连 `setTimeout` 都算**（栈顶 `BridgeManager.setTimeout`）。
     * 换成 `onPostResume` 交付**也没用**：Kuikly 的桥 API 要的不是
     * "Android 主线程"，是**它自己的调用栈**。
     *
     * 所以：平台侧只负责把结果放到一个槽里，Kuikly 侧用**自己的**
     * `setTimeout` 轮询去取（见 `ConsoleCtx.addAcpImage`）。
     */
    fun deliver(picked: PickedImage?) {
        result = picked
        landed = true
    }

    /** 结果到了没有（Kuikly 侧轮询用）。 */
    fun hasResult(): Boolean = landed

    /**
     * 取走结果并清空。取过一次就没了（避免重复处理同一次选图）。
     */
    fun takeResult(): PickedImage? {
        if (!landed) return null
        landed = false
        val r = result
        result = null
        return r
    }
}

/**
 * 选好的图片：**缩过之后**的 base64 与 mimeType。
 *
 * [approxBytes] 是缩过之后的**原始字节**估计值（不是 base64 长度），
 * 用来在界面上给用户一句实话（"约 300KB"），而不是让他猜。
 */
data class PickedImage(
    val dataBase64: String,
    val mimeType: String,
    val approxBytes: Int,
)

/**
 * 调起相册选一张图。
 *
 * [onResult] 收到 null 表示**取消或失败**——调用方不用区分原因，
 * 都是"这次没选到"。
 */
expect fun startImagePick()

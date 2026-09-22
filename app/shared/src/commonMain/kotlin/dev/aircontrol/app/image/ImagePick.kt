package dev.aircontrol.app.image

/**
 * 选一张图片，把**已经缩过、编好 base64** 的结果回调回来。
 *
 * ## 为什么是 expect/actual
 *
 * 相册是平台能力。和 [dev.aircontrol.app.scan.scanQrCode] 一样，
 * Kuikly 的 UI 层跨端，但选图必须每端自己实现。
 *
 * ## 为什么在**这一侧**就缩图
 *
 * 相册原图动辄 3–8MB，base64 之后还要再涨三分之一。
 * 而 daemon 的入站帧上限是 16MB —— 不缩的话**一条带图的消息就可能把上限顶穿**，
 * 表现是"发出去没反应"（连接被对端掐了）。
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

    private var pending: ((PickedImage?) -> Unit)? = null

    /** Kuikly 侧发起一次选图。 */
    fun start(onResult: (PickedImage?) -> Unit) {
        val launch = launcher
        if (launch == null) {
            onResult(null) // 宿主没注册：当作取消，不崩
            return
        }
        pending = onResult
        launch()
    }

    /** 宿主送回结果。null＝用户取消、读失败、或缩图后仍然过大。 */
    fun deliver(result: PickedImage?) {
        val callback = pending ?: return
        pending = null
        callback(result)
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
expect fun pickImage(onResult: (PickedImage?) -> Unit)

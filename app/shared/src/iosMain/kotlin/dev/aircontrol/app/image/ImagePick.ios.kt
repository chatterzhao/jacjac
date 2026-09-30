package dev.aircontrol.app.image

/**
 * iOS 侧：转交给宿主注册的启动器（与 Android 那份**同一个形状** ✓）。
 *
 * 调 `PHPickerViewController` / `UIImagePickerController`、读字节、缩图、编 base64
 * 都在宿主 App 里（Swift 那侧 ✓）—— 只有那里拿得到 UIViewController ✓。
 *
 * ⚠️ **缩图必须留在"拿到字节的那一端"** ✓（见 [ImagePick] 的 KDoc ✓）：
 * 相册原图 3–8MB ✓、base64 再涨三分之一 ✓，而Server服务端的入站帧上限是 16MB ✓ ⇒
 * 不缩的话**一条带图的消息就可能把上限顶穿** ✓，表现是"发出去没反应" ✗。
 * 所以宿主那侧**不是**把原图丢回来就完事 ✓，它得先缩到约定尺寸 ✓。
 */
actual fun startImagePick() {
    ImageBridge.start()
}

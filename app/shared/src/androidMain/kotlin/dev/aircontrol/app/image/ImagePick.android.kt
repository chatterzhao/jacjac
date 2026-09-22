package dev.aircontrol.app.image

/**
 * Android 侧：转交给宿主 Activity 注册的启动器。
 *
 * 真正调相册、读字节、缩图、编 base64 都在 `KuiklyRenderActivity` 里
 *（只有那里拿得到 Activity 与 contentResolver）。
 * 这里只做一层转发，shared 模块保持平台无关。
 */
actual fun pickImage(onResult: (PickedImage?) -> Unit) {
    ImageBridge.start(onResult)
}

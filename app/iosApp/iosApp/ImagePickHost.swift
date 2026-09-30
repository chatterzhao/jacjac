import Foundation
import UIKit
import PhotosUI
import Shared

/**
 * **iOS 侧的「选图」宿主** ✓✓（2026-09-30 加 ✓）。
 *
 * ## 为什么必须有这个文件 ✗✓
 *
 * 共享层里 `ImageBridge` 是**纯逻辑** ✓：`launcher` 由**宿主注册** ✓，
 * 选完图再 `deliver(...)` 把结果交回去 ✓。**Android 注册了** ✓
 * （`KuiklyRenderActivity` 里注册了一个 `ActivityResultLauncher` ✓），
 * 而 **iOS 侧从来没注册过** ✗✓ —— 全仓搜不到任何 `ImageBridge.launcher = …` ✓。
 *
 * ⇒ 后果：`ImageBridge.start()` 看到 `launcher == null` ✓，
 *   按设计"**当作这次没选到**"✓ ⇒ **iOS 上点「选图」没有任何反应** ✗。
 *
 * ⚠️ 这**不是**机制问题（`expect/actual` ＋ 宿主 hook 是官方认可的纯内置做法 ✓，
 * 见 `docs/DevGuide/thread-and-coroutines.md` 的"概念和术语"✓），
 * 而是**"搬了就必须接上"没做到** ✗✓ —— 共享层建好了，iOS 那一头没接线 ✓。
 *
 * ## ⚠️ 线程
 *
 * `deliver(...)` 只是给 `@Volatile` 字段赋值 ✓，**从主线程调是安全的** ✓
 * （共享层在 Kuikly 线程上 `takeResult()` ✓ 轮询取走 ✓）。
 */
@objcMembers
final class ImagePickHost: NSObject {

    /// 在 App 起来时调一次 ✓（见 `iOSApp.swift` ✓）。
    static func register() {
        ImageBridge.shared.launcher = {
            presentPicker()
        }
        // ⚠️ **留一句日志** ✗✓：光"编译过"只能证明 Swift 侧的绑定**存在** ✓，
        //   证明不了它**真在启动时执行了** ✓ ⇒ 打一行，跑一次，看日志 ✓。
        NSLog("[AirControl] ImageBridge.launcher 注册%@",
              ImageBridge.shared.launcher != nil ? "成功 ✓" : "失败 ✗（还是 null）")
    }

    private static func presentPicker() {
        // ⚠️⚠️ **同上：必须回主线程** ✗✓（2026-09-30 修 ✓）—— 调用方是 Kotlin（Kuikly 线程 ✓），
        //   而它**不是**主线程 ✗ ⇒ 直接 `present` 会在后台线程碰 UIKit ⇒ 崩 ✓（同 `ScanHost` 那次 ✓）。
        DispatchQueue.main.async {
            guard let root = topViewController() else { return }
            var config = PHPickerConfiguration()
            config.filter = .images
            config.selectionLimit = 1
            let picker = PHPickerViewController(configuration: config)
            picker.delegate = delegateKeeper
            root.present(picker, animated: true)
        }
    }

    /// `PHPickerViewController.delegate` 是 **weak** ✗ ⇒ 得自己拿住 ✓。
    private static let delegateKeeper = PickerDelegate()

    private static func topViewController() -> UIViewController? {
        let scene = UIApplication.shared.connectedScenes
            .first { $0.activationState == .foregroundActive } as? UIWindowScene
        var top = scene?.windows.first { $0.isKeyWindow }?.rootViewController
        while let presented = top?.presentedViewController { top = presented }
        return top
    }
}

/// 选完之后的处理 ✓：读字节 ⇒ base64 ⇒ 交回共享层 ✓。
private final class PickerDelegate: NSObject, PHPickerViewControllerDelegate {

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true)

        guard let provider = results.first?.itemProvider,
              provider.canLoadObject(ofClass: UIImage.self) else {
            // ⚠️ **用户取消也要 `deliver(nil)`** ✗✓ —— 否则共享层的 `landed` 一直是 false ✓，
            //   调用方会**一直等**（界面像卡住 ✓）。
            ImageBridge.shared.deliver(picked: nil)
            return
        }

        provider.loadObject(ofClass: UIImage.self) { object, _ in
            guard let image = object as? UIImage,
                  let data = image.jpegData(compressionQuality: 0.85) else {
                ImageBridge.shared.deliver(picked: nil)
                return
            }
            // ⚠️ 字段名与共享层 `PickedImage(dataBase64, mimeType, approxBytes)` **一一对应** ✓
            //   （Kotlin/Native 会把构造器导成 `PickedImage(dataBase64:mimeType:approxBytes:)` ✓）。
            let picked = PickedImage(
                dataBase64: data.base64EncodedString(),
                mimeType: "image/jpeg",
                approxBytes: Int32(data.count)
            )
            ImageBridge.shared.deliver(picked: picked)
        }
    }
}

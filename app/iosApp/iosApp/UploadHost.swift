import Foundation
import UIKit
import UniformTypeIdentifiers
import Shared

/**
 * **iOS 侧的「选文件上传」宿主** ✓✓（2026-09-30 加 ✓）。
 *
 * ## 为什么必须有它 ✗✓
 *
 * 与 `ImagePickHost.swift` 同一个病 ✓：共享层 `UploadBridge` 是"**等宿主注册**"的纯逻辑 ✓，
 * **Android 注册了** ✓（`KuiklyRenderActivity`: `UploadBridge.launcher = { … }` ✓），
 * **iOS 从来没注册过** ✗ ⇒ `UploadBridge.start()` 返回
 * "**这台设备上还没有接上文件选择器（宿主没注册）**" ✓ —— 点上传没反应 ✗✓。
 *
 * ## 与 Android 对齐的点 ✓
 *
 * - Android 用"任意类型"（`*` 斜杠 `*` ✓）⇒ 这里用 `UTType.item` ＋ `asCopy: true` ✓；
 * - Android 支持**多选** ✓ ⇒ 这里 `allowsMultipleSelection = true` ✓，
 *   选完走 `deliverAll` ✓（⚠️ **不能用 `deliver` 逐个调** ✗✓ —— 它每次都会
 *   `pending = listOf(...)` **覆盖**前面 ✓，多选时只剩最后一个 ✓）；
 * - 取消要 `deliverCancelled()` ✓（否则共享层一直等 ✓）。
 *
 * ## ⚠️ 两个必须做对的地方
 *
 * 1. **`startAccessingSecurityScopedResource()`** ✗✓：文件选择器给的是**沙箱外**的 URL ✓，
 *    不调它读出来是**空的** ✗（而且是静默的 ✓，最难查 ✓）。用完必须 `stop…` ✓。
 * 2. **`asCopy: true`** ✓：不复制的话，用户选完就把原文件改了/删了，我们读到的就没了 ✓。
 */
@objcMembers
final class UploadHost: NSObject {

    /// 在 App 起来时调一次 ✓（见 `iOSApp.swift` ✓）。
    static func register() {
        UploadBridge.shared.launcher = {
            presentPicker()
        }
        NSLog("[AirControl] UploadBridge.launcher 注册%@",
              UploadBridge.shared.launcher != nil ? "成功 ✓" : "失败 ✗（还是 null）")
    }

    private static func presentPicker() {
        // ⚠️⚠️ **同上：必须回主线程** ✗✓（2026-09-30 修 ✓）—— 调用方是 Kotlin（Kuikly 线程 ✓）。
        DispatchQueue.main.async {
            guard let root = topViewController() else { return }
            let picker = UIDocumentPickerViewController(
                forOpeningContentTypes: [UTType.item],
                asCopy: true
            )
            picker.allowsMultipleSelection = true
            picker.delegate = delegateKeeper
            root.present(picker, animated: true)
        }
    }

    private static let delegateKeeper = UploadDelegate()

    private static func topViewController() -> UIViewController? {
        let scene = UIApplication.shared.connectedScenes
            .first { $0.activationState == .foregroundActive } as? UIWindowScene
        var top = scene?.windows.first { $0.isKeyWindow }?.rootViewController
        while let presented = top?.presentedViewController { top = presented }
        return top
    }
}

private final class UploadDelegate: NSObject, UIDocumentPickerDelegate {

    func documentPicker(_ controller: UIDocumentPickerViewController,
                        didPickDocumentsAt urls: [URL]) {
        // ⚠️ **类型要写全** ✗✓：Kotlin 的 `Pair<String, ByteArray>` 在 Swift 侧是
        //   `KotlinPair<NSString, KotlinByteArray>` ✓ —— 用 `[Any]` 编译器直接拒绝 ✓
        //   （实测报 "requires that 'String' be a class type" ✓，照它改就对 ✓）。
        var files: [KotlinPair<NSString, KotlinByteArray>] = []
        for url in urls {
            // ⚠️ 不调这个，沙箱外的 URL 读出来是空的 ✗（见 KDoc 第 1 条 ✓）
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            guard let data = try? Data(contentsOf: url) else { continue }
            // 复用 ObjC 那侧的现成桥 ✓（`KotlinBytes.h` ✓，ObjC 头由桥接头带进来 ✓）
            let name = url.lastPathComponent
            files.append(KotlinPair(first: name as NSString, second: ACKotlinBytesFromData(data)))
        }
        if files.isEmpty {
            UploadBridge.shared.deliverCancelled()
        } else {
            UploadBridge.shared.deliverAll(files: files)
        }
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        // ⚠️ **取消也要说一声** ✗✓，否则共享层一直等（界面像卡住 ✓）
        UploadBridge.shared.deliverCancelled()
    }
}

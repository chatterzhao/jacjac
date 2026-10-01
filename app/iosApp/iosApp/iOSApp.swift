import SwiftUI
// ⚠️ 必须 import：`DeepLinkIOSKt` 来自共享层（Gradle 的 baseName = "Shared" ✓）
import Shared

/**
 * iOS Client客户端的入口 ✓。
 *
 * ⚠️ 与 Android 那边**不是同一套宿主** ✗（Android 是 Activity ＋ KuiklyRenderView ✓；
 * iOS 这边是 SwiftUI ＋ `UIViewControllerRepresentable` ✓），
 * 但**两边跑的是同一份 Kuikly 页面** ✓（`app/shared` 里的 `@Page("console")` ✓）。
 */
@main
struct AirControlApp: App {

    init() {
        // ⚠️ **宿主 hook 必须在这里接上** ✗✓（2026-09-30 加 ✓）：
        //   共享层的 `ImageBridge` 是"**等宿主注册**"的纯逻辑 ✓ ——
        //   **Android 注册了** ✓、**iOS 从来没注册过** ✗ ⇒ iOS 上点「选图」没有任何反应 ✓。
        //   详见 `ImagePickHost.swift` 的说明 ✓。
        ImagePickHost.register()
        // 同上：`UploadBridge` 也是「等宿主注册」的纯逻辑 ✓（Android 注册了、iOS 没有 ✗）
        UploadHost.register()
        // 同上：`ScanBridge` 同样是「等宿主注册」✓（Android 注册了、iOS 没有 ✗）
        ScanHost.register()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                    // ⚠️ **深链入口** ✓✓（2026-09-30 加 ✓）：`aircontrol://connect?host=…&port=…#pin=…`
                    //   ⇒ 交给**共享层**（`deliverDeepLinkFromHost` ✓）——
                    //   线程规矩（Kuikly 的 context 线程 ✓）留在共享层一处 ✓，
                    //   这里只负责**把字符串交上去** ✓。与 Android 的 onNewIntent 对称 ✓。
                    .onOpenURL { url in
                        DeepLinkIOSKt.deliverDeepLinkFromHost(uri: url.absoluteString)
                    }
        }
    }
}

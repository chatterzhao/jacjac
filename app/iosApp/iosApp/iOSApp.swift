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

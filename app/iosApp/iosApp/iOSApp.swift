import SwiftUI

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
        }
    }
}

import Foundation
import SwiftUI

/**
 * 把 Kuikly 的 `KuiklyRenderViewController`（ObjC ✓）包成 SwiftUI 能用的视图 ✓。
 *
 * ⚠️ 这是**照 Kuikly 官方 iOS 样板**来的 ✓（`references/deepseek-harness-mobile/iosApp` ✓）——
 * 21 行，不多不少 ✓。改它之前先想清楚为什么要偏离官方样例 ✗。
 */
struct KuiklyRenderViewPage: UIViewControllerRepresentable {
    var pageName: String
    var data: [String: Any]

    func makeUIViewController(context: Context) -> UINavigationController {
        let vc = KuiklyRenderViewController(pageName: pageName, pageData: data)
        return UINavigationController(rootViewController: vc)
    }

    func updateUIViewController(_ uiViewController: UINavigationController, context: Context) {}
}

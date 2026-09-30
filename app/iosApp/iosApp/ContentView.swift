import SwiftUI
import Shared

/**
 * 首页 ＝ 直接进 Kuikly 那个 `console` 页面 ✓。
 *
 * ⚠️ `import Shared` 里的 **`Shared`** 就是 Gradle 侧的 `baseName` ✓
 *（`app/shared/build.gradle.kts` 里 `baseName = "Shared"` ✓）—— **两边必须一致** ✗，
 * 改一个就得改另一个 ✓。
 */
struct ContentView: View {
    var body: some View {
        // ⚠️ `pageName` 必须与 shared 里 `@Page("console")` 的**字符串完全一致** ✗✓
        //（见 `ConsolePage.kt` ✓；Android 侧也钉着同一个名字 ✓ —— 三处一起改才成立 ✓）。
        KuiklyRenderViewPage(pageName: "console", data: [:])
            .ignoresSafeArea()
    }
}

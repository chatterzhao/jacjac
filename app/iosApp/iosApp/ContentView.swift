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
        // ⚠️⚠️ **不要 `.ignoresSafeArea()`** ✗✓（2026-09-30 修 ✓）——
        //
        // 原来这里有这一行 ✓，于是 Kuikly 界面**铺满整屏** ✗：
        // · **顶部压在状态栏/灵动岛下面** ✗ —— 实测截图里，
        //   应用自己的「已连接」和**系统时钟**「07:54」**撞在同一行** ✓（铁证 ✓）；
        // · **底部两排键帽一直排到 y≈1853/1904** ✗ ⇒ 贴着/压住**底部小白条** ✓。
        //
        // ⚠️ **Android 那边没这个问题** ✓（对照过 ✓）：`targetSdk = 34` ✓
        // ⇒ **不被强制 edge-to-edge**（那是 targetSdk 35 ＋ Android 15 ✓），
        // 清单里也没有全屏/透明系统栏 ✗ ⇒ **系统自动把内容避开** ✓。
        // ⇒ 所以这处**只有 iOS 要改** ✓，别顺手把 Android 也动了 ✗。
        //
        // ⚠️ 底色必须显式给 ✗✓：不铺满之后，安全区那两条会露出**窗口底色** ✓
        //（默认可能是白的 ⇒ 深色应用上就是两条白边 ✗）。
        // 这里给的是与 Kuikly 页面底色一致的深色 ✓。
        // ⚠️⚠️ **恢复 `.ignoresSafeArea()`** ✗✓（2026-09-30 改回来 ✓）—— 这才是 Kuikly 的预期 ✓。
        //
        // 过程 ✓（值得记 ✓）：这里原来是 `.ignoresSafeArea()` ✓，界面就**压在状态栏和小白条上**
        //（截图铁证：应用自己的「已连接」和系统时钟「07:54」撞在同一行 ✓）。
        // 我先用"去掉它、让原生避开"修好了 ✓（肉眼验证过 ✓）—— **但那是权宜之计** ✗。
        //
        // **正解**（查官方文档后 ✓）：Kuikly 要的是**原生铺满** ＋ **页面侧用
        // `pagerData.safeAreaInsets` 让开** ✓（见 `docs/DevGuide/page-data.md:68` ✓，
        // 以及 `ConsolePage.kt` 根节点的 padding ✓）。
        // ⇒ 铺满 + 页面让开 ＝ **底色到边、内容不压系统栏** ✓✓（比权宜之计更好看 ✓）。
        //
        // ⚠️ **必须与下面两处同时成立** ✗✓，缺一不可：
        //   · `ConsolePage.kt` 根节点把 `safeAreaInsets` 加进 padding ✓；
        //   · Android `KuiklyRenderActivity.setupImmersiveMode()`（同样铺满 ✓）。
        //   只恢复这一行、页面没改 ⇒ **又压回状态栏上** ✗。
        KuiklyRenderViewPage(pageName: "console", data: [:])
            .ignoresSafeArea()
    }
}

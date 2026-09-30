#import <UIKit/UIKit.h>
// ⚠️ **别写成 `#import <OpenKuiklyIOSRender/…>`** ✗✓（2026-09-30 我又踩了一次 ✓）：
// SPM 用的是 umbrella modulemap ✓，**根本没有** `OpenKuiklyIOSRender/` 这个目录 ✗
// ⇒ 那种写法必然 `file not found` ✓（CocoaPods 时代才能那么写 ✓）。
@import OpenKuiklyIOSRender;

/**
 * Kuikly 里那个 `AirScreen` 组件的 **iOS 版**（当前是**占位实现** ✗✓，2026-09-30 加 ✓）。
 *
 * 与 `AirTerminal` 是**一对** ✓：Kuikly 按类名反射找视图 ✓，
 * **两个都缺不得** ✗✓ —— 只补一个，页面渲染到另一个时照样崩 ✓（所以一起加 ✓）。
 *
 * ⚠️ 现在它**不显示任何画面** ✗ —— 真画面要接自持 WebSocket（Android 侧是 `AirScreenRenderView` ✓，
 * 1232 行 ✓）。这里只把收到的属性回显出来 ✓，为的是**先把链路跑通** ✓。
 */
@interface AirScreen : UIView <KuiklyRenderViewExportProtocol>
@end

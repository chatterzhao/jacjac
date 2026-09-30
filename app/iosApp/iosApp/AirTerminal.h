#import <UIKit/UIKit.h>
// ⚠️ **别写成 `#import <OpenKuiklyIOSRender/…>`** ✗✓（2026-09-30 我又踩了一次 ✓）：
// SPM 用的是 umbrella modulemap ✓，**根本没有** `OpenKuiklyIOSRender/` 这个目录 ✗
// ⇒ 那种写法必然 `file not found` ✓（CocoaPods 时代才能那么写 ✓）。
@import OpenKuiklyIOSRender;

/**
 * Kuikly 里那个 `AirTerminal` 组件的 **iOS 版**（当前是**占位实现** ✗✓，2026-09-30 加 ✓）。
 *
 * ## 为什么现在才有它
 *
 * Kuikly iOS 是**按类名反射**找原生视图的 ✓（`KuiklyRenderLayerHandler.mm` ✓）：
 * ```objc
 * renderViewHandler = [[KRClassFromString(viewName) alloc] init];
 * if ([renderViewHandler isKindOfClass:[UIView class]] &&
 *     [renderViewHandler conformsToProtocol:@protocol(KuiklyRenderViewExportProtocol)]) { … }
 * else { NSAssert(NO, @"创建View组件失败 ViewName:%@ 找不到对应View实现", viewName); }
 * ```
 * ⇒ **没有这个类，页面一渲染到它就整个崩** ✗✓ ——
 * 而那正是"iOS 连上之后立刻退回主屏"的原因 ✓
 *（`'创建View组件失败 ViewName:AirTerminal 找不到对应View实现'` ✓）。
 *
 * ## ⚠️ 现在它**不是**真终端 ✗
 *
 * **Android 那边**的终端是真家伙 ✓（vendored 的 Termux 终端模拟器 ✓，**是 Java** ✗ ⇒ iOS 抄不了 ✓）。
 * 这里目前只把**收到的文字原样显示出来** ✓ —— 目的是让整条链路（连接 → 配对 → 页面 → 数据）
 * **先跑通** ✓，而不是让人以为终端已经能用了 ✗。**真终端是下一步的正事** ✓。
 */
@interface AirTerminal : UIView <KuiklyRenderViewExportProtocol>
@end

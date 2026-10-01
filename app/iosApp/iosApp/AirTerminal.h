#import <UIKit/UIKit.h>
@import OpenKuiklyIOSRender;

/**
 * Kuikly 里 `AirTerminal` 组件的 **iOS 版**（2026-09-30 ✓）。
 *
 * ## 职责（与 Android 版一致 ✓，见 `docs/terminal-pipe-design.md` §5.1）
 *
 * **字节不走 Kuikly 的属性/方法通道** ✗（Kuikly 的 View 方法传不了二进制 ✓）——
 * 这个视图**自持一条到 daemon `/term` 的 WebSocket** ✓，收字节、显示、发按键全在原生侧 ✓
 *（这也是 ttyd 的模型 ✓：终端组件自己管自己的 socket ✓）。
 *
 * ## ⚠️ 与 Android 版的差距（如实写 ✗）
 *
 * Android 侧用的是 **vendored 的 Termux 终端模拟器** ✓（完整 ANSI ✓、备用屏 ✓、光标 ✓、复制模式 ✓），
 * 而它**是 Java** ✗ ⇒ iOS 抄不了 ✓。
 * 现在这一版是**够用的第一版** ✓：
 *   · ✓ 真的连 `/term`（凭 `deviceId` ＋ `token` ✓）
 *   · ✓ 真的显示远端输出（等宽字体 ＋ 自动滚到底 ✓）
 *   · ✓ 能发按键（`key` 方法 ＋ 点终端唤起键盘 ✓）
 *   · ✗ **不做完整 ANSI 渲染**（只把转义序列剥掉 ✓ —— 没有颜色、没有光标定位、没有备用屏）
 *   · ✗ 不做鼠标/触摸映射、不做复制模式
 * ⇒ **能用，但不是完整终端** ✓。完整版是下一步 ✓。
 */
@interface AirTerminal : UIView <KuiklyRenderViewExportProtocol, UITextViewDelegate>

/** Kuikly 注入的根视图 ✓（事件靠它回传 ✓，见 `KuiklyRenderLayerHandler` 里的 `setHr_rootView:` ✓）。 */
@property (nonatomic, weak) KuiklyRenderView *hr_rootView;
@end

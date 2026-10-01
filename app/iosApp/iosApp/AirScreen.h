#import <UIKit/UIKit.h>
@import OpenKuiklyIOSRender;
// ⚠️⚠️ **必须导入 `Shared`** ✗✓（2026-09-30 拽回共有层时才需要 ✓）：
// 那些 `SharedScreenGeometry` / `SharedScreenInputMessages` 是 **Kotlin 侧编译出来的类** ✓，
// 纯 ObjC 文件不导入就**一个都看不见** ✓（实测报 `use of undeclared identifier` ✓，
// 而且会**连带**把它后面的变量也报成"未声明" ✗ —— 看着像两个错，其实是同一个 ✓）。
@import Shared;

/**
 * Kuikly 里 `AirScreen` 组件的 **iOS 版**（2026-09-30 ✓）。
 *
 * ## 它干什么
 *
 * 和 `AirTerminal` 一样的形状 ✓：**自持一条到 daemon `/screen` 的 WebSocket** ✓，
 * 字节不走 Kuikly 的属性/方法通道 ✗（那条通道传不了二进制 ✓）。
 * 收到的是**分块增量帧** ✓（只发改动的块 ✓ —— 这是省流量的全部依据 ✓），
 * 这里把块贴到一张画布上 ✓ 再显示 ✓。
 *
 * ## 帧格式（与 `ScreenStreamer.pack` 一字不差 ✓）
 *
 * ```
 * [4 字节大端 header 长度][JSON header][载荷]
 * header = { seq, full, width, height, encoding, tiles: [ {x,y,w,h,off,len} ] }
 * ```
 * 每块是一段 **JPEG 字节** ✓，位置是 `载荷[off ..< off+len]` ✓。
 *
 * ## ⚠️ 必须容忍【0 块帧】✗✓
 *
 * Server服务端在**画面静止**时会定期发一个**没有块的帧**当心跳 ✓
 *（2026-09-30 加 ✓，为了治"看一会儿就断"✓ —— 见 daemon 的 `ScreenStreamer.keepAlive` ✓）。
 * ⇒ **0 块不是错误** ✓，是"我还活着、画面没变" ✓ —— 别把它当坏帧丢掉整条连接 ✗。
 */
@interface AirScreen : UIView <KuiklyRenderViewExportProtocol>

@property (nonatomic, weak) KuiklyRenderView *hr_rootView;
@end

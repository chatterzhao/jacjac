//
//  AirClipboardModule.h
//  AirControl —— Client客户端 的 Kuikly 自定义 Module（剪贴板）
//
//  ⚠️ **类名【必须】和 Kuikly 侧的 `moduleName()` 一模一样** ✗✓：
//  Kuikly 在 iOS 上**按类名动态创建**这个 Module ✓，名字对不上就是「什么都不发生」✗。
//
//  ⚠️ **刻意带 `Air` 前缀** ✗✓：官方在别的平台有 `WXClipboardModule` ✓，
//  而 ObjC 的类名是**全局**的 ✗（通知那次撞过官方的 `KRNotifyModule` ✓）。
//
//  Kuikly 侧那一份：`app/shared/src/commonMain/.../clip/ClipboardModule.kt` ✓
//

#import <Foundation/Foundation.h>
#import "KRBaseModule.h"

NS_ASSUME_NONNULL_BEGIN

/** 把一段文本放进系统剪贴板。方法名 `copyText` 与 Kuikly 侧一字不差 ✓。 */
@interface AirClipboardModule : KRBaseModule

@end

NS_ASSUME_NONNULL_END

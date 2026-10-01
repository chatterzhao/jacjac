//
//  AirNotifyModule.h
//  AirControl —— Client客户端 的 Kuikly 自定义 Module
//
//  ⚠️ **类名【必须】和 Kuikly 侧的 `moduleName()` 一模一样** ✗✓：
//  Kuikly 在 iOS 上是**按类名动态创建**这个 Module 的 ✓，
//  名字对不上时行为是「什么都不发生」✗ —— 那正是要治的那个病 ✓。
//
//  Kuikly 侧那一份：`app/shared/src/commonMain/.../notify/NotifyModule.kt` ✓
//

#import <Foundation/Foundation.h>
#import "KRBaseModule.h"

NS_ASSUME_NONNULL_BEGIN

/** 去要一次通知权限。方法名 `askPermission` 与 Kuikly 侧一字不差 ✓。 */
@interface AirNotifyModule : KRBaseModule

@end

NS_ASSUME_NONNULL_END

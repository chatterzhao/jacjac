//
//  AirNotifyModule.m
//  AirControl —— Client客户端 的 Kuikly 自定义 Module（通知权限）
//
//  ## 它替掉了什么 ✗
//
//  原来 iOS 这条路上是「`expect/actual` ＋ 一句 `NotifyBridge.ask()`」✗ ——
//  而那个 Bridge 是**等宿主注册**的 ✓，**iOS 宿主从来没注册过** ✗
//  ⇒ **iOS 上它是个空操作** ✗✓（后来在 `QrScan.ios.kt` 里就地补上 ✓，提交 `052dd0cb` ✓）。
//
//  ⇒ 现在按官方做法 ✓：**Kuikly 侧继承 `Module` ✓、Native 侧靠【同名类】接上** ✓ ——
//  **名字就是那份契约** ✓，漏了是**一眼能看出来**的 ✓（Kuikly 侧取不到会喊一声 ✓）。
//
//  ## ⚠️ 两条硬规矩 ✗
//
//  1. **类名 ＝ Kuikly 侧的 `moduleName()` ＝ `AirNotifyModule`** ✓（iOS 按类名动态创建 ✓）；
//  2. **方法名 ＝ Kuikly 侧的 `methodName` ＝ `askPermission`** ✓，**参数固定 `NSDictionary`** ✓。
//
//  ## 为什么只做"请求"、不做"读状态" ✗
//
//  「通知有没有被系统关掉」是**另一件事** ✓（`Notify.ios.kt` 里读 `getNotificationSettings` ✓）。
//  **这个模块只有一个职责：去要一次** ✓。混在一起两边的语义都会变糊 ✓。
//

#import "AirNotifyModule.h"
#import <UserNotifications/UserNotifications.h>

@implementation AirNotifyModule

/**
 * 去要一次通知权限 ✓。
 *
 * ⚠️ **系统只弹一次** ✓：之后无论同意与否都不再弹 ✓
 * ⇒ 调用方要自己记住"问过了"（Kuikly 侧 `ConsolePage` 的 `notifyAskedOnce` ✓ 正是干这个的 ✓）。
 */
- (void)askPermission:(NSDictionary *)args {
    UNAuthorizationOptions opts = UNAuthorizationOptionAlert |
                                  UNAuthorizationOptionSound |
                                  UNAuthorizationOptionBadge;
    [[UNUserNotificationCenter currentNotificationCenter]
        requestAuthorizationWithOptions:opts
                      completionHandler:^(BOOL granted, NSError * _Nullable error) {
        // ⚠️ **结果不往 Kuikly 回** ✗ —— 这个 API 的语义就是"去要一次" ✓，
        //   想知道结果是另一件事（去读授权状态 ✓）。
        // ⚠️ 但**失败要留痕** ✗✓：不然"请求没发出去"和"用户没理"长得一模一样 ✓
        //   —— 那正是本仓反复吃过的那类亏 ✓。
        if (error != nil) {
            NSLog(@"[AirControl] 请求通知权限失败：%@", error.localizedDescription);
        } else {
            NSLog(@"[AirControl] 通知权限请求已发出（granted=%d）", (int)granted);
        }
    }];
}

@end

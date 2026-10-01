//
//  AirClipboardModule.m
//  AirControl —— Client客户端 的 Kuikly 自定义 Module（剪贴板）
//
//  ## 它替掉了什么 ✗
//
//  原来 iOS 这条路上是「`expect/actual` ＋ 一句 `ClipboardBridge`」✗，
//  而那座桥**存在的唯一理由是"Android 要一个 Context"** ✓ ——
//  **iOS 这边【根本不需要它】** ✗✓（`UIPasteboard` 直接就能用 ✓）。
//
//  ⇒ 现在按官方做法 ✓：**Kuikly 侧继承 `Module` ✓、Native 侧靠【同名类】接上** ✓。
//
//  ## ⚠️ 两条硬规矩 ✗
//
//  1. **类名 ＝ Kuikly 侧的 `moduleName()` ＝ `AirClipboardModule`** ✓；
//  2. **方法名 ＝ Kuikly 侧的 `methodName` ＝ `copyText`** ✓，**参数固定 `NSDictionary`** ✓。
//
//  ## ⚠️ 主线程这条【由 Kuikly 保证** ✓**】
//
//  Kuikly 侧用的是 `asyncToNativeMethod` ✓ ⇒ **这个方法体【一定在主线程** ✓**】**
//  ⇒ `UIPasteboard` 可以放心碰 ✓ —— **不用再自己 `onMainThread`** ✓
//（老 `Clipboard.ios.kt` 里那层是自己加的 ✓，因为那边的调用点不保证线程 ✓）。
//

#import "AirClipboardModule.h"
#import <UIKit/UIKit.h>

@implementation AirClipboardModule

- (void)copyText:(NSDictionary *)args {
    // ⚠️ **键名和 Kuikly 侧的 `KEY_TEXT` 一字不差** ✓。
    NSString *text = args[@"text"];
    if (![text isKindOfClass:[NSString class]] || text.length == 0) {
        // ⚠️ **参数不对要【说出来】** ✗✓ ——
        // 老桥在这里是「静默失败」✗，于是"没复制上"和"复制上了"**在界面上长得一模一样** ✓。
        NSLog(@"[AirControl] AirClipboardModule：参数里没有可用的 text（args=%@）", args);
        return;
    }
    [UIPasteboard generalPasteboard].string = text;
}

@end

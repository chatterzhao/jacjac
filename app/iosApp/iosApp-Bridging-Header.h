//
// Swift 与 ObjC 之间的桥 ✓。
//
// ⚠️ **只要 Swift 里用到 ObjC 的类，就必须在这儿 #import** ✗✓ ——
// 否则 `KuiklyRenderViewPage.swift` 里的 `KuiklyRenderViewController` 直接"找不到类型" ✗。
//
#import "KuiklyRenderViewController.h"

// ⚠️ **`KotlinBytes.h` 也要带进来** ✗✓（2026-09-30 加 ✓）：
//   Swift 侧要把文件字节交给 Kotlin（`UploadBridge.deliverAll` ✓），
//   而 `NSData ⇄ SharedKotlinByteArray` 的转换只有 ObjC 那份实现 ✓
//   （`ACKotlinBytesFromData` ✓）⇒ 不带进来 Swift 就"找不到符号" ✓。
#import "KotlinBytes.h"

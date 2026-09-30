import CoreGraphics
import Foundation

// **在屏幕某个点上真点一下** ✓✓（2026-09-26 加）。
// 为什么要它 ✗：computer use 的 click 有时会走 AX 路径 ✗（回报"pressed the background element"✓），
// 对 **Swing 自绘的界面**根本点不到 ✓ —— 实测在Server服务端窗口的按钮上连续失败两次 ✓。
// 走 CGEvent 那条路是**已经被验证可用**的 ✓（同 `moveprobe` ✓）。
//
// 用法：./click-at <x> <y>      # 屏幕**点**坐标（不是像素 ✓；Retina 上是像素的一半 ✓）
let args = CommandLine.arguments
guard args.count >= 3, let x = Double(args[1]), let y = Double(args[2]) else {
    print("用法：click-at <x> <y>   # 屏幕点坐标")
    exit(2)
}
let pt = CGPoint(x: x, y: y)
let before = CGEvent(source: nil)?.location ?? .zero
print("BEFORE \(Int(before.x)),\(Int(before.y))")
for (type, button) in [(CGEventType.mouseMoved, CGMouseButton.left),
                       (CGEventType.leftMouseDown, CGMouseButton.left),
                       (CGEventType.leftMouseUp, CGMouseButton.left)] {
    CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: pt, mouseButton: button)?.post(tap: .cghidEventTap)
    usleep(60_000)
}
usleep(200_000)
let after = CGEvent(source: nil)?.location ?? .zero
print("AFTER \(Int(after.x)),\(Int(after.y))")
print("CLICKED \(Int(pt.x)),\(Int(pt.y)) MOVED \(before != after)")

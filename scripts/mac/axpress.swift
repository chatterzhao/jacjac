import ApplicationServices
import AppKit

// **按标题找到按钮并 AXPress 它** ✓✓（2026-09-26 加）。
// 为什么要它 ✗：computer use 的 click 对 Swing 自绘界面会走 AX 路径 ✗（回报"按到背景元素"✓），
// 而它按 element_index 又要求 snapshot_id ✓（markdown 树里拿不到 ✗）。
// 这条路是**辅助功能客户端的标准做法** ✓：找元素 → `AXUIElementPerformAction(kAXPress)` ✓，
// 不依赖鼠标坐标 ✓、不依赖窗口是否在前台 ✓✓。
//
// 用法：./axpress <pid> <按钮标题>
func attr(_ el: AXUIElement, _ n: String) -> CFTypeRef? {
    var v: CFTypeRef?
    return AXUIElementCopyAttributeValue(el, n as CFString, &v) == .success ? v : nil
}
func find(_ el: AXUIElement, _ want: String, _ depth: Int) -> AXUIElement? {
    if depth > 16 { return nil }
    let role = attr(el, kAXRoleAttribute as String) as? String ?? ""
    let title = attr(el, kAXTitleAttribute as String) as? String ?? ""
    if role == "AXButton" && title == want { return el }
    if let kids = attr(el, kAXChildrenAttribute as String) as? [AXUIElement] {
        for k in kids { if let f = find(k, want, depth + 1) { return f } }
    }
    return nil
}
let args = CommandLine.arguments
guard args.count >= 3, let pid = pid_t(args[1]) else { print("用法：axpress <pid> <按钮标题>"); exit(2) }
let want = args[2]
let ax = AXUIElementCreateApplication(pid)
// 把该 app 的所有窗口都找一遍 ✓（按钮可能在非聚焦窗口里 ✓）
var roots: [AXUIElement] = [ax]
if let wins = attr(ax, kAXWindowsAttribute as String) as? [AXUIElement] { roots = wins + [ax] }
for r in roots {
    if let b = find(r, want, 0) {
        let rc = AXUIElementPerformAction(b, kAXPressAction as CFString)
        print("PRESSED [\(want)] rc=\(rc.rawValue)（0 = 成功 ✓）")
        exit(rc == .success ? 0 : 1)
    }
}
print("NOT_FOUND [\(want)]")
exit(3)

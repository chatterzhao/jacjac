import ApplicationServices
import AppKit

// macOS 版的"记事本自读" ✓✓：问目标 App 自己"你的文本框里是什么" ✓
// —— 不靠剪贴板、不靠肉眼 ✓（和 Windows 那次 nptext.ps1 的 WM_GETTEXT 同理 ✓）。
func attr(_ el: AXUIElement, _ name: String) -> CFTypeRef? {
    var v: CFTypeRef?
    return AXUIElementCopyAttributeValue(el, name as CFString, &v) == .success ? v : nil
}
func pidOf(_ bundle: String) -> pid_t? {
    NSWorkspace.shared.runningApplications.first { $0.bundleIdentifier == bundle }?.processIdentifier
}
func findTextArea(_ el: AXUIElement, _ depth: Int = 0) -> AXUIElement? {
    if depth > 12 { return nil }
    let role = attr(el, kAXRoleAttribute as String) as? String ?? ""
    if role == "AXTextArea" || role == "AXTextField" { return el }
    if let kids = attr(el, kAXChildrenAttribute as String) as? [AXUIElement] {
        for k in kids { if let f = findTextArea(k, depth + 1) { return f } }
    }
    return nil
}
guard let pid = pidOf("com.apple.TextEdit") else { print("NO_TEXTEDIT"); exit(1) }
let ax = AXUIElementCreateApplication(pid)
guard let winRef = attr(ax, kAXFocusedWindowAttribute as String) else { print("NO_WINDOW"); exit(2) }
let win = winRef as! AXUIElement
var pos = CGPoint.zero, size = CGSize.zero
if let p = attr(win, kAXPositionAttribute as String) { AXValueGetValue(p as! AXValue, .cgPoint, &pos) }
if let s = attr(win, kAXSizeAttribute as String) { AXValueGetValue(s as! AXValue, .cgSize, &size) }
print("WINDOW x=\(Int(pos.x)) y=\(Int(pos.y)) w=\(Int(size.width)) h=\(Int(size.height))")
if let ta = findTextArea(win) {
    let txt = attr(ta, kAXValueAttribute as String) as? String ?? ""
    print("TEXT_LEN=\(txt.count)")
    print("TEXT=[\(txt)]")
} else {
    print("NO_TEXTAREA")
}

// 截图里的文字 → 坐标（macOS Vision OCR）。
//
// 为什么需要它（2026-10-25，AI 视觉 E2E）：
//   这个 App 是 Kuikly 自绘，`axe describe-ui` 只给一个 AXGroup（没有控件）。
//   ⇒ 想"按文字点"就只能从截图里找字。手算坐标已经栽过：键盘提示行一出现，
//     底部按键行整体挪 ~33pt，点同一个坐标会落到隔壁键。
//   ⇒ 用系统 OCR 找字，再用 **字的位置** 点，就不怕布局漂移。
//
// 输出（每行一条，TAB 分隔，坐标是**截图像素**、左上原点）：
//   text\tx\ty\tw\th\tconfidence
//
// 用法：swiftc -O scripts/mac/ocr.swift -o /tmp/ac-ocr && /tmp/ac-ocr shot.png
import Foundation
import Vision
import AppKit

guard CommandLine.arguments.count >= 2 else {
    FileHandle.standardError.write("用法：ocr <图片路径>\n".data(using: .utf8)!)
    exit(2)
}
let path = CommandLine.arguments[1]
guard let img = NSImage(contentsOfFile: path),
      let cg = img.cgImage(forProposedRect: nil, context: nil, hints: nil) else {
    FileHandle.standardError.write("读不到图片：\(path)\n".data(using: .utf8)!)
    exit(3)
}
let W = CGFloat(cg.width)
let H = CGFloat(cg.height)

let req = VNRecognizeTextRequest()
req.recognitionLevel = .accurate
// 界面是中文为主，夹着英文/数字（端口、IP、版本号）✓
req.recognitionLanguages = ["zh-Hans", "en-US"]
// ⚠️ 关掉语言纠正：它会把 IP / 端口 / 会话名"纠正"成常见词 ✗
req.usesLanguageCorrection = false

let handler = VNImageRequestHandler(cgImage: cg, options: [:])
do {
    try handler.perform([req])
} catch {
    FileHandle.standardError.write("OCR 失败：\(error)\n".data(using: .utf8)!)
    exit(4)
}

for obs in (req.results ?? []) {
    guard let c = obs.topCandidates(1).first else { continue }
    let b = obs.boundingBox                     // 归一化，原点在左下
    let x = b.minX * W
    let y = (1.0 - b.maxY) * H                  // 转成左上原点
    let w = b.width * W
    let h = b.height * H
    let t = c.string
        .replacingOccurrences(of: "\t", with: " ")
        .replacingOccurrences(of: "\n", with: " ")
    print(String(format: "%@\t%.1f\t%.1f\t%.1f\t%.1f\t%.2f", t, x, y, w, h, c.confidence))
}

import CoreGraphics
let p = CGEvent(source: nil)?.location ?? .zero
print("CURSOR \(Int(p.x)),\(Int(p.y))")

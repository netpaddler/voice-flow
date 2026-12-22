// Draws Resources/AppIcon.icns with the same mic as the Android icon. Run: swift make-icon.swift
import AppKit

let set = FileManager.default.temporaryDirectory.appendingPathComponent("AppIcon.iconset")
try FileManager.default.createDirectory(at: set, withIntermediateDirectories: true)
for size in [16, 32, 128, 256, 512] {
    for scale in [1, 2] {
        let px = size * scale
        let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil, pixelsWide: px, pixelsHigh: px, bitsPerSample: 8, samplesPerPixel: 4,
            hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
        NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
        let c = NSGraphicsContext.current!.cgContext
        c.scaleBy(x: CGFloat(px) / 1024, y: CGFloat(px) / 1024)
        c.setFillColor(CGColor(red: 0x1E / 255, green: 0x3A / 255, blue: 0x5F / 255, alpha: 1))
        c.addPath(CGPath(roundedRect: CGRect(x: 100, y: 100, width: 824, height: 824), cornerWidth: 185, cornerHeight: 185, transform: nil))
        c.fillPath()
        // Android's 108 unit canvas, flipped, with the mic centered and enlarged.
        c.translateBy(x: 512, y: 512)
        c.scaleBy(x: 10.5, y: -10.5)
        c.translateBy(x: -54, y: -53.5)
        c.setFillColor(.white)
        c.setStrokeColor(.white)
        c.setLineWidth(4)
        c.setLineCap(.round)
        c.addPath(CGPath(roundedRect: CGRect(x: 45, y: 30, width: 18, height: 33), cornerWidth: 9, cornerHeight: 9, transform: nil))
        c.fillPath()
        c.addArc(center: CGPoint(x: 54, y: 52), radius: 15, startAngle: 0, endAngle: .pi, clockwise: false)
        c.strokePath()
        c.move(to: CGPoint(x: 54, y: 67)); c.addLine(to: CGPoint(x: 54, y: 76))
        c.move(to: CGPoint(x: 46, y: 77)); c.addLine(to: CGPoint(x: 62, y: 77))
        c.strokePath()
        let name = "icon_\(size)x\(size)\(scale == 2 ? "@2x" : "").png"
        try rep.representation(using: .png, properties: [:])!.write(to: set.appendingPathComponent(name))
    }
}
let tool = Process()
tool.executableURL = URL(fileURLWithPath: "/usr/bin/iconutil")
tool.arguments = ["-c", "icns", set.path, "-o", "Resources/AppIcon.icns"]
try tool.run()
tool.waitUntilExit()

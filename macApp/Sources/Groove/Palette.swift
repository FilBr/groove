import AppKit
import SwiftUI

/// Colours derived from a cover: a vivid accent and a dark tint for surfaces.
struct Palette: Equatable, @unchecked Sendable {
    /// The cover's own accent; `accent` gives the one picked in Settings → Appearance instead, if any.
    let artAccent: NSColor
    let background: NSColor

    init(accent: NSColor, background: NSColor) {
        artAccent = accent
        self.background = background
    }

    var accent: NSColor { Appearance.shared.accent ?? artAccent }

    static let fallback = Palette(
        accent: NSColor(srgbRed: 0.95, green: 0.52, blue: 0.32, alpha: 1),
        background: NSColor(srgbRed: 0.22, green: 0.09, blue: 0.28, alpha: 1)
    )

    var accentColor: Color { Color(nsColor: accent) }
    var backgroundColor: Color { Color(nsColor: background) }

    var onAccent: Color {
        let c = accent.usingColorSpace(.sRGB) ?? accent
        let luminance = 0.2126 * c.redComponent + 0.7152 * c.greenComponent + 0.0722 * c.blueComponent
        return luminance > 0.55 ? .black : .white
    }

    /// 3x3 mesh colours: dark edges, a glow of the accent in the middle, like the sign-in backdrop.
    var meshColors: [Color] {
        let dark = Self.tone(background, hueShift: 0, saturation: 1.1, brightness: 0.5)
        let base = Self.tone(background, hueShift: 0, saturation: 1.3, brightness: 1.4)
        let shifted = Self.tone(background, hueShift: 0.07, saturation: 1.4, brightness: 1.8)
        let dim = Self.tone(artAccent, hueShift: -0.05, saturation: 1.1, brightness: 0.55)
        let glow = Self.tone(artAccent, hueShift: 0, saturation: 1.15, brightness: 0.95)
        return [dark, shifted, dark,
                dim, glow, base,
                dark, dim, dark]
    }

    private static func tone(_ color: NSColor, hueShift: CGFloat, saturation: CGFloat, brightness: CGFloat) -> Color {
        var h: CGFloat = 0, s: CGFloat = 0, v: CGFloat = 0
        (color.usingColorSpace(.sRGB) ?? color).getHue(&h, saturation: &s, brightness: &v, alpha: nil)
        let hue = (h + hueShift).truncatingRemainder(dividingBy: 1)
        return Color(hue: hue < 0 ? hue + 1 : hue, saturation: min(s * saturation, 1), brightness: min(v * brightness, 1))
    }

    static func extract(from image: NSImage) -> Palette {
        let size = 32
        var pixels = [UInt8](repeating: 0, count: size * size * 4)
        guard let cg = image.cgImage(forProposedRect: nil, context: nil, hints: nil),
              let ctx = CGContext(data: &pixels, width: size, height: size, bitsPerComponent: 8, bytesPerRow: size * 4,
                                  space: CGColorSpace(name: CGColorSpace.sRGB)!,
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        else { return .fallback }
        ctx.interpolationQuality = .medium
        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: size, height: size))

        let bucketCount = 36
        var weight = [Double](repeating: 0, count: bucketCount)
        var sums = [(Double, Double, Double)](repeating: (0, 0, 0), count: bucketCount)
        var avg = (0.0, 0.0, 0.0)
        for i in stride(from: 0, to: pixels.count, by: 4) {
            let r = Double(pixels[i]) / 255, g = Double(pixels[i + 1]) / 255, b = Double(pixels[i + 2]) / 255
            avg = (avg.0 + r, avg.1 + g, avg.2 + b)
            var h: CGFloat = 0, s: CGFloat = 0, v: CGFloat = 0
            NSColor(srgbRed: r, green: g, blue: b, alpha: 1).getHue(&h, saturation: &s, brightness: &v, alpha: nil)
            guard s > 0.22, v > 0.28 else { continue }
            let k = min(Int(h * CGFloat(bucketCount)), bucketCount - 1)
            let w = Double(s * s * v)
            weight[k] += w
            sums[k] = (sums[k].0 + r * w, sums[k].1 + g * w, sums[k].2 + b * w)
        }
        let n = Double(size * size)
        let average = NSColor(srgbRed: avg.0 / n, green: avg.1 / n, blue: avg.2 / n, alpha: 1)

        let smoothed = (0..<bucketCount).map { k in
            weight[(k + bucketCount - 1) % bucketCount] * 0.5 + weight[k] + weight[(k + 1) % bucketCount] * 0.5
        }
        let best = smoothed.indices.max { smoothed[$0] < smoothed[$1] } ?? 0
        let accent: NSColor
        if weight[best] < 1.5 {
            accent = adjusted(average, saturation: 0...0.12, brightness: 0.9...0.95)
        } else {
            let w = weight[best]
            let raw = NSColor(srgbRed: sums[best].0 / w, green: sums[best].1 / w, blue: sums[best].2 / w, alpha: 1)
            accent = adjusted(raw, saturation: 0.45...0.85, brightness: 0.78...1)
        }
        return Palette(accent: accent, background: adjusted(average, saturation: 0...0.6, brightness: 0.14...0.24))
    }

    private static func adjusted(_ color: NSColor, saturation: ClosedRange<CGFloat>, brightness: ClosedRange<CGFloat>) -> NSColor {
        var h: CGFloat = 0, s: CGFloat = 0, v: CGFloat = 0
        color.getHue(&h, saturation: &s, brightness: &v, alpha: nil)
        return NSColor(hue: h, saturation: min(max(s, saturation.lowerBound), saturation.upperBound),
                       brightness: min(max(v, brightness.lowerBound), brightness.upperBound), alpha: 1)
    }
}

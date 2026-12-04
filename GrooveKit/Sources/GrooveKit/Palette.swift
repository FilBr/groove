import CoreGraphics
import SwiftUI

/// Colours derived from a cover: a vivid accent and a dark tint for surfaces.
public struct Palette: Equatable, @unchecked Sendable {
    /// The cover's own accent; `accent` gives the one picked in Settings -> Appearance instead, if any.
    public let artAccent: PlatformColor
    public let background: PlatformColor

    public init(accent: PlatformColor, background: PlatformColor) {
        artAccent = accent
        self.background = background
    }

    public var accent: PlatformColor { Appearance.shared.accent ?? artAccent }

    public static let fallback = Palette(
        accent: .srgb(red: 0.95, green: 0.52, blue: 0.32),
        background: .srgb(red: 0.22, green: 0.09, blue: 0.28)
    )

    public var accentColor: Color { Color(platformColor: accent) }
    public var backgroundColor: Color { Color(platformColor: background) }

    public var onAccent: Color {
        let c = accent.srgbComponents()
        let luminance = 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b
        return luminance > 0.55 ? .black : .white
    }

    /// 3x3 mesh colours: dark edges, a glow of the accent in the middle, like the sign-in backdrop.
    public var meshColors: [Color] {
        let dark = Self.tone(background, hueShift: 0, saturation: 1.1, brightness: 0.5)
        let base = Self.tone(background, hueShift: 0, saturation: 1.3, brightness: 1.4)
        let shifted = Self.tone(background, hueShift: 0.07, saturation: 1.4, brightness: 1.8)
        let dim = Self.tone(artAccent, hueShift: -0.05, saturation: 1.1, brightness: 0.55)
        let glow = Self.tone(artAccent, hueShift: 0, saturation: 1.15, brightness: 0.95)
        return [dark, shifted, dark,
                dim, glow, base,
                dark, dim, dark]
    }

    private static func tone(_ color: PlatformColor, hueShift: CGFloat, saturation: CGFloat, brightness: CGFloat) -> Color {
        let hsb = color.hsbComponents()
        let hue = (hsb.h + hueShift).truncatingRemainder(dividingBy: 1)
        return Color(hue: hue < 0 ? hue + 1 : hue, saturation: min(hsb.s * saturation, 1), brightness: min(hsb.b * brightness, 1))
    }

    public static func extract(from image: PlatformImage) -> Palette {
        let size = 32
        var pixels = [UInt8](repeating: 0, count: size * size * 4)
        guard let cg = image.cg,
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
            let hsb = PlatformColor.srgb(red: r, green: g, blue: b).hsbComponents()
            guard hsb.s > 0.22, hsb.b > 0.28 else { continue }
            let k = min(Int(hsb.h * CGFloat(bucketCount)), bucketCount - 1)
            let w = Double(hsb.s * hsb.s * hsb.b)
            weight[k] += w
            sums[k] = (sums[k].0 + r * w, sums[k].1 + g * w, sums[k].2 + b * w)
        }
        let n = Double(size * size)
        let average = PlatformColor.srgb(red: avg.0 / n, green: avg.1 / n, blue: avg.2 / n)

        let smoothed = (0..<bucketCount).map { k in
            weight[(k + bucketCount - 1) % bucketCount] * 0.5 + weight[k] + weight[(k + 1) % bucketCount] * 0.5
        }
        let best = smoothed.indices.max { smoothed[$0] < smoothed[$1] } ?? 0
        let accent: PlatformColor
        if weight[best] < 1.5 {
            accent = adjusted(average, saturation: 0...0.12, brightness: 0.9...0.95)
        } else {
            let w = weight[best]
            let raw = PlatformColor.srgb(red: sums[best].0 / w, green: sums[best].1 / w, blue: sums[best].2 / w)
            accent = adjusted(raw, saturation: 0.45...0.85, brightness: 0.78...1)
        }
        return Palette(accent: accent, background: adjusted(average, saturation: 0...0.6, brightness: 0.14...0.24))
    }

    private static func adjusted(_ color: PlatformColor, saturation: ClosedRange<CGFloat>, brightness: ClosedRange<CGFloat>) -> PlatformColor {
        let hsb = color.hsbComponents()
        return .hsb(
            hue: hsb.h,
            saturation: min(max(hsb.s, saturation.lowerBound), saturation.upperBound),
            brightness: min(max(hsb.b, brightness.lowerBound), brightness.upperBound)
        )
    }
}

import GrooveCore
import QuartzCore
import SwiftUI

#if os(macOS)
import AppKit
#elseif os(iOS)
import UIKit
#endif

public enum Metrics {
    #if os(macOS)
    public static let pagePadding: CGFloat = 36
    #else
    public static let pagePadding: CGFloat = 20
    #endif
}

public extension Font {
    /// Display face for headlines: serif in Editorial style, system sans in Modern and Minimal.
    static func display(_ size: CGFloat, weight: Font.Weight = .bold) -> Font {
        .system(size: size, weight: weight, design: Appearance.shared.visualStyle == .editorial ? .serif : .default)
    }

    /// Small wide uppercase label face.
    static func kicker(_ size: CGFloat = 10) -> Font {
        .system(size: size, weight: .bold).width(.expanded)
    }
}

public struct Kicker: View {
    public let text: String
    public var size: CGFloat

    public init(_ text: String, size: CGFloat = 10) {
        self.text = text
        self.size = size
    }

    public init(text: String, size: CGFloat = 10) {
        self.text = text
        self.size = size
    }

    public var body: some View {
        Text(text.uppercased()).font(.kicker(size)).tracking(1.6)
    }
}

/// Short white bar used under headlines.
public struct TitleRule: View {
    public var width: CGFloat

    public init(width: CGFloat = 48) { self.width = width }

    public var body: some View {
        Rectangle().fill(.white).frame(width: width, height: 3)
    }
}

/// Frosted card matching the sign-in form.
public struct GlassCard: ViewModifier {
    public var radius: CGFloat

    public init(radius: CGFloat = 22) { self.radius = radius }

    public func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        content.background {
            #if os(iOS)
            shape
                .fill(.ultraThinMaterial)
                .overlay(shape.fill(.black.opacity(0.22)))
                .overlay(shape.strokeBorder(.white.opacity(0.14), lineWidth: 0.75))
                .clipShape(shape)
            #else
            shape
                .fill(.ultraThinMaterial)
                .overlay(shape.fill(.black.opacity(0.22)))
                .overlay(shape.strokeBorder(.white.opacity(0.12)))
                .shadow(color: .black.opacity(0.3), radius: 30, y: 14)
            #endif
        }
    }
}

public extension View {
    func glassCard(radius: CGFloat = 22) -> some View { modifier(GlassCard(radius: radius)) }
}

/// Solid white pill, the primary action.
public struct AccentButton: View {
    public let title: String
    public let icon: String
    public var palette: Palette?
    public var compact: Bool = false
    public let action: () -> Void

    public init(title: String, icon: String, palette: Palette? = nil, compact: Bool = false, action: @escaping () -> Void) {
        self.title = title
        self.icon = icon
        self.palette = palette
        self.compact = compact
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            Label(title.uppercased(), systemImage: icon)
                .font(.kicker(compact ? 10.5 : 11))
                .tracking(compact ? 0.8 : 1.2)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
                .padding(.horizontal, compact ? 13 : 20)
                .frame(height: compact ? 34 : 38)
                .foregroundStyle(.black)
                .background(Capsule().fill(.white))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// Translucent pill, the secondary action.
public struct OutlineButton: View {
    public let title: String
    public let icon: String
    public var compact: Bool = false
    public let action: () -> Void

    public init(title: String, icon: String, compact: Bool = false, action: @escaping () -> Void) {
        self.title = title
        self.icon = icon
        self.compact = compact
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            Label(title.uppercased(), systemImage: icon)
                .font(.kicker(compact ? 10.5 : 11))
                .tracking(compact ? 0.8 : 1.2)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
                .padding(.horizontal, compact ? 13 : 20)
                .frame(height: compact ? 34 : 38)
                .foregroundStyle(.white)
                .background(Capsule().fill(.white.opacity(0.1)))
                .overlay(Capsule().strokeBorder(.white.opacity(0.2)))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// Selectable capsule used for filters (search, discography).
public struct FilterChip: View {
    public let title: String
    public let selected: Bool
    public let action: () -> Void

    public init(title: String, selected: Bool, action: @escaping () -> Void) {
        self.title = title
        self.selected = selected
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(selected ? Color.black : Color.white)
                .padding(.horizontal, 14)
                .frame(height: 32)
                .background(Capsule().fill(selected ? Color.white : Color.white.opacity(0.1)))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// Round play button shown on artwork hover.
public struct HoverPlayButton: View {
    public let action: () -> Void

    public init(action: @escaping () -> Void) { self.action = action }

    public var body: some View {
        Button(action: action) {
            Image(systemName: "play.fill")
                .font(.system(size: 15, weight: .bold))
                .foregroundStyle(.black)
                .frame(width: 40, height: 40)
                .background(Circle().fill(.white))
                .shadow(color: .black.opacity(0.35), radius: 6, y: 2)
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
    }
}

/// Soft light sweep across placeholder shapes while content loads.
public struct Shimmer: ViewModifier {
    public var active: Bool
    @State private var phase: CGFloat = -1

    public init(active: Bool = true) { self.active = active }

    public func body(content: Content) -> some View {
        content
            .overlay {
                if active {
                    GeometryReader { geo in
                        LinearGradient(colors: [.clear, .white.opacity(0.09), .clear], startPoint: .leading, endPoint: .trailing)
                            .frame(width: geo.size.width * 0.6)
                            .offset(x: phase * geo.size.width * 1.6)
                    }
                    .mask(content)
                    .allowsHitTesting(false)
                }
            }
            .onAppear {
                withAnimation(.linear(duration: 1.4).repeatForever(autoreverses: false)) { phase = 1 }
            }
    }
}

public extension View {
    func shimmer(active: Bool = true) -> some View { modifier(Shimmer(active: active)) }
}

/// Grey stand-in for text or artwork that hasn't arrived yet.
public struct SkeletonBlock: View {
    public var width: CGFloat?
    public var height: CGFloat
    public var corner: CGFloat

    public init(width: CGFloat? = nil, height: CGFloat, corner: CGFloat = 4) {
        self.width = width
        self.height = height
        self.corner = corner
    }

    public var body: some View {
        RoundedRectangle(cornerRadius: corner)
            .fill(.white.opacity(0.08))
            .frame(width: width, height: height)
    }
}

/// Slowly drifting mesh gradient built from a palette; the app-wide backdrop.
public struct AmbientBackground: View {
    public let palette: Palette
    public var still: Bool

    public init(palette: Palette, still: Bool = false) {
        self.palette = palette
        self.still = still
    }

    public var body: some View {
        let style = Appearance.shared.visualStyle
        if style == .minimal {
            Color(red: 0.08, green: 0.08, blue: 0.10)
        } else {
            AmbientMeshView(palette: palette, still: still || style != .editorial)
        }
    }
}

#if os(macOS)
private struct AmbientMeshView: NSViewRepresentable {
    let palette: Palette
    var still = false

    func makeNSView(context: Context) -> AmbientView {
        let view = AmbientView()
        view.show(palette, animated: false)
        view.still = still
        return view
    }

    func updateNSView(_ view: AmbientView, context: Context) {
        view.show(palette, animated: true)
        view.still = still
    }
}

public final class AmbientView: NSView {
    private var current: Palette?
    public var still = false { didSet { if still != oldValue { movers.forEach(freeze) } } }
    private var movers: [CALayer] { (layer?.sublayers ?? []).compactMap { $0.sublayers?.first } }

    private func freeze(_ mover: CALayer) {
        if still {
            guard mover.speed != 0 else { return }
            let t = mover.convertTime(CACurrentMediaTime(), from: nil)
            mover.speed = 0
            mover.timeOffset = t
        } else {
            guard mover.speed == 0 else { return }
            let paused = mover.timeOffset
            mover.speed = 1
            mover.timeOffset = 0
            mover.beginTime = 0
            mover.beginTime = mover.convertTime(CACurrentMediaTime(), from: nil) - paused
        }
    }

    private static let phases: [[Float]] = [[1, -1, 1, 1, -1, -1], [-1, 1, -1, -1, 1, 1], [1, 1, -1, 1, 1, -1]]

    public override init(frame: NSRect) {
        super.init(frame: frame)
        layer = CALayer()
        wantsLayer = true
        layer?.masksToBounds = true
    }

    public required init?(coder: NSCoder) { fatalError() }

    public override func hitTest(_ point: NSPoint) -> NSView? { nil }

    public override func layout() {
        super.layout()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        for group in layer?.sublayers ?? [] {
            group.frame = bounds
            for mover in group.sublayers ?? [] {
                mover.bounds = bounds
                mover.position = CGPoint(x: bounds.midX, y: bounds.midY)
                for frame in mover.sublayers ?? [] { frame.frame = bounds }
            }
        }
        CATransaction.commit()
    }

    public func show(_ palette: Palette, animated: Bool) {
        guard palette != current, let root = layer else { return }
        current = palette
        let colors = palette.meshColors
        let group = CALayer()
        group.frame = bounds
        let mover = CALayer()
        mover.bounds = bounds
        mover.position = CGPoint(x: bounds.midX, y: bounds.midY)
        group.addSublayer(mover)
        for (i, phase) in Self.phases.enumerated() {
            let frame = CALayer()
            frame.contents = Self.render(colors, phase)
            frame.contentsGravity = .resize
            frame.frame = bounds
            if i > 0 {
                frame.opacity = 0
                frame.add(Self.fade(duration: i == 1 ? 13 : 19), forKey: "fade")
            }
            mover.addSublayer(frame)
        }
        mover.add(Self.drift(), forKey: "drift")
        if still { freeze(mover) }

        let old = root.sublayers ?? []
        root.addSublayer(group)
        guard animated, !old.isEmpty else {
            old.forEach { $0.removeFromSuperlayer() }
            return
        }
        let fadeIn = CABasicAnimation(keyPath: "opacity")
        fadeIn.fromValue = 0
        fadeIn.toValue = 1
        fadeIn.duration = 1.2
        fadeIn.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
        group.add(fadeIn, forKey: "in")
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.3) { old.forEach { $0.removeFromSuperlayer() } }
    }

    private static func fade(duration: CFTimeInterval) -> CAAnimation {
        let a = CABasicAnimation(keyPath: "opacity")
        a.fromValue = 0
        a.toValue = 1
        a.duration = duration
        a.autoreverses = true
        a.repeatCount = .infinity
        a.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
        a.isRemovedOnCompletion = false
        a.preferredFrameRateRange = CAFrameRateRange(minimum: 8, maximum: 15, preferred: 12)
        return a
    }

    private static func drift() -> CAAnimation {
        func t(_ scale: CGFloat, _ x: CGFloat, _ y: CGFloat) -> NSValue {
            NSValue(caTransform3D: CATransform3DScale(CATransform3DMakeTranslation(x, y, 0), scale, scale, 1))
        }
        let a = CAKeyframeAnimation(keyPath: "transform")
        a.values = [t(1.12, 0, 0), t(1.2, 22, -16), t(1.15, -20, 14), t(1.12, 0, 0)]
        a.duration = 47
        a.calculationMode = .cubic
        a.repeatCount = .infinity
        a.isRemovedOnCompletion = false
        a.preferredFrameRateRange = CAFrameRateRange(minimum: 8, maximum: 15, preferred: 12)
        return a
    }

    @MainActor private static func render(_ colors: [Color], _ s: [Float]) -> CGImage? {
        let mesh = MeshGradient(
            width: 3, height: 3,
            points: [
                [0, 0], [0.5 + 0.15 * s[0], 0], [1, 0],
                [0, 0.5 + 0.2 * s[1]], [0.5 + 0.2 * s[2], 0.45 + 0.2 * s[3]], [1, 0.5 + 0.2 * s[4]],
                [0, 1], [0.5 + 0.15 * s[5], 1], [1, 1],
            ],
            colors: colors
        )
        .overlay(Color.black.opacity(0.12))
        .frame(width: 320, height: 200)
        let renderer = ImageRenderer(content: mesh)
        renderer.scale = 1
        return renderer.cgImage
    }
}

/// Bouncing bars for the playing track, animated by Core Animation so it costs no view updates.
public struct EqualizerIcon: NSViewRepresentable {
    public let playing: Bool
    public let color: PlatformColor

    public init(playing: Bool, color: PlatformColor) {
        self.playing = playing
        self.color = color
    }

    public func makeNSView(context: Context) -> EqualizerView { EqualizerView() }

    public func updateNSView(_ view: EqualizerView, context: Context) {
        view.update(playing: playing, color: color.cgColor)
    }
}

public final class EqualizerView: NSView {
    private let bars = (0..<3).map { _ in CALayer() }
    private var playing: Bool?
    private static let durations: [CFTimeInterval] = [0.45, 0.6, 0.38]
    private static let rest: [CGFloat] = [0.45, 0.8, 0.6]

    public override init(frame: NSRect) {
        super.init(frame: frame)
        wantsLayer = true
        bars.forEach { bar in
            bar.anchorPoint = CGPoint(x: 0.5, y: 0)
            bar.cornerRadius = 1
            layer?.addSublayer(bar)
        }
    }

    public required init?(coder: NSCoder) { fatalError() }

    public override func hitTest(_ point: NSPoint) -> NSView? { nil }

    public override func layout() {
        super.layout()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        let w = bounds.width / 5
        for (i, bar) in bars.enumerated() {
            bar.bounds = CGRect(x: 0, y: 0, width: w, height: bounds.height)
            bar.position = CGPoint(x: w * (CGFloat(i) * 2 + 0.5), y: 0)
        }
        CATransaction.commit()
    }

    public func update(playing: Bool, color: CGColor) {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        bars.forEach { $0.backgroundColor = color }
        CATransaction.commit()
        guard playing != self.playing else { return }
        self.playing = playing
        for (i, bar) in bars.enumerated() {
            bar.removeAllAnimations()
            bar.transform = CATransform3DMakeScale(1, Self.rest[i], 1)
            guard playing else { continue }
            let a = CABasicAnimation(keyPath: "transform.scale.y")
            a.fromValue = 0.25
            a.toValue = 1
            a.duration = Self.durations[i]
            a.autoreverses = true
            a.repeatCount = .infinity
            a.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
            a.timeOffset = Double(i) * 0.17
            bar.add(a, forKey: "bounce")
        }
    }
}
#elseif os(iOS)
private struct AmbientMeshView: UIViewRepresentable {
    let palette: Palette
    var still = false

    func makeUIView(context: Context) -> AmbientUIView {
        let view = AmbientUIView()
        view.show(palette, animated: false)
        view.still = still
        return view
    }

    func updateUIView(_ view: AmbientUIView, context: Context) {
        view.show(palette, animated: true)
        view.still = still
    }
}

/// Pre-rendered Core Animation mesh backdrop for iOS/iPadOS (matches macOS AmbientView, zero SwiftUI repeatForever).
public final class AmbientUIView: UIView {
    private var current: Palette?
    public var still = false { didSet { if still != oldValue { movers.forEach(freeze) } } }
    private var movers: [CALayer] { (layer.sublayers ?? []).compactMap { $0.sublayers?.first } }

    private static let phases: [[Float]] = [[1, -1, 1, 1, -1, -1], [-1, 1, -1, -1, 1, 1], [1, 1, -1, 1, 1, -1]]

    public override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        backgroundColor = UIColor(red: 0.08, green: 0.08, blue: 0.10, alpha: 1)
        layer.masksToBounds = true
    }

    public required init?(coder: NSCoder) { fatalError() }

    public override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        for group in layer.sublayers ?? [] {
            group.frame = bounds
            for mover in group.sublayers ?? [] {
                mover.bounds = bounds
                mover.position = CGPoint(x: bounds.midX, y: bounds.midY)
                for frame in mover.sublayers ?? [] { frame.frame = bounds }
            }
        }
        CATransaction.commit()
    }

    private func freeze(_ mover: CALayer) {
        if still {
            guard mover.speed != 0 else { return }
            let t = mover.convertTime(CACurrentMediaTime(), from: nil)
            mover.speed = 0
            mover.timeOffset = t
        } else {
            guard mover.speed == 0 else { return }
            let paused = mover.timeOffset
            mover.speed = 1
            mover.timeOffset = 0
            mover.beginTime = 0
            mover.beginTime = mover.convertTime(CACurrentMediaTime(), from: nil) - paused
        }
    }

    public func show(_ palette: Palette, animated: Bool) {
        guard palette != current else { return }
        current = palette
        let colors = palette.meshColors
        let group = CALayer()
        group.frame = bounds
        let mover = CALayer()
        mover.bounds = bounds
        mover.position = CGPoint(x: bounds.midX, y: bounds.midY)
        group.addSublayer(mover)
        for (i, phase) in Self.phases.enumerated() {
            let frame = CALayer()
            frame.contents = Self.render(colors, phase)
            frame.contentsGravity = .resize
            frame.frame = bounds
            if i > 0 {
                frame.opacity = 0
                frame.add(Self.fade(duration: i == 1 ? 13 : 19), forKey: "fade")
            }
            mover.addSublayer(frame)
        }
        mover.add(Self.drift(), forKey: "drift")
        if still { freeze(mover) }

        let old = layer.sublayers ?? []
        layer.addSublayer(group)
        guard animated, !old.isEmpty else {
            old.forEach { $0.removeFromSuperlayer() }
            return
        }
        let fadeIn = CABasicAnimation(keyPath: "opacity")
        fadeIn.fromValue = 0
        fadeIn.toValue = 1
        fadeIn.duration = 1.2
        fadeIn.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
        group.add(fadeIn, forKey: "in")
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.3) { old.forEach { $0.removeFromSuperlayer() } }
    }

    private static func fade(duration: CFTimeInterval) -> CAAnimation {
        let a = CABasicAnimation(keyPath: "opacity")
        a.fromValue = 0
        a.toValue = 1
        a.duration = duration
        a.autoreverses = true
        a.repeatCount = .infinity
        a.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
        a.isRemovedOnCompletion = false
        a.preferredFrameRateRange = CAFrameRateRange(minimum: 8, maximum: 15, preferred: 12)
        return a
    }

    private static func drift() -> CAAnimation {
        func t(_ scale: CGFloat, _ x: CGFloat, _ y: CGFloat) -> NSValue {
            NSValue(caTransform3D: CATransform3DScale(CATransform3DMakeTranslation(x, y, 0), scale, scale, 1))
        }
        let a = CAKeyframeAnimation(keyPath: "transform")
        a.values = [t(1.12, 0, 0), t(1.2, 22, -16), t(1.15, -20, 14), t(1.12, 0, 0)]
        a.duration = 47
        a.calculationMode = .cubic
        a.repeatCount = .infinity
        a.isRemovedOnCompletion = false
        a.preferredFrameRateRange = CAFrameRateRange(minimum: 8, maximum: 15, preferred: 12)
        return a
    }

    @MainActor private static func render(_ colors: [Color], _ s: [Float]) -> CGImage? {
        let mesh = MeshGradient(
            width: 3, height: 3,
            points: [
                [0, 0], [0.5 + 0.15 * s[0], 0], [1, 0],
                [0, 0.5 + 0.2 * s[1]], [0.5 + 0.2 * s[2], 0.45 + 0.2 * s[3]], [1, 0.5 + 0.2 * s[4]],
                [0, 1], [0.5 + 0.15 * s[5], 1], [1, 1],
            ],
            colors: colors
        )
        .overlay(Color.black.opacity(0.16))
        .frame(width: 320, height: 200)
        let renderer = ImageRenderer(content: mesh)
        renderer.scale = 1
        return renderer.cgImage
    }
}

public struct EqualizerIcon: UIViewRepresentable {
    public let playing: Bool
    public let color: PlatformColor

    public init(playing: Bool, color: PlatformColor) {
        self.playing = playing
        self.color = color
    }

    public func makeUIView(context: Context) -> EqualizerUIView { EqualizerUIView() }

    public func updateUIView(_ view: EqualizerUIView, context: Context) {
        view.update(playing: playing, color: color.cgColor)
    }
}

public final class EqualizerUIView: UIView {
    private let bars = (0..<3).map { _ in CALayer() }
    private var playing: Bool?
    private static let durations: [CFTimeInterval] = [0.45, 0.6, 0.38]
    private static let rest: [CGFloat] = [0.45, 0.8, 0.6]

    public override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        bars.forEach { bar in
            bar.anchorPoint = CGPoint(x: 0.5, y: 1)
            bar.cornerRadius = 1
            layer.addSublayer(bar)
        }
    }

    public required init?(coder: NSCoder) { fatalError() }

    public override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        let w = bounds.width / 5
        for (i, bar) in bars.enumerated() {
            bar.bounds = CGRect(x: 0, y: 0, width: w, height: bounds.height)
            bar.position = CGPoint(x: w * (CGFloat(i) * 2 + 0.5), y: bounds.height)
        }
        CATransaction.commit()
    }

    public func update(playing: Bool, color: CGColor) {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        bars.forEach { $0.backgroundColor = color }
        CATransaction.commit()
        guard playing != self.playing else { return }
        self.playing = playing
        for (i, bar) in bars.enumerated() {
            bar.removeAllAnimations()
            bar.transform = CATransform3DMakeScale(1, Self.rest[i], 1)
            guard playing else { continue }
            let a = CABasicAnimation(keyPath: "transform.scale.y")
            a.fromValue = 0.25
            a.toValue = 1
            a.duration = Self.durations[i]
            a.autoreverses = true
            a.repeatCount = .infinity
            a.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
            a.timeOffset = Double(i) * 0.17
            bar.add(a, forKey: "bounce")
        }
    }
}
#endif

/// Seconds since launch; small enough for Float to stay smooth.
public let animationClockStart = Date()

public func formatTime(_ ms: Int64) -> String {
    let s = max(0, ms / 1000)
    return String(format: "%d:%02d", s / 60, s % 60)
}

public func formatTotal(_ songs: [Song]) -> String {
    let minutes = songs.reduce(0) { $0 + Int($1.duration) } / 60
    let length = minutes >= 60 ? "\(minutes / 60) hr \(minutes % 60) min" : "\(minutes) min"
    return "\(songs.count) songs · \(length)"
}

public func serverHost(_ url: String) -> String { URL(string: url)?.host ?? url }

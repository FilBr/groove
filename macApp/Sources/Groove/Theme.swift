import AppKit
import GrooveCore
import SwiftUI

enum Metrics {
    static let pagePadding: CGFloat = 36
}

extension Font {
    /// Display face for headlines: serif in Editorial style, system sans in Modern and Minimal.
    static func display(_ size: CGFloat, weight: Font.Weight = .bold) -> Font {
        .system(size: size, weight: weight, design: Appearance.shared.visualStyle == .editorial ? .serif : .default)
    }

    /// Small wide uppercase label face.
    static func kicker(_ size: CGFloat = 10) -> Font {
        .system(size: size, weight: .bold).width(.expanded)
    }
}

struct Kicker: View {
    let text: String
    var size: CGFloat = 10
    var body: some View {
        Text(text.uppercased()).font(.kicker(size)).tracking(1.6)
    }
}

/// Short white bar used under headlines.
struct TitleRule: View {
    var width: CGFloat = 48
    var body: some View {
        Rectangle().fill(.white).frame(width: width, height: 3)
    }
}

/// Section heading with optional trailing controls.
struct SectionHeader<Trailing: View>: View {
    let title: String
    /// Makes the title open a page with everything in the section.
    var route: Route?
    @ViewBuilder var trailing: () -> Trailing
    @State private var hover = false

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 14) {
            if let route {
                NavigationLink(value: route) {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(title).font(.display(28))
                        Image(systemName: "chevron.right")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundStyle(.secondary)
                            .offset(x: hover ? 3 : 0)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .onHover { inside in withAnimation(.easeOut(duration: 0.15)) { hover = inside } }
                .help("See all")
            } else {
                Text(title).font(.display(28))
            }
            Spacer()
            trailing()
        }
    }
}

extension SectionHeader where Trailing == EmptyView {
    init(title: String) {
        self.init(title: title) { EmptyView() }
    }
}

/// Frosted card matching the sign-in form.
struct GlassCard: ViewModifier {
    var radius: CGFloat = 22

    func body(content: Content) -> some View {
        content.background {
            RoundedRectangle(cornerRadius: radius)
                .fill(.ultraThinMaterial)
                .overlay(RoundedRectangle(cornerRadius: radius).fill(.black.opacity(0.22)))
                .overlay(RoundedRectangle(cornerRadius: radius).strokeBorder(.white.opacity(0.12)))
                .shadow(color: .black.opacity(0.3), radius: 30, y: 14)
        }
    }
}

extension View {
    func glassCard(radius: CGFloat = 22) -> some View { modifier(GlassCard(radius: radius)) }
}

/// Solid white pill, the primary action.
struct AccentButton: View {
    let title: String
    let icon: String
    var palette: Palette? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Label(title.uppercased(), systemImage: icon)
                .font(.kicker(11))
                .tracking(1.2)
                .padding(.horizontal, 20)
                .frame(height: 38)
                .foregroundStyle(.black)
                .background(Capsule().fill(.white))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// Translucent pill, the secondary action.
struct OutlineButton: View {
    let title: String
    let icon: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Label(title.uppercased(), systemImage: icon)
                .font(.kicker(11))
                .tracking(1.2)
                .padding(.horizontal, 20)
                .frame(height: 38)
                .foregroundStyle(.white)
                .background(Capsule().fill(.white.opacity(0.1)))
                .overlay(Capsule().strokeBorder(.white.opacity(0.2)))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// Selectable capsule used for filters (search, discography).
struct FilterChip: View {
    let title: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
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
struct HoverPlayButton: View {
    let action: () -> Void

    var body: some View {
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
struct Shimmer: ViewModifier {
    var active = true
    @State private var phase: CGFloat = -1

    func body(content: Content) -> some View {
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

extension View {
    func shimmer(active: Bool = true) -> some View { modifier(Shimmer(active: active)) }
}

/// Grey stand-in for text or artwork that hasn't arrived yet.
struct SkeletonBlock: View {
    var width: CGFloat? = nil
    var height: CGFloat
    var corner: CGFloat = 4

    var body: some View {
        RoundedRectangle(cornerRadius: corner)
            .fill(.white.opacity(0.08))
            .frame(width: width, height: height)
    }
}

/// Slowly drifting mesh gradient built from a palette; the app-wide backdrop.
/// Follows the chosen VisualStyle: drifting wash in Editorial, static wash in Modern, plain dark canvas in Minimal.
struct AmbientBackground: View {
    let palette: Palette
    /// Holds the drift while nothing plays, so a paused window costs no compositing.
    var still = false

    var body: some View {
        let style = Appearance.shared.visualStyle
        if style == .minimal {
            Color(red: 0.08, green: 0.08, blue: 0.10)
        } else {
            AmbientMeshView(palette: palette, still: still || style != .editorial)
        }
    }
}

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

final class AmbientView: NSView {
    private var current: Palette?

    var still = false { didSet { if still != oldValue { movers.forEach(freeze) } } }

    private var movers: [CALayer] { (layer?.sublayers ?? []).compactMap { $0.sublayers?.first } }

    /// Pauses or resumes a layer's animations where they are.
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

    /// Signs for the six moving mesh coordinates in each frame.
    private static let phases: [[Float]] = [[1, -1, 1, 1, -1, -1], [-1, 1, -1, -1, 1, 1], [1, 1, -1, 1, 1, -1]]

    override init(frame: NSRect) {
        super.init(frame: frame)
        layer = CALayer()
        wantsLayer = true
        layer?.masksToBounds = true
    }

    required init?(coder: NSCoder) { fatalError() }

    override func hitTest(_ point: NSPoint) -> NSView? { nil }

    override func layout() {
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

    func show(_ palette: Palette, animated: Bool) {
        guard palette != current, let root = layer else { return }
        current = palette
        let colors = palette.meshColors
        // The group fades in a new palette; the mover inside drifts and can be frozen on its own.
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
        // The motion is too slow to need more; each frame recomposites the whole window, blurs included.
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
        // The motion is too slow to need more; each frame recomposites the whole window, blurs included.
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
struct EqualizerIcon: NSViewRepresentable {
    let playing: Bool
    let color: NSColor

    func makeNSView(context: Context) -> EqualizerView { EqualizerView() }

    func updateNSView(_ view: EqualizerView, context: Context) {
        view.update(playing: playing, color: color.cgColor)
    }
}

final class EqualizerView: NSView {
    private let bars = (0..<3).map { _ in CALayer() }
    private var playing: Bool?
    private static let durations: [CFTimeInterval] = [0.45, 0.6, 0.38]
    private static let rest: [CGFloat] = [0.45, 0.8, 0.6]

    override init(frame: NSRect) {
        super.init(frame: frame)
        wantsLayer = true
        bars.forEach { bar in
            bar.anchorPoint = CGPoint(x: 0.5, y: 0)
            bar.cornerRadius = 1
            layer?.addSublayer(bar)
        }
    }

    required init?(coder: NSCoder) { fatalError() }

    override func hitTest(_ point: NSPoint) -> NSView? { nil }

    override func layout() {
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

    func update(playing: Bool, color: CGColor) {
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

/// Seconds since launch; small enough for Float to stay smooth (absolute dates step every ~64 s).
let animationClockStart = Date()

func formatTime(_ ms: Int64) -> String {
    let s = max(0, ms / 1000)
    return String(format: "%d:%02d", s / 60, s % 60)
}

func formatTotal(_ songs: [Song]) -> String {
    let minutes = songs.reduce(0) { $0 + Int($1.duration) } / 60
    let length = minutes >= 60 ? "\(minutes / 60) hr \(minutes % 60) min" : "\(minutes) min"
    return "\(songs.count) songs · \(length)"
}

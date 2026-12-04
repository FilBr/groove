import GrooveCore
import SwiftUI

/// Glass surface the lyrics card grows from; shares a geometry id with the player bar's lyric preview.
struct LyricsCardBackground: View {
    var radius: CGFloat = 22

    var body: some View {
        RoundedRectangle(cornerRadius: radius)
            .fill(.ultraThinMaterial)
            .overlay(RoundedRectangle(cornerRadius: radius).fill(.black.opacity(0.3)))
            .overlay(RoundedRectangle(cornerRadius: radius).strokeBorder(.white.opacity(0.12)))
            .shadow(color: .black.opacity(0.3), radius: 30, y: 14)
    }
}

struct LyricsView: View {
    @Environment(AppModel.self) private var model
    let close: () -> Void

    var body: some View {
        let p = model.palette
        ZStack {
            if let song = model.current {
                CoverView(coverArt: song.coverArt, size: 300, corner: 0, serverId: model.serverId(of: song.id))
                    .scaleEffect(1.6)
                    .blur(radius: 90)
                    .opacity(0.25)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .clipped()
                    .ignoresSafeArea()
                    .allowsHitTesting(false)

                HStack(alignment: .top, spacing: 56) {
                    SongColumn(song: song)
                        .frame(width: 260)
                    lyrics
                        .frame(maxWidth: 640)
                }
                .padding(.horizontal, 56)
                .padding(.top, 20)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            } else {
                VStack(spacing: 10) {
                    Image(systemName: "quote.opening").font(.system(size: 34)).foregroundStyle(.tertiary)
                    Text("Play something to see its lyrics.").font(.display(22, weight: .regular)).foregroundStyle(.secondary)
                }
            }
        }
        .overlay(alignment: .topTrailing) {
            CircleIconButton(icon: "chevron.down", help: "Close Lyrics", size: 32, action: close)
                .keyboardShortcut(.cancelAction)
                .padding(16)
        }
        .animation(.easeInOut(duration: 0.6), value: p)
        .environment(\.colorScheme, .dark)
        .tint(p.accentColor)
    }

    @ViewBuilder private var lyrics: some View {
        if let lyrics = model.lyrics {
            if lyrics.synced {
                SyncedLyrics(lines: lyrics.lines, current: model.lyricLine)
            } else {
                ScrollView {
                    VStack(spacing: 14) {
                        ForEach(Array(lyrics.lines.enumerated()), id: \.offset) { _, line in
                            Text(line.value.isEmpty ? " " : line.value)
                                .font(.display(24, weight: .semibold))
                                .foregroundStyle(.primary.opacity(0.85))
                                .multilineTextAlignment(.center)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 56)
                    .textSelection(.enabled)
                }
                .scrollIndicators(.never)
            }
        } else {
            VStack(spacing: 8) {
                Kicker(text: model.lyricsLoading ? "Loading" : "No lyrics").foregroundStyle(.tint)
                Text(model.lyricsLoading ? "Finding the words…" : "There are no lyrics for this song on your server.")
                    .font(.display(26, weight: .semibold))
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity)
            .padding(.top, 56)
        }
    }
}

private struct SongColumn: View {
    @Environment(AppModel.self) private var model
    let song: Song

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            CoverView(coverArt: song.coverArt, size: 600, corner: 14, serverId: model.serverId(of: song.id))
                .shadow(color: .black.opacity(0.5), radius: 24, y: 12)
            Kicker(text: model.playingOn.map { "Playing on \($0)" } ?? "Now playing")
                .foregroundStyle(.tint)
                .padding(.top, 26)
            Text(song.title)
                .font(.display(30))
                .lineLimit(3)
                .padding(.top, 8)
            Text(song.artist ?? "")
                .font(.system(size: 15, weight: .medium))
                .foregroundStyle(.secondary)
                .padding(.top, 6)
            if let album = song.album {
                Text(album)
                    .font(.system(size: 13))
                    .foregroundStyle(.tertiary)
                    .padding(.top, 2)
            }
        }
        .lineLimit(2)
        .padding(.top, 56)
    }
}

private struct SyncedLyrics: View {
    @Environment(AppModel.self) private var model
    let lines: [LyricLine]
    let current: Int

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(spacing: 22) {
                    Color.clear.frame(height: 120)
                    ForEach(Array(lines.enumerated()), id: \.offset) { i, line in
                        LyricRow(text: line.value, state: i == current ? .current : i < current ? .past : .upcoming) {
                            model.seek(to: line.start)
                        }
                        .id(i)
                    }
                    Color.clear.frame(height: 240)
                }
            }
            .scrollIndicators(.never)
            .mask(LinearGradient(stops: [.init(color: .clear, location: 0), .init(color: .black, location: 0.16),
                                         .init(color: .black, location: 0.85), .init(color: .clear, location: 1)],
                                 startPoint: .top, endPoint: .bottom))
            .onChange(of: current, initial: true) {
                withAnimation(.smooth(duration: 0.6)) { proxy.scrollTo(max(current, 0), anchor: UnitPoint(x: 0.5, y: 0.35)) }
            }
        }
    }
}

private struct LyricRow: View {
    enum State { case past, current, upcoming }
    let text: String
    let state: State
    let seek: () -> Void
    @SwiftUI.State private var hover = false

    var body: some View {
        Text(text.isEmpty ? "♪" : text)
            .font(.display(32, weight: .bold))
            .foregroundStyle(.primary.opacity(state == .current ? 1 : hover ? 0.7 : state == .past ? 0.3 : 0.45))
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity)
            .animation(.easeOut(duration: 0.3), value: state)
            .contentShape(Rectangle())
            .onTapGesture(perform: seek)
            .onHover { hover = $0 }
    }
}

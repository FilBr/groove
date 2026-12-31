import AppKit
import Foundation
import GrooveKit
import SwiftUI

/// Mounts a downloaded Groove DMG, replaces the running app bundle after exit, clears quarantine, and relaunches.
@MainActor
enum AppUpdateInstaller {
    static func install(dmgPath: String, model: AppModel) {
        let dmgURL = URL(fileURLWithPath: dmgPath)
        guard FileManager.default.fileExists(atPath: dmgURL.path) else {
            model.showToast("Update file not found.")
            return
        }
        let bundleURL = Bundle.main.bundleURL
        let parentDir = bundleURL.deletingLastPathComponent()
        guard bundleURL.pathExtension == "app",
              FileManager.default.isWritableFile(atPath: parentDir.path) else {
            // Dev builds or read-only volumes fall back to opening the DMG in Finder.
            NSWorkspace.shared.open(dmgURL)
            return
        }

        Task {
            guard let mountPoint = await attachDmg(dmgURL) else {
                NSWorkspace.shared.open(dmgURL)
                return
            }
            let newApp = mountPoint.appending(path: "Groove.app")
            guard FileManager.default.fileExists(atPath: newApp.path) else {
                detachDmg(mountPoint)
                NSWorkspace.shared.open(dmgURL)
                return
            }

            let pid = ProcessInfo.processInfo.processIdentifier
            let script = """
            while kill -0 "$1" 2>/dev/null; do sleep 0.2; done
            rm -rf "$3" && cp -R "$2" "$3" && xattr -cr "$3" 2>/dev/null || true
            hdiutil detach "$4" -quiet 2>/dev/null || true
            open "$3"
            """
            let proc = Process()
            proc.executableURL = URL(fileURLWithPath: "/bin/sh")
            proc.arguments = ["-c", script, "groove-update", "\(pid)", newApp.path, bundleURL.path, mountPoint.path]
            do {
                try proc.run()
                try? await model.core.saveSession()
                NSApp.terminate(nil)
            } catch {
                detachDmg(mountPoint)
                NSWorkspace.shared.open(dmgURL)
            }
        }
    }

    private nonisolated static func attachDmg(_ dmgURL: URL) async -> URL? {
        await Task.detached {
            let proc = Process()
            proc.executableURL = URL(fileURLWithPath: "/usr/bin/hdiutil")
            proc.arguments = ["attach", dmgURL.path, "-nobrowse", "-quiet", "-plist"]
            let pipe = Pipe()
            proc.standardOutput = pipe
            do {
                try proc.run()
                proc.waitUntilExit()
                guard proc.terminationStatus == 0 else { return nil }
                let data = pipe.fileHandleForReading.readDataToEndOfFile()
                guard let plist = try PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any],
                      let entities = plist["system-entities"] as? [[String: Any]] else { return nil }
                for entity in entities {
                    if let mount = entity["mount-point"] as? String {
                        return URL(fileURLWithPath: mount)
                    }
                }
            } catch {}
            return nil
        }.value
    }

    private nonisolated static func detachDmg(_ mountPoint: URL) {
            let proc = Process()
            proc.executableURL = URL(fileURLWithPath: "/usr/bin/hdiutil")
            proc.arguments = ["detach", mountPoint.path, "-quiet"]
            try? proc.run()
    }
}

/// Persistent top header bar shown across macOS views when a newer GitHub Release is available, downloading, or ready.
struct MacUpdateHeader: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        switch model.updateState {
        case let avail as UpdateState.Available where !avail.dismissed:
            HStack(spacing: 10) {
                Image(systemName: "arrow.down.circle.fill")
                    .font(.system(size: 15))
                    .foregroundStyle(model.palette.accentColor)
                Text(avail.update.prerelease ? "Groove \(avail.update.version) (Pre-release) is available" : "Groove \(avail.update.version) is available")
                    .font(.system(size: 12.5, weight: .semibold))
                    .lineLimit(1)
                Spacer(minLength: 8)
                if avail.update.canDownloadInApp {
                    Button { model.downloadUpdate(avail.update) } label: {
                        Text("Update")
                            .font(.system(size: 11.5, weight: .semibold))
                            .foregroundStyle(model.palette.onAccent)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 5)
                            .background(model.palette.accentColor, in: Capsule())
                    }
                    .buttonStyle(.plain)
                } else if let url = URL(string: avail.update.htmlUrl) {
                    Link(destination: url) {
                        Text("Download")
                            .font(.system(size: 11.5, weight: .semibold))
                            .foregroundStyle(model.palette.onAccent)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 5)
                            .background(model.palette.accentColor, in: Capsule())
                    }
                }
                Button { model.dismissUpdate(avail.update.version) } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .frame(width: 22, height: 22)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .help("Dismiss")
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(
                LinearGradient(
                    colors: [model.palette.accentColor.opacity(0.20), model.palette.accentColor.opacity(0.04)],
                    startPoint: .leading,
                    endPoint: .trailing
                )
            )
            .glassCard(radius: 14)

        case let dl as UpdateState.Downloading:
            HStack(spacing: 12) {
                Image(systemName: "arrow.down.circle")
                    .font(.system(size: 15))
                    .foregroundStyle(model.palette.accentColor)
                VStack(alignment: .leading, spacing: 4) {
                    let pct = dl.progress >= 0 ? " \(Int(dl.progress * 100))%" : ""
                    Text("Downloading Groove \(dl.update.version)…\(pct)")
                        .font(.system(size: 12.5, weight: .semibold))
                        .lineLimit(1)
                    if dl.progress >= 0 {
                        ProgressView(value: Double(dl.progress))
                            .progressViewStyle(.linear)
                            .tint(model.palette.accentColor)
                    } else {
                        ProgressView().controlSize(.small)
                    }
                }
                Button { model.cancelUpdateDownload() } label: {
                    Text("Cancel")
                        .font(.system(size: 11.5, weight: .semibold))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(.white.opacity(0.10), in: Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(
                LinearGradient(
                    colors: [model.palette.accentColor.opacity(0.18), model.palette.accentColor.opacity(0.04)],
                    startPoint: .leading,
                    endPoint: .trailing
                )
            )
            .glassCard(radius: 14)

        case let ready as UpdateState.Ready:
            HStack(spacing: 10) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 15))
                    .foregroundStyle(.green)
                Text("Groove \(ready.update.version) is ready to install")
                    .font(.system(size: 12.5, weight: .semibold))
                    .lineLimit(1)
                Spacer(minLength: 8)
                Button { model.installUpdate(filePath: ready.filePath) } label: {
                    Text("Install & Restart")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(model.palette.onAccent)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 5)
                        .background(model.palette.accentColor, in: Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(
                LinearGradient(
                    colors: [Color.green.opacity(0.18), Color.green.opacity(0.04)],
                    startPoint: .leading,
                    endPoint: .trailing
                )
            )
            .glassCard(radius: 14)

        default:
            EmptyView()
        }
    }
}

/// Interactive Check for updates row in Settings → Account → About Groove on macOS.
struct MacUpdateSettingsRow: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        switch model.updateState {
        case is UpdateState.Checking:
            LabeledContent("Updates") {
                HStack(spacing: 6) {
                    ProgressView().controlSize(.small)
                    Text("Checking…").foregroundStyle(.secondary)
                }
            }
        case is UpdateState.UpToDate:
            HStack {
                Button { model.checkForUpdates(manual: true) } label: {
                    Label("Check for updates", systemImage: "arrow.down.circle")
                }
                Spacer()
                Text("Up to date").font(.caption).foregroundStyle(.secondary)
            }
        case let avail as UpdateState.Available:
            HStack {
                if avail.update.canDownloadInApp {
                    Button { model.downloadUpdate(avail.update) } label: {
                        Label("Update to v\(avail.update.version)", systemImage: "arrow.down.circle.fill")
                    }
                } else if let url = URL(string: avail.update.htmlUrl) {
                    Link(destination: url) {
                        Label("Update to v\(avail.update.version)", systemImage: "arrow.up.right")
                    }
                }
                Spacer()
                Text("Available").font(.caption).foregroundStyle(Color.accentColor)
            }
        case let dl as UpdateState.Downloading:
            HStack(spacing: 10) {
                let pct = dl.progress >= 0 ? "\(Int(dl.progress * 100))%" : "Downloading…"
                Text("Downloading v\(dl.update.version) (\(pct))")
                Spacer()
                Button("Cancel") { model.cancelUpdateDownload() }
            }
        case let ready as UpdateState.Ready:
            Button { model.installUpdate(filePath: ready.filePath) } label: {
                Label("Install v\(ready.update.version) & Restart", systemImage: "checkmark.circle.fill")
            }
        case let failed as UpdateState.Failed:
            HStack {
                Button { model.checkForUpdates(manual: true) } label: {
                    Label("Check for updates", systemImage: "arrow.down.circle")
                }
                Spacer()
                Text(failed.message).font(.caption).foregroundStyle(.secondary).lineLimit(1)
            }
        default:
            Button { model.checkForUpdates(manual: true) } label: {
                Label("Check for updates", systemImage: "arrow.down.circle")
            }
        }
    }
}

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

/// Dismissible Home banner shown on macOS when a newer GitHub Release is available or downloading.
struct MacUpdateBanner: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        switch model.updateState {
        case let avail as UpdateState.Available where !avail.dismissed:
            HStack(spacing: 14) {
                Image(systemName: "arrow.down.circle.fill")
                    .font(.system(size: 18))
                    .foregroundStyle(model.palette.accentColor)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Groove \(avail.update.version) is available")
                        .font(.system(size: 13, weight: .semibold))
                    Text("Ready to download and install.")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                if avail.update.canDownloadInApp {
                    AccentButton(title: "Update", icon: "arrow.down", palette: model.palette) {
                        model.downloadUpdate(avail.update)
                    }
                } else if let url = URL(string: avail.update.htmlUrl) {
                    Link(destination: url) {
                        Text("Download").font(.system(size: 12, weight: .semibold))
                    }
                }
                Button { model.dismissUpdate(avail.update.version) } label: {
                    Image(systemName: "xmark").font(.system(size: 11, weight: .semibold)).foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .help("Dismiss")
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .glassCard(radius: 18)

        case let dl as UpdateState.Downloading:
            HStack(spacing: 14) {
                Image(systemName: "arrow.down.circle")
                    .font(.system(size: 18))
                    .foregroundStyle(model.palette.accentColor)
                VStack(alignment: .leading, spacing: 6) {
                    let pct = dl.progress >= 0 ? " \(Int(dl.progress * 100))%" : ""
                    Text("Downloading Groove \(dl.update.version)…\(pct)")
                        .font(.system(size: 13, weight: .semibold))
                    if dl.progress >= 0 {
                        ProgressView(value: Double(dl.progress)).tint(model.palette.accentColor)
                    } else {
                        ProgressView().controlSize(.small)
                    }
                }
                OutlineButton(title: "Cancel", icon: "xmark") { model.cancelUpdateDownload() }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .glassCard(radius: 18)

        case let ready as UpdateState.Ready:
            HStack(spacing: 14) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 18))
                    .foregroundStyle(.green)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Groove \(ready.update.version) is ready")
                        .font(.system(size: 13, weight: .semibold))
                    Text("Installs the update and relaunches Groove.")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                AccentButton(title: "Install & Restart", icon: "arrow.clockwise", palette: model.palette) {
                    model.installUpdate(filePath: ready.filePath)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .glassCard(radius: 18)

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

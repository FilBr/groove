import AVFoundation
import GrooveKit
import SwiftUI
import UIKit

/// Crisp white-framed QR code rendered directly from the shared pure-Kotlin QR matrix.
struct PairingQRCodeView: View {
    let payload: String
    var size: CGFloat = 180

    var body: some View {
        let matrix = QrCode.shared.encode(text: payload)
        Canvas { context, canvasSize in
            let n = Int(matrix.size)
            let quiet = 4
            let total = Double(n + quiet * 2)
            let side = min(canvasSize.width, canvasSize.height)
            let cell = side / total
            let ox = (canvasSize.width - side) / 2.0
            let oy = (canvasSize.height - side) / 2.0

            var path = Path()
            for y in 0..<n {
                let y0 = oy + (Double(y + quiet) * cell).rounded()
                let y1 = oy + (Double(y + quiet + 1) * cell).rounded()
                let h = max(1.0, y1 - y0)
                for x in 0..<n {
                    guard matrix.module(x: Int32(x), y: Int32(y)) else { continue }
                    let x0 = ox + (Double(x + quiet) * cell).rounded()
                    let x1 = ox + (Double(x + quiet + 1) * cell).rounded()
                    path.addRect(CGRect(x: x0, y: y0, width: max(1.0, x1 - x0), height: h))
                }
            }
            context.fill(path, with: .color(.black))
        }
        .frame(width: size, height: size)
        .background(Color.white)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

/// Live OTP refresh countdown and progress indicator.
struct PairingCodeCountdown: View {
    let expiresMs: Int64
    @State private var remainingMs: Int64 = 0

    var body: some View {
        let totalMs = Double(SettingsSync.companion.OTP_WINDOW_MS)
        let seconds = Int((remainingMs + 999) / 1000)
        let fraction = max(0.0, min(1.0, Double(remainingMs) / totalMs))
        VStack(spacing: 6) {
            Text("Refreshes in \(seconds / 60):\(String(format: "%02d", seconds % 60))")
                .font(.footnote.weight(.medium).monospacedDigit())
                .foregroundStyle(.secondary)
            ProgressView(value: fraction)
                .progressViewStyle(.linear)
                .frame(maxWidth: 200)
        }
        .task(id: expiresMs) {
            repeat {
                let now = Int64(Date().timeIntervalSince1970 * 1000)
                remainingMs = max(0, expiresMs - now)
                try? await Task.sleep(for: .milliseconds(250))
            } while remainingMs > 0 && !Task.isCancelled
        }
    }
}

/// Native AVFoundation QR scanner sheet with Simulator and denied-permission fallback.
struct QRScannerSheet: View {
    let onScanned: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var authStatus = AVCaptureDevice.authorizationStatus(for: .video)
    @State private var hasCamera = AVCaptureDevice.default(for: .video) != nil
    @State private var hint = "Point at the pairing QR code on your other Groove device."

    var body: some View {
        NavigationStack {
            Group {
                if !hasCamera || authStatus == .denied || authStatus == .restricted {
                    ContentUnavailableView {
                        Label("Camera Unavailable", systemImage: "camera.slash")
                    } description: {
                        Text("Camera unavailable on this device. Enter the 6-digit code instead.")
                    } actions: {
                        Button("Close") { dismiss() }
                            .buttonStyle(.borderedProminent)
                    }
                } else if authStatus == .authorized {
                    ZStack {
                        QRCameraPreview(
                            onScanned: { value in
                                onScanned(value)
                                dismiss()
                            },
                            onInvalidQr: {
                                hint = "Not a Groove pairing QR code."
                            }
                        )
                        .ignoresSafeArea()

                        VStack {
                            Spacer()
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .stroke(Color.white, lineWidth: 3)
                                .frame(width: 240, height: 240)
                                .shadow(radius: 8)
                            Spacer()
                            Text(hint)
                                .font(.callout.weight(.medium))
                                .foregroundStyle(.white)
                                .multilineTextAlignment(.center)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 10)
                                .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                .padding(.bottom, 32)
                        }
                        .padding(.horizontal, 24)
                    }
                } else {
                    ProgressView("Requesting camera access…")
                }
            }
            .navigationTitle("Scan Pairing QR")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
            .task {
                hasCamera = AVCaptureDevice.default(for: .video) != nil
                guard hasCamera else { return }
                if authStatus == .notDetermined {
                    let granted = await AVCaptureDevice.requestAccess(for: .video)
                    authStatus = granted ? .authorized : .denied
                }
            }
        }
    }
}

private struct QRCameraPreview: UIViewControllerRepresentable {
    let onScanned: (String) -> Void
    let onInvalidQr: () -> Void

    func makeUIViewController(context: Context) -> QRCameraController {
        QRCameraController(onScanned: onScanned, onInvalidQr: onInvalidQr)
    }

    func updateUIViewController(_ uiViewController: QRCameraController, context: Context) {}
}

private final class QRCameraController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    private let onScanned: (String) -> Void
    private let onInvalidQr: () -> Void
    private let session = AVCaptureSession()
    private let sessionQueue = DispatchQueue(label: "dev.filippo.groove.qr")
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var didFinish = false

    init(onScanned: @escaping (String) -> Void, onInvalidQr: @escaping () -> Void) {
        self.onScanned = onScanned
        self.onInvalidQr = onInvalidQr
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError() }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.addSublayer(layer)
        previewLayer = layer

        sessionQueue.async { [weak self] in
            self?.configureSession()
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
        updatePreviewRotation()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        sessionQueue.async { [weak self] in
            if self?.session.isRunning == true {
                self?.session.stopRunning()
            }
        }
    }

    private func configureSession() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input)
        else { return }

        session.beginConfiguration()
        session.addInput(input)

        let output = AVCaptureMetadataOutput()
        if session.canAddOutput(output) {
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            if output.availableMetadataObjectTypes.contains(.qr) {
                output.metadataObjectTypes = [.qr]
            }
        }
        session.commitConfiguration()
        session.startRunning()
        DispatchQueue.main.async { [weak self] in self?.updatePreviewRotation() }
    }

    private func updatePreviewRotation() {
        guard let connection = previewLayer?.connection,
              let orientation = view.window?.windowScene?.interfaceOrientation
        else { return }
        let angle: CGFloat = switch orientation {
        case .portrait: 90
        case .portraitUpsideDown: 270
        case .landscapeLeft: 180
        case .landscapeRight: 0
        default: 90
        }
        if connection.isVideoRotationAngleSupported(angle) {
            connection.videoRotationAngle = angle
        }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !didFinish else { return }
        for obj in metadataObjects {
            guard let readable = obj as? AVMetadataMachineReadableCodeObject,
                  readable.type == .qr,
                  let value = readable.stringValue
            else { continue }
            if PairingQr.companion.parse(raw: value) != nil {
                didFinish = true
                UINotificationFeedbackGenerator().notificationOccurred(.success)
                sessionQueue.async { [weak self] in self?.session.stopRunning() }
                onScanned(value)
                return
            } else {
                onInvalidQr()
            }
        }
    }
}

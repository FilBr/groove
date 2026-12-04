import CoreLocation
import CoreWLAN
import GrooveKit

/// Reads the current Wi-Fi name; macOS only reveals it to apps with Location access.
@MainActor
final class WifiName: NSObject, CLLocationManagerDelegate, WifiProvider {
    private let location = CLLocationManager()
    var onAuthorizationChange: (() -> Void)?

    override init() {
        super.init()
        location.delegate = self
    }

    var authorized: Bool {
        let status = location.authorizationStatus
        return status == .authorizedAlways || status == .authorized
    }

    var denied: Bool {
        let status = location.authorizationStatus
        return status == .denied || status == .restricted
    }

    func requestAccess() {
        if location.authorizationStatus == .notDetermined { location.requestWhenInUseAuthorization() }
    }

    /// nil when it can't be read, "" when Wi-Fi isn't connected.
    func current() -> String? {
        guard authorized, let wifi = CWWiFiClient.shared().interface() else { return nil }
        guard wifi.powerOn(), wifi.wlanChannel() != nil else { return "" }
        return wifi.ssid()
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        Task { @MainActor in onAuthorizationChange?() }
    }
}

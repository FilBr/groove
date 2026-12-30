import AVFoundation
import CarPlay
import CoreLocation
import GrooveKit
import Intents
import NetworkExtension
import SwiftUI
import UIKit

/// Single shared model container used by the main window scene, CarPlay scene, and SiriKit handler.
@MainActor
final class AppContainer {
    static let shared = AppContainer()
    let wifi = IOSWifiProvider()
    let model: AppModel

    private init() {
        URLCache.shared = URLCache(memoryCapacity: 4 << 20, diskCapacity: 0)
        model = AppModel(wifi: wifi)
    }
}

/// Reads the current Wi-Fi SSID on iOS via NEHotspotNetwork + Location authorization.
@MainActor
final class IOSWifiProvider: NSObject, CLLocationManagerDelegate, WifiProvider {
    private let location = CLLocationManager()
    private var lastSSID: String?
    var onAuthorizationChange: (() -> Void)?

    override init() {
        super.init()
        location.delegate = self
    }

    var authorized: Bool {
        let status = location.authorizationStatus
        return status == .authorizedWhenInUse || status == .authorizedAlways
    }

    var denied: Bool {
        let status = location.authorizationStatus
        return status == .denied || status == .restricted
    }

    func requestAccess() {
        if location.authorizationStatus == .notDetermined {
            location.requestWhenInUseAuthorization()
        }
    }

    func current() -> String? { lastSSID }

    func refreshAsync(_ completion: @escaping @MainActor (String?) -> Void) {
        guard authorized else {
            lastSSID = nil
            completion(nil)
            return
        }
        NEHotspotNetwork.fetchCurrent { [weak self] network in
            Task { @MainActor in
                let ssid = network?.ssid ?? ""
                self?.lastSSID = ssid
                completion(ssid)
            }
        }
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        Task { @MainActor in onAuthorizationChange?() }
    }
}

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        _ = AppContainer.shared
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default)
        return true
    }

    func application(
        _ application: UIApplication,
        configurationForConnecting connectingSceneSession: UISceneSession,
        options: UIScene.ConnectionOptions
    ) -> UISceneConfiguration {
        if connectingSceneSession.role == .carTemplateApplication {
            let config = UISceneConfiguration(name: "CarPlay Configuration", sessionRole: connectingSceneSession.role)
            config.delegateClass = CarPlaySceneDelegate.self
            return config
        }
        let config = UISceneConfiguration(name: "Default Configuration", sessionRole: connectingSceneSession.role)
        config.delegateClass = WindowSceneDelegate.self
        return config
    }

    func application(_ application: UIApplication, handlerFor intent: INIntent) -> Any? {
        if intent is INPlayMediaIntent {
            return SiriMediaHandler()
        }
        return nil
    }
}

final class WindowSceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?

    func scene(
        _ scene: UIScene,
        willConnectTo session: UISceneSession,
        options connectionOptions: UIScene.ConnectionOptions
    ) {
        guard let windowScene = scene as? UIWindowScene else { return }
        let model = AppContainer.shared.model
        let rootView = GrooveIOSRootView()
            .environment(model)
            .preferredColorScheme(.dark)
        let host = UIHostingController(rootView: rootView)
        let window = UIWindow(windowScene: windowScene)
        window.rootViewController = host
        window.overrideUserInterfaceStyle = .dark
        window.makeKeyAndVisible()
        self.window = window
    }

    func sceneDidBecomeActive(_ scene: UIScene) {
        let model = AppContainer.shared.model
        model.core.foreground = true
        model.core.focused = true
        model.readWifi()
    }

    func sceneWillResignActive(_ scene: UIScene) {
        AppContainer.shared.model.core.focused = false
    }

    func sceneDidEnterBackground(_ scene: UIScene) {
        let model = AppContainer.shared.model
        model.core.foreground = false
        model.core.focused = false
        Task { try? await model.core.saveQueueNow() }
    }
}

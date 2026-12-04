// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "Groove",
    platforms: [.macOS(.v15)],
    dependencies: [
        .package(path: "../GrooveKit"),
    ],
    targets: [
        .executableTarget(
            name: "Groove",
            dependencies: [.product(name: "GrooveKit", package: "GrooveKit")],
            path: "Sources/Groove",
            linkerSettings: [.linkedLibrary("c++"), .linkedFramework("AVKit"), .linkedFramework("Network"), .linkedFramework("Security")]
        ),
    ],
    swiftLanguageModes: [.v5]
)

// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "GrooveKit",
    platforms: [.macOS(.v15), .iOS(.v18)],
    products: [
        .library(name: "GrooveKit", targets: ["GrooveKit"]),
    ],
    targets: [
        .binaryTarget(name: "GrooveCore", path: "../core/build/XCFrameworks/release/GrooveCore.xcframework"),
        .target(
            name: "GrooveKit",
            dependencies: ["GrooveCore"],
            linkerSettings: [
                .linkedLibrary("c++"),
                .linkedFramework("AVFoundation"),
                .linkedFramework("MediaPlayer"),
                .linkedFramework("Network"),
                .linkedFramework("Security"),
            ]
        ),
        .testTarget(
            name: "GrooveKitTests",
            dependencies: ["GrooveKit"]
        ),
    ],
    swiftLanguageModes: [.v5]
)

// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "NaviPlayer",
    platforms: [.macOS(.v15)],
    targets: [
        .binaryTarget(name: "NaviCore", path: "../core/build/XCFrameworks/release/NaviCore.xcframework"),
        .executableTarget(
            name: "NaviPlayer",
            dependencies: ["NaviCore"],
            path: "Sources/NaviPlayer",
            linkerSettings: [.linkedLibrary("c++"), .linkedFramework("Network"), .linkedFramework("Security")]
        ),
    ],
    swiftLanguageModes: [.v5]
)

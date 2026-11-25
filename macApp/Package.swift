// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "Groove",
    platforms: [.macOS(.v15)],
    targets: [
        .binaryTarget(name: "GrooveCore", path: "../core/build/XCFrameworks/release/GrooveCore.xcframework"),
        .executableTarget(
            name: "Groove",
            dependencies: ["GrooveCore"],
            path: "Sources/Groove",
            linkerSettings: [.linkedLibrary("c++"), .linkedFramework("Network"), .linkedFramework("Security")]
        ),
    ],
    swiftLanguageModes: [.v5]
)

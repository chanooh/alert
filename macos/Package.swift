// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "AlertMac",
    platforms: [
        .macOS(.v14)
    ],
    products: [
        .library(name: "AlertCore", targets: ["AlertCore"]),
        .executable(name: "AlertMacApp", targets: ["AlertMacApp"])
    ],
    targets: [
        .target(
            name: "AlertCore",
            path: "Sources/AlertCore"
        ),
        .executableTarget(
            name: "AlertMacApp",
            dependencies: ["AlertCore"],
            path: "Sources/AlertMacApp"
        ),
        .testTarget(
            name: "AlertCoreTests",
            dependencies: ["AlertCore"],
            path: "Tests/AlertCoreTests"
        )
    ]
)

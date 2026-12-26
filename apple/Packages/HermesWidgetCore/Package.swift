// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "HermesWidgetCore",
    platforms: [
        .iOS(.v18),
        .macOS(.v15),
    ],
    products: [
        .library(
            name: "HermesWidgetCore",
            targets: ["HermesWidgetCore"]
        )
    ],
    targets: [
        .target(
            name: "HermesWidgetCore"
        ),
        .testTarget(
            name: "HermesWidgetCoreTests",
            dependencies: ["HermesWidgetCore"]
        ),
    ]
)

// swift-tools-version:6.2
import PackageDescription

let package = Package(
    name: "Eco",
    platforms: [.macOS(.v26)],
    targets: [
        .target(name: "VD", path: "VD"), // private CGVirtualDisplay header (phone as display)
        .executableTarget(name: "Eco", dependencies: ["VD"], path: "Sources", swiftSettings: [.swiftLanguageMode(.v5)]),
    ]
)

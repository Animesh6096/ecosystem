// swift-tools-version:6.2
import PackageDescription

let package = Package(
    name: "Eco",
    platforms: [.macOS(.v26)],
    targets: [.executableTarget(name: "Eco", path: "Sources", swiftSettings: [.swiftLanguageMode(.v5)])]
)

// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "VoiceFlow",
    // Apple's speech engine (SpeechAnalyzer) arrived in macOS 26.
    platforms: [.macOS("26.0")],
    targets: [
        .executableTarget(name: "VoiceFlow"),
        .testTarget(name: "VoiceFlowTests", dependencies: ["VoiceFlow"]),
    ]
)

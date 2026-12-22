// swift-tools-version:5.9
import PackageDescription

// Run ./build.sh first: it builds the whisper.cpp libraries this links against.
let root = Context.packageDirectory
let whisper = "\(root)/../third_party/whisper.cpp"
let libs = "\(root)/.whisper-build"

let package = Package(
    name: "VoiceFlow",
    platforms: [.macOS(.v14)],
    targets: [
        .target(
            name: "CWhisper",
            cxxSettings: [.unsafeFlags(["-I\(whisper)/include", "-I\(whisper)/ggml/include", "-std=c++17"])],
            linkerSettings: [
                .unsafeFlags([
                    "-L\(libs)/src", "-L\(libs)/ggml/src",
                    "-L\(libs)/ggml/src/ggml-metal", "-L\(libs)/ggml/src/ggml-blas",
                ]),
                .linkedLibrary("whisper"), .linkedLibrary("ggml"), .linkedLibrary("ggml-cpu"),
                .linkedLibrary("ggml-metal"), .linkedLibrary("ggml-blas"), .linkedLibrary("ggml-base"),
                .linkedLibrary("c++"),
                .linkedFramework("Metal"), .linkedFramework("MetalKit"),
                .linkedFramework("Accelerate"), .linkedFramework("Foundation"),
            ]
        ),
        .executableTarget(name: "VoiceFlow", dependencies: ["CWhisper"]),
        .testTarget(name: "VoiceFlowTests", dependencies: ["VoiceFlow"]),
    ]
)

import Foundation

/// Which engine turns speech into text. Both run on this Mac.
enum SpeechEngine: String, CaseIterable, Identifiable {
    case apple, whisper

    var id: String { rawValue }

    var label: String {
        switch self {
        case .apple: "Apple (built into macOS)"
        case .whisper: "Whisper"
        }
    }
}

/// Whisper models, quantized ggml files from the whisper.cpp repository on Hugging Face.
enum SpeechModel: String, CaseIterable, Identifiable {
    case base = "base.en"
    case small = "small.en"
    case turbo = "large-v3-turbo"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .base: "Fast"
        case .small: "Balanced"
        case .turbo: "Best"
        }
    }

    var fileName: String {
        switch self {
        case .base: "ggml-base.en-q5_1.bin"
        case .small: "ggml-small.en-q5_1.bin"
        case .turbo: "ggml-large-v3-turbo-q5_0.bin"
        }
    }

    var sizeBytes: Int64 {
        switch self {
        case .base: 59_721_011
        case .small: 190_098_681
        case .turbo: 574_041_195
        }
    }

    var sizeLabel: String { "\((sizeBytes + 500_000) / 1_000_000) MB" }
    var remoteURL: URL { URL(string: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/\(fileName)")! }

    static let folder = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("Voice Flow/models", isDirectory: true)
    var fileURL: URL { Self.folder.appendingPathComponent(fileName) }

    var isInstalled: Bool {
        let size = try? FileManager.default.attributesOfItem(atPath: fileURL.path)[.size] as? Int64
        return size == sizeBytes
    }
}

@MainActor
final class ModelManager: ObservableObject {
    static let shared = ModelManager()

    @Published private(set) var downloading: SpeechModel?
    @Published private(set) var progress = 0.0
    @Published private(set) var error: String?
    private var task: URLSessionDownloadTask?
    private var observer: NSKeyValueObservation?

    func download(_ model: SpeechModel) {
        guard downloading == nil, !model.isInstalled else { return }
        downloading = model
        progress = 0
        error = nil
        let task = URLSession.shared.downloadTask(with: model.remoteURL) { temp, response, failure in
            // The temp file is gone once this returns, so move it here.
            let problem = Self.install(model, temp, response, failure)
            if model.isInstalled { WhisperEngine.shared.preload(model) }
            Task { @MainActor in self.finish(problem) }
        }
        observer = task.progress.observe(\.fractionCompleted) { p, _ in
            let f = p.fractionCompleted
            Task { @MainActor in self.progress = f }
        }
        self.task = task
        task.resume()
    }

    func cancel() { task?.cancel() }

    func delete(_ model: SpeechModel) {
        objectWillChange.send()
        try? FileManager.default.removeItem(at: model.fileURL)
    }

    private func finish(_ problem: String?) {
        downloading = nil
        task = nil
        observer = nil
        error = problem
    }

    nonisolated private static func install(
        _ model: SpeechModel, _ temp: URL?, _ response: URLResponse?, _ failure: Error?
    ) -> String? {
        if (failure as? URLError)?.code == .cancelled { return nil }
        if let failure { return "Download failed: \(failure.localizedDescription)" }
        guard let temp, (response as? HTTPURLResponse)?.statusCode == 200 else { return "Download failed. Try again." }
        do {
            let fm = FileManager.default
            try fm.createDirectory(at: SpeechModel.folder, withIntermediateDirectories: true)
            try? fm.removeItem(at: model.fileURL)
            try fm.moveItem(at: temp, to: model.fileURL)
        } catch {
            return "Couldn't save the model: \(error.localizedDescription)"
        }
        if model.isInstalled { return nil }
        try? FileManager.default.removeItem(at: model.fileURL)
        return "The download was incomplete. Try again."
    }
}

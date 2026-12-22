import CWhisper
import Foundation

/// Keeps one Whisper model loaded. All work runs on one queue, since a context isn't thread safe.
final class WhisperEngine: @unchecked Sendable {
    static let shared = WhisperEngine()

    private let queue = DispatchQueue(label: "whisper", qos: .userInitiated)
    private let lock = NSLock() // guards `context` against abort() from another thread
    private var context: OpaquePointer?
    private var loaded: SpeechModel?

    func preload(_ model: SpeechModel) {
        queue.async { _ = self.load(model) }
    }

    /// Returns nil if the model can't load or the run was aborted.
    func transcribe(_ samples: [Float], model: SpeechModel, wordList: String) async -> String? {
        await withCheckedContinuation { done in
            queue.async { done.resume(returning: self.run(samples, model, wordList)) }
        }
    }

    func abort() {
        lock.withLock { if let context { vf_abort(context) } }
    }

    /// Frees GPU memory. The GPU library asserts at exit if a model is still loaded.
    func unload() {
        abort()
        queue.sync { replace(nil, nil) }
    }

    private func replace(_ new: OpaquePointer?, _ model: SpeechModel?) {
        lock.withLock {
            if let context { vf_free(context) }
            context = new
            loaded = model
        }
    }

    private func load(_ model: SpeechModel) -> OpaquePointer? {
        if loaded == model { return context }
        replace(nil, nil)
        let vad = Bundle.main.path(forResource: "ggml-silero-v6.2.0", ofType: "bin")
        guard let new = vf_init(model.fileURL.path, vad) else { return nil }
        replace(new, model)
        return new
    }

    private func run(_ samples: [Float], _ model: SpeechModel, _ wordList: String) -> String? {
        guard let ctx = load(model) else { return nil }
        // Whisper treats the prompt as text said just before, so a list of terms nudges its spelling.
        let words = CleanupPrompt.parseWordList(wordList)
        let prompt = words.isEmpty ? "" : words.joined(separator: ", ") + "."
        guard let out = vf_transcribe(ctx, samples, samples.count, 4, prompt) else { return nil }
        defer { free(out) }
        return Self.tidy(String(cString: out))
    }

    static func tidy(_ text: String) -> String {
        text.replacingOccurrences(
            of: #"\[(BLANK_AUDIO|MUSIC|NOISE|SILENCE)\]|\((music|silence|inaudible|blank audio)\)"#,
            with: " ", options: [.regularExpression, .caseInsensitive])
            .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
    }
}

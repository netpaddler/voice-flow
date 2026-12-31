import AVFoundation
import Foundation
import Speech

/// A speech engine that hears the audio while the user talks.
protocol LiveTranscriber: AnyObject {
    /// 16 kHz mono audio, called on the audio thread.
    func append(_ samples: [Float])
    /// Waits for the last words and returns all the text.
    func finish() async throws -> String
    func cancel()
}

/// Apple's own speech engine, the one behind Dictation and the transcripts in Notes. Needs macOS 26.
@MainActor
final class AppleSpeech: ObservableObject {
    static let shared = AppleSpeech()

    enum State: Equatable { case idle, preparing, ready, failed(String) }
    @Published private(set) var state = State.idle

    nonisolated static var isSupported: Bool {
        if #available(macOS 26, *) { return true }
        return false
    }

    /// Gets Apple's speech model onto this Mac if it isn't there yet. macOS keeps one copy for all apps.
    func prepare() {
        guard #available(macOS 26, *) else { return }
        if state == .preparing || state == .ready { return }
        state = .preparing
        Task {
            do {
                _ = try await AppleSpeechSession.setUp()
                state = .ready
            } catch {
                state = .failed(error.localizedDescription)
            }
        }
    }

    /// Nil before macOS 26.
    func session(wordList: String) -> LiveTranscriber? {
        guard #available(macOS 26, *) else { return nil }
        return AppleSpeechSession(wordList: CleanupPrompt.parseWordList(wordList))
    }
}

/// One dictation through Apple's engine. Audio goes in while the user talks, so most of the
/// text is done by the time they stop. Audio that arrives while the engine starts up waits here.
@available(macOS 26, *)
final class AppleSpeechSession: LiveTranscriber, @unchecked Sendable {
    private struct Running: @unchecked Sendable {
        let analyzer: SpeechAnalyzer
        let results: Task<String, Error>
    }

    private let lock = NSLock() // guards everything below it, since audio comes from another thread
    private var waiting: [Float] = []
    private var target: AVAudioFormat?
    private var converter: AVAudioConverter?
    private var sentAudio = false
    private var closed = false

    private let micFormat: AVAudioFormat
    private let input: AsyncStream<AnalyzerInput>
    private let feed: AsyncStream<AnalyzerInput>.Continuation
    private var setup: Task<Running, Error>?

    init(wordList: [String]) {
        micFormat = AVAudioFormat(
            commonFormat: .pcmFormatFloat32, sampleRate: Recorder.sampleRate, channels: 1, interleaved: false)!
        let (stream, continuation) = AsyncStream<AnalyzerInput>.makeStream()
        input = stream
        feed = continuation
        setup = Task { try await self.begin(wordList) }
    }

    /// Picks the language and makes sure its model is on this Mac. Returns the language.
    static func setUp() async throws -> Locale {
        guard SpeechTranscriber.isAvailable else { throw CleanupError("This Mac can't run Apple's speech engine.") }
        var found = await SpeechTranscriber.supportedLocale(equivalentTo: Locale.current)
        if found == nil { found = await SpeechTranscriber.supportedLocale(equivalentTo: Locale(identifier: "en-US")) }
        guard let locale = found else { throw CleanupError("Apple's speech engine doesn't support your language.") }

        // Without a reservation, a model that is already downloaded can still report as missing.
        let tag = locale.identifier(.bcp47)
        let reserved = await AssetInventory.reservedLocales
        if !reserved.contains(where: { $0.identifier(.bcp47) == tag }) {
            _ = try await AssetInventory.reserve(locale: locale)
        }
        if let request = try await AssetInventory.assetInstallationRequest(supporting: [transcriber(locale)]) {
            try await request.downloadAndInstall()
        }
        return locale
    }

    /// Runs a whole recording through, a piece at a time like the mic, for the --transcribe check.
    static func transcribe(_ samples: [Float]) async throws -> String {
        let session = AppleSpeechSession(wordList: [])
        for start in stride(from: 0, to: samples.count, by: 4096) {
            session.append(Array(samples[start..<min(start + 4096, samples.count)]))
        }
        return try await session.finish()
    }

    private static func transcriber(_ locale: Locale) -> SpeechTranscriber {
        SpeechTranscriber(locale: locale, transcriptionOptions: [], reportingOptions: [], attributeOptions: [])
    }

    private func begin(_ words: [String]) async throws -> Running {
        let locale = try await Self.setUp()
        let transcriber = Self.transcriber(locale)
        let analyzer = SpeechAnalyzer(modules: [transcriber])
        if !words.isEmpty {
            // Like Whisper's prompt: a nudge toward the user's names and jargon.
            let context = AnalysisContext()
            context.contextualStrings[.general] = Array(words.prefix(100))
            try await analyzer.setContext(context)
        }
        guard let format = await SpeechAnalyzer.bestAvailableAudioFormat(compatibleWith: [transcriber]) else {
            throw CleanupError("Apple's speech engine can't take audio from this mic.")
        }
        try await analyzer.prepareToAnalyze(in: format)

        let results = Task {
            var parts: [String] = []
            for try await result in transcriber.results where result.isFinal {
                parts.append(String(result.text.characters))
            }
            return parts.joined(separator: " ")
        }
        try await analyzer.start(inputSequence: input)
        startFeeding(format)
        return Running(analyzer: analyzer, results: results)
    }

    private func startFeeding(_ format: AVAudioFormat) {
        lock.withLock {
            target = format
            if !waiting.isEmpty { push(waiting) }
            waiting = []
        }
    }

    func append(_ samples: [Float]) {
        lock.withLock {
            guard !closed else { return }
            if target == nil { waiting.append(contentsOf: samples) } else { push(samples) }
        }
    }

    /// Call with the lock held.
    private func push(_ samples: [Float]) {
        guard let target, !samples.isEmpty,
              let buffer = AVAudioPCMBuffer(pcmFormat: micFormat, frameCapacity: AVAudioFrameCount(samples.count)),
              let data = buffer.floatChannelData?[0]
        else { return }
        buffer.frameLength = buffer.frameCapacity
        samples.withUnsafeBufferPointer { data.update(from: $0.baseAddress!, count: samples.count) }
        guard let ready = convert(buffer, to: target) else { return }
        feed.yield(AnalyzerInput(buffer: ready))
        sentAudio = true
    }

    private func convert(_ buffer: AVAudioPCMBuffer, to format: AVAudioFormat) -> AVAudioPCMBuffer? {
        if buffer.format == format { return buffer }
        if converter == nil { converter = AVAudioConverter(from: buffer.format, to: format) }
        let ratio = format.sampleRate / buffer.format.sampleRate
        guard let converter,
              let out = AVAudioPCMBuffer(
                pcmFormat: format, frameCapacity: AVAudioFrameCount(Double(buffer.frameLength) * ratio) + 32)
        else { return nil }
        var fed = false
        let status = converter.convert(to: out, error: nil) { _, input in
            input.pointee = fed ? .noDataNow : .haveData
            defer { fed = true }
            return fed ? nil : buffer
        }
        return status == .error || out.frameLength == 0 ? nil : out
    }

    func finish() async throws -> String {
        lock.withLock { closed = true }
        guard let setup else { return "" }
        let running = try await setup.value // by now any waiting audio has gone in
        feed.finish()
        guard lock.withLock({ sentAudio }) else {
            // With no audio the results never end, so stop it outright.
            running.results.cancel()
            await running.analyzer.cancelAndFinishNow()
            return ""
        }
        try await running.analyzer.finalizeAndFinishThroughEndOfInput()
        return try await running.results.value
    }

    func cancel() {
        lock.withLock { closed = true }
        feed.finish()
        guard let setup else { return }
        setup.cancel()
        Task {
            guard let running = try? await setup.value else { return }
            running.results.cancel()
            await running.analyzer.cancelAndFinishNow()
        }
    }
}

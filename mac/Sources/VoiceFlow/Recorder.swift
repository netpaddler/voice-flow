import AVFoundation

/// Records the default mic as 16 kHz mono, which is what Whisper wants.
final class Recorder: @unchecked Sendable {
    static let sampleRate = 16_000.0
    static let maxSamples = Int(sampleRate) * 60 * 5

    private let lock = NSLock()
    private var samples: [Float] = []
    private var engine: AVAudioEngine?

    /// `onLevel` gets a 0...1 loudness on the main queue. `onAudio`, if given, gets each piece of audio
    /// on the audio thread, for an engine that listens while the user talks.
    func start(onLevel: @escaping (Float) -> Void, onAudio: (([Float]) -> Void)? = nil) throws {
        let engine = AVAudioEngine() // a new one each time picks up the current mic
        let input = engine.inputNode
        let from = input.outputFormat(forBus: 0)
        guard from.sampleRate > 0, from.channelCount > 0,
              let to = AVAudioFormat(
                commonFormat: .pcmFormatFloat32, sampleRate: Self.sampleRate, channels: 1, interleaved: false),
              let converter = AVAudioConverter(from: from, to: to)
        else { throw CleanupError("No microphone found.") }

        lock.withLock { samples = [] }
        input.installTap(onBus: 0, bufferSize: 4096, format: from) { [weak self] buffer, _ in
            let capacity = AVAudioFrameCount(Double(buffer.frameLength) * Self.sampleRate / from.sampleRate) + 32
            guard let self, let out = AVAudioPCMBuffer(pcmFormat: to, frameCapacity: capacity) else { return }
            var fed = false
            converter.convert(to: out, error: nil) { _, status in
                status.pointee = fed ? .noDataNow : .haveData
                defer { fed = true }
                return fed ? nil : buffer
            }
            guard let data = out.floatChannelData?[0], out.frameLength > 0 else { return }
            let chunk = UnsafeBufferPointer(start: data, count: Int(out.frameLength))
            self.lock.withLock {
                if self.samples.count < Self.maxSamples { self.samples.append(contentsOf: chunk) }
            }
            onAudio?(Array(chunk))
            let rms = (chunk.reduce(0) { $0 + $1 * $1 } / Float(chunk.count)).squareRoot()
            DispatchQueue.main.async { onLevel(min(1, rms * 8)) }
        }
        do {
            try engine.start()
        } catch {
            input.removeTap(onBus: 0)
            throw CleanupError("Couldn't open the mic.")
        }
        self.engine = engine
    }

    func stop() -> [Float] {
        engine?.inputNode.removeTap(onBus: 0)
        engine?.stop()
        engine = nil
        return lock.withLock {
            defer { samples = [] }
            return samples
        }
    }
}

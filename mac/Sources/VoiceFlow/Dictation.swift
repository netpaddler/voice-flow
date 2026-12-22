import AppKit
import AVFoundation

/// Runs one dictation from key press to inserted text.
@MainActor
final class Dictation: ObservableObject {
    enum Phase { case idle, recording, working }

    @Published private(set) var phase = Phase.idle
    @Published private(set) var lastText = ""
    let hud = Hud()

    private let settings = AppSettings.shared
    private let recorder = Recorder()
    private var logic = HotkeyLogic()
    private var monitors: [Any] = []
    private var job: Task<Void, Never>?
    private var watchdog: Timer?
    private var lastSpeech = Date()
    private var started = Date()

    // MARK: Hotkey

    /// Key events from other apps only arrive once Accessibility is allowed, so call this again after that.
    func listenForHotkey() {
        monitors.forEach(NSEvent.removeMonitor)
        let mask: NSEvent.EventTypeMask = [.flagsChanged, .keyDown]
        monitors = [
            NSEvent.addGlobalMonitorForEvents(matching: mask) { [weak self] e in
                MainActor.assumeIsolated { self?.handle(e) }
            },
            NSEvent.addLocalMonitorForEvents(matching: mask) { [weak self] e in
                MainActor.assumeIsolated { self?.handle(e) }
                return e
            },
        ].compactMap { $0 }
    }

    private func handle(_ e: NSEvent) {
        let isEscape = e.type == .keyDown && e.keyCode == 53
        if phase == .working {
            if isEscape { cancel() }
            return
        }
        let action: HotkeyLogic.Action?
        if let pressed = settings.hotkey.pressed(e) {
            action = logic.key(pressed: pressed, at: e.timestamp)
        } else {
            action = e.type == .keyDown ? logic.otherKey(isEscape: isEscape) : nil
        }
        switch action {
        case .start: start()
        case .stop: stop()
        case .cancel: cancel()
        case nil: break
        }
    }

    /// Start or stop from the menu.
    func toggle() {
        switch phase {
        case .idle:
            logic.latch()
            start()
        case .recording: stop()
        case .working: cancel()
        }
    }

    // MARK: Recording

    private func start() {
        guard phase == .idle else { return }
        let model = settings.speechModel
        guard model.isInstalled else {
            let models = ModelManager.shared
            models.download(model)
            let pct = models.downloading == model ? " \(Int(models.progress * 100))%" : ""
            return fail("Downloading the \(model.label) speech model (\(model.sizeLabel))\(pct). Try again when it's done.")
        }
        switch AVCaptureDevice.authorizationStatus(for: .audio) {
        case .authorized: break
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .audio) { _ in }
            return fail("Allow the microphone, then try again.")
        default:
            return fail("Turn on the microphone for Voice Flow in System Settings.")
        }
        do {
            try recorder.start { [weak self] level in
                MainActor.assumeIsolated { self?.onLevel(level) }
            }
        } catch {
            return fail(error.localizedDescription)
        }
        phase = .recording
        started = Date()
        lastSpeech = started
        hud.level = 0
        hud.show(.recording)
        WhisperEngine.shared.preload(model) // load while the user talks
        if settings.cleanupEnabled {
            let client = CleanupClient(settings)
            Task { await client.warmUp() }
        }
        watchdog = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.checkForgotten() }
        }
    }

    private func onLevel(_ level: Float) {
        guard phase == .recording else { return }
        hud.level = level
        if level > 0.12 { lastSpeech = Date() }
    }

    /// Stop by itself after 45 s of silence or 5 minutes in all.
    private func checkForgotten() {
        if Date().timeIntervalSince(lastSpeech) > 45 || Date().timeIntervalSince(started) > 300 { stop() }
    }

    private func endRecording() -> [Float] {
        watchdog?.invalidate()
        logic.reset()
        return recorder.stop()
    }

    private func stop() {
        guard phase == .recording else { return }
        let audio = endRecording()
        phase = .working
        hud.show(.working)
        job = Task { await finish(audio) }
    }

    func cancel() {
        if phase == .recording { _ = endRecording() }
        if phase == .working {
            job?.cancel()
            WhisperEngine.shared.abort()
        }
        phase = .idle
        hud.show(.hidden)
    }

    private func finish(_ audio: [Float]) async {
        let raw = await WhisperEngine.shared.transcribe(audio, model: settings.speechModel, wordList: settings.wordList)
        if Task.isCancelled { return }
        guard let raw else { return fail("Speech recognition failed. Try again.") }
        if raw.isEmpty { return fail("Didn't hear anything.") }

        var text = raw
        var note: String?
        if settings.cleanupEnabled {
            let app = settings.sendAppContext ? NSWorkspace.shared.frontmostApplication?.localizedName : nil
            do {
                text = try await CleanupClient(settings).clean(raw, app: app)
            } catch {
                note = "Typed it as spoken. \(error.localizedDescription)"
            }
            if Task.isCancelled { return }
        }
        if text.isEmpty { return fail("Nothing to type.") }

        lastText = text
        phase = .idle
        switch TextInserter.insert(text) {
        case .inserted: hud.show(note.map { .message($0) } ?? .hidden)
        case .passwordField: hud.show(.message("Won't type into a password field. Use Copy Last Dictation in the menu."))
        case .copied: hud.show(.message("Copied. Allow Accessibility in settings to type it for you."))
        }
    }

    private func fail(_ message: String) {
        phase = .idle
        logic.reset()
        hud.show(.message(message))
    }
}

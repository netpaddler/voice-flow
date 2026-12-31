import ApplicationServices
import AVFoundation
import Combine
import ServiceManagement
import SwiftUI

struct SettingsView: View {
    @ObservedObject var settings = AppSettings.shared
    @ObservedObject var models = ModelManager.shared
    @ObservedObject var apple = AppleSpeech.shared
    var onTrusted: () -> Void

    @State private var trusted = AXIsProcessTrusted()
    @State private var micAllowed = AVCaptureDevice.authorizationStatus(for: .audio) == .authorized
    @State private var launchAtLogin = SMAppService.mainApp.status == .enabled
    @State private var key = ""
    @State private var available: [String] = []
    @State private var aiMessage = ""
    @State private var sample = "um so the meeting is at 3 no 4 on friday and uh bring the budget"
    @State private var cleaned = ""
    @State private var busy = false
    private let poll = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        Form {
            permissions
            talking
            cleanup
            service
            Section("Try it") {
                TextField("Rough text", text: $sample, axis: .vertical).labelsHidden()
                Button("Clean it up") { run { cleaned = try await CleanupClient(settings).clean(sample, app: nil) } }
                    .disabled(busy)
                if !cleaned.isEmpty { Text(cleaned).textSelection(.enabled) }
            }
            Section {
                Toggle("Open at login", isOn: $launchAtLogin)
                    .onChange(of: launchAtLogin) { _, on in
                        do {
                            if on { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() }
                        } catch {
                            launchAtLogin = SMAppService.mainApp.status == .enabled
                        }
                    }
            }
        }
        .formStyle(.grouped)
        .frame(width: 540, height: 680)
        .onAppear {
            key = settings.apiKey(settings.provider)
            if settings.activeEngine == .apple { apple.prepare() }
        }
        .onReceive(poll) { _ in
            micAllowed = AVCaptureDevice.authorizationStatus(for: .audio) == .authorized
            let now = AXIsProcessTrusted()
            if now && !trusted { onTrusted() }
            trusted = now
        }
    }

    private var permissions: some View {
        Section("Permissions") {
            permission("Microphone", "To hear you", micAllowed) {
                if AVCaptureDevice.authorizationStatus(for: .audio) == .notDetermined {
                    AVCaptureDevice.requestAccess(for: .audio) { _ in }
                } else {
                    openPrivacy("Privacy_Microphone")
                }
            }
            permission("Accessibility", "To see the hotkey and type at your cursor", trusted) {
                AXIsProcessTrustedWithOptions([kAXTrustedCheckOptionPrompt.takeUnretainedValue(): true] as CFDictionary)
            }
        }
    }

    private func permission(_ name: String, _ why: String, _ ok: Bool, _ allow: @escaping () -> Void) -> some View {
        LabeledContent {
            if ok {
                Label("Allowed", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
            } else {
                Button("Allow", action: allow)
            }
        } label: {
            Text(name)
            Text(why)
        }
    }

    private func openPrivacy(_ pane: String) {
        NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?\(pane)")!)
    }

    private var talking: some View {
        Section {
            Picker("Hotkey", selection: $settings.hotkey) {
                ForEach(Hotkey.allCases) { Text($0.label).tag($0) }
            }
            if AppleSpeech.isSupported {
                Picker("Speech engine", selection: $settings.speechEngine) {
                    ForEach(SpeechEngine.allCases) { Text($0.label).tag($0) }
                }
                .onChange(of: settings.speechEngine) { _, engine in
                    if engine == .apple { apple.prepare() }
                }
            }
            if settings.activeEngine == .apple {
                LabeledContent("Apple speech model") {
                    switch apple.state {
                    case .ready: Label("Ready", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
                    case .failed: Button("Try again") { apple.prepare() }
                    case .idle, .preparing: ProgressView().controlSize(.small)
                    }
                }
                if case .failed(let why) = apple.state { Text(why).foregroundStyle(.red) }
            } else {
                Picker("Speech model", selection: $settings.speechModel) {
                    ForEach(SpeechModel.allCases) { Text("\($0.label) (\($0.sizeLabel))").tag($0) }
                }
                if let current = models.downloading {
                    HStack {
                        ProgressView("Downloading \(current.label)", value: models.progress)
                        Button("Cancel") { models.cancel() }
                    }
                } else if settings.speechModel.isInstalled {
                    LabeledContent("Downloaded") { Button("Delete") { models.delete(settings.speechModel) } }
                } else {
                    Button("Download \(settings.speechModel.label)") { models.download(settings.speechModel) }
                }
                if let error = models.error { Text(error).foregroundStyle(.red) }
            }
        } header: {
            Text("Talking")
        } footer: {
            Text("Hold the hotkey while you talk, or tap it to start and tap again to finish. Esc cancels. The audio stays on this Mac. With cleanup on, the text goes to your AI service.")
                .frame(maxWidth: .infinity, alignment: .leading)
                .multilineTextAlignment(.leading)
        }
    }

    private var cleanup: some View {
        Section("Cleanup") {
            Toggle("Clean up with AI", isOn: $settings.cleanupEnabled)
            Picker("Style", selection: $settings.cleanupStyle) {
                ForEach(CleanupStyle.allCases) { Text($0.label).tag($0) }
            }
            Toggle("Tell the AI which app you're typing in", isOn: $settings.sendAppContext)
            VStack(alignment: .leading) {
                Text("Your words")
                Text("Names, acronyms and jargon to spell exactly. Separate with commas or new lines.")
                    .font(.caption).foregroundStyle(.secondary)
                TextEditor(text: $settings.wordList).font(.body).frame(height: 70)
            }
        }
    }

    private var service: some View {
        let p = settings.provider
        return Section("AI service") {
            Picker("Service", selection: $settings.provider) {
                ForEach(Provider.allCases) { Text($0.label).tag($0) }
            }
            .onChange(of: settings.provider) { _, new in
                key = settings.apiKey(new)
                available = []
                aiMessage = ""
            }
            if p == .local {
                TextField("Server address", text: Binding(
                    get: { settings.baseURL(p) }, set: { settings.setBaseURL(p, $0) }))
            }
            HStack {
                SecureField(p.keyRequired ? "API key" : "API key (optional)", text: $key, prompt: Text("Paste your key")).onSubmit(saveKey)
                Button("Save", action: saveKey).disabled(key == settings.apiKey(p))
            }
            if let page = p.keyPage, let url = URL(string: page), let host = url.host {
                Link("No key? Get one at \(host)", destination: url)
            }
            HStack {
                TextField("Model", text: Binding(get: { settings.model(p) }, set: { settings.setModel(p, $0) }))
                Menu("Choose") {
                    ForEach(available.isEmpty ? p.modelPresets : available, id: \.self) { id in
                        Button(id) { settings.setModel(p, id) }
                    }
                    Divider()
                    Button("Load all models") {
                        run {
                            available = try await CleanupClient(settings).listModels()
                            aiMessage = "\(available.count) models loaded. Open Choose again to pick one."
                        }
                    }
                }
                .fixedSize()
            }
            if !aiMessage.isEmpty { Text(aiMessage).foregroundStyle(.secondary) }
        }
    }

    private func saveKey() {
        aiMessage = settings.setAPIKey(settings.provider, key) ? "Key saved in your Keychain." : "Couldn't save the key."
        key = settings.apiKey(settings.provider)
    }

    private func run(_ work: @escaping () async throws -> Void) {
        busy = true
        aiMessage = ""
        Task {
            do { try await work() } catch { aiMessage = error.localizedDescription }
            busy = false
        }
    }
}

import AppKit
import ApplicationServices
import AVFoundation
import Combine
import SwiftUI

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate, NSMenuDelegate {
    private let dictation = Dictation()
    private var status: NSStatusItem!
    private var window: NSWindow?
    private var watch: AnyCancellable?

    func applicationDidFinishLaunching(_ note: Notification) {
        NSApp.mainMenu = Self.mainMenu()
        status = NSStatusBar.system.statusItem(withLength: NSStatusItem.squareLength)
        let menu = NSMenu()
        menu.delegate = self
        status.menu = menu
        watch = dictation.$phase.sink { [weak self] phase in self?.showIcon(phase) }

        dictation.listenForHotkey()
        let model = AppSettings.shared.speechModel
        var needsModel = false
        if AppSettings.shared.activeEngine == .apple {
            AppleSpeech.shared.prepare()
        } else if model.isInstalled {
            // The first load after an install compiles GPU code, which can take 20 s, so do it now.
            WhisperEngine.shared.preload(model)
        } else {
            ModelManager.shared.download(model)
            needsModel = true
        }
        let micAllowed = AVCaptureDevice.authorizationStatus(for: .audio) == .authorized
        if !AXIsProcessTrusted() || !micAllowed || needsModel { openSettings() }
    }

    func applicationWillTerminate(_ note: Notification) { WhisperEngine.shared.unload() }

    func applicationShouldHandleReopen(_ app: NSApplication, hasVisibleWindows: Bool) -> Bool {
        openSettings()
        return true
    }

    private func showIcon(_ phase: Dictation.Phase) {
        let name = switch phase {
        case .idle: "mic"
        case .recording: "mic.fill"
        case .working: "ellipsis"
        }
        status.button?.image = NSImage(systemSymbolName: name, accessibilityDescription: "Voice Flow")
    }

    func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        let title = switch dictation.phase {
        case .idle: "Start Dictation"
        case .recording: "Finish Dictation"
        case .working: "Cancel"
        }
        add(menu, title, #selector(toggle))
        let hint = NSMenuItem(title: "Or hold \(AppSettings.shared.hotkey.label)", action: nil, keyEquivalent: "")
        menu.addItem(hint)
        menu.addItem(.separator())
        if !dictation.lastText.isEmpty { add(menu, "Copy Last Dictation", #selector(copyLast)) }
        add(menu, "Settings…", #selector(openSettings), ",")
        menu.addItem(.separator())
        menu.addItem(NSMenuItem(title: "Quit Voice Flow", action: #selector(NSApplication.terminate), keyEquivalent: "q"))
    }

    private func add(_ menu: NSMenu, _ title: String, _ action: Selector, _ key: String = "") {
        let item = NSMenuItem(title: title, action: action, keyEquivalent: key)
        item.target = self
        menu.addItem(item)
    }

    @objc private func toggle() { dictation.toggle() }
    @objc private func copyLast() { TextInserter.copy(dictation.lastText) }

    @objc private func openSettings() {
        if window == nil {
            let view = SettingsView(onTrusted: { [weak self] in self?.dictation.listenForHotkey() })
            let w = NSWindow(contentViewController: NSHostingController(rootView: view))
            w.title = "Voice Flow"
            w.styleMask = [.titled, .closable, .miniaturizable]
            w.isReleasedWhenClosed = false
            w.center()
            window = w
        }
        NSApp.activate(ignoringOtherApps: true)
        window?.makeKeyAndOrderFront(nil)
    }

    /// A menu bar app shows no menus, but Cmd+V and friends in the settings window still need these.
    private static func mainMenu() -> NSMenu {
        let edit = NSMenu(title: "Edit")
        edit.addItem(withTitle: "Undo", action: Selector(("undo:")), keyEquivalent: "z")
        edit.addItem(withTitle: "Cut", action: #selector(NSText.cut), keyEquivalent: "x")
        edit.addItem(withTitle: "Copy", action: #selector(NSText.copy(_:)), keyEquivalent: "c")
        edit.addItem(withTitle: "Paste", action: #selector(NSText.paste), keyEquivalent: "v")
        edit.addItem(withTitle: "Select All", action: #selector(NSText.selectAll), keyEquivalent: "a")
        let app = NSMenu()
        app.addItem(withTitle: "Close", action: #selector(NSWindow.performClose), keyEquivalent: "w")
        app.addItem(withTitle: "Quit Voice Flow", action: #selector(NSApplication.terminate), keyEquivalent: "q")
        let main = NSMenu()
        for sub in [app, edit] {
            let item = NSMenuItem()
            item.submenu = sub
            main.addItem(item)
        }
        return main
    }
}

// Speech check without a mic: VoiceFlow --transcribe file.wav [Whisper model id, or apple]
if let i = CommandLine.arguments.firstIndex(of: "--transcribe"), CommandLine.arguments.count > i + 1 {
    let args = CommandLine.arguments
    let choice = args.count > i + 2 ? args[i + 2] : SpeechModel.base.rawValue
    let model = SpeechModel(rawValue: choice) ?? .base
    let file = try AVAudioFile(forReading: URL(fileURLWithPath: args[i + 1]))
    guard file.processingFormat.sampleRate == Recorder.sampleRate, file.processingFormat.channelCount == 1 else {
        print("Needs a 16 kHz mono file")
        exit(1)
    }
    let buffer = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: AVAudioFrameCount(file.length))!
    try file.read(into: buffer)
    let samples = Array(UnsafeBufferPointer(start: buffer.floatChannelData![0], count: Int(buffer.frameLength)))
    for run in 1...2 {
        let t = Date()
        let text: String?
        if choice == "apple" {
            guard #available(macOS 26, *) else {
                print("Apple's speech engine needs macOS 26")
                exit(1)
            }
            do {
                let heard = try await AppleSpeechSession.transcribe(samples)
                text = WhisperEngine.tidy(heard)
            } catch {
                print(error.localizedDescription)
                text = nil
            }
        } else {
            text = await WhisperEngine.shared.transcribe(samples, model: model, wordList: "")
        }
        print("run \(run): \(Int(Date().timeIntervalSince(t) * 1000)) ms: \(text ?? "FAILED")")
    }
    WhisperEngine.shared.unload()
    exit(0)
}

let delegate = AppDelegate()
NSApplication.shared.delegate = delegate
NSApplication.shared.setActivationPolicy(.accessory)
NSApplication.shared.run()

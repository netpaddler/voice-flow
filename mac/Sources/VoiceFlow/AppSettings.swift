import Foundation
import Security

enum CleanupStyle: String, CaseIterable, Identifiable {
    case light, standard
    var id: String { rawValue }
    var label: String {
        switch self {
        case .light: "Light: punctuation and filler words only"
        case .standard: "Standard: also fix grammar and sentence structure"
        }
    }
}

/// Everything the user sets. Preferences live in UserDefaults, API keys in the Keychain.
final class AppSettings: ObservableObject {
    static let shared = AppSettings()
    private let defaults = UserDefaults.standard
    private var keyCache: [Provider: String] = [:]

    private func set(_ value: Any, _ key: String) {
        objectWillChange.send()
        defaults.set(value, forKey: key)
    }

    private func choice<T: RawRepresentable>(_ key: String, _ fallback: T) -> T where T.RawValue == String {
        defaults.string(forKey: key).flatMap(T.init(rawValue:)) ?? fallback
    }

    var provider: Provider {
        get { choice("provider", .claude) }
        set { set(newValue.rawValue, "provider") }
    }
    var cleanupEnabled: Bool {
        get { defaults.object(forKey: "cleanup_enabled") as? Bool ?? true }
        set { set(newValue, "cleanup_enabled") }
    }
    var cleanupStyle: CleanupStyle {
        get { choice("cleanup_style", .standard) }
        set { set(newValue.rawValue, "cleanup_style") }
    }
    var wordList: String {
        get { defaults.string(forKey: "word_list") ?? "" }
        set { set(newValue, "word_list") }
    }
    var sendAppContext: Bool {
        get { defaults.object(forKey: "send_app_context") as? Bool ?? true }
        set { set(newValue, "send_app_context") }
    }
    var speechEngine: SpeechEngine {
        get { choice("speech_engine", .whisper) }
        set { set(newValue.rawValue, "speech_engine") }
    }
    /// The engine dictation uses. Apple's needs macOS 26, so older Macs get Whisper.
    var activeEngine: SpeechEngine { AppleSpeech.isSupported ? speechEngine : .whisper }
    var speechModel: SpeechModel {
        get { choice("whisper_model", .small) }
        set { set(newValue.rawValue, "whisper_model") }
    }
    var hotkey: Hotkey {
        get { choice("hotkey", .rightOption) }
        set { set(newValue.rawValue, "hotkey") }
    }

    func model(_ p: Provider) -> String {
        defaults.string(forKey: "model_\(p.rawValue)") ?? p.modelPresets.first ?? ""
    }
    func setModel(_ p: Provider, _ model: String) {
        set(model.trimmingCharacters(in: .whitespaces), "model_\(p.rawValue)")
    }
    func baseURL(_ p: Provider) -> String {
        defaults.string(forKey: "base_\(p.rawValue)") ?? p.defaultBaseURL
    }
    func setBaseURL(_ p: Provider, _ url: String) {
        var u = url.trimmingCharacters(in: .whitespaces)
        while u.hasSuffix("/") { u.removeLast() }
        set(u, "base_\(p.rawValue)")
    }

    func apiKey(_ p: Provider) -> String {
        if let cached = keyCache[p] { return cached }
        let key = Keychain.read(p.rawValue) ?? ""
        keyCache[p] = key
        return key
    }

    /// False if the Keychain refused to save it.
    func setAPIKey(_ p: Provider, _ key: String) -> Bool {
        let trimmed = key.trimmingCharacters(in: .whitespacesAndNewlines)
        guard Keychain.write(p.rawValue, trimmed) else { return false }
        objectWillChange.send()
        keyCache[p] = trimmed
        return true
    }
}

private enum Keychain {
    private static func query(_ account: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "app.voiceflow.mac",
            kSecAttrAccount as String: account,
        ]
    }

    static func read(_ account: String) -> String? {
        var q = query(account)
        q[kSecReturnData as String] = true
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func write(_ account: String, _ value: String) -> Bool {
        let q = query(account)
        if value.isEmpty {
            let status = SecItemDelete(q as CFDictionary)
            return status == errSecSuccess || status == errSecItemNotFound
        }
        let data = [kSecValueData as String: Data(value.utf8)]
        let status = SecItemUpdate(q as CFDictionary, data as CFDictionary)
        if status == errSecItemNotFound {
            return SecItemAdd(q.merging(data) { $1 } as CFDictionary, nil) == errSecSuccess
        }
        return status == errSecSuccess
    }
}

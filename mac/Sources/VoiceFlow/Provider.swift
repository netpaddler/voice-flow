/// The AI services a user can pick. Claude has its own format; the rest speak OpenAI chat completions.
enum Provider: String, CaseIterable, Identifiable {
    case claude, openai, grok, gemini, openrouter, local

    var id: String { rawValue }

    var label: String {
        switch self {
        case .claude: "Claude"
        case .openai: "OpenAI"
        case .grok: "Grok (xAI)"
        case .gemini: "Gemini"
        case .openrouter: "OpenRouter"
        case .local: "Local or custom"
        }
    }

    var defaultBaseURL: String {
        switch self {
        case .claude: "https://api.anthropic.com/v1"
        case .openai: "https://api.openai.com/v1"
        case .grok: "https://api.x.ai/v1"
        case .gemini: "https://generativelanguage.googleapis.com/v1beta/openai"
        case .openrouter: "https://openrouter.ai/api/v1"
        case .local: "http://localhost:11434/v1"
        }
    }

    var keyRequired: Bool { self != .local }

    var keyPage: String? {
        switch self {
        case .claude: "https://platform.claude.com/settings/keys"
        case .openai: "https://platform.openai.com/api-keys"
        case .grok: "https://console.x.ai/"
        case .gemini: "https://aistudio.google.com/apikey"
        case .openrouter: "https://openrouter.ai/keys"
        case .local: nil
        }
    }

    var modelPresets: [String] {
        self == .claude ? ["claude-haiku-5-5", "claude-sonnet-5-6", "claude-opus-5-6"] : []
    }
}

import Foundation

struct CleanupError: LocalizedError {
    let message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}

/// One AI service, called over plain HTTPS (there is no official Anthropic SDK for Swift).
struct CleanupClient {
    let provider: Provider
    let key: String
    let model: String
    let baseURL: String
    let systemPrompt: String

    init(_ s: AppSettings) {
        provider = s.provider
        key = s.apiKey(s.provider)
        model = s.model(s.provider)
        baseURL = s.baseURL(s.provider)
        systemPrompt = CleanupPrompt.system(style: s.cleanupStyle, wordList: s.wordList)
    }

    var isConfigured: Bool { (!provider.keyRequired || !key.isEmpty) && !model.isEmpty && !baseURL.isEmpty }

    func clean(_ transcript: String, app: String?) async throws -> String {
        if provider.keyRequired && key.isEmpty { throw CleanupError("Add your \(provider.label) API key in settings.") }
        if model.isEmpty { throw CleanupError("Pick a \(provider.label) model in settings.") }
        let user = CleanupPrompt.user(transcript, app: app)
        return provider == .claude ? try await claude(user, transcript) : try await openAI(user)
    }

    private func claude(_ user: String, _ transcript: String) async throws -> String {
        var body: [String: Any] = [
            "model": model,
            "max_tokens": 8192,
            // Cached once the instructions are long enough to qualify; shorter ones are sent as is.
            "system": [["type": "text", "text": systemPrompt, "cache_control": ["type": "ephemeral"]]],
            "messages": [["role": "user", "content": user]],
        ]
        // Cleanup is simple work. Low effort keeps the wait short.
        if Self.supportsEffort(model) { body["output_config"] = ["effort": "low"] }
        // If a safety classifier declines, let the server retry on another model.
        let fallback = Self.supportsFallback(model)
        if fallback { body["fallbacks"] = "default" }

        var req = try request("/messages", timeout: 20)
        if fallback { req.setValue("server-side-fallback-2026-07-01", forHTTPHeaderField: "anthropic-beta") }
        req.httpMethod = "POST"
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let json = try await send(req)

        // Declined or cut short: keep the words as spoken, so nothing is lost.
        if let stop = json["stop_reason"] as? String, stop == "refusal" || stop == "max_tokens" { return transcript }
        let blocks = json["content"] as? [[String: Any]] ?? []
        let text = blocks.filter { $0["type"] as? String == "text" }.compactMap { $0["text"] as? String }.joined()
        return CleanupPrompt.tidyOutput(text)
    }

    private func openAI(_ user: String) async throws -> String {
        var req = try request("/chat/completions", timeout: 60) // local models can be slow
        req.httpMethod = "POST"
        req.httpBody = try JSONSerialization.data(withJSONObject: [
            "model": model,
            "stream": false,
            "messages": [["role": "system", "content": systemPrompt], ["role": "user", "content": user]],
        ] as [String: Any])
        let json = try await send(req)
        let choice = (json["choices"] as? [[String: Any]])?.first
        guard let text = (choice?["message"] as? [String: Any])?["content"] as? String else {
            throw CleanupError("\(provider.label) sent back an empty answer.")
        }
        return CleanupPrompt.tidyOutput(text)
    }

    func listModels() async throws -> [String] {
        let json = try await send(request(provider == .claude ? "/models?limit=1000" : "/models", timeout: 20))
        let ids = (json["data"] as? [[String: Any]] ?? []).compactMap { $0["id"] as? String }
            .map { $0.hasPrefix("models/") ? String($0.dropFirst(7)) : $0 }
        return provider == .claude ? ids : ids.sorted()
    }

    /// Costs no tokens. Opens the connection while the user talks so the real call starts faster.
    func warmUp() async {
        guard isConfigured, let req = try? request("/models", timeout: 10) else { return }
        _ = try? await URLSession.shared.data(for: req)
    }

    private func request(_ path: String, timeout: TimeInterval) throws -> URLRequest {
        guard let url = URL(string: baseURL + path), url.host != nil else {
            throw CleanupError("The \(provider.label) server address isn't valid.")
        }
        var req = URLRequest(url: url, timeoutInterval: timeout)
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if provider == .claude {
            req.setValue(key, forHTTPHeaderField: "x-api-key")
            req.setValue("2026-10-21", forHTTPHeaderField: "anthropic-version")
        } else if !key.isEmpty {
            req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        }
        return req
    }

    private func send(_ req: URLRequest) async throws -> [String: Any] {
        let data: Data, response: URLResponse
        do {
            (data, response) = try await URLSession.shared.data(for: req)
        } catch {
            if Task.isCancelled { throw CancellationError() }
            throw CleanupError("Couldn't reach \(provider.label). Check your connection.")
        }
        let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else {
            let detail = (json?["error"] as? [String: Any])?["message"] as? String ?? ""
            switch code {
            case 401: throw CleanupError("\(provider.label) rejected the API key. Check it in settings.")
            case 403: throw CleanupError("This \(provider.label) key can't use that model.")
            case 404: throw CleanupError("\(provider.label) doesn't know model \"\(model)\". Pick another in settings.")
            case 429: throw CleanupError("\(provider.label) rate limit or quota hit. \(detail)")
            case 529: throw CleanupError("\(provider.label) is overloaded right now.")
            default: throw CleanupError("\(provider.label) error \(code): \(detail)")
            }
        }
        guard let json else { throw CleanupError("\(provider.label) sent back something that isn't JSON.") }
        return json
    }

    static func supportsEffort(_ model: String) -> Bool {
        model.range(
            of: "^claude-(fable|mythos|opus|sonnet|haiku)-5|^claude-opus-4-[5-8]|^claude-sonnet-4-6",
            options: .regularExpression) != nil
    }

    static func supportsFallback(_ model: String) -> Bool {
        [
            "claude-fable-5-2", "claude-fable-5-1", "claude-mythos-5-2", "claude-mythos-5-1",
            "claude-opus-5-6", "claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-6", "claude-sonnet-5-5",
        ].contains(model)
    }
}

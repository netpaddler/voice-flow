import AppKit

enum Hotkey: String, CaseIterable, Identifiable {
    case rightOption, rightCommand, fn

    var id: String { rawValue }

    var label: String {
        switch self {
        case .rightOption: "Right Option"
        case .rightCommand: "Right Command"
        case .fn: "Fn (Globe)"
        }
    }

    private var keyCode: UInt16 {
        switch self {
        case .rightOption: 61
        case .rightCommand: 54
        case .fn: 63
        }
    }

    /// The flag bit for this one key. AppKit's own flags don't tell left from right.
    private var mask: UInt {
        switch self {
        case .rightOption: 0x40
        case .rightCommand: 0x10
        case .fn: NSEvent.ModifierFlags.function.rawValue
        }
    }

    /// True for pressed, false for released, nil if the event is some other key.
    func pressed(_ e: NSEvent) -> Bool? {
        e.type == .flagsChanged && e.keyCode == keyCode ? e.modifierFlags.rawValue & mask != 0 : nil
    }
}

/// Hold the key to talk and let go to finish, or tap it to start and tap again to finish.
struct HotkeyLogic {
    enum Action { case start, stop, cancel }
    private enum State { case idle, holding(since: TimeInterval), latched }

    static let tapLimit = 0.35
    private var state = State.idle

    mutating func reset() { state = .idle }

    /// Recording was started from the menu, so the next press should stop it.
    mutating func latch() { state = .latched }

    mutating func key(pressed: Bool, at t: TimeInterval) -> Action? {
        switch (state, pressed) {
        case (.idle, true):
            state = .holding(since: t)
            return .start
        case (.holding(let since), false):
            if t - since < Self.tapLimit {
                state = .latched
                return nil
            }
            state = .idle
            return .stop
        case (.latched, true):
            state = .idle
            return .stop
        default:
            return nil
        }
    }

    /// Another key went down. While holding, that means a shortcut such as Option+E, not dictation.
    mutating func otherKey(isEscape: Bool) -> Action? {
        switch state {
        case .idle: return nil
        case .latched where !isEscape: return nil
        default:
            state = .idle
            return .cancel
        }
    }
}

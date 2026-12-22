import AppKit
import ApplicationServices
import Carbon.HIToolbox

/// Puts text at the cursor by pasting it, then gives the user their clipboard back.
/// Pasting works everywhere, while writing through Accessibility fails silently in many browsers.
@MainActor
enum TextInserter {
    enum Result { case inserted, passwordField, copied }

    static func insert(_ text: String) -> Result {
        guard AXIsProcessTrusted() else {
            copy(text)
            return .copied
        }
        let field = focusedField()
        if IsSecureEventInputEnabled() && !frontAppIsTerminal || field?.isSecure == true { return .passwordField }

        let spaced = withSpacing(text, before: field?.before, after: field?.after)
        let board = NSPasteboard.general
        let saved = snapshot(board)
        board.clearContents()
        let item = NSPasteboardItem()
        item.setString(spaced, forType: .string)
        // Tells clipboard managers not to keep this.
        item.setString("", forType: .init("org.nspasteboard.TransientType"))
        item.setString("", forType: .init("org.nspasteboard.ConcealedType"))
        board.writeObjects([item])
        let ours = board.changeCount

        pressCommandV()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) {
            guard board.changeCount == ours else { return } // the user copied something meanwhile
            board.clearContents()
            if !saved.isEmpty { board.writeObjects(saved) }
        }
        return .inserted
    }

    static func copy(_ text: String) {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
    }

    nonisolated static func withSpacing(_ text: String, before: Character?, after: Character?) -> String {
        let tight: Set<Character> = [".", ",", "!", "?", ";", ":", ")", "]", "}", "'", "\""]
        let open: Set<Character> = ["(", "[", "{"]
        var out = text
        if let before, !before.isWhitespace, !open.contains(before), let first = text.first, !tight.contains(first) {
            out = " " + out
        }
        if let after, !after.isWhitespace, !tight.contains(after), out.last?.isWhitespace == false { out += " " }
        return out
    }

    private struct Field {
        var isSecure = false
        var before: Character?
        var after: Character?
    }

    /// Terminals can keep secure input on all the time, so it doesn't mean a password there.
    private static var frontAppIsTerminal: Bool {
        ["com.apple.Terminal", "com.googlecode.iterm2"]
            .contains(NSWorkspace.shared.frontmostApplication?.bundleIdentifier ?? "")
    }

    private static func focusedField() -> Field? {
        let system = AXUIElementCreateSystemWide()
        AXUIElementSetMessagingTimeout(system, 0.3) // don't hang on a frozen app
        guard let ref = attribute(system, kAXFocusedUIElementAttribute),
              CFGetTypeID(ref) == AXUIElementGetTypeID() else { return nil }
        let element = ref as! AXUIElement
        var field = Field()
        field.isSecure = attribute(element, kAXSubroleAttribute) as? String == kAXSecureTextFieldSubrole
        guard !field.isSecure,
              let raw = attribute(element, kAXSelectedTextRangeAttribute),
              CFGetTypeID(raw) == AXValueGetTypeID() else { return field }
        var range = CFRange()
        guard AXValueGetValue(raw as! AXValue, .cfRange, &range) else { return field }
        if range.location > 0 { field.before = character(element, range.location - 1) }
        field.after = character(element, range.location + range.length)
        return field
    }

    private static func attribute(_ element: AXUIElement, _ name: String) -> CFTypeRef? {
        var out: CFTypeRef?
        return AXUIElementCopyAttributeValue(element, name as CFString, &out) == .success ? out : nil
    }

    private static func character(_ element: AXUIElement, _ index: Int) -> Character? {
        var range = CFRange(location: index, length: 1)
        guard let param = AXValueCreate(.cfRange, &range) else { return nil }
        var out: CFTypeRef?
        guard AXUIElementCopyParameterizedAttributeValue(
            element, kAXStringForRangeParameterizedAttribute as CFString, param, &out) == .success else { return nil }
        return (out as? String)?.first
    }

    private static func snapshot(_ board: NSPasteboard) -> [NSPasteboardItem] {
        (board.pasteboardItems ?? []).map { old in
            let copy = NSPasteboardItem()
            for type in old.types {
                if let data = old.data(forType: type) { copy.setData(data, forType: type) }
            }
            return copy
        }
    }

    private static func pressCommandV() {
        // ponytail: assumes V sits where it does on QWERTY; look the key up by layout if Dvorak users show up.
        let source = CGEventSource(stateID: .combinedSessionState)
        for down in [true, false] {
            let e = CGEvent(keyboardEventSource: source, virtualKey: CGKeyCode(kVK_ANSI_V), keyDown: down)
            e?.flags = .maskCommand
            e?.post(tap: .cghidEventTap)
        }
    }
}

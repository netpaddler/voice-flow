import AppKit
import SwiftUI

/// The small pill near the bottom of the screen that shows what Voice Flow is doing.
@MainActor
final class Hud: ObservableObject {
    enum Phase: Equatable { case hidden, starting, recording, working, message(String) }

    @Published private(set) var phase = Phase.hidden
    @Published var level: Float = 0
    private var hide: DispatchWorkItem?

    private lazy var panel: NSPanel = {
        let p = NSPanel(
            contentRect: NSRect(x: 0, y: 0, width: 520, height: 80),
            styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
        p.level = .statusBar
        p.isOpaque = false
        p.backgroundColor = .clear
        p.hasShadow = false
        p.ignoresMouseEvents = true
        p.hidesOnDeactivate = false
        p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary]
        p.contentView = NSHostingView(rootView: HudView(hud: self))
        return p
    }()

    func show(_ new: Phase) {
        hide?.cancel()
        phase = new
        if new == .hidden {
            panel.orderOut(nil)
            return
        }
        let mouse = NSEvent.mouseLocation
        if let area = (NSScreen.screens.first { $0.frame.contains(mouse) } ?? NSScreen.main)?.visibleFrame {
            panel.setFrameOrigin(NSPoint(x: area.midX - panel.frame.width / 2, y: area.minY + 40))
        }
        panel.orderFrontRegardless()
        if case .message = new {
            let work = DispatchWorkItem { [weak self] in self?.show(.hidden) }
            hide = work
            DispatchQueue.main.asyncAfter(deadline: .now() + 4, execute: work)
        }
    }
}

private struct HudView: View {
    @ObservedObject var hud: Hud

    var body: some View {
        content
            .font(.system(size: 13, weight: .medium))
            .foregroundStyle(.white)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(.black.opacity(0.85), in: Capsule())
            .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var hearing: Bool { hud.phase == .recording }

    @ViewBuilder private var content: some View {
        switch hud.phase {
        case .hidden:
            EmptyView()
        case .starting, .recording:
            // Dim until the mic is live, so the user knows when to start talking.
            HStack(spacing: 3) {
                ForEach(0..<5, id: \.self) { i in
                    Capsule().frame(width: 4, height: 5 + 17 * CGFloat(hearing ? hud.level : 0) * [0.5, 0.8, 1, 0.8, 0.5][i])
                }
            }
            .frame(height: 22)
            .opacity(hearing ? 1 : 0.35)
            .animation(.easeOut(duration: 0.1), value: hud.level)
            .accessibilityLabel(hearing ? "Listening" : "Starting the mic")
        case .working:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small).colorScheme(.dark)
                Text("Writing")
            }
        case .message(let text):
            Text(text).lineLimit(2).multilineTextAlignment(.center)
        }
    }
}

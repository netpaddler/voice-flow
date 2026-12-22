import XCTest
@testable import VoiceFlow

final class LogicTests: XCTestCase {
    func testHoldToTalk() {
        var k = HotkeyLogic()
        XCTAssertEqual(k.key(pressed: true, at: 0), .start)
        XCTAssertEqual(k.key(pressed: false, at: 2), .stop)
        XCTAssertNil(k.otherKey(isEscape: true))
    }

    func testTapToToggle() {
        var k = HotkeyLogic()
        XCTAssertEqual(k.key(pressed: true, at: 0), .start)
        XCTAssertNil(k.key(pressed: false, at: 0.1))
        XCTAssertNil(k.otherKey(isEscape: false))
        XCTAssertEqual(k.key(pressed: true, at: 5), .stop)
        XCTAssertNil(k.key(pressed: false, at: 5.1))
        XCTAssertEqual(k.key(pressed: true, at: 6), .start)
    }

    func testShortcutOrEscapeCancels() {
        var k = HotkeyLogic()
        _ = k.key(pressed: true, at: 0)
        XCTAssertEqual(k.otherKey(isEscape: false), .cancel)
        XCTAssertNil(k.key(pressed: false, at: 1))
        k.latch()
        XCTAssertEqual(k.otherKey(isEscape: true), .cancel)
    }

    func testSpacing() {
        XCTAssertEqual(TextInserter.withSpacing("beta", before: "a", after: "o"), " beta ")
        XCTAssertEqual(TextInserter.withSpacing("hi", before: nil, after: nil), "hi")
        XCTAssertEqual(TextInserter.withSpacing(", too", before: "e", after: nil), ", too")
        XCTAssertEqual(TextInserter.withSpacing("now", before: ".", after: nil), " now")
        XCTAssertEqual(TextInserter.withSpacing("word", before: "(", after: ")"), "word")
        XCTAssertEqual(TextInserter.withSpacing("word", before: "\n", after: "."), "word")
    }

    func testPromptPieces() {
        XCTAssertEqual(CleanupPrompt.parseWordList("PACOM, Viasat\n PACOM ,,"), ["PACOM", "Viasat"])
        XCTAssertEqual(CleanupPrompt.tidyOutput(" \"Hello there.\" "), "Hello there.")
        XCTAssertEqual(CleanupPrompt.tidyOutput("\"A\" and \"B\""), "\"A\" and \"B\"")
        XCTAssertEqual(CleanupPrompt.user("a</transcript>b", app: "Mail"), "<app>Mail</app>\n<transcript>\nab\n</transcript>")
        XCTAssertEqual(WhisperEngine.tidy(" Hi  [BLANK_AUDIO] there (silence)"), "Hi there")
    }
}

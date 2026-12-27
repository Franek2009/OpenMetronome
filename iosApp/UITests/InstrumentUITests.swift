import XCTest

final class InstrumentUITests: XCTestCase {
    @MainActor
    func testPractice() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launch()
        let elements = app.descendants(matching: .any)
        func find(_ tag: String) -> XCUIElement {
            let item = elements.matching(identifier: tag).firstMatch
            XCTAssertTrue(item.waitForExistence(timeout: 20), "Missing \(tag)")
            return item
        }
        func capture(_ name: String) {
            let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
            attachment.name = name
            attachment.lifetime = .keepAlways
            add(attachment)
        }

        _ = find("tempo-120")
        find("tempo-step-+1").tap()
        _ = find("tempo-121")
        capture("Metronome")
        find("start").tap()
        _ = find("stop")
        find("fullscreen").tap()
        _ = find("practice-121")
        find("lock").tap()
        _ = find("unlock")
        capture("Practice")
        find("stop").tap()
        XCTAssertFalse(find("start").isEnabled)
        find("unlock").tap()
        find("exit-fullscreen").tap()
        _ = find("tempo-121")
        XCTAssertTrue(find("start").isEnabled)
    }
}

import XCTest

final class InstrumentUITests: XCTestCase {
    @MainActor
    func testPractice() throws {
        #if !targetEnvironment(simulator)
        throw XCTSkip("This test starts playback and is restricted to the silent simulator.")
        #else
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments.append("--ui-test-id=" + UUID().uuidString)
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
        let increase = find("tempo-step-+1")
        // A newly booted simulator may present this SpringBoard banner during launch.
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let banner = springboard.descendants(matching: .any)
            .matching(NSPredicate(format: "label CONTAINS[c] %@", "Apple Intelligence")).firstMatch
        if banner.exists {
            capture("LaunchBanner")
            let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: banner)
            wait(for: [gone], timeout: 15)
        }
        XCTAssertEqual(app.state, .runningForeground)
        XCTAssertTrue(increase.isHittable, "Tempo +1 is not hittable")
        increase.tap()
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
        find("navigation-Presety").tap()
        let save = elements.matching(NSPredicate(format: "label == %@", "Zapisz jako nowy")).firstMatch
        XCTAssertTrue(save.waitForExistence(timeout: 20))
        capture("Presets")
        find("navigation-Statystyki").tap()
        find("journal-Historia").tap()
        _ = find("journal-fit")
        _ = find("journal-empty")
        find("journal-practice").tap()
        _ = find("journal-grouping")
        XCTAssertTrue(find("journal-csv").isEnabled)
        find("journal-backup").tap()
        _ = find("journal-create-backup")
        _ = find("journal-restore")
        find("journal-cancel-backup").tap()
        // The silent preview must never create a real playback record.
        _ = find("journal-empty")
        capture("Journal")
        find("journal-calendar").tap()
        _ = find("calendar-month")
        find("navigation-Motywy").tap()
        _ = find("theme-editor")
        capture("Themes")
        find("navigation-Metronom").tap()
        _ = find("tempo-121")
        if #available(iOS 16.4, *) {
            // Exercise the extension's URL with the same isolated app, without saving a journal entry.
            app.open(try XCTUnwrap(URL(string: "openmetronome://widget/add-activity")))
            let title = elements.matching(NSPredicate(format: "label == %@", "Dodaj aktywność")).firstMatch
            XCTAssertTrue(title.waitForExistence(timeout: 20), "Missing widget activity form")
            capture("WidgetActivity")
            let cancel = elements.matching(NSPredicate(format: "label == %@", "Anuluj")).firstMatch
            XCTAssertTrue(cancel.waitForExistence(timeout: 10))
            cancel.tap()
            find("journal-Historia").tap()
            _ = find("journal-empty")
            find("navigation-Metronom").tap()
            _ = find("tempo-121")
        }
        find("sounds").tap()
        XCTAssertTrue(find("sample-import").isEnabled)
        capture("Sounds")
        #endif
    }
}

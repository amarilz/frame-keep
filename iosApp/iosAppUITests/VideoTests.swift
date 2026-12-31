import XCTest

final class VideoTests: XCTestCase {
    let app = XCUIApplication()

    private func tap(_ title: String) {
        let button = app.buttons[title]
        XCTAssertTrue(button.waitForExistence(timeout: 15), app.debugDescription)
        button.tap()
    }

    func testSkipSilence() {
        continueAfterFailure = false
        app.launchEnvironment["FRAME_KEEP_TEST_DIRECTORY"] = UUID().uuidString
        app.launchEnvironment["FRAME_KEEP_TEST_VIDEO"] = "silence.mp4"
        app.launch()
        XCTAssertTrue(app.staticTexts["silence.mp4"].waitForExistence(timeout: 15))
        app.staticTexts["silence.mp4"].tap()
        tap("Pause")
        tap("Back 15 seconds")
        tap("1.0×")
        let toggle = app.descendants(matching: .any)["Skip pauses"].firstMatch
        XCTAssertTrue(toggle.waitForExistence(timeout: 5), app.debugDescription)
        toggle.tap()
        XCTAssertTrue(app.staticTexts["00:12 left"].waitForExistence(timeout: 5), app.debugDescription)
        tap("Play")
        XCTAssertTrue(app.staticTexts["00:09"].waitForExistence(timeout: 6), app.debugDescription)
        if app.buttons["Pause"].exists { app.buttons["Pause"].tap() }
        tap("Library")
        tap("Playback statistics")
        XCTAssertTrue(app.staticTexts["Skipped pauses"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["days"].exists)
        XCTAssertTrue(app.staticTexts["hours"].exists)
        XCTAssertTrue(app.staticTexts["minutes"].exists)
        XCTAssertTrue(app.staticTexts["seconds"].exists)
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label MATCHES '[5-9]'")).count > 0)
        tap("Back")
        app.staticTexts["silence.mp4"].firstMatch.tap()
        tap("1.0×")
        toggle.tap()
        tap("Back 15 seconds")
        XCTAssertTrue(app.staticTexts["00:12 left"].waitForExistence(timeout: 5), app.debugDescription)
    }

    func testImportPlaybackAndClipReview() {
        continueAfterFailure = false
        app.launchEnvironment["FRAME_KEEP_TEST_DIRECTORY"] = UUID().uuidString
        app.launchEnvironment["FRAME_KEEP_TEST_VIDEO"] = "fixture.mp4"
        app.launch()
        XCTAssertTrue(app.staticTexts["fixture.mp4"].waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["Pause"].exists)
        app.staticTexts["fixture.mp4"].tap()
        tap("Pause")
        tap("1.0×")
        tap("Increase speed")
        XCTAssertTrue(app.buttons["1.1×"].waitForExistence(timeout: 5))
        tap("1.1×")
        tap("Library")
        XCTAssertTrue(app.buttons["Play"].waitForExistence(timeout: 5))
        tap("1.1×")
        tap("Increase speed")
        XCTAssertTrue(app.buttons["1.2×"].waitForExistence(timeout: 5))
        tap("Decrease speed")
        tap("Back 15 seconds")
        app.staticTexts["fixture.mp4"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Play"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Decrease speed"].exists)
        tap("Create clip")
        let timeline = app.descendants(matching: .any)["Clip timeline"]
        XCTAssertTrue(timeline.waitForExistence(timeout: 5), app.debugDescription)
        let start = timeline.coordinate(withNormalizedOffset: CGVector(dx: 0.02, dy: 0.5))
        let middle = timeline.coordinate(withNormalizedOffset: CGVector(dx: 0.52, dy: 0.5))
        start.press(forDuration: 0.1, thenDragTo: middle)
        tap("Export clip")
        tap("Open outbox")
        XCTAssertTrue(app.buttons["Set up email"].waitForExistence(timeout: 5), app.debugDescription)
        tap("Back")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "–00:08")).firstMatch.exists)
        tap("Cancel")
        tap("Library")
        XCTAssertTrue(app.staticTexts["fixture.mp4"].waitForExistence(timeout: 5))
        app.terminate()
        app.launchEnvironment.removeValue(forKey: "FRAME_KEEP_TEST_VIDEO")
        app.launch()
        app.staticTexts["fixture.mp4"].tap()
        XCTAssertTrue(app.buttons["1.1×"].waitForExistence(timeout: 10), app.debugDescription)
        tap("Library")
        tap("Stop playback")
        app.staticTexts["fixture.mp4"].press(forDuration: 0.8)
        tap("Mark as watched")
        XCTAssertTrue(app.staticTexts["Completed"].waitForExistence(timeout: 5))
        app.staticTexts["fixture.mp4"].press(forDuration: 0.8)
        tap("Mark as unwatched")
        XCTAssertTrue(app.staticTexts["00:00 / 00:08"].waitForExistence(timeout: 5))
        app.staticTexts["fixture.mp4"].tap()
        XCTAssertTrue(app.buttons["Library"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Completed"].waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["Library"].exists)
        XCTAssertFalse(app.buttons["Stop playback"].exists)
    }
}

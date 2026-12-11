import XCTest

@MainActor
final class GrooveUITests: XCTestCase {
    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    private func launchDemoApp() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-GrooveDemoMode", "YES"]
        app.launch()
        return app
    }

    func testDemoHomeUpNextSidebarAndLibrary() {
        let app = launchDemoApp()

        // Boots directly into Home with the demo multi-server library and Now Playing bar (no login wall).
        XCTAssertTrue(app.staticTexts["Hollow Talk"].waitForExistence(timeout: 12), "Expected demo track in Now Playing bar")

        // Open the full-height Up Next sidebar and verify queued demo songs render.
        let upNextButton = app.buttons["Up Next"].firstMatch
        XCTAssertTrue(upNextButton.waitForExistence(timeout: 5))
        upNextButton.tap()
        XCTAssertTrue(app.staticTexts["Too Much Too Soon"].waitForExistence(timeout: 5), "Expected queued song in Up Next sidebar")

        // Close Up Next and switch to Library to verify unified multi-server albums.
        upNextButton.tap()
        let libraryButton = app.buttons["Library"].firstMatch
        XCTAssertTrue(libraryButton.waitForExistence(timeout: 5))
        libraryButton.tap()
        XCTAssertTrue(app.staticTexts["American Idiot"].waitForExistence(timeout: 6), "Expected Jellyfin demo album in Library")
    }

    func testDemoNowPlayingLyricsAndShareSubmenu() {
        let app = launchDemoApp()

        let miniTitle = app.staticTexts["Hollow Talk"].firstMatch
        XCTAssertTrue(miniTitle.waitForExistence(timeout: 12))
        miniTitle.tap()

        // Full-screen Now Playing opens with synced demo lyrics and More Options menu.
        XCTAssertTrue(app.buttons["More Options"].waitForExistence(timeout: 6))
        app.buttons["More Options"].tap()

        let shareMenu = app.buttons["Share"].firstMatch
        XCTAssertTrue(shareMenu.waitForExistence(timeout: 5), "Expected Share submenu in More Options")
        shareMenu.tap()

        XCTAssertTrue(app.buttons["song.link"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Spotify"].exists)
        XCTAssertTrue(app.buttons["YouTube Music"].exists)
    }

    func testDemoSettingsOpensAndClosesCleanly() {
        let app = launchDemoApp()
        XCTAssertTrue(app.staticTexts["Hollow Talk"].waitForExistence(timeout: 12))

        let settingsButton = app.buttons["groove.dock.settings"].firstMatch
        XCTAssertTrue(settingsButton.waitForExistence(timeout: 5))
        settingsButton.tap()

        XCTAssertTrue(app.buttons["Done"].waitForExistence(timeout: 5))
        app.buttons["Done"].tap()
        XCTAssertTrue(app.staticTexts["Hollow Talk"].waitForExistence(timeout: 5))
    }

    func testDemoUpNextSwipeToRemoveAndLyricsTapOpensNowPlaying() {
        let app = launchDemoApp()
        XCTAssertTrue(app.staticTexts["Hollow Talk"].waitForExistence(timeout: 12))

        // Open Up Next sidebar and swipe left across an upcoming row to remove it.
        let upNextButton = app.buttons["Up Next"].firstMatch
        XCTAssertTrue(upNextButton.waitForExistence(timeout: 5))
        upNextButton.tap()

        let upcoming = app.staticTexts["Too Much Too Soon"].firstMatch
        XCTAssertTrue(upcoming.waitForExistence(timeout: 5))
        // Drag >130pt left across the row to trigger SwipeToRemoveQueueRow (either full-swipe or reveal + tap Remove).
        let start = upcoming.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.5))
        let end = upcoming.coordinate(withNormalizedOffset: CGVector(dx: -0.9, dy: 0.5))
        start.press(forDuration: 0.05, thenDragTo: end)
        let removeBtn = app.buttons["Remove"].firstMatch
        if removeBtn.waitForExistence(timeout: 1.5) {
            removeBtn.tap()
        }

        // Wait for removal animation: Too Much Too Soon disappears while Hollow Talk remains playing.
        let gone = NSPredicate(format: "exists == false")
        expectation(for: gone, evaluatedWith: upcoming)
        waitForExpectations(timeout: 5)
        XCTAssertTrue(app.staticTexts["Hollow Talk"].exists)

        // Close sidebar and tap the live Lyrics preview in the bottom bar; in landscape it opens full-screen Now Playing directly.
        upNextButton.tap()
        let lyricsPreview = app.buttons["Lyrics preview"].firstMatch
        if lyricsPreview.waitForExistence(timeout: 3) {
            lyricsPreview.tap()
            XCTAssertTrue(app.buttons["More Options"].waitForExistence(timeout: 6), "Expected tapping lyrics preview to open Now Playing")
            // Toggle Up Next inside full-screen Now Playing for the 3-column stage.
            let npQueue = app.buttons["Up Next"].firstMatch
            XCTAssertTrue(npQueue.waitForExistence(timeout: 4))
            npQueue.tap()
            XCTAssertTrue(app.staticTexts["Smooth Operator"].waitForExistence(timeout: 5), "Expected 3-column Up Next queue inside Now Playing")
        }
    }
}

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
}

import XCTest

/// Walks the Pure Lightning screens over an in-memory wallet. No daemon starts.
final class PureLightningUITests: XCTestCase {
    private func launch(_ state: String) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        // The texts below contain amounts, which follow the region.
        app.launchArguments = ["--pure-lightning-test", state, "-AppleLocale", "en_US"]
        app.launch()
        return app
    }

    private func capture(_ name: String) {
        let screenshot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        screenshot.name = name
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }

    func testOfferLeadsToSetupAndDisappears() {
        let app = launch("offer")
        XCTAssertTrue(app.staticTexts["Upgrade to Pure Lightning"].waitForExistence(timeout: 10))
        capture("offer")
        app.buttons["pureLightning.learnMore"].tap()
        let upgrade = app.buttons["pureLightning.upgrade"]
        XCTAssertTrue(upgrade.waitForExistence(timeout: 5))
        capture("upgrade")
        upgrade.tap()
        XCTAssertTrue(app.staticTexts["Setting up"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["Upgrade to Pure Lightning"].exists)
        capture("setting-up")
    }

    func testNotNowHidesTheOfferButKeepsTheSetting() {
        let app = launch("offer")
        let notNow = app.buttons["pureLightning.notNow"]
        XCTAssertTrue(notNow.waitForExistence(timeout: 10))
        notNow.tap()
        XCTAssertFalse(app.staticTexts["Upgrade to Pure Lightning"].exists)
        app.buttons["wallet.settings"].tap()
        XCTAssertTrue(app.buttons["settings.pureLightning"].waitForExistence(timeout: 5))
    }

    func testReadyWalletLooksLikeAnyOtherAndCanTurnOff() {
        let app = launch("ready")
        XCTAssertTrue(app.descendants(matching: .any)["wallet.balance"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.staticTexts["Pure Lightning"].exists)
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Coffee"))
            .firstMatch.waitForExistence(timeout: 5))
        capture("ready")
        app.buttons["wallet.settings"].tap()
        let row = app.buttons["settings.pureLightning"]
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        capture("settings")
        row.tap()
        let toggle = app.switches["pureLightning.toggle"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
        capture("setting")
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        XCTAssertTrue(app.staticTexts["Turning off"].waitForExistence(timeout: 5))
    }

    func testEveryUnsettledStateSaysWhatHappens() {
        let texts = ["waiting_for_funds": "Starts after your funds confirm",
                     "waiting_for_refresh": "Starts after your balance refreshes",
                     "moving_on_chain": "Your balance is moving on-chain",
                     "retrying": "Isn’t set up"]
        for (state, text) in texts.sorted(by: { $0.key < $1.key }) {
            let app = launch(state)
            let shown = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
            XCTAssertTrue(shown.waitForExistence(timeout: 10), state)
            capture(state)
        }
    }

    func testRefreshShowsOnlyInSettings() {
        let app = launch("refreshing")
        let settings = app.buttons["wallet.settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["wallet.pureLightning"].exists)
        settings.tap()
        app.buttons["settings.pureLightning"].tap()
        XCTAssertTrue(app.staticTexts["Your balance is refreshing"].waitForExistence(timeout: 5))
        capture("refreshing")
    }

    func testLowBalanceNamesTheMinimum() {
        // Before the upgrade, and after it when the balance dropped.
        for (state, text) in [("low_balance", "You need a little more balance"),
                              ("needs_balance", "Starts when your balance reaches 21,000 sats")] {
            let app = launch(state)
            let settings = app.buttons["wallet.settings"]
            XCTAssertTrue(settings.waitForExistence(timeout: 10))
            settings.tap()
            app.buttons["settings.pureLightning"].tap()
            let shown = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
            XCTAssertTrue(shown.waitForExistence(timeout: 5), state)
            capture(state)
        }
    }

    func testFailedSetupCanBeRetried() {
        let app = launch("retrying")
        let row = app.buttons["wallet.pureLightning"]
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        row.tap()
        XCTAssertTrue(app.staticTexts["Pure Lightning isn’t set up"].waitForExistence(timeout: 5))
        capture("failed")
        app.buttons["pureLightning.retry"].tap()
        XCTAssertTrue(app.staticTexts["Setting up"].waitForExistence(timeout: 5))
    }
}

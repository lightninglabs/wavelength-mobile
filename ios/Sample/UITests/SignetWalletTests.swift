import XCTest

/// Opt-in smoke coverage against the pinned binding and configured signet services.
/// Requests are created, but this test never funds the wallet or sends a payment.
final class SignetWalletTests: XCTestCase {
    func testMainnetSelectionCanBeCancelledWithoutChangingWallets() throws {
        guard ProcessInfo.processInfo.environment["WAVELENGTH_UI_SIGNET"] == "1" else {
            throw XCTSkip("Set WAVELENGTH_UI_SIGNET=1 to run the live signet smoke test")
        }
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-selectedNetwork", "signet"]
        app.launch()
        waitForWallet(app)
        app.buttons["wallet.settings"].tap()
        app.buttons["wallet.network"].tap()
        app.buttons["network.mainnet"].tap()
        XCTAssertTrue(app.buttons["network.confirmMainnet"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Mainnet uses real bitcoin."].exists)
        XCTAssertEqual(app.alerts.count, 0)
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "Mainnet inline confirmation"
        screenshot.lifetime = .keepAlways
        add(screenshot)
        app.buttons["Cancel"].tap()
        XCTAssertFalse(app.buttons["network.confirmMainnet"].exists)
        app.buttons["Done"].tap()
        XCTAssertTrue(app.buttons["wallet.network"].label.contains("Signet"))
    }

    func testRequestsSurviveForegroundAndProcessRestart() throws {
        guard ProcessInfo.processInfo.environment["WAVELENGTH_UI_SIGNET"] == "1" else {
            throw XCTSkip("Set WAVELENGTH_UI_SIGNET=1 to run the live signet smoke test")
        }
        continueAfterFailure = false

        let app = XCUIApplication()
        app.launchArguments = ["-selectedNetwork", "signet"]
        app.launchEnvironment = ["WAVELENGTH_AUTOCREATE": "1"]
        app.launch()
        waitForWallet(app)

        app.buttons["wallet.receive"].tap()
        XCTAssertTrue(app.buttons["On-chain"].waitForExistence(timeout: 10))
        app.buttons["On-chain"].tap()
        app.buttons["receive.create"].tap()
        let address = app.textViews["receive.request"]
        XCTAssertTrue(address.waitForExistence(timeout: 30))
        XCTAssertTrue((address.value as? String)?.hasPrefix("tb1") == true)
        app.buttons["Close"].tap()

        app.buttons["wallet.receive"].tap()
        let amount = app.textFields["receive.amount"]
        XCTAssertTrue(amount.waitForExistence(timeout: 5))
        app.typeText("50000")
        let memo = "Signet smoke \(UUID().uuidString)"
        app.buttons["Note"].tap()
        app.textFields["receive.memo"].tap()
        app.textFields["receive.memo"].typeText(memo)
        let create = app.buttons["receive.create"]
        XCTAssertTrue(create.isHittable)
        create.tap()
        XCTAssertTrue(app.buttons["Details"].waitForExistence(timeout: 45))
        let request = app.staticTexts["receive.request"]
        XCTAssertFalse(request.exists)
        app.buttons["receive.copy"].tap()
        app.buttons["Details"].tap()
        XCTAssertTrue(request.waitForExistence(timeout: 45))
        XCTAssertTrue(request.label.lowercased().hasPrefix("lntb"))
        let invoice = request.label
        app.buttons["Close"].tap()

        // Send replaces the destination editor with the decoded invoice.
        // The unique memo identifies the request copied above.
        app.buttons["wallet.send"].tap()
        app.buttons["send.paste"].tap()
        XCTAssertTrue(app.buttons["send.changeInvoice"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts[memo].exists)
        XCTAssertTrue(app.buttons["send.review"].isHittable)
        app.buttons["Close"].tap()

        // A UI lifecycle transition tests foreground recovery, not OS wake or
        // guaranteed execution while suspended.
        XCUIDevice.shared.press(.home)
        XCTAssertTrue(app.wait(for: .runningBackground, timeout: 10))
        app.activate()
        waitForWallet(app)
        assertInvoice(app, memo: memo, invoice: invoice)

        // AUTOCREATE is removed so losing the existing wallet cannot silently
        // pass by creating a replacement on the second launch.
        app.terminate()
        app.launchEnvironment = [:]
        app.launch()
        waitForWallet(app)
        assertInvoice(app, memo: memo, invoice: invoice)
    }

    func testFiatReceiveUsesQuotedSatoshis() throws {
        guard ProcessInfo.processInfo.environment["WAVELENGTH_UI_SIGNET"] == "1" else {
            throw XCTSkip("Set WAVELENGTH_UI_SIGNET=1 to run the live signet smoke test")
        }
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-selectedNetwork", "signet", "-AppleLocale", "en_US",
                               "-defaultReceiveCurrency", "USD", "-exchangeRateProvider", "Yadio",
                               "-biometricUnlockEnabled", "NO"]
        app.launch()

        // A fresh simulator uses the normal setup flow. The fixture never
        // reveals or reads the disposable recovery words.
        let setup = app.buttons["Create wallet"]
        if !app.buttons["wallet.receive"].exists && setup.waitForExistence(timeout: 10) {
            setup.tap()
            let acknowledgement = app.switches["I saved my recovery words"]
            for _ in 0..<8 where !acknowledgement.isHittable { app.swipeUp() }
            acknowledgement.tap()
            app.buttons["backup.create"].tap()
        }
        waitForWallet(app)

        app.buttons["wallet.settings"].tap()
        let settings = app.buttons["settings.currency"]
        for _ in 0..<4 where !settings.isHittable { app.swipeUp() }
        settings.tap()
        XCTAssertTrue(app.staticTexts["Default currency"].exists)
        XCTAssertTrue(app.staticTexts["Rate provider"].exists)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()

        app.buttons["wallet.receive"].tap()
        let amount = app.textFields["receive.amount"]
        XCTAssertTrue(amount.waitForExistence(timeout: 10))
        let currency = app.buttons["receive.currency"]
        XCTAssertTrue(currency.label.contains("USD"))
        currency.tap()
        let yen = app.buttons["JPY"]
        XCTAssertTrue(yen.waitForExistence(timeout: 5))
        yen.tap()
        XCTAssertTrue(currency.label.contains("JPY"))
        currency.tap()
        app.buttons["USD"].tap()
        amount.tap()
        app.typeText("25.50")
        let quote = app.staticTexts["receive.satQuote"]
        XCTAssertTrue(quote.waitForExistence(timeout: 15))
        let quotedSats = String(quote.label.dropFirst("≈ ".count))
        XCTAssertTrue(quotedSats.hasSuffix(" sats"))

        app.buttons["receive.create"].tap()
        let copy = app.buttons["receive.copy"]
        XCTAssertTrue(copy.waitForExistence(timeout: 45))
        let fiat = app.staticTexts.matching(
            NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@", "USD", "25.50")
        ).firstMatch
        XCTAssertTrue(fiat.exists)
        copy.tap()
        app.buttons["Close"].tap()

        app.buttons["wallet.send"].tap()
        app.buttons["send.paste"].tap()
        XCTAssertTrue(app.buttons["send.changeInvoice"].waitForExistence(timeout: 10))
        let exactAmount = app.descendants(matching: .any).matching(
            NSPredicate(format: "label == %@", quotedSats)
        ).firstMatch
        XCTAssertTrue(exactAmount.exists, "The signed invoice must match the sat quote")
    }

    private func waitForWallet(_ app: XCUIApplication) {
        let receive = app.buttons["wallet.receive"]
        XCTAssertTrue(receive.waitForExistence(timeout: 90), "Wallet did not open")
        let ready = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "enabled == true"),
            object: receive
        )
        XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 90), .completed,
                       "Wallet did not finish syncing")
    }

    private func assertInvoice(_ app: XCUIApplication, memo: String, invoice: String) {
        // Activity is on Home. Match the durable request by its unique note.
        let matching = app.buttons.matching(identifier: "activity.entry").matching(
            NSPredicate(format: "label CONTAINS %@", memo)
        )
        let entry = matching.firstMatch
        XCTAssertTrue(entry.waitForExistence(timeout: 30), "Receive was not recovered")
        entry.tap()
        XCTAssertTrue(app.buttons["Details"].waitForExistence(timeout: 45))
        app.buttons["Details"].tap()
        let original = app.staticTexts.matching(
            NSPredicate(format: "label CONTAINS %@", invoice)
        ).firstMatch
        for _ in 0..<5 where !original.exists { app.swipeUp() }
        XCTAssertTrue(original.waitForExistence(timeout: 10),
                      "Recovered receive did not retain its original invoice")
        app.navigationBars.buttons.element(boundBy: 0).tap()
    }
}

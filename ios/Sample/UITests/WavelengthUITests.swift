import XCTest

final class WavelengthUITests: XCTestCase {
    private var environment: [String: String] {
        ProcessInfo.processInfo.environment
    }

    private func launchRegtestApp() throws -> XCUIApplication {
        guard environment["WAVELENGTH_UI_REGTEST"] == "1" else {
            throw XCTSkip("Set WAVELENGTH_UI_REGTEST=1 and the endpoint variables to run the live regtest UI tests")
        }
        let operatorAddress = try XCTUnwrap(environment["WAVELENGTH_OPERATOR_ADDRESS"])
        let swapAddress = try XCTUnwrap(environment["WAVELENGTH_SWAP_ADDRESS"])
        let esploraURL = try XCTUnwrap(environment["WAVELENGTH_ESPLORA_URL"])

        let app = XCUIApplication()
        // The app lock would ask for a passcode that a test can't enter.
        app.launchArguments = ["-biometricUnlockEnabled", "NO"]
        app.launchEnvironment = [
            "WAVELENGTH_REGTEST": "1",
            "WAVELENGTH_OPERATOR_ADDRESS": operatorAddress,
            "WAVELENGTH_SWAP_ADDRESS": swapAddress,
            "WAVELENGTH_ESPLORA_URL": esploraURL,
        ]
        app.launch()

        // A fresh simulator goes through the normal setup.
        let receive = app.buttons["wallet.receive"]
        let setup = app.buttons["Create wallet"]
        if setup.waitForExistence(timeout: 10), !receive.exists {
            setup.tap()
            let acknowledgement = app.switches["I saved my recovery words"]
            XCTAssertTrue(acknowledgement.waitForExistence(timeout: 20))
            for _ in 0..<8 where !acknowledgement.isHittable { app.swipeUp() }
            acknowledgement.tap()
            app.buttons["backup.create"].tap()
        }
        XCTAssertTrue(receive.waitForExistence(timeout: 30), "Wallet did not become ready")
        return app
    }

    func testCreateOnchainRequest() throws {
        let app = try launchRegtestApp()
        app.buttons["wallet.receive"].tap()

        let onchain = app.buttons["On-chain"]
        XCTAssertTrue(onchain.waitForExistence(timeout: 5))
        onchain.tap()

        let create = app.buttons["receive.create"]
        XCTAssertTrue(create.waitForExistence(timeout: 5))
        create.tap()

        let request = app.textViews["receive.request"]
        XCTAssertTrue(request.waitForExistence(timeout: 20))
        let address = try XCTUnwrap(request.value as? String)
        XCTAssertTrue(address.hasPrefix("bcrt1"), address)
        app.buttons["receive.copy"].tap()
        print("WAVELENGTH_ONCHAIN_REQUEST=\(address)")
    }

    func testCreateLightningRequest() throws {
        let app = try launchRegtestApp()
        app.buttons["wallet.receive"].tap()

        let amount = app.textFields["receive.amount"]
        XCTAssertTrue(amount.waitForExistence(timeout: 5))
        app.typeText("50000")

        let create = app.buttons["receive.create"]
        XCTAssertTrue(create.waitForExistence(timeout: 5))
        XCTAssertTrue(create.isHittable)
        create.tap()
        XCTAssertTrue(app.buttons["Details"].waitForExistence(timeout: 45))
        XCTAssertFalse(app.staticTexts["receive.request"].exists)
        let copy = app.buttons["receive.copy"]
        copy.tap()
        XCTAssertEqual(copy.label, "Copied")
        app.buttons["Details"].tap()

        let request = app.staticTexts["receive.request"]
        XCTAssertTrue(request.waitForExistence(timeout: 20))
        XCTAssertTrue(request.label.lowercased().hasPrefix("lnbcrt"), request.label)
        print("WAVELENGTH_LIGHTNING_REQUEST=\(request.label)")
    }

    func testFundedWalletShowsBalanceAndActivity() throws {
        guard environment["WAVELENGTH_UI_EXTERNAL_FUNDING"] == "1" else {
            throw XCTSkip("This test prints an address and waits for external regtest funding")
        }
        let app = try launchRegtestApp()

        app.buttons["wallet.receive"].tap()
        let onchain = app.buttons["On-chain"]
        XCTAssertTrue(onchain.waitForExistence(timeout: 5))
        onchain.tap()
        app.buttons["receive.create"].tap()
        let request = app.textViews["receive.request"]
        XCTAssertTrue(request.waitForExistence(timeout: 20))
        let address = try XCTUnwrap(request.value as? String)
        print("WAVELENGTH_FUND_THIS_ADDRESS=\(address)")
        app.buttons["Close"].tap()

        let entryPredicate = NSPredicate(format: "label CONTAINS %@", "Receiving")
        let incoming = app.buttons.matching(identifier: "activity.entry").matching(entryPredicate).firstMatch
        XCTAssertTrue(incoming.waitForExistence(timeout: 240), "No funded incoming activity appeared")
        let entry = app.descendants(matching: .any)["activity.entry"].firstMatch
        XCTAssertTrue(entry.waitForExistence(timeout: 30))
        entry.tap()
        XCTAssertTrue(app.navigationBars["Payment"].waitForExistence(timeout: 10))
    }

    /// Uses the app the way a user does: fund a wallet, upgrade, pay an ordinary
    /// invoice, turn it off again. Another terminal funds the printed address
    /// and keeps mining blocks.
    func testPureLightningUpgradePayAndTurnOff() throws {
        guard let invoice = environment["WAVELENGTH_UI_INVOICE"], !invoice.isEmpty else {
            throw XCTSkip("Set WAVELENGTH_UI_INVOICE to an unpaid regtest invoice with a fixed amount")
        }
        guard let address = environment["WAVELENGTH_UI_ADDRESS"], !address.isEmpty else {
            throw XCTSkip("Set WAVELENGTH_UI_ADDRESS to a regtest address outside the wallet")
        }
        continueAfterFailure = false
        let app = try launchRegtestApp()
        app.buttons["wallet.receive"].tap()
        let onchain = app.buttons["On-chain"]
        XCTAssertTrue(onchain.waitForExistence(timeout: 5))
        onchain.tap()
        app.buttons["receive.create"].tap()
        let request = app.textViews["receive.request"]
        XCTAssertTrue(request.waitForExistence(timeout: 20))
        print("WAVELENGTH_FUND_THIS_ADDRESS=\(try XCTUnwrap(request.value as? String))")
        app.buttons["Close"].tap()

        // The upgrade button replaces the minimum once the wallet sees the
        // deposit. The setup then waits for it to confirm.
        openPureLightning(app)
        let upgrade = app.buttons["pureLightning.upgrade"]
        XCTAssertTrue(upgrade.waitForExistence(timeout: 600), "No funds")
        upgrade.tap()
        XCTAssertTrue(app.switches["pureLightning.toggle"].waitForExistence(timeout: 30))
        capture("regtest-setting-up")
        XCTAssertTrue(app.staticTexts["Ready"].waitForExistence(timeout: 600), "Setup did not finish")
        capture("regtest-ready")
        leaveSettings(app)
        let pending = app.staticTexts["wallet.balance.pending"]
        XCTAssertTrue(pending.waitForNonExistence(timeout: 60), "The deposit still counts as pending")
        capture("regtest-home")

        app.buttons["wallet.send"].tap()
        let destination = app.textFields["send.destination"]
        XCTAssertTrue(destination.waitForExistence(timeout: 5))
        destination.tap()
        destination.typeText(invoice)
        XCTAssertTrue(app.buttons["send.changeInvoice"].waitForExistence(timeout: 10))
        app.buttons["send.review"].tap()
        let confirm = app.buttons["send.confirm"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 30))
        app.buttons["Details"].tap()
        let network = app.descendants(matching: .any)
            .matching(NSPredicate(format: "label CONTAINS %@", "Pure Lightning")).firstMatch
        XCTAssertTrue(network.waitForExistence(timeout: 5), "The payment must not use a swap")
        capture("regtest-review")
        confirm.tap()
        XCTAssertTrue(app.staticTexts["Sent"].waitForExistence(timeout: 60))
        capture("regtest-sent")
        app.buttons["Done"].tap()

        // All of the balance is set up for Lightning, and the user can still
        // send it on-chain without knowing that.
        let paid = try XCTUnwrap(balanceSat(app))
        app.buttons["wallet.send"].tap()
        XCTAssertTrue(destination.waitForExistence(timeout: 5))
        destination.tap()
        destination.typeText(address)
        let amount = app.textFields["send.amount"]
        XCTAssertTrue(amount.waitForExistence(timeout: 10))
        amount.tap()
        amount.typeText("100000")
        let review = app.buttons["send.review"]
        for _ in 0..<4 where !review.isHittable { app.swipeUp() }
        review.tap()
        XCTAssertTrue(confirm.waitForExistence(timeout: 30))
        XCTAssertTrue(app.staticTexts["send.onchainTiming"].exists)
        capture("regtest-review-onchain")
        confirm.tap()
        XCTAssertTrue(app.buttons["Done"].waitForExistence(timeout: 90), "The payment did not start")
        capture("regtest-sent-onchain")
        app.buttons["Done"].tap()
        XCTAssertFalse(app.buttons["wallet.pureLightning"].exists, "Home must not mention the refresh")
        // The balance drops once the round is done. Until then, "Ready" may be
        // from before the payment.
        let sent = XCTNSPredicateExpectation(
            predicate: NSPredicate { _, _ in self.balanceSat(app).map { $0 <= paid - 100_000 } ?? false }, object: nil)
        XCTAssertEqual(XCTWaiter().wait(for: [sent], timeout: 300), .completed, "The payment did not go out")

        openPureLightning(app)
        XCTAssertTrue(app.staticTexts["Ready"].waitForExistence(timeout: 300), "It did not start again")
        let toggle = app.switches["pureLightning.toggle"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 10))
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        // "Turning off" can be gone within a second, so only the end counts.
        XCTAssertTrue(upgrade.waitForExistence(timeout: 300), "The money did not come back")
        leaveSettings(app)
        capture("regtest-off")
    }

    private func balanceSat(_ app: XCUIApplication) -> Int? {
        let balance = app.descendants(matching: .any)["wallet.balance"].firstMatch
        return balance.exists ? Int(balance.label.filter(\.isNumber)) : nil
    }

    private func openPureLightning(_ app: XCUIApplication) {
        app.buttons["wallet.settings"].tap()
        let row = app.buttons["settings.pureLightning"]
        XCTAssertTrue(row.waitForExistence(timeout: 30))
        row.tap()
    }

    private func leaveSettings(_ app: XCUIApplication) {
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.buttons["wallet.send"].waitForExistence(timeout: 5))
    }

    private func capture(_ name: String) {
        let screenshot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        screenshot.name = name
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }
}

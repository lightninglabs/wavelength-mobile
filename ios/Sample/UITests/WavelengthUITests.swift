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
        app.launchEnvironment = [
            "WAVELENGTH_REGTEST": "1",
            "WAVELENGTH_AUTOCREATE": "1",
            "WAVELENGTH_OPERATOR_ADDRESS": operatorAddress,
            "WAVELENGTH_SWAP_ADDRESS": swapAddress,
            "WAVELENGTH_ESPLORA_URL": esploraURL,
        ]
        app.launch()

        let receive = app.buttons["wallet.receive"]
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
}

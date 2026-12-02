import XCTest
@testable import Wavelength

final class WalletAutoLockDelayTests: XCTestCase {
    func testGraceEndsAtTheConfiguredDeadline() {
        for delay in WalletAutoLockDelay.allCases where delay != .immediately {
            XCTAssertTrue(delay.permitsResume(since: 100, now: 100 + Double(delay.rawValue) - 0.001))
            XCTAssertFalse(delay.permitsResume(since: 100, now: 100 + Double(delay.rawValue)))
            XCTAssertFalse(delay.permitsResume(since: 100, now: 99))
        }
        XCTAssertFalse(WalletAutoLockDelay.immediately.permitsResume(since: 100, now: 100))
    }
}

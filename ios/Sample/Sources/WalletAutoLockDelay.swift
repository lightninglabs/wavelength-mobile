import Darwin

/// Time allowed to return to a previously authenticated wallet after backgrounding.
enum WalletAutoLockDelay: Int, CaseIterable, Identifiable {
    case immediately = 0
    case thirtySeconds = 30
    case oneMinute = 60
    case fiveMinutes = 300

    var id: Int { rawValue }

    var title: String {
        switch self {
        case .immediately: return "Immediately"
        case .thirtySeconds: return "30 seconds"
        case .oneMinute: return "1 minute"
        case .fiveMinutes: return "5 minutes"
        }
    }

    /// The continuous clock advances while the phone sleeps and ignores wall-clock changes.
    static func now() -> Double {
        var timebase = mach_timebase_info_data_t()
        mach_timebase_info(&timebase)
        return Double(mach_continuous_time()) * Double(timebase.numer) / Double(timebase.denom) / 1e9
    }

    /// At the deadline the wallet requires fresh authentication.
    func permitsResume(since started: Double, now: Double) -> Bool {
        let elapsed = now - started
        return elapsed >= 0 && elapsed < Double(rawValue)
    }
}

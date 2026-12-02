import Foundation

/// The operator's advisory price for forfeiting one selected Bitcoin VTXO.
/// A successful zero estimate is distinct from a failed or pending lookup.
public struct ExitFeeEstimate: Decodable, Sendable {
    public let outpoint: String
    public let amountSat: Int64
    public let estimatedFeeSat: Int64
    public let belowDustWarning: Bool

    public var canExit: Bool {
        !belowDustWarning && amountSat > 0 && estimatedFeeSat >= 0 && estimatedFeeSat < amountSat
    }

    enum CodingKeys: String, CodingKey {
        case outpoint = "Outpoint", amountSat = "AmountSat"
        case estimatedFeeSat = "EstimatedFeeSat", belowDustWarning = "BelowDustWarning"
    }
}

public struct RefreshResult: Decodable, Sendable {
    public let queuedOutpoints: [String]?
    public let dryRun: Bool
    public let feeEstimate: RefreshFeeEstimate?
    enum CodingKeys: String, CodingKey {
        case queuedOutpoints = "QueuedOutpoints", dryRun = "DryRun", feeEstimate = "FeeEstimate"
    }
}

public struct RefreshFeeEstimate: Decodable, Sendable {
    public let totalFeeSat: Int64?
    public let freeRefreshEligible: Bool
    public let estimateError: String
    enum CodingKeys: String, CodingKey {
        case totalFeeSat = "TotalFeeSat", freeRefreshEligible = "FreeRefreshEligible", estimateError = "EstimateError"
    }
}

/// A read-only estimate for the entire selection, with shared transactions counted once.
public struct UnilateralExitPreview: Decodable, Sendable {
    public let selectedAmountSat: Int64
    public let feeRateSatPerVByte: Int64
    public let estimatedTransactions: UInt32
    public let estimatedNetworkFeeSat: Int64
    public let walletFeeSat: Int64
    public let additionalFundingSat: Int64
    public let fundingAction: String
    public let sweepAddress: String
    public let entries: [UnilateralExitTarget]

    enum CodingKeys: String, CodingKey {
        case selectedAmountSat = "SelectedAmountSat", feeRateSatPerVByte = "FeeRateSatPerVByte"
        case estimatedTransactions = "EstimatedTransactions", estimatedNetworkFeeSat = "EstimatedNetworkFeeSat"
        case walletFeeSat = "WalletFeeSat", additionalFundingSat = "AdditionalFundingSat"
        case fundingAction = "FundingAction", sweepAddress = "SweepAddress", entries = "Entries"
    }
}

public struct UnilateralExitTarget: Decodable, Sendable {
    public let outpoint: String
    public let amountSat: Int64
    public let exitStatus: String
    public let admissionError: String
    public let infeasibilityReason: String
    public let roundCommitment: String

    enum CodingKeys: String, CodingKey {
        case outpoint = "Outpoint", amountSat = "AmountSat", exitStatus = "ExitStatus"
        case admissionError = "AdmissionError", infeasibilityReason = "InfeasibilityReason"
        case roundCommitment = "RoundCommitment"
    }
}

public struct ExitPlan: Decodable, Sendable {
    public let plans: [ExitPlanEntry]?
    public let sweepAddress: String?
    public let totalEstimatedFeeSat: Int64?
    public let feeRateSatPerVByte: Int64?
    public let canStart: Bool
    public let totalFundingShortfallSat: Int64
    public let totalRecommendedFundingSat: Int64
    enum CodingKeys: String, CodingKey {
        case plans = "Plans", canStart = "CanStart"
        case sweepAddress = "SweepAddress", totalEstimatedFeeSat = "TotalEstimatedFeeSat"
        case feeRateSatPerVByte = "FeeRateSatPerVByte"
        case totalFundingShortfallSat = "TotalFundingShortfallSat"
        case totalRecommendedFundingSat = "TotalRecommendedFundingSat"
    }
}

public struct ExitPlanEntry: Decodable, Sendable {
    public let outpoint: String
    public let fundingAddress: String
    public let requiredConfirmations: UInt32
    public let requiredFeeUTXOCount: UInt32
    public let usableFeeUTXOCount: UInt32
    public let recommendedUTXOAmountSat: Int64
    public let fundingShortfallSat: Int64
    public let canStart: Bool
    public let infeasibilityReason: String
    public let exitJobFound: Bool
    public let exitStatus: String
    public let lastError: String
    public let roundCommitment: String
    public let error: String
    enum CodingKeys: String, CodingKey {
        case outpoint = "Outpoint", fundingAddress = "FundingAddress"
        case requiredConfirmations = "RequiredConfirmations", requiredFeeUTXOCount = "RequiredFeeUTXOCount"
        case usableFeeUTXOCount = "UsableFeeUTXOCount", recommendedUTXOAmountSat = "RecommendedUTXOAmountSat"
        case fundingShortfallSat = "FundingShortfallSat", canStart = "CanStart"
        case infeasibilityReason = "InfeasibilityReason", exitJobFound = "ExitJobFound"
        case exitStatus = "ExitStatus", lastError = "LastError", roundCommitment = "RoundCommitment", error = "Err"
    }
}

public struct ExitProgress: Decodable, Sendable {
    public let confirmedTxs: UInt32
    public let inFlightTxs: UInt32
    public let blockedTxs: UInt32
    public let totalTxs: UInt32
    enum CodingKeys: String, CodingKey {
        case confirmedTxs = "ConfirmedTxs", inFlightTxs = "InFlightTxs"
        case blockedTxs = "BlockedTxs", totalTxs = "TotalTxs"
    }
}

public struct ExitCSV: Decodable, Sendable {
    public let blocksRemaining: Int32
    public let mature: Bool
    enum CodingKeys: String, CodingKey { case blocksRemaining = "BlocksRemaining", mature = "Mature" }
}

public struct ExitFees: Decodable, Sendable {
    public let cpfpFeeSat: Int64
    public let sweepFeeSat: Int64
    public let totalCostSat: Int64
    public let spentSoFarSat: Int64
    public let netRecoveredSat: Int64
    public let sweepFeeActual: Bool
    enum CodingKeys: String, CodingKey {
        case cpfpFeeSat = "CPFPFeeSat", sweepFeeSat = "SweepFeeSat", totalCostSat = "TotalCostSat"
        case spentSoFarSat = "SpentSoFarSat", netRecoveredSat = "NetRecoveredSat", sweepFeeActual = "SweepFeeActual"
    }
}

public struct ExitSummary: Decodable, Sendable {
    public let exits: [ExitSummaryEntry]?
    enum CodingKeys: String, CodingKey { case exits = "Exits" }
}

public struct ExitSummaryEntry: Decodable, Identifiable, Sendable {
    public var id: String { outpoint }
    public let outpoint: String
    public let status: String
    public let vtxoAmountSat: Int64
    enum CodingKeys: String, CodingKey {
        case outpoint = "Outpoint", status = "Status", vtxoAmountSat = "VTXOAmountSat"
    }
}

public struct SweepPreview: Decodable, Sendable {
    public let totalInputSat: Int64
    public let estimatedFeeSat: Int64
    public let netAmountSat: Int64
    public let feeRateSatPerVByte: Int64
    public let canBroadcast: Bool
    public let txid: String
    public let failureReason: String
    enum CodingKeys: String, CodingKey {
        case totalInputSat = "TotalInputSat", estimatedFeeSat = "EstimatedFeeSat", netAmountSat = "NetAmountSat"
        case feeRateSatPerVByte = "FeeRateSatPerVByte"
        case canBroadcast = "CanBroadcast", txid = "Txid", failureReason = "FailureReason"
    }
}

public struct RefreshObservation: Decodable, Sendable {
    public let complete: Bool
    public let retryAllowed: Bool?
    public let confirmedCount: Int?
    public let confirmedAmountSat: Int64?
    public let total: Int?
    public let remainingOutpoints: [String]?
    public let remainingAmountSat: Int64?
    /// When the wallet recorded the final input's consuming round confirmation.
    public let completedAtUnix: Int64?
    enum CodingKeys: String, CodingKey {
        case complete = "Complete", retryAllowed = "RetryAllowed"
        case confirmedCount = "ConfirmedCount", confirmedAmountSat = "ConfirmedAmountSat", total = "Total"
        case remainingOutpoints = "RemainingOutpoints", remainingAmountSat = "RemainingAmountSat"
        case completedAtUnix = "CompletedAtUnix"
    }
}

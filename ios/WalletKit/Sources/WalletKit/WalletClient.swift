import Foundation

// The gomobile-generated bindings. The framework name comes from the
// `make mobile-ios` output (Wavewalletdk.xcframework), and the symbol prefix is the
// Go package name, "Mobile" (e.g. MobileStart, MobileGetInfo, MobileSubscribe).
// All generated-symbol use is confined to the `Bindings` enum below, so if the
// gomobile prefix changes it is a one-place edit.
#if canImport(Wavewalletdk)
import Wavewalletdk
#endif

/// Thrown when an embedded-wallet call fails. Wraps the Go-side error.
public struct WalletError: LocalizedError, CustomStringConvertible, Sendable {
    private static let receiveOutcomeUncertainPrefix =
        "receive outcome uncertain; reconcile activity before retrying"

    public let message: String
    init(_ error: Error) { self.message = (error as NSError).localizedDescription }
    init(message: String) { self.message = message }

    public var errorDescription: String? { message }
    public var description: String { message }

    /// Whether the native binding ended the request at its operation-specific
    /// deadline. The outcome of a state-creating call may still be uncertain.
    public var isDeadlineExceeded: Bool {
        let normalized = message.lowercased()
        return normalized.contains("deadline exceeded") ||
            normalized.contains("timed out")
    }

    /// The native singleton retains cleanup after this caller's wait ended.
    /// Re-wait stop before starting another daemon on the same wallet directory.
    public var isStopPending: Bool {
        message.hasPrefix("wavewalletdk mobile stop pending; call Stop again:")
    }

    /// Whether a receive may have become durable before cancellation. Reconcile
    /// Activity before asking the wallet to create another invoice.
    public var isReceiveOutcomeUncertain: Bool {
        message.lowercased().hasPrefix(Self.receiveOutcomeUncertainPrefix)
    }

    /// A native admission rejection that proves this call did not dispatch.
    /// Unmarked failures must be reconciled before offering another send.
    /// This says nothing about an earlier attempt with the same intent: an
    /// already-consumed intent is also rejected. Never use a rejected retry to
    /// clear the uncertain outcome of its original attempt.
    public var isSendRejectedBeforeDispatch: Bool {
        message.lowercased().hasPrefix("send rejected before dispatch:")
    }

    /// These native batch RPC statuses are returned only before admission.
    /// Match the outer status, never an error string nested in its description.
    public var isExitBatchRejectedBeforeAdmission: Bool {
        let prefix = "exit batch (do not retry without reconciling admission): rpc error: code = "
        return ["InvalidArgument", "FailedPrecondition", "Unimplemented"].contains {
            message.hasPrefix(prefix + $0 + " desc = ")
        }
    }
}

/// Per-payment credit limits for small Lightning payments. These are ceilings;
/// the prepared quote determines the actual credit use and required top-up.
public enum SendCreditDefaults {
    public static let maxCreditSat: UInt64 = 10_000
    public static let maxCreditTopupSat: UInt64 = 10_000
}

/// An idiomatic Swift facade over the gomobile bindings.
///
/// Every call is `async throws`, runs the blocking binding off the main actor,
/// and returns a typed model. The wallet activity stream is an
/// `AsyncThrowingStream` that closes its subscription when the consuming task
/// ends. One embedded daemon runs per process, so a single shared instance is
/// enough for the whole app.
public actor WalletClient {
    private let decoder: JSONDecoder
    private let encoder: JSONEncoder

    public init() {
        decoder = JSONDecoder()
        encoder = JSONEncoder()
    }

    /// Whether the embedded daemon is currently running.
    public var isRunning: Bool { Bindings.isRunning() }

    /// Boot the embedded daemon and wait until its gRPC channel is serving.
    public func start(_ config: WalletConfig) async throws {
        let json = String(decoding: try encoder.encode(config), as: UTF8.self)
        try await bg { try Bindings.start(json) }
    }

    /// Cancel the daemon and wait for cleanup. If this times out, retain the
    /// client and re-wait stop before starting another daemon.
    public func stop() async throws {
        try await bg { try Bindings.stop() }
    }

    /// Bind a relay route through the selected configured producer and the
    /// native wallet signer. This does not enroll with APNs or run recovery.
    public func setNotificationSubscription(
        _ request: NotificationSubscription
    ) async throws -> NotificationSubscriptionResult {
        let body = try encoder.encode(request)
        return try decode(await bg { try Bindings.setNotificationSubscription(body) })
    }

    /// Sign an exact publisher delegation at a configured source. The native
    /// bridge checks issuer and subscriber consent before using the wallet key.
    public func setNotificationFeedGrant(
        _ request: NotificationFeedGrant
    ) async throws -> NotificationFeedGrantResult {
        let body = try encoder.encode(request)
        return try decode(await bg { try Bindings.setNotificationFeedGrant(body) })
    }

    /// Attempt one restricted intake batch. This does not prove domain
    /// completion, awaiting-peer or safe suspension. Pause foreground first,
    /// serialize state-creating calls and cancel expiry by the same unique ID.
    public func processNext(id: String, timeoutSeconds: Int64) async throws -> IngressStepResult {
        try decode(await bg { try Bindings.processNext(id, timeoutSeconds) })
    }

    /// Join a background window before resuming foreground ingress. False
    /// pauses intake while retaining the daemon and its domain workers.
    public func setHostForeground(_ foreground: Bool) async throws {
        try await bg { try Bindings.setHostForeground(foreground) }
    }

    /// Reconcile one enrolled invoice within a cooperative 1...30 second
    /// budget. The host must serialize against state-creating wallet calls.
    public func runReceiptWindow(
        _ request: ReceiptWindowRequest, timeoutSeconds: Int64 = 30
    ) async throws -> ReceiptWindowResult {
        let body = try encoder.encode(request)
        return try decode(await bg {
            try Bindings.runReceiptWindow(body, timeoutSeconds)
        })
    }

    /// Attempts current-tip expiry and native round work on a retained warm runtime.
    /// Uses the same unique-ID cancellation API as receipt windows. Produces no receipt.
    public func runMaintenanceWindow(
        _ windowID: String, timeoutSeconds: Int64 = 30
    ) async throws -> ReceiptWindowResult {
        let data = try await bg { try Bindings.runMaintenanceWindow(windowID, timeoutSeconds) }
        return try decode(data)
    }

    /// Re-arm trusted pending receive sources and pump bounded native work.
    /// No returned receipt or amount authority; cancellation uses the same ID.
    public func runWorkWindow(
        _ request: WorkWindowRequest, timeoutSeconds: Int64 = 30
    ) async throws -> ReceiptWindowResult {
        let body = try encoder.encode(request)
        return try decode(await bg { try Bindings.runWorkWindow(body, timeoutSeconds) })
    }

    /// Read only explicitly enrolled sources. Unknown references are omitted.
    public func readLightningReceipts(_ request: LightningReceiptRequest) async throws -> [LightningReceipt] {
        let body = try encoder.encode(request)
        return try decode(await bg { try Bindings.readLightningReceipts(body) })
    }

    /// Signal expiry without releasing the running call's retained owner.
    public func cancelReceiptWindow(_ windowID: String) async throws {
        try await bg { try Bindings.cancelReceiptWindow(windowID) }
    }

    /// Daemon readiness snapshot.
    public func getInfo() async throws -> Info {
        try decode(await bg { try Bindings.getInfo() })
    }

    /// Wallet readiness, balance, and pending-activity count.
    public func status() async throws -> Status {
        try decode(await bg { try Bindings.status() })
    }

    /// Wallet balance summary.
    public func balance() async throws -> Balance {
        try decode(await bg { try Bindings.balance() })
    }

    /// Whether the wallet manages a channel, and what it is doing about it.
    public func automaticChannel() async throws -> AutomaticChannelStatus {
        try decode(await bg { try Bindings.automaticChannel() })
    }

    /// Turn the managed channel on or off. The wallet stores the choice and
    /// works in the background, so the result shows only the start.
    public func setAutomaticChannel(_ enabled: Bool) async throws -> AutomaticChannelStatus {
        let body = try JSONSerialization.data(withJSONObject: ["Enabled": enabled])
        return try decode(await bg { try Bindings.setAutomaticChannel(body) })
    }

    /// Generate private recovery words without initializing a wallet. Back up
    /// the result before passing those exact words to `createWallet`.
    public func generateSeed() async throws -> [String] {
        let result: GenerateSeedResult = try decode(await bg { try Bindings.generateSeed() })
        return result.mnemonic
    }

    /// Create or import the wallet. Backup-first callers supply the words from
    /// `generateSeed`; an empty mnemonic retains automatic SDK generation.
    public func createWallet(
        walletPassword: Data,
        mnemonic: [String] = []
    ) async throws -> CreateWalletResult {
        let req = CreateWalletReq(
            mnemonic: mnemonic,
            walletPassword: walletPassword.base64EncodedString()
        )
        let body = try encoder.encode(req)
        return try decode(await bg { try Bindings.createWallet(body) })
    }

    /// Unlock an existing wallet.
    public func unlockWallet(walletPassword: Data) async throws -> UnlockWalletResult {
        let req = UnlockWalletReq(walletPassword: walletPassword.base64EncodedString())
        let body = try encoder.encode(req)
        return try decode(await bg { try Bindings.unlockWallet(body) })
    }

    /// Open a Lightning invoice to receive `amountSat` into the wallet. The
    /// native deadline bounds a stale mobile transport but does not prove a
    /// receive was absent. `requestID` must be made before the call, for
    /// example a UUID; after an uncertain result, `lookupReceive(requestID:)`
    /// reads what was created.
    public func receiveLightning(
        amountSat: Int64,
        memo: String = "",
        requestID: String,
        timeoutSeconds: Int64 = 20
    ) async throws -> ReceiveResult {
        let body = try encoder.encode(ReceiveReq(
            amountSat: amountSat,
            memo: memo,
            requestID: requestID,
            timeoutSeconds: timeoutSeconds
        ))
        return try decode(await bg { try Bindings.receive(body) })
    }

    /// Read the receive created under `requestID`, with its receipt
    /// reference. The wallet waits for a receive call still running under
    /// the same ID, so nil means no receive exists or is being created. It
    /// never creates anything; any other failure throws.
    public func lookupReceive(requestID: String) async throws -> ReceiveResult? {
        let body = try encoder.encode(ReceiveLookupReq(requestID: requestID))
        let result: ReceiveLookupResult = try decode(await bg { try Bindings.lookupReceive(body) })
        guard result.found else { return nil }
        guard let receive = result.receive else {
            throw WalletError(message: "receive lookup found a receive without its result")
        }
        return receive
    }

    /// Allocate a fresh on-chain boarding address to deposit into.
    public func newDepositAddress(amountSatHint: Int64 = 0) async throws -> DepositResult {
        let body = try encoder.encode(DepositReq(amountSatHint: amountSatHint))
        return try decode(await bg { try Bindings.deposit(body) })
    }

    /// Validate a full BOLT-11 locally before asking for an amount or quote.
    public func decodeInvoice(_ invoice: String, network: WalletNetwork) async throws -> InvoiceDetails {
        let body = try encoder.encode(InvoiceDecodeReq(invoice: invoice, network: network.rawValue))
        return try decode(await bg { try Bindings.decodeInvoice(body) })
    }

    /// Quote an outbound payment without moving funds. Set exactly one of
    /// `invoice` or `onchainAddress`. The result carries a single-use intent id
    /// to pass to `send(_:)`. `sweepAll` drains every VTXO to the address.
    /// Credit use and top-ups default to independent 10,000-sat caps. Pass zero
    /// to disable either permission. These limits apply to invoice sends only.
    /// `maxAmount` calculates a quote-backed amount for an amountless invoice;
    /// pass `amountSat: 0`. Fixed invoices keep their signed amount.
    public func prepareSend(
        invoice: String? = nil,
        onchainAddress: String? = nil,
        amountSat: Int64 = 0,
        note: String = "",
        maxFeeSat: Int64 = 0,
        sweepAll: Bool = false,
        maxAmount: Bool = false,
        maxCreditSat: UInt64 = SendCreditDefaults.maxCreditSat,
        maxCreditTopupSat: UInt64 = SendCreditDefaults.maxCreditTopupSat
    ) async throws -> PrepareSendResult {
        let req = PrepareSendReq(
            invoice: invoice, onchainAddress: onchainAddress, amountSat: amountSat,
            note: note, maxFeeSat: maxFeeSat, sweepAll: sweepAll,
            maxCreditSat: maxCreditSat, maxCreditTopupSat: maxCreditTopupSat,
            maxAmount: maxAmount
        )
        let body = try encoder.encode(req)
        return try decode(await bg { try Bindings.prepareSend(body) })
    }

    /// Dispatch a prepared send, consuming the single-use intent id.
    /// Call once. After an ambiguous result, reconcile the original payment;
    /// retrying a consumed intent cannot establish whether it was dispatched.
    public func send(_ sendIntentID: String) async throws -> SendResult {
        let body = try encoder.encode(SendPreparedReq(sendIntentID: sendIntentID))
        return try decode(await bg { try Bindings.sendPrepared(body) })
    }

    /// Pay a Lightning invoice in one call, skipping the explicit quote step.
    /// Use `prepareSend` + `send` when you want to show the fee before paying.
    public func payInvoice(
        _ invoice: String,
        maxFeeSat: Int64 = 0,
        maxCreditSat: UInt64 = SendCreditDefaults.maxCreditSat,
        maxCreditTopupSat: UInt64 = SendCreditDefaults.maxCreditTopupSat
    ) async throws -> SendResult {
        let quote = try await prepareSend(
            invoice: invoice, maxFeeSat: maxFeeSat,
            maxCreditSat: maxCreditSat, maxCreditTopupSat: maxCreditTopupSat
        )
        return try await send(quote.sendIntentID)
    }

    /// List a unified wallet view: the merged activity history, the live VTXO
    /// inventory, or the on-chain transaction history. Read the `ListResult`
    /// property named by its `view`. `kinds`, `pendingOnly`, `limit`, and
    /// `offset` apply to the activity view. Pass `ActivityList.nextCursor` to
    /// read the next canonical page; canonical activity ignores `offset`.
    public func list(
        view: ListView = .activity,
        kinds: [String] = [],
        pendingOnly: Bool = false,
        limit: Int64 = 0,
        offset: Int64 = 0,
        cursor: String = ""
    ) async throws -> ListResult {
        let req = ListReq(
            view: view.rawValue, pendingOnly: pendingOnly,
            kinds: kinds, limit: limit, offset: offset, cursor: cursor
        )
        let body = try encoder.encode(req)
        return try decode(await bg { try Bindings.list(body) })
    }

    /// Capture the end of the local transition log before reading a snapshot.
    public func activityCursor() async throws -> Int64 {
        let result: ActivityCursorResult = try decode(await bg { try Bindings.activityCursor() })
        return result.cursor
    }

    /// Read current rows for a bounded range of transitions after `after`.
    /// Keep `highWater` as `through` until `hasMore` is false.
    public func readActivityBatch(after: Int64, through: Int64 = 0, limit: Int = 64) async throws -> ActivityBatch {
        let body = try encoder.encode(ActivityBatchRequest(after: after, through: through, limit: limit))
        return try decode(await bg { try Bindings.readActivityBatch(body) })
    }

    /// Exit a VTXO back to the chain. The daemon queues a cooperative leave by
    /// default, paying out to `destination` (or a fresh backing-wallet address
    /// when empty). To bypass cooperation and start a unilateral unroll, pass
    /// `forceUnrollAck` = "I_KNOW_WHAT_I_AM_DOING"; it cannot be combined with
    /// `destination`. Track progress with `exitStatus` or the activity stream.
    public func exit(
        outpoint: String,
        destination: String = "",
        forceUnrollAck: String = "",
        sweepAddress: String = "",
        feeRateSatPerVByte: Int64 = 0
    ) async throws -> ExitResult {
        let req = ExitReq(
            outpoint: outpoint, destination: destination,
            forceUnrollAck: forceUnrollAck, sweepAddress: sweepAddress,
            feeRateSatPerVByte: feeRateSatPerVByte
        )
        let body = try encoder.encode(req)
        return try decode(await bg { try Bindings.exit(body) })
    }

    /// Read an advisory cooperative-exit estimate for the exact selected VTXO.
    /// This does not allocate an address, reserve funds or queue an exit.
    public func estimateExitFee(outpoint: String) async throws -> ExitFeeEstimate {
        let body = try JSONSerialization.data(withJSONObject: ["Outpoint": outpoint])
        return try decode(await bg { try Bindings.estimateExitFee(body) })
    }

    /// Submit one cooperative selection, including inputs from different rounds.
    /// Accepted inputs are queued, not paid. A transport error can hide admission.
    /// The host must retain the selection and reconcile it before any retry.
    public func exitBatch(outpoints: [String], destination: String = "") async throws -> ExitBatchResult {
        let body = try encoder.encode(ExitBatchReq(outpoints: outpoints, destination: destination))
        return try decode(await bg { try Bindings.exitBatch(body) })
    }

    /// Read a finite low-level diagnostic view without mutating wallet state.
    public func diagnosticRead(_ view: DiagnosticView, outpoint: String = "",
                               roundID: String = "", history: Bool = false,
                               pageToken: String = "") async throws -> DiagnosticValue {
        let body = try JSONSerialization.data(withJSONObject: [
            "View": view.rawValue, "Outpoint": outpoint, "RoundID": roundID,
            "History": history, "PageToken": pageToken
        ])
        return try decode(await bg { try Bindings.diagnosticRead(body) })
    }

    public func diagnosticLogs() async throws -> DiagnosticLogs {
        try decode(await bg { try Bindings.diagnosticLogs() })
    }

    /// Query the phase of an exit job for a VTXO outpoint.
    public func exitStatus(outpoint: String, detailed: Bool = true) async throws -> ExitStatusResult {
        let body = try JSONSerialization.data(withJSONObject: ["Outpoint": outpoint, "Detailed": detailed])
        return try decode(await bg { try Bindings.exitStatus(body) })
    }

    /// Preview or queue refresh of the selected funds. An empty selection uses
    /// the daemon's default selection; an absent estimate never means zero fee.
    public func refreshFunds(outpoints: [String] = [], dryRun: Bool) async throws -> RefreshResult {
        let body = try JSONSerialization.data(withJSONObject: ["Outpoints": outpoints, "DryRun": dryRun])
        return try decode(await bg { try Bindings.refresh(body) })
    }

    /// Include expired and reserved Bitcoin funds for recovery presentation.
    public func recoveryInventory() async throws -> VTXOInventory {
        try decode(await bg { try Bindings.recoveryInventory() })
    }

    /// Observe confirmed forfeits for the exact input selection of a refresh.
    public func observeRefresh(outpoints: [String]) async throws -> RefreshObservation {
        let body = try JSONSerialization.data(withJSONObject: ["Outpoints": outpoints])
        return try decode(await bg { try Bindings.observeRefresh(body) })
    }

    /// Preview confirmed fee-input funding before an explicit unilateral exit.
    public func getExitPlan(outpoints: [String], sweepAddress: String = "",
                            feeRateSatPerVByte: Int64 = 0) async throws -> ExitPlan {
        let body = try JSONSerialization.data(withJSONObject: [
            "Outpoints": outpoints, "SweepAddress": sweepAddress,
            "FeeRateSatPerVByte": feeRateSatPerVByte
        ])
        return try decode(await bg { try Bindings.getExitPlan(body) })
    }

    /// Estimate the selected exits without allocating addresses or starting jobs.
    public func previewUnilateralExit(outpoints: [String], sweepAddress: String = "",
                                      feeRateSatPerVByte: Int64 = 0) async throws -> UnilateralExitPreview {
        let body = try JSONSerialization.data(withJSONObject: [
            "Outpoints": outpoints, "SweepAddress": sweepAddress,
            "FeeRateSatPerVByte": feeRateSatPerVByte
        ])
        return try decode(await bg { try Bindings.previewUnilateralExit(body) })
    }

    /// List live recovery jobs so the host can resume them after relaunch.
    public func exitSummary() async throws -> ExitSummary {
        let body = Data("{}".utf8)
        return try decode(await bg { try Bindings.exitSummary(body) })
    }

    /// Preview or broadcast a sweep of confirmed backing-wallet funds.
    public func sweepWallet(destination: String, broadcast: Bool, feeRateSatPerVByte: Int64 = 0) async throws -> SweepPreview {
        let body = try JSONSerialization.data(withJSONObject: ["DestinationAddress": destination, "Broadcast": broadcast,
                                                               "FeeRateSatPerVByte": feeRateSatPerVByte])
        return try decode(await bg { try Bindings.sweepWallet(body) })
    }

    /// Export the complete versioned signed bundle without broadcasting.
    public func exportRecovery(outpoints: [String]) async throws -> Data {
        let body = try JSONSerialization.data(withJSONObject: ["Outpoints": outpoints])
        return try await bg { try Bindings.exportExits(body) }
    }

    /// Stream only incoming payments (receives and deposits) as they arrive and
    /// settle. A convenience over `activity` filtered to the credit kinds: watch
    /// for an `Entry` whose status becomes "complete".
    public nonisolated func incomingPayments(
        includeExisting: Bool = false,
        cursor: Int64 = 0
    ) -> AsyncThrowingStream<Entry, Error> {
        activity(includeExisting: includeExisting, kinds: ["receive", "deposit"], cursor: cursor)
    }

    /// Stream wallet activity. The stream finishes on a clean end-of-stream and
    /// throws `WalletError` on a real error. Cancelling the consuming task
    /// closes the underlying subscription, which unblocks the pull loop.
    public nonisolated func activity(
        includeExisting: Bool = false,
        kinds: [String] = [],
        cursor: Int64 = 0
    ) -> AsyncThrowingStream<Entry, Error> {
        AsyncThrowingStream { continuation in
            let decoder = JSONDecoder()
            let reqData = (try? JSONEncoder().encode(
                SubscribeReq(includeExisting: includeExisting, kinds: kinds, cursor: cursor)
            )) ?? Data("{}".utf8)

            let sub: BindingsSubscription
            do {
                sub = try Bindings.subscribe(reqData)
            } catch {
                continuation.finish(throwing: WalletError(error))
                return
            }

            let task = Task.detached {
                while !Task.isCancelled {
                    let data: Data
                    do {
                        data = try sub.next()
                    } catch {
                        if Self.isEndOfStream(error) { break }
                        continuation.finish(throwing: WalletError(error))
                        return
                    }
                    if let entry = try? decoder.decode(Entry.self, from: data) {
                        continuation.yield(entry)
                    }
                }
                continuation.finish()
            }

            continuation.onTermination = { _ in
                try? sub.close()
                task.cancel()
            }
        }
    }

    // MARK: - internals

    private func bg<T: Sendable>(_ work: @Sendable @escaping () throws -> T) async throws -> T {
        try await withCheckedThrowingContinuation { cont in
            DispatchQueue.global(qos: .userInitiated).async {
                do { cont.resume(returning: try work()) }
                catch { cont.resume(throwing: WalletError(error)) }
            }
        }
    }

    private func decode<T: Decodable>(_ data: Data) throws -> T {
        do { return try decoder.decode(T.self, from: data) }
        catch { throw WalletError(error) }
    }

    private static func isEndOfStream(_ error: Error) -> Bool {
        (error as NSError).localizedDescription.lowercased().contains("eof")
    }
}

// Request bodies. Keys match the Go DTO field names (PascalCase).
private struct CreateWalletReq: Encodable {
    let mnemonic: [String]
    let walletPassword: String
    enum CodingKeys: String, CodingKey {
        case mnemonic = "Mnemonic"
        case walletPassword = "WalletPassword"
    }
}

private struct UnlockWalletReq: Encodable {
    let walletPassword: String
    enum CodingKeys: String, CodingKey {
        case walletPassword = "WalletPassword"
    }
}

private struct SubscribeReq: Encodable {
    let includeExisting: Bool
    let kinds: [String]
    let cursor: Int64
    enum CodingKeys: String, CodingKey {
        case includeExisting = "IncludeExisting"
        case kinds = "Kinds"
        case cursor = "Cursor"
    }
}

private struct ActivityCursorResult: Decodable {
    let cursor: Int64
}

private struct ActivityBatchRequest: Encodable {
    let after: Int64
    let through: Int64
    let limit: Int

    enum CodingKeys: String, CodingKey {
        case after = "after_cursor", through = "through_cursor", limit
    }
}

private struct ReceiveReq: Encodable {
    let amountSat: Int64
    let memo: String
    let requestID: String
    let timeoutSeconds: Int64
    enum CodingKeys: String, CodingKey {
        case amountSat = "AmountSat"
        case memo = "Memo"
        case requestID = "RequestID"
        case timeoutSeconds = "TimeoutSeconds"
    }
}

private struct ReceiveLookupReq: Encodable {
    let requestID: String
    enum CodingKeys: String, CodingKey {
        case requestID = "RequestID"
    }
}

struct ReceiveLookupResult: Decodable {
    let found: Bool
    let receive: ReceiveResult?
    enum CodingKeys: String, CodingKey {
        case found = "Found"
        case receive = "Receive"
    }
}

private struct DepositReq: Encodable {
    let amountSatHint: Int64
    enum CodingKeys: String, CodingKey {
        case amountSatHint = "AmountSatHint"
    }
}

struct PrepareSendReq: Encodable {
    let invoice: String?
    let onchainAddress: String?
    let amountSat: Int64
    let note: String
    let maxFeeSat: Int64
    let sweepAll: Bool
    var maxCreditSat: UInt64 = SendCreditDefaults.maxCreditSat
    var maxCreditTopupSat: UInt64 = SendCreditDefaults.maxCreditTopupSat
    var maxAmount: Bool = false
    enum CodingKeys: String, CodingKey {
        case invoice = "Invoice"
        case onchainAddress = "OnchainAddress"
        case amountSat = "AmountSat"
        case note = "Note"
        case maxFeeSat = "MaxFeeSat"
        case sweepAll = "SweepAll"
        case maxCreditSat = "MaxCreditSat"
        case maxCreditTopupSat = "MaxCreditTopupSat"
        case maxAmount = "MaxAmount"
    }
}

private struct SendPreparedReq: Encodable {
    let sendIntentID: String
    enum CodingKeys: String, CodingKey {
        case sendIntentID = "SendIntentID"
    }
}

private struct ListReq: Encodable {
    let view: String
    let pendingOnly: Bool
    let kinds: [String]
    let limit: Int64
    let offset: Int64
    let cursor: String
    enum CodingKeys: String, CodingKey {
        case view = "View"
        case pendingOnly = "PendingOnly"
        case kinds = "Kinds"
        case limit = "Limit"
        case offset = "Offset"
        case cursor = "Cursor"
    }
}

private struct ExitReq: Encodable {
    let outpoint: String
    let destination: String
    let forceUnrollAck: String
    let sweepAddress: String
    let feeRateSatPerVByte: Int64
    enum CodingKeys: String, CodingKey {
        case outpoint = "Outpoint"
        case destination = "Destination"
        case forceUnrollAck = "ForceUnrollAck"
        case sweepAddress = "SweepAddress"
        case feeRateSatPerVByte = "FeeRateSatPerVByte"
    }
}

private struct ExitBatchReq: Encodable {
    let outpoints: [String]
    let destination: String
    enum CodingKeys: String, CodingKey {
        case outpoints = "Outpoints", destination = "Destination"
    }
}

private struct ExitStatusReq: Encodable {
    let outpoint: String
    enum CodingKeys: String, CodingKey {
        case outpoint = "Outpoint"
    }
}

struct InvoiceDecodeReq: Encodable {
    let invoice: String
    let network: String
    enum CodingKeys: String, CodingKey { case invoice, network }
}

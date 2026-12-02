package engineering.lightning.wavelength

import engineering.lightning.wavelength.data.*
import engineering.lightning.wavewalletdk.client.RefreshObservation
import engineering.lightning.wavewalletdk.client.WalletVTXO
import org.junit.Assert.*
import org.junit.Test

class RefreshReceiptTest {
  @Test fun onlyCompleteObservationsMoveReceiptsIntoHistory() {
    val pending = RefreshReceipt(listOf("a:0", "b:0"), 2800, id = "first")
    val ledger = RefreshLedger(current = pending)
    val partial = RefreshObservation(false, true, 1, 1800, listOf("b:0"), 1000)
    assertEquals(ledger, ledger.reconcile(partial, 2000))

    val complete = partial.copy(complete = true, confirmedSat = 2800, completedAtUnix = 1000)
    val settled = ledger.reconcile(complete, 2000)
    assertEquals(listOf(CompletedRefresh("first", 2800, 1000)), settled.completed)
    assertTrue(settled.current?.settledObservation()?.complete == true)
    assertEquals(settled, settled.reconcile(complete.copy(completedAtUnix = 3000), 3000))
  }

  @Test fun legacyReceiptWithoutASettlementTimeStaysUndated() {
    val legacy = RefreshReceipt(listOf("old:0"), 66_700)
    val ledger = RefreshLedger(current = legacy)
    val complete = RefreshObservation(complete = true)
    assertEquals(CompletedRefresh("legacy", 66_700, null), ledger.reconcile(complete, 2000).completed.single())
    assertEquals(CompletedRefresh("legacy", 66_700, 1000),
      ledger.reconcile(complete.copy(completedAtUnix = 1000), 2000).completed.single())
  }

  @Test fun onlyAuthoritativeRemainingInputsCanStartAnotherPreview() {
    val receipt = RefreshReceipt(listOf("a:0", "b:0"), 2800)
    val partial = RefreshObservation(false, true, 1, 1800, listOf("b:0"), 1000)
    assertEquals(listOf("b:0"), partial.retrySelection(receipt))
    assertNull(partial.copy(retryAllowed = false).retrySelection(receipt))
    assertNull(partial.copy(remaining = emptyList()).retrySelection(receipt))
    assertNull(partial.copy(remaining = listOf("c:0")).retrySelection(receipt))
    assertEquals(emptyList<String>(), partial.copy(complete = true).retrySelection(receipt))
  }

  @Test fun groupsFundsByEstimatedExpiryWithSoonestFirst() {
    val funds = listOf(
      WalletVTXO("a:0", 1200, "live", 302),
      WalletVTXO("b:0", 300, "live", 0),
      WalletVTXO("c:0", 500, "expired", 0),
      WalletVTXO("d:0", 600, "live", 113),
      WalletVTXO("e:0", 700, "live", 111),
    )
    assertEquals(listOf(
      RefreshExpiryGroup("Expired", 500),
      RefreshExpiryGroup("In about 2 hours", 1300),
      RefreshExpiryGroup("In about 1 day", 1200),
      RefreshExpiryGroup("Expiry unavailable", 300),
    ), refreshExpiryGroups(funds, 100))
  }
}

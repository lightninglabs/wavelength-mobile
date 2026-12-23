package engineering.lightning.wavelength

import engineering.lightning.wavelength.background.RefreshReminder
import engineering.lightning.wavelength.data.*
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus.State
import engineering.lightning.wavewalletdk.client.Balance
import org.junit.Assert.*
import org.junit.Test

class PureLightningTest {
  private fun status(state: State, enabled: Boolean = true, available: Boolean = true, blocks: Long = 0) =
    AutomaticChannelStatus(available, enabled, state, requiredBalanceSat = 42_000, blocksUntilOnChain = blocks)

  @Test fun offerNeedsAReasonEnoughBalanceAndASupportedProvider() {
    val enough = Balance(confirmedSat = 42_000)
    val feature = PureLightning(status(State.OFF, enabled = false), PureLightningOffer.USEFUL)
    assertTrue(feature.showsOffer(enough))
    assertFalse(feature.showsOffer(Balance(confirmedSat = 41_999)))
    assertFalse(feature.showsOffer(null))
    listOf(PureLightningOffer.NONE, PureLightningOffer.DISMISSED).forEach {
      assertFalse(feature.copy(offer = it).showsOffer(enough))
      assertTrue("Settings keeps the row", feature.copy(offer = it).offered)
    }
    val unsupported = feature.copy(status = status(State.OFF, enabled = false, available = false))
    assertFalse(unsupported.showsOffer(enough))
    assertFalse(unsupported.offered)
    assertTrue("A user can always turn it off", feature.copy(status = status(State.READY, available = false)).offered)
  }

  @Test fun homeShowsOnlyWhatIsNotSettled() {
    val balance = Balance(confirmedSat = 43_250, channelSat = 41_000)
    val rows = State.entries.associateWith { PureLightning(status(it)).row(balance) }
    assertEquals(mapOf(
      State.OFF to null, State.NEEDS_BALANCE to null, State.READY to null, State.TURNING_OFF to null,
      State.SETTING_UP to PureLightningRow.SettingUp,
      State.WAITING_FOR_FUNDS to PureLightningRow.Waiting("Starts after your funds confirm"),
      State.WAITING_FOR_REFRESH to PureLightningRow.Waiting("Starts after your balance refreshes"),
      State.REFRESHING to PureLightningRow.Refreshing(41_000),
      State.MOVING_ON_CHAIN to PureLightningRow.MovingOnChain(41_000),
      // Money is set up, so nothing failed to start.
      State.RETRYING to PureLightningRow.Refreshing(41_000)), rows)
    assertEquals(PureLightningRow.Failed, PureLightning(status(State.RETRYING)).row(Balance(confirmedSat = 84_250)))
    assertNull("An unread balance proves nothing", PureLightning(status(State.RETRYING)).row(null))
    assertNull(PureLightning(status(State.RETRYING)).row(Balance(confirmedSat = 43_250, channelIncomplete = true)))
    assertNull("Try again would turn it back on",
      PureLightning(status(State.RETRYING, enabled = false)).row(Balance(confirmedSat = 84_250)))
    assertNull(PureLightning().row(balance))
  }

  @Test fun balanceNoteNamesMoneyThatCannotBeSentNow() {
    val balance = Balance(confirmedSat = 43_250, channelSat = 41_000)
    fun note(state: State, of: Balance = balance) = PureLightning(status(state)).balanceNote(of)
    assertEquals("41,000 sats refreshing", note(State.REFRESHING))
    assertEquals("41,000 sats moving on-chain", note(State.MOVING_ON_CHAIN))
    assertNull(note(State.READY))
    assertNull(note(State.REFRESHING, Balance(confirmedSat = 84_250)))
    assertEquals("A cold start must not look like lost money", "Part of your balance is still loading",
      note(State.READY, Balance(confirmedSat = 43_250, channelIncomplete = true)))
    assertNull("The last known amount is shown", note(State.READY, balance.copy(channelIncomplete = true)))
  }

  @Test fun limitNoteAppearsOnlyWhenTheTotalCoversThePayment() {
    val feature = PureLightning(status(State.READY))
    val balance = Balance(confirmedSat = 43_250, channelSat = 41_000, channelSpendableSat = 39_000)
    assertNull(feature.limitNote(null, false, balance))
    assertNull(feature.limitNote(43_250, false, balance))
    assertNull("The wallet's own error covers more than the total", feature.limitNote(84_251, false, balance))
    assertEquals("Up to 43,250 sats available for one payment. To send more at once, turn off Pure Lightning in Settings.",
      feature.limitNote(60_000, false, balance))

    val mostlyChannel = balance.copy(confirmedSat = 5_000)
    assertNull(feature.limitNote(30_000, false, mostlyChannel))
    assertNotNull("On-chain sends cannot use channel money", feature.limitNote(30_000, true, mostlyChannel))
    assertEquals("Up to 43,250 sats available for one payment. The rest of your balance is refreshing.",
      PureLightning(status(State.REFRESHING)).limitNote(60_000, false, balance))
    assertEquals("Up to 43,250 sats available for one payment. Pure Lightning is turning off.",
      PureLightning(status(State.TURNING_OFF, enabled = false)).limitNote(60_000, false, balance))
    assertNull(feature.limitNote(60_000, false, Balance(confirmedSat = 50_000)))
  }

  @Test fun reminderComesOnceOpeningTheAppHelps() {
    assertNull(RefreshReminder.delayMinutes(status(State.SETTING_UP)))
    assertNull(RefreshReminder.delayMinutes(status(State.READY, blocks = 120)))
    assertEquals(7L * 24 * 60, RefreshReminder.delayMinutes(status(State.READY, blocks = 1_128)))
  }

  @Test fun everyNetworkAllowsChannels() {
    val endpoints = EndpointOverrides("127.0.0.1:1", "127.0.0.1:2", "http://127.0.0.1:3")
    WalletNetwork.entries.forEach {
      assertTrue(NetworkSettings(endpoints).config(it, "/wallets/${it.wire}").arkChannelsEnabled)
    }
  }
}

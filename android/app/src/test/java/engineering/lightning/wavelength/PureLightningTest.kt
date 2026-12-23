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
    AutomaticChannelStatus(available, enabled, state, requiredBalanceSat = 21_000, blocksUntilOnChain = blocks)

  @Test fun offerNeedsAReasonEnoughBalanceAndASupportedProvider() {
    val enough = Balance(confirmedSat = 21_000)
    val feature = PureLightning(status(State.OFF, enabled = false), PureLightningOffer.USEFUL)
    assertTrue(feature.showsOffer(enough))
    assertFalse(feature.showsOffer(Balance(confirmedSat = 20_999)))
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

  @Test fun moneyOnItsWayBackIsNotMissing() {
    val off = PureLightning(status(State.OFF, enabled = false))
    assertTrue(off.needsMoreBalance(Balance(confirmedSat = 20_999)))
    assertFalse(off.needsMoreBalance(Balance(confirmedSat = 21_000)))
    assertFalse("The channel just closed", off.needsMoreBalance(Balance(channelSat = 84_250)))
    assertFalse(off.needsMoreBalance(Balance(pendingOutSat = 84_250)))
    assertFalse(PureLightning().needsMoreBalance(Balance()))
  }

  @Test fun homeReportsTheFirstStart() {
    val balance = Balance(channelSat = 84_250)
    val rows = State.entries.associateWith { PureLightning(status(it)).row(balance) }
    assertEquals(mapOf(
      State.OFF to null, State.NEEDS_BALANCE to null, State.READY to null, State.REFRESHING to null,
      State.TURNING_OFF to null,
      State.SETTING_UP to PureLightningRow.SettingUp,
      State.WAITING_FOR_FUNDS to PureLightningRow.Waiting("Starts after your funds confirm"),
      State.WAITING_FOR_REFRESH to PureLightningRow.Waiting("Starts after your balance refreshes"),
      State.MOVING_ON_CHAIN to PureLightningRow.MovingOnChain(84_250),
      // Money is set up, so nothing failed to start.
      State.RETRYING to null), rows)
    val retrying = PureLightning(status(State.RETRYING))
    assertEquals(PureLightningRow.Failed, retrying.row(Balance(confirmedSat = 84_250)))
    assertNull("An unread balance proves nothing", retrying.row(null))
    assertNull(retrying.row(Balance(channelIncomplete = true)))
    assertNull("Try again would turn it back on",
      PureLightning(status(State.RETRYING, enabled = false)).row(Balance(confirmedSat = 84_250)))
    assertNull(PureLightning().row(balance))
  }

  @Test fun homeStaysQuietOnceItWorked() {
    val balance = Balance(confirmedSat = 84_250)
    State.entries.forEach {
      val row = PureLightning(status(it), PureLightningOffer.SETTLED).row(balance)
      if (it == State.MOVING_ON_CHAIN) assertNotNull(row) else assertNull("$it", row)
    }
    assertTrue("Settings still says why",
      PureLightning(status(State.RETRYING), PureLightningOffer.SETTLED).failedToStart(balance))
  }

  @Test fun balanceNoteNamesMoneyThatCannotBeSentNow() {
    val balance = Balance(channelSat = 84_250)
    fun note(state: State, of: Balance = balance) = PureLightning(status(state)).balanceNote(of)
    assertEquals("84,250 sats moving on-chain", note(State.MOVING_ON_CHAIN))
    assertNull(note(State.READY))
    assertNull("It can still be sent", note(State.REFRESHING))
    assertEquals("A cold start must not look like lost money", "Part of your balance is still loading",
      note(State.READY, Balance(channelIncomplete = true)))
    assertNull("The last known amount is shown", note(State.READY, balance.copy(channelIncomplete = true)))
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

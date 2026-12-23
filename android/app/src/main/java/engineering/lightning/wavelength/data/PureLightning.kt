package engineering.lightning.wavelength.data

import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus.State
import engineering.lightning.wavewalletdk.client.Balance

/** The one-time offer on the home screen. */
enum class PureLightningOffer {
  /** Nothing happened yet that makes the offer useful. */
  NONE,
  /** A payment used provider credit, which Pure Lightning would avoid. */
  USEFUL,
  /** The user said "Not now" or upgraded. */
  DISMISSED,
}

/** A line on the home screen. Most states need none. */
sealed interface PureLightningRow {
  data object SettingUp : PureLightningRow
  data class Waiting(val reason: String) : PureLightningRow
  data class Refreshing(val amountSat: Long) : PureLightningRow
  data class MovingOnChain(val amountSat: Long) : PureLightningRow
  data object Failed : PureLightningRow
}

/**
 * What the app shows about Pure Lightning, worked out from the wallet's own
 * report. The app stores nothing about progress: only whether to offer it.
 */
data class PureLightning(
  val status: AutomaticChannelStatus? = null,
  val offer: PureLightningOffer = PureLightningOffer.NONE,
) {
  /** Settings hides the row when the wallet's provider doesn't support it. */
  val offered get() = status != null && (status.available || status.enabled)
  val on get() = status?.enabled == true
  /** Turning off takes a while: the wallet first closes its channel. */
  val turningOff get() = status != null && !status.enabled && status.state != State.OFF

  fun showsOffer(balance: Balance?) = offer == PureLightningOffer.USEFUL && balance != null &&
    status != null && status.available && !status.enabled && status.state == State.OFF &&
    balance.confirmedSat >= status.requiredBalanceSat

  fun row(balance: Balance?): PureLightningRow? {
    val amount = balance?.channelSat ?: 0
    return when (status?.state) {
      null, State.OFF, State.READY, State.NEEDS_BALANCE, State.TURNING_OFF -> null
      State.SETTING_UP -> PureLightningRow.SettingUp
      State.WAITING_FOR_FUNDS -> PureLightningRow.Waiting("Starts after your funds confirm")
      State.WAITING_FOR_REFRESH -> PureLightningRow.Waiting("Starts after your balance refreshes")
      State.REFRESHING -> PureLightningRow.Refreshing(amount)
      State.MOVING_ON_CHAIN -> PureLightningRow.MovingOnChain(amount)
      // A failed step is retried. Only a failed start is worth telling, and an
      // amount that could not be read yet does not prove one.
      State.RETRYING -> when {
        turningOff || balance == null -> null
        amount > 0 -> PureLightningRow.Refreshing(amount)
        balance.channelIncomplete -> null
        else -> PureLightningRow.Failed
      }
    }
  }

  /** Names money that is not in the balance yet or cannot be sent right now. */
  fun balanceNote(balance: Balance?): String? {
    if (balance?.channelIncomplete == true && balance.channelSat == 0L) return "Part of your balance is still loading"
    return when (val row = row(balance)) {
      is PureLightningRow.Refreshing -> row.amountSat.takeIf { it > 0 }?.let { "${sats(it)} refreshing" }
      is PureLightningRow.MovingOnChain -> row.amountSat.takeIf { it > 0 }?.let { "${sats(it)} moving on-chain" }
      else -> null
    }
  }

  /**
   * Payments do not combine the two parts of a balance, so one payment can be
   * too large although the total covers it. Null means it fits.
   */
  fun limitNote(amountSat: Long?, onChain: Boolean, balance: Balance?): String? {
    if (amountSat == null || balance == null || balance.channelSat <= 0 ||
      amountSat > balance.confirmedSat + balance.channelSat) return null
    val limit = maxOf(balance.confirmedSat, if (onChain) 0 else balance.channelSpendableSat)
    if (amountSat <= limit) return null
    return "Up to ${sats(limit)} available for one payment. " + when {
      status?.state == State.MOVING_ON_CHAIN -> "The rest of your balance is moving on-chain."
      turningOff -> "Pure Lightning is turning off."
      status?.state == State.REFRESHING || status?.state == State.RETRYING -> "The rest of your balance is refreshing."
      else -> "To send more at once, turn off Pure Lightning in Settings."
    }
  }
}

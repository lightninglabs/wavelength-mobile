package engineering.lightning.wavelength.background

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import engineering.lightning.wavelength.MainActivity
import engineering.lightning.wavelength.R
import engineering.lightning.wavelength.data.WalletNetwork
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus
import java.util.concurrent.TimeUnit

/**
 * A local reminder for a phone that stays off for too long. Opening the app is
 * all it takes: the wallet then refreshes on its own.
 */
object RefreshReminder {
  /**
   * The wallet starts to refresh 144 blocks before the money would move on
   * chain. A reminder before that would ask the user to open the app in vain.
   */
  internal const val BLOCKS_BEFORE_MOVE = 120L
  private const val MINUTES_PER_BLOCK = 10L
  private const val CHANNEL = "wavelength.refresh-reminder.v1"

  /** Minutes from now until the reminder, or null when none is needed. */
  internal fun delayMinutes(status: AutomaticChannelStatus): Long? =
    (status.blocksUntilOnChain - BLOCKS_BEFORE_MOVE).takeIf { it > 0 }?.times(MINUTES_PER_BLOCK)

  /** Replace the pending reminder with one for the current status. */
  fun update(context: Context, network: WalletNetwork, status: AutomaticChannelStatus) {
    val work = WorkManager.getInstance(context)
    val name = "wavelength.refresh-reminder.${network.wire}"
    val delay = delayMinutes(status)
    if (delay == null) { work.cancelUniqueWork(name); return }
    work.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<RefreshReminderWorker>()
      .setInitialDelay(delay, TimeUnit.MINUTES).setInputData(workDataOf("network" to network.wire)).build())
  }

  // areNotificationsEnabled covers the permission.
  @SuppressLint("MissingPermission")
  internal fun show(context: Context, network: String) {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
    if (Build.VERSION.SDK_INT >= 26) context.getSystemService(NotificationManager::class.java).createNotificationChannel(
      NotificationChannel(CHANNEL, "Refresh reminders", NotificationManager.IMPORTANCE_DEFAULT)
        .apply { description = "Reminds you to open Wavelength before part of your balance moves on-chain" })
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
      .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
    // The lock screen shows this, so it names no amount. The app may show
    // another wallet by then, so it names the one to open.
    val text = "Open your ${WalletNetwork.fromWire(network).title} wallet to refresh part of your balance. Otherwise it moves on-chain."
    NotificationManagerCompat.from(context).notify("refresh-reminder.$network", 0,
      NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification_wave)
        .setContentTitle("Refresh your balance").setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setContentIntent(open).setAutoCancel(true).build())
  }
}

/** Only shows the reminder. It never starts the wallet. */
class RefreshReminderWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
  override fun doWork(): Result {
    RefreshReminder.show(applicationContext, inputData.getString("network").orEmpty())
    return Result.success()
  }
}

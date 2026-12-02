package engineering.lightning.wavelength

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import engineering.lightning.wavelength.data.CompletedRefresh
import engineering.lightning.wavelength.data.RefreshReceipt
import engineering.lightning.wavelength.data.refreshJournal
import engineering.lightning.wavewalletdk.client.RefreshObservation
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RefreshJournalTest {
  @Test fun upgradesLegacyReceiptAndKeepsBothCompletionsAcrossReopen() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val directory = File(context.cacheDir, "refresh-journal-${UUID.randomUUID()}").apply { mkdirs() }
    try {
      File(directory, "refresh.json").writeText("""{"outpoints":["first:0"],"amountSat":66700}""")
      val journal = refreshJournal(directory)
      val legacy = journal.read()
      assertEquals(listOf("first:0"), legacy.current?.outpoints)
      assertTrue(legacy.completed.isEmpty())
      val confirmed = RefreshObservation(complete = true, completedAtUnix = 1000)
      journal.write(legacy.reconcile(confirmed, 3000))

      val reopened = refreshJournal(directory).read()
      journal.write(reopened.copy(current = RefreshReceipt(listOf("second:0"), 2000, id = "second")))
      val pending = refreshJournal(directory).read()
      assertNull(pending.current?.completion)
      assertEquals(listOf(CompletedRefresh("legacy", 66_700, 1000)), pending.completed)
      journal.write(pending.reconcile(confirmed.copy(completedAtUnix = 2000), 3000))

      val finished = refreshJournal(directory).read()
      assertEquals(listOf(CompletedRefresh("legacy", 66_700, 1000), CompletedRefresh("second", 2000, 2000)),
        finished.completed)
      assertTrue(finished.current?.settledObservation()?.complete == true)
    } finally { directory.deleteRecursively() }
  }
}

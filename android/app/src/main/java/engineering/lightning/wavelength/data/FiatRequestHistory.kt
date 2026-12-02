package engineering.lightning.wavelength.data

import android.net.Uri
import android.util.AtomicFile
import kotlinx.serialization.json.Json
import java.io.File

/** Store display metadata separately from wallet settings, one record per receive. */
internal class FiatRequestHistory(private val directory: File) {
  private fun file(entryId: String) = AtomicFile(File(directory, "${Uri.encode(entryId)}.json"))

  /** A missing or unreadable display label does not affect the invoice. */
  fun read(entryId: String): FiatRequestAmount? = runCatching {
    Json.decodeFromString<FiatRequestAmount>(file(entryId).readFully().toString(Charsets.UTF_8))
  }.getOrNull()

  /** Replace the label for the same entry on request-ID recovery. */
  fun write(entryId: String, amount: FiatRequestAmount) {
    val record = file(entryId)
    val bytes = Json.encodeToString(amount).encodeToByteArray()
    val output = record.startWrite()
    try {
      output.write(bytes)
      record.finishWrite(output)
    } catch (error: Throwable) {
      record.failWrite(output)
      throw error
    }
  }
}

package engineering.lightning.wavelength

import engineering.lightning.wavelength.data.PureLightningSetting
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus.State
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PureLightningSettingTest {
  private val off = AutomaticChannelStatus(available = true, enabled = false, state = State.OFF)
  private val settingUp = AutomaticChannelStatus(available = true, enabled = true, state = State.SETTING_UP)

  @Test fun offIsReadOnceAndFollowedWhileOn() = runTest {
    var reads = 0
    var current = off
    val setting = PureLightningSetting({ reads++; current }, { current = if (it) settingUp else off; current })
    assertEquals(off, setting.refresh(null))
    assertNull("The answer comes from the swap service", setting.refresh(off))
    assertEquals(1, reads)
    assertEquals("Settings asks again", off, setting.refresh(off, again = true))

    assertEquals(settingUp, setting.change(true))
    repeat(2) { assertEquals(settingUp, setting.refresh(settingUp)) }
    assertEquals(4, reads)

    assertEquals(off, setting.change(false))
    assertEquals(off, setting.refresh(off))
    assertNull("Reading stops once the setting is off", setting.refresh(off))
  }

  @Test fun lostAnswerToAChangeIsReadAgain() = runTest {
    var current = off
    val setting = PureLightningSetting({ current }, { current = settingUp; throw IOException("connection lost") })
    setting.refresh(null)
    try {
      setting.change(true)
      fail("The error must reach the user")
    } catch (_: IOException) {}
    assertEquals(settingUp, setting.refresh(off))
  }

  @Test fun readThatOverlapsAChangeIsDropped() = runTest {
    val answer = CompletableDeferred<AutomaticChannelStatus?>()
    val setting = PureLightningSetting({ answer.await() }, { settingUp })
    val read = async { setting.refresh(null) }
    runCurrent()
    setting.change(true)
    answer.complete(off)
    assertNull(read.await())
  }

  @Test fun failedReadChangesNothing() = runTest {
    val setting = PureLightningSetting({ null }, { settingUp })
    assertNull(setting.refresh(settingUp))
  }
}

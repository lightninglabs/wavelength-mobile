package engineering.lightning.wavelength

import engineering.lightning.wavelength.data.AutoLockDelay
import org.junit.Assert.*
import org.junit.Test

class AutoLockDelayTest {
  @Test fun graceEndsAtTheConfiguredDeadline() {
    for (delay in AutoLockDelay.entries.filter { it != AutoLockDelay.IMMEDIATELY }) {
      val deadline = 100L + delay.seconds * 1_000L
      assertTrue(delay.permitsResume(100, deadline - 1))
      assertFalse(delay.permitsResume(100, deadline))
      assertFalse(delay.permitsResume(100, 99))
    }
    assertFalse(AutoLockDelay.IMMEDIATELY.permitsResume(100, 100))
  }
}

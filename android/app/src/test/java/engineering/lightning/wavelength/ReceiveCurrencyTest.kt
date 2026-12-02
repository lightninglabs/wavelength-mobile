package engineering.lightning.wavelength

import engineering.lightning.wavelength.data.*
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.util.Locale

class ReceiveCurrencyTest {
  @Test fun localizedAmountUsesTheSelectedCurrencyPrecision() {
    val huf = ReceiveCurrency.HUF.parse("25,40", Locale.forLanguageTag("hu-HU"))!!
    assertEquals("25.40", huf.decimal)
    assertTrue(huf.formatted(Locale.US).endsWith(" HUF"))
    assertEquals(huf, ReceiveCurrency.HUF.parse("25.40", Locale.forLanguageTag("hu-HU")))
    assertNull(ReceiveCurrency.HUF.parse("1.234,56", Locale.forLanguageTag("hu-HU")))
    assertNull(ReceiveCurrency.JPY.parse("25.5", Locale.forLanguageTag("hu-HU")))
    assertNull(ReceiveCurrency.USD.parse("25.401", Locale.US))
    assertNull(ReceiveCurrency.JPY.parse("25.5", Locale.US))
    assertNull(ReceiveCurrency.KRW.parse("25.5", Locale.US))
    assertEquals("250 JPY", ReceiveCurrency.JPY.parse("250", Locale.US)?.formatted(Locale.US))
  }

  @Test fun rateRoundsOnceAndMatchesItsCurrency() {
    val table = YadioRateTable.decode("""{"base":"BTC","timestamp":1700000000000,"BTC":{"USD":100000,"EUR":80000,"HUF":0}}""")
    assertTrue(table.freshAt(1_700_000_299_000L))
    assertFalse(table.freshAt(1_700_000_301_000L))
    assertFalse(table.freshAt(1_699_999_939_000L))
    assertEquals(25_000L, table.satoshis(ReceiveCurrency.USD.parse("25.00", Locale.US)!!))
    assertEquals(31_250L, table.satoshis(ReceiveCurrency.EUR.parse("25.00", Locale.US)!!))
    assertNull(table.price(ReceiveCurrency.HUF))
    assertNull(table.price(ReceiveCurrency.GBP))
    val tiny = ReceiveCurrency.USD.parse("0.01", Locale.US)!!
    assertEquals(1L, tiny.satoshis(BigDecimal("2000000")))
    assertNull(tiny.satoshis(BigDecimal("2000001")))
  }

  @Test fun disabledProviderRestoresTheSavedDefaultWhenReenabled() {
    val disabled = ReceivePreferences(ReceiveCurrency.JPY, RateProvider.OFF)
    assertEquals(ReceiveCurrency.SATS, disabled.effectiveCurrency)
    assertEquals(ReceiveCurrency.JPY, disabled.copy(provider = RateProvider.YADIO).effectiveCurrency)
  }
}

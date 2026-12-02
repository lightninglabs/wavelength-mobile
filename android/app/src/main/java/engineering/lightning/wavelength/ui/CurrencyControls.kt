package engineering.lightning.wavelength.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import engineering.lightning.wavelength.data.*

/** Use the same code-only menu in Settings and the receive amount editor. */
@Composable
internal fun CurrencyMenu(value: ReceiveCurrency, enabled: Boolean, onSelect: (ReceiveCurrency) -> Unit) {
  ChoiceMenu("Currency", value.code, ReceiveCurrency.entries, { it.code }, enabled, onSelect)
}

/** The saved default applies to new receives on every wallet network. */
@Composable
internal fun CurrencySettingsScreen(session: WalletSession, preferences: ReceivePreferences, modifier: Modifier) {
  Column(modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text("Default currency", Modifier.weight(1f))
      CurrencyMenu(preferences.effectiveCurrency, preferences.provider != RateProvider.OFF, session::setReceiveCurrency)
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text("Rate provider", Modifier.weight(1f))
      ChoiceMenu("Rate provider", preferences.provider.title, RateProvider.entries, { it.title },
        enabled = true, onSelect = session::setRateProvider)
    }
  }
}

@Composable
private fun <T> ChoiceMenu(label: String, current: String, options: List<T>, title: (T) -> String,
  enabled: Boolean, onSelect: (T) -> Unit) {
  var opened by remember { mutableStateOf(false) }
  Box {
    TextButton(onClick = { opened = true }, enabled = enabled,
      modifier = Modifier.semantics { contentDescription = "$label, $current" },
      contentPadding = PaddingValues(horizontal = 8.dp)) {
      Text(current)
      Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
    }
    DropdownMenu(expanded = opened, onDismissRequest = { opened = false }, modifier = Modifier.heightIn(max = 360.dp)) {
      options.forEach { option ->
        DropdownMenuItem(text = { Text(title(option)) }, onClick = {
          opened = false
          onSelect(option)
        })
      }
    }
  }
}

/** Yadio requires a link next to amounts derived from its feed. */
@Composable
internal fun YadioRateCredit() {
  val uriHandler = LocalUriHandler.current
  TextButton(onClick = { uriHandler.openUri(YadioRates.attribution) }) {
    Text("Rate by Yadio", style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

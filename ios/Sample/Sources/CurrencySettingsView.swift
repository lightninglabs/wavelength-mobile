import SwiftUI

/// Preferences shared by all wallet networks on this device.
struct CurrencySettingsView: View {
    @AppStorage("defaultReceiveCurrency") private var defaultCurrency = ReceiveCurrency.sats
    @AppStorage("exchangeRateProvider") private var provider = ExchangeRateProvider.yadio

    var body: some View {
        WalletPage {
            HStack {
                Text("Default currency")
                Spacer()
                Picker("Default currency", selection: Binding(
                    get: { provider.receiveCurrency(preferred: defaultCurrency) },
                    set: { defaultCurrency = $0 }
                )) {
                    ForEach(ReceiveCurrency.allCases) { currency in
                        Text(currency.rawValue).tag(currency)
                    }
                }
                .pickerStyle(.menu)
                .labelsHidden()
                .tint(WalletTheme.secondary)
                .disabled(provider == .off)
                .accessibilityIdentifier("currencySettings.default")
            }
            WalletDivider()
            HStack {
                Text("Rate provider")
                Spacer()
                Picker("Rate provider", selection: $provider) {
                    ForEach(ExchangeRateProvider.allCases) { source in
                        Text(source.rawValue).tag(source)
                    }
                }
                .pickerStyle(.menu)
                .labelsHidden()
                .tint(WalletTheme.secondary)
                .accessibilityIdentifier("currencySettings.provider")
            }
        }
        .navigationTitle("Currency")
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Link the rate used by the Receive form and saved fiat amounts to its source.
struct YadioRateCredit: View {
    var body: some View {
        Link("Rate by Yadio", destination: YadioRates.attributionURL)
            .font(.caption)
            .foregroundStyle(WalletTheme.secondary)
    }
}

/// A compact ISO-code picker for amount editors.
struct AmountCurrencyMenu: View {
    @Binding var currency: ReceiveCurrency

    var body: some View {
        Menu {
            Picker("Currency", selection: $currency) {
                ForEach(ReceiveCurrency.allCases) { option in
                    Text(option.rawValue).tag(option)
                }
            }
        } label: {
            HStack(spacing: 5) {
                Text(currency.rawValue)
                Image(systemName: "chevron.down").font(.caption2.weight(.semibold))
            }
            .font(.title3)
            .foregroundStyle(WalletTheme.secondary)
            .padding(.leading, 8)
            .frame(minHeight: 44)
            .fixedSize()
        }
        .accessibilityLabel("Currency, \(currency.rawValue)")
    }
}

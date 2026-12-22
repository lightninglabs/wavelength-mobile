# Pure Lightning

Pure Lightning is an optional upgrade. The wallet keeps its balance in a private
Lightning channel and pays small invoices from it, without provider credit. The
user turns it on once. Everything else happens on its own.

There is one balance, and all of it can be sent. A payment that the channel
can't carry, on-chain ones included, first takes the money out of the channel.
The wallet then opens a new channel in the background. The user sees the amount
and the fee. Such a payment takes a few seconds longer.

```mermaid
flowchart TD
    Pay["User confirms a payment"] --> Fits{"Fits through<br/>the channel?"}
    Fits -->|yes| Channel["Pay over Lightning"]
    Fits -->|no| Close["SDK closes the channel"]
    Close --> Send["SDK sends by swap or<br/>in the next round"]
    Send --> Open["SDK opens a new channel<br/>in the background"]
```

The wavelength SDK opens, refreshes and closes the channel. The apps only read
its status and show it. They never decide when to open or close anything.

```mermaid
flowchart LR
    SDK["Wallet SDK<br/>AutomaticChannel()"] -->|state| Rules["PureLightning<br/>display rules"]
    Rules --> Home["Home<br/>offer, first setup, notice"]
    Rules --> Settings["Settings<br/>switch and state"]
    SDK -->|blocks until on-chain| Reminder["Local reminder"]
    Settings -->|SetAutomaticChannel| SDK
```

## Words

| Say | Don't say |
|---|---|
| Pure Lightning, only for the upgrade and its setting | channel, fast payments |
| your balance | your channel balance |
| refreshing your balance | renewing or reopening a channel |

## What the user sees

Home follows the first setup. Once Pure Lightning worked, Home stays quiet about
it, unless money moves on-chain. The apps store that along with the answer to
the offer, so a restart stays quiet too.

| SDK state | Home, until it first works | Setting page |
|---|---|---|
| `off` | the offer, after a small send used credit | what it does, and "Upgrade" |
| `needs_balance` | nothing | the balance it needs |
| `waiting_for_funds` | "Starts after your funds confirm" | the same |
| `waiting_for_refresh` | "Starts after your balance refreshes" | the same |
| `setting_up` | "Setting up" | the same, or "Your balance is refreshing" once it worked |
| `ready` | nothing | "Ready" |
| `refreshing` | nothing | "Your balance is refreshing" |
| `moving_on_chain` | a notice and a row with its amount, always | "Your balance is moving on-chain" |
| `turning_off` | nothing | "Turning off" |
| `retrying` | "Isn't set up", unless money is in the channel | why, and "Try again" |

An unknown state from a newer SDK reads as `setting_up`.

![Offer, upgrade, setting up, ready and the setting](images/pure-lightning-ios-1.png)
![Refreshing, moving on-chain, failed, low balance, Settings and waiting for funds](images/pure-lightning-ios-2.png)

## Money

- The total includes channel money. Moving money into a channel never changes it.
- The apps never compare an amount with part of the balance. The SDK decides how
  to pay, and "Use available balance" counts the channel money too.
- An on-chain payment says that it goes out in the next round, with or without
  Pure Lightning.
- The provider can't hold less than 1,000 sats. If the user sent less than that,
  the wallet rounds the provider's share up when it closes the channel. The
  difference comes back as credit.
- If the channel balance can't be read for a moment, the apps keep the last known
  amount instead of showing a lower total. Right after a start there is no last
  amount, so Home says "Part of your balance is still loading".

## The reminder

The channel has to be closed before its VTXO expires. The wallet starts 144
blocks before the money would move on-chain, in the foreground or in one of the
short background windows that the system grants. It opens the next channel when
the user returns to the app.

A phone may get no background window at all. For that case, a local notification
asks the user to open the app 120 blocks before the money would move, about 20
hours. It names no amount, because it shows on the lock screen. It names the
network, because the app may show another wallet by then. The screens don't
explain any of this.

The wallet can open or close its channel as soon as the app is in the
foreground. On iOS that includes the lock screen after a return to a running
app. The user agreed to this when they upgraded.

## Test it

The fixtures show every state without a network.

On iOS, start the app with `--pure-lightning-test <state>`, where the state is
one from the table, `offer` or `low_balance`. `PureLightningUITests` walks
through them and attaches a screenshot of each.

On Android, `PureLightningScreenTest` renders the same states. Add the
`captureWalletScreens` argument to save a picture of each:

```bash
adb shell am instrument -w -e captureWalletScreens 1 \
  -e class engineering.lightning.wavelength.PureLightningScreenTest \
  engineering.lightning.wavelength.wallet.test/androidx.test.runner.AndroidJUnitRunner
```

### Against a live regtest

`testPureLightningUpgradePayAndTurnOff` on iOS and `PureLightningRegtestTest` on
Android create a wallet, wait for funds, upgrade, pay an invoice, send 100,000
sats on-chain and turn it off again. They are skipped unless you pass the
endpoints of a running operator, swap service and Esplora with channels turned
on. Use the `http://` address of a REST gateway where the gRPC port needs a
certificate. The operator must accept calls without a macaroon.

1. Create an unpaid invoice of a few hundred sats and an on-chain address on
   another Lightning node.
2. Start the test. It logs `WAVELENGTH_FUND_THIS_ADDRESS=<address>`.
3. Send at least 200,000 sats to the address, and keep mining two blocks every
   few seconds until the test ends. The operator takes coins into a round only
   once the round they came from is six blocks deep, so slower mining can make
   the on-chain payment fail.

```bash
export WAVELENGTH_OPERATOR_ADDRESS=127.0.0.1:<port>
export WAVELENGTH_SWAP_ADDRESS=127.0.0.1:<port>
export WAVELENGTH_ESPLORA_URL=http://127.0.0.1:<port>
export WAVELENGTH_UI_INVOICE=lnbcrt...
export WAVELENGTH_UI_ADDRESS=bcrt1...
make test-regtest TEST_ARGS=-only-testing:WavelengthUITests/WavelengthUITests/testPureLightningUpgradePayAndTurnOff
```

![Setting up, balance, review, sent, on-chain review, on-chain sent, turning off and off](images/pure-lightning-ios-live.png)

The Android emulator reaches the host at `10.0.2.2`. Use a disposable emulator:

```bash
adb shell am instrument -w -e liveRegtest 1 \
  -e operator http://10.0.2.2:<port> -e swap http://10.0.2.2:<port> \
  -e esplora http://10.0.2.2:<port> -e invoice lnbcrt... \
  -e address bcrt1... \
  -e class engineering.lightning.wavelength.PureLightningRegtestTest \
  engineering.lightning.wavelength.wallet.test/androidx.test.runner.AndroidJUnitRunner
```

![Setting up, balance, review, sent, on-chain review, on-chain sent, turning off and off](images/pure-lightning-android-live.png)

## Android screens

The pictures come from `PureLightningScreenTest`, which has no network. That is
why Send and Receive are disabled.

![Offer, upgrade, setting up, ready and the setting](images/pure-lightning-android-1.png)
![Refreshing, moving on-chain, failed, low balance, Settings and waiting for funds](images/pure-lightning-android-2.png)

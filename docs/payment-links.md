# Payment links

A website can open the installed wallet with a payment request. The wallet
selects the network, shows the amount and fees, and requires approval before
dispatch. The caller cannot supply a fee policy or payment intent. Closing
the Android sheet returns to the previous activity. On iOS the user returns
through the system app switcher. Never treat a return to the merchant as a
receipt. Verify settlement on the receiving node.

| Input | Handling |
| --- | --- |
| `lightning:<BOLT11>` | Decode for the selected network. Ask for the amount if the invoice has none. |
| `bitcoin:<address>?amount=0.00002000` | Check the address and convert BTC to 2,000 sats. |
| `bitcoin:<address>?amount=0.00002000&lightning=<BOLT11>` | Prefer the invoice. Reject conflicting displayed amounts or a missing signed amount. |
| `wavelength:lightning:<BOLT11>` or `wavelength:bitcoin:<address>` | Request Wavelength explicitly. Custom schemes do not authenticate the sender. |
| `lnurlp://shop.example/pay` or `lightning:LNURL1…` | Ask to contact the domain, fetch terms, then request and verify a single invoice. |

## LNURL-pay ownership

The native apps own URL dispatch, scanning, pasting, consent, amount entry,
authentication and payment review. An external link is untrusted. Showing the
domain is local. Continue discloses the device IP address and the requested
path to that merchant. Review sends the selected amount in millisatoshis.
The merchant can associate the two requests. No automatic redirect or
success action runs.

Both apps use the same Go mobile binding for [Bech32 decoding](https://github.com/lnurl/luds/blob/luds/01.md),
[pay requests](https://github.com/lnurl/luds/blob/luds/06.md) and
[lnurlp URLs](https://github.com/lnurl/luds/blob/luds/17.md). The binding is
carried by the existing SDK patch until the two SDK pins export it upstream.
The merchant protocol requires no running wallet or operator changes.

1. `inspect` returns the domain without DNS or HTTP.
2. `fetch` accepts a pay request over HTTPS on the default port. The callback
   must use the same host. The bridge checks resolved addresses when dialing,
   rejects redirects, bounds response sizes and retains the original metadata
   in an in-memory token. Whole-sat limits round inward.
3. `invoice` checks the amount again before calling the merchant. It verifies
   the invoice signature, network, expiry and exact millisatoshis. This wallet
   also requires the signed description hash to match the original metadata.
   A rounded satoshi display value cannot prove either check.
4. Only the verified invoice enters normal quote and payment tracking.
   A failed LNURL request never falls back to another payment method.

This version excludes onion services, cross-host callbacks, Lightning
addresses, authentication, withdrawals, payer data and success actions.

## Testing

Apply the bridge with the normal mobile fetch scripts. In each prepared
SDK checkout, run the focused tests with

```sh
cd sdk/wavewalletdk/mobile
go test -tags='mobile wavewalletrpc swapruntime' lnurlpay.go lnurlpay_test.go
```

For a live check, use a fresh Signet invoice per attempt on a disposable
wallet. Use a merchant with a Signet callback and a description hash for the
exact metadata string. Check that the first screen makes no request, Continue
fetches the terms, and Review requests one invoice. A tap on the hold control
must leave the review open. After holding, compare the wallet activity and
receiving invoice hash, amount and settlement state.

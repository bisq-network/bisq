# Bisq 1.10.13 Highlights

> **Draft. The maintainer completes it before the release** (see the list at the top of `full-release-notes.md`):
> it covers `release-candidate-v1.10.13` through `42e5542b1d`. Confirm the version number, activation heights and dates.

## DAO

- Two scheduled consensus rules with the mainnet activation height `980 500` (expected about December 17, 2026):
  - **Unlock input rule** (block `980 500`): an unlock transaction unlocks only the lockup output spent by its
    first input and burns any BSQ of its other inputs. Seed nodes must update before activation.
  - **Blind-vote payload commitment** (from the DAO cycle with RESULT block `983 577`): merit claims bind to the first
    input of the blind-vote transaction, the blind-vote OP_RETURN commits to the encrypted votes and merit list, and
    vote reveals commit to ciphertext hashes. Voters should update before the blind-vote phase of that cycle
    (`982 657`), and seed nodes before the vote-reveal phase (`983 117`).
- Blind-vote admission closes once the vote-reveal phase begins, and committed blind votes are recovered from stored
  alternatives if needed.
- BSQ transactions no longer select outputs that may carry BSQ as BTC inputs, and BSQ wallet BTC sends require parsed
  blocks and known issuance outcomes.

## Network and Tor

- Tor library updated to v1.0.3 (Tor 0.4.9.17).
- Outbound Tor connections now sign their first sender-address claim with the node's onion service key. Unsigned or
  stale inbound claims remain accepted at low trust until **January 7, 2027 at 00:00 UTC**, after which they close the
  connection.
- Inbound connections can no longer displace outbound connections, overwrite dialed peer records, or forge capability
  observations.
- Alert selection and expiry now use the alert's signed date, and popup links are parsed only from Bisq's own text.

## Trades, BSQ Swaps and Disputes

- BSQ swaps now require P2WPKH inputs, check unconfirmed swap transactions for valid signatures, prevent repeated
  signing after a trade fails or completes, and refuse buyer dust payouts.
- Take-offer validation, offer-book admission, deposit caps, and mempool fee checks are unified and hardened across
  desktop and API, preventing duplicate takes of the same offer.
- Pending payouts are watched and validated again once the deposit transaction arrives in the wallet, including after
  a wallet resync.
- Disputes opened by a peer bind the trader ID to the opener.

## API and Daemon

- Headless applications (daemon and bridge) now require `--acceptTerms=true` once on a fresh data directory (or after
  a terms update); existing data directories keep their stored acceptance.
- When bound to a loopback address (`127.0.0.1` or `::1`), the daemon listens on both loopback addresses of the API port
  so another local process cannot claim the other address.
- `takeoffer` and `getbsqswapoffer` enforce offer-book admission, spendable funds, maker fees, BSQ swap amounts, and
  rate limits, and return locale-neutral refusal reasons.

## Desktop and Operators

- Every Bisq-owned subdirectory of the data directory is restricted to owner-only permissions on Linux and macOS, and
  the instance lock is held until process exit and excluded from backups.
- Translations updated across 15 languages.
- Seed-node installer pins the Amazon Corretto apt key; Gradle dependency verification uses Bouncy Castle keyring
  parsing and stricter key scoping.

## Short Text for the Update Message

Bisq 1.10.13 updates Tor to 0.4.9.17, signs outbound Tor onion address claims, and hardens P2P connections, BSQ swaps,
take-offer checks, and the gRPC API. It adds DAO consensus rules for unlock inputs and blind-vote payload
commitments, active from block 980 500 (about December 17, 2026); voters and seed node operators should update before
that block.
Headless users on new data directories must pass --acceptTerms=true once.

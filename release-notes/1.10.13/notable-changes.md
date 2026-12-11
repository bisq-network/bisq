# Bisq 1.10.13 Notable Changes

> **Draft. The maintainer completes it before the release** (see the list at the top of `full-release-notes.md`):
> it covers `release-candidate-v1.10.13` through `3250851fc8`. The commits are named by their hashes on that branch;
> link them to `https://github.com/bisq-network/bisq/commit/<hash>`.

Bisq 1.10.13 schedules two DAO consensus rules (unlock input rule and blind-vote payload commitment), refreshes the
bundled mainnet DAO and P2P data stores through block `978 961`, signs outbound Tor onion address claims and hardens
inbound P2P connections, updates Tor to 0.4.9.17, prevents BSQ outputs from being spent as BTC inputs and confiscated
bond outputs from being treated as spendable BSQ, binds API offer takes to the offer payload hash, hardens BSQ swap
signing and take-offer validation across desktop and API, and requires explicit terms acceptance in headless
applications.

## DAO and Consensus

- **Unlock input rule** (mainnet activation height `980 500`, testnet `3 000 000`, regtest `1`): an unlock transaction
  unlocks only the lockup output spent by its first input and burns the BSQ of its other inputs. The wallet signs an
  unlock transaction only if it unlocks the lockup output. Seed nodes and DAO data providers must update before
  activation, and `disableDaoBelowVersion` should be set for the release (`docs/release-checklist.md`).
- **Blind-vote payload commitment** (mainnet height `980 500`, from the cycle with RESULT block `983 577`, testnet
  `3 000 000`, regtest `1`): merit claims sign the outpoint of the first input of the blind-vote transaction, the
  blind-vote OP_RETURN (version `0x02`) commits to the encrypted votes and encrypted merit list, and vote reveals commit
  to blind-vote transaction IDs and ciphertext hashes. Blind-vote monitoring hashes list entries by transaction ID and
  ciphertext hash, and "no outcome" is shown only for a cycle with a counted vote reveal. Voters should update before
  the blind-vote phase of the first activated cycle (`982 657`), and seed nodes before its vote-reveal phase
  (`983 117`).
- Blind-vote admission closes once the vote-reveal phase begins. Nodes recover committed blind votes from stored
  alternatives, report a missed vote result for replay, recheck startup broadcasts after sync, advance past declined
  blind votes, stop a vote when payload admission fails, and keep unrevealed local vote choices and encryption keys out
  of DAO logs.
- **Confiscated bond outputs**: unlock outputs of confiscated bonds are not reported as spendable BSQ after their lock
  time expires (resolving the unlock transaction from the confiscated lockup output as well as the parser's first-input
  check), so the BSQ wallet does not select them and BSQ swap sellers refuse them. The BSQ wallet unlocking balance and
  DAO supply totals count a confiscated bond only as confiscated.
- BSQ transactions keep outputs that may carry BSQ out of their BTC inputs and recheck BTC inputs before signing.
  BSQ wallet BTC sends require parsed blocks and known issuance outcomes, bind BSQ funding to wallet history, estimate
  fees with eligible BTC inputs, and count only usable BTC for BSQ trade fees.
- Lite nodes start each block request with fresh retries, retry when a connection closes, and resume pending block
  requests on the first connection.
- Non-seed nodes omit seed-node-only payloads from `GetDataResponse` without truncating the remaining items.

Related commits: `cfd858dd48`, `53d84fd58c`, `e566333e82`, `1905163b13`, `8f1603cae6`, `655661c634`, `0a0fad3404`,
`5ee93ca78a`, `c3a441855d`, `76a3bc044e`, `63c350815a`, `d3aa03d869`, `1a3d50cccc`, `1efca20e0d`, `b3237a2f8e`,
`0a5ed10619`, `d91e7c5c16`, `e61321d346`, `b3134446be`, `9af41a7898`, `9f9e597401`, `851bde5e4a`, `65a588be1c`,
`0d711bda2b`, `807429fbe3`, `adb24b688c`, `c9233b875e`, `167bf42fa6`.

## Network, Tor and P2P Security

- **Tor library v1.0.3**: updates Tor to 0.4.9.17.
- **Onion address proof**: outbound Tor connections sign their first sender-address claim with the node's existing
  64-byte expanded Ed25519 onion service key (carried in `NetworkEnvelope` field 64, `onion_address_proof`). Receivers
  retain the last 65,536 nonces and check a 4-hour clock window. Unsigned or stale inbound claims remain accepted at
  low trust until **January 7, 2027 at 00:00 UTC**, after which they close the connection.
- **Inbound connection isolation**: inbound connections cannot displace outbound connections during housekeeping,
  cannot modify persisted or reported peer failure records, and cannot supply capability observations. Signed inbound
  addresses can be advertised as discovery hints (sampled fairly up to the connection limit). Undecodable direct
  messages count as invalid data types.
- **P2P data requests and transport**: data requests ignore responses from other connections, end only when their own
  connection closes, and fail if the requested address is banned. Storage entry additions complete before listeners run.
  Send failures on closed sockets are handled as closes, failed responses on closed sockets count once, peer-exchange
  cleanup is tied to the request socket, and transport failures are reported to mailbox senders. Accounting block
  requests retry when the connection closes.
- **Alerts**: alert selection and expiry use the alert's signed date, and the update footer is tied to the shown alert.
- **Proof-of-work and Tor v3 validation**: unreadable proofs of work return false, and Tor v3 address validation
  requires the dot separator.

Related commits: `382e362512`, `0c364312f3`, `91a105f5ab`, `b830d1c1dd`, `2ac5a97048`, `28d6413c82`, `1eb8664890`,
`4ccc95902c`, `2ada12e489`, `574a4210a3`, `c9fad91af5`, `903fcbd8e4`, `ef8c92a30b`, `5eb1e91dd8`, `dbb261df76`,
`5b75b9867c`, `9becc386e4`, `78d717e9e8`, `1b52bd314a`, `8d4d426549`, `7a71f6ec06`, `02a64e45e2`, `2f85563df7`,
`049c8fed50`, `984e663c0f`.

## Trade Protocol, BSQ Swaps and Disputes

- **BSQ swap signing**: BSQ swaps require P2WPKH inputs. Unconfirmed BSQ swap transactions of the seller have their
  signatures checked. A BSQ swap seller as taker signs only once and does not sign after a failed take; a BSQ swap
  offer closes before the seller's signature leaves. A BSQ swap buyer signs once per trade, does not sign after a
  failed trade, processes finalized transactions only while awaiting them, records verified settlements despite protocol
  errors, and broadcasts the verified swap.
- **Shared take-offer and offer-book checks**: offer-book admission is shared across desktop and API, offers refresh when
  the DAO trade limit changes, and security deposits are capped for both trade peers. Duplicate takes of one offer are
  prevented, running availability checks end first, only spendable offer funds are counted, BSQ swap take amounts and
  buyer dust payouts are validated, BSQ swap selection shortfalls are kept, and trade fee transactions always receive
  BSQ change.
- **Mempool fee checks**: fee transaction checks always end with a fitting result; an own offer stays active if its fee
  check has no verdict, fee checks run for own offers without a market price, and fee check results of stale offers are
  dropped.
- **Payout detection and deposit checks**: pending payouts are watched before the deposit is synced, checked again when
  the deposit arrives, and validated against wallet candidates; payout messages are deferred until the deposit is in the
  wallet. Trade messages are checked against the deposit transaction once the wallet has it, and precondition handlers
  run only when their precondition fails. Trade roles can be derived without the contract.
- **Disputes**: disputes opened by a peer bind the trader ID to the opener.

Related commits: `e0bc0fc4d5`, `44f1d4e122`, `9439735a2d`, `2e47feae9a`, `d77e06a655`, `fe5b86fe61`, `f5915ed861`,
`33b67ff592`, `658725e1b6`, `069b2cc75f`, `c8f94ff688`, `9f31713b0d`, `e21a6918ae`, `415863ee37`, `d9bd8ff4dc`,
`92aaa323ef`, `7c47b00e1b`, `fc7b48f084`, `c2c8289354`, `87c0070d85`, `139e3f6be9`, `39a35e570f`, `918ba5c783`,
`94e2a49054`, `2e0452e52a`, `e487c44a93`, `4ec787843c`, `a8a09f2efc`, `0e9804be9d`, `5a2c4c0076`, `5650f01fb6`,
`23e0426d49`.

## API, Daemon and CLI

- **Terms acceptance**: headless applications (daemon and bridge) accept terms with `--acceptTerms=true` and refuse to
  start without prior acceptance, logging the terms text and option before shutting down. Existing data directories
  keep their stored acceptance.
- **Loopback binding**: when `--apiHost` is `127.0.0.1` or `::1`, the daemon listens on both loopback addresses of the
  API port (unless the host lacks the other address) so another local process cannot claim it. The CLI connects to
  `127.0.0.1` by default.
- **Payload-hash offer takes and lookups**: `OfferInfo` carries `offer_payload_hash` (shown as `Offer Hash` in CLI offer
  tables), and offer takes use `TakeOfferByHash` (`takeoffer --offer-id ... --offer-hash ...`) to bind the take to the
  exact offer terms inspected by the client; legacy ID-only `TakeOffer` calls fail with `FAILED_PRECONDITION`.
  `getoffer`, `getbsqswapoffer`, and `GetOfferCategory` accept an optional `offer_payload_hash` (`getoffer --offer-hash`),
  refuse ambiguous offer IDs when called without a hash, and `getoffer` answers `UNAVAILABLE` when a market-price-based
  offer currently has no market price. Core take methods verify offer kind and take eligibility directly.
- **Offer and take validation**: `getoffers` and `takeoffer` enforce offer-book admission; `getbsqswapoffer` uses the
  swap lookup; `takeoffer` requires node readiness, checks maker fees, spendable funds, usable BTC for BSQ fees, BSQ
  fee credits matching desktop, BSQ swap amounts, requested amounts, and per-request fee currency; each take uses its
  own model and answers only once.
- **Rate limits and CLI**: calls above the API rate limit are stopped without running the service method, and default or
  configured `TakeOffer` rate limits carry over to `TakeOfferByHash`. Error messages to clients use `Locale.ROOT`. The
  CLI sends the BTC amount written by the user and refuses non-positive amounts.

Related commits: `2e2267c40d`, `a7fc0d0196`, `b652e76aba`, `24f677517f`, `f770e307af`, `63ab09b4c1`, `ba3d8a8b19`,
`397222c91e`, `39106ef8b4`, `5be2ab4b6e`, `7408ed6775`, `48e9e19b94`, `c8ac09183b`, `b3bf87ece1`, `37c8f2d0c6`,
`b4db06e652`, `d6c29b95e6`, `c2b0959a26`, `102e7fca3a`, `43bfa7da7e`, `dba7fe2da3`, `b804805999`, `20bc2cd8df`,
`25d774bbe3`, `f02006a6d5`, `fe3c9bf0f3`, `a6fea12c23`, `ab4158cfd4`.

## Desktop Application and Translations

- On Linux and macOS, Bisq restricts every Bisq-owned subdirectory in the data directory to owner-only permissions and
  reports denied access to the user.
- The instance lock is held until the process exits and is excluded from data directory backups.
- Popup hyperlinks are created only from link tags in Bisq's own text, not from peer-supplied text.
- The top altcoin tab label stays in sync with the offer book, and the preferred cryptocurrency is not removed after a
  warning.
- Unavailable standby audio logs a warning instead of failing silently.
- Translations updated across 15 languages (`cs`, `de`, `es`, `fa`, `fr`, `it`, `ja`, `pl`, `pt`, `pt-br`, `ru`, `th`,
  `vi`, `zh-hans`, `zh-hant`), BSQ hints use the displayed preferences paths, and Transifex sync workflows were
  restored.

Related commits: `8f56152d99`, `057733840d`, `183f566b41`, `ed482c5755`, `dc8297e020`, `28995cde53`, `dd7056c13c`,
`14bb17f372`, `934fecaf6f`, `19e2434dec`, `f222f9475c`, `a8cc7936e1`, `8a85aadaa6`, `204e8d878c`, `fa1c2a3927`.

## Operators, Build Tooling and CI

- Bundled mainnet DAO and P2P resources are refreshed through block `978 961` (`DaoStateStore_BTC_MAINNET`,
  `BsqBlocks_BTC_MAINNET`, `BlindVoteStore_BTC_MAINNET`, `ProposalStore_BTC_MAINNET`, `SignedWitnessStore_BTC_MAINNET`,
  and `BurningManAccountingStore_v3_BTC_MAINNET` through `978 991`), together with `daoStateHash.checkpoints` through
  `978 000`, `bm-addresses-v0009.json`, and updated DAO resource audit baselines; `copy_dbs.sh` skips extended
  attributes (`cp -aX`).
- Seed-node installer trusts only the pinned Amazon Corretto key for its apt source.
- Gradle dependency verification parses the keyring with Bouncy Castle, restricts regex-scoped keys to the groups they
  sign, scopes the Google API client key to its cloud and http-client POMs, and fails the signature report on keys
  without a key block.
- `gradle.properties` increases Maven Central retry attempts and backoff to handle HTTP 429 rate limits.
- Release scripts (`replace_version_number.sh`, `insert_snapshot_version.sh`) edit only version values, and the
  release-builder image fails early on unusable apt snapshots.
- CI builds desktop installers on each platform with smoke tests, preserves per-phase e2e HTML reports and failure
  summaries, hardens GitHub Actions workflow verification, runs the workflow policy test in CI, and updates
  `setup-java` and `codeql-action` via Dependabot.
- Regtest Gradle tasks (`bitcoind`, `seednode`, `desktop`) and IDEA run configurations were updated.

Related commits: `4b546fb309`, `f24de2c935`, `f42f3c39c4`, `1f844f77c8`, `a968021222`, `ffef408510`, `6d7e492f19`,
`5e2db8a030`, `dd6d7ac1c8`, `b61b6ad394`, `241016115e`, `ef83fa207b`, `95156a3f4e`, `a514e07b23`, `0d3634523d`,
`ec406b13f1`, `54ee2e022f`, `c5fd7713c1`.

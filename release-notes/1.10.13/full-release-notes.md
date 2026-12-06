# Bisq 1.10.13 Release Notes

> **Draft. The maintainer completes these points before the release and then removes this block:**
>
> - These notes cover `release-candidate-v1.10.13` from `v1.10.12` (`11813dd3f9`) through `3250851fc8`.
> - Confirm the version number `1.10.13` (set by `b61b6ad394`), and set the release date and the "Generated on" date.
> - `rc-pr-numbers-private-repo`: pull requests #265 and #346 to #396 are pull requests of the private repository
>   `bisq-network/bisq-security`. Readers of the public repository cannot open them. Decide whether the notes name
>   them, and link the commits to `https://github.com/bisq-network/bisq/commit/<hash>` once the branch is public.
>   The hashes change if the branch is rebased.
> - `dao-activation-heights-confirm`: `UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_MAINNET` and
>   `BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_MAINNET` in `core/src/main/java/bisq/core/dao/DaoHardFork.java`
>   are set to block `980 500`, expected about 2026-12-17. They hold only if all seed nodes and DAO data providers run
>   `1.10.13` before that block and the release is out well before the blind-vote phase at `982 657` (about
>   2026-12-31). Otherwise move them before publication. Set `disableDaoBelowVersion` as described in
>   `docs/release-checklist.md`.
> - `onion-proof-cutoff-confirm`: confirm that the deployment schedule gives traders time to upgrade before the
>   inbound onion address proof cutoff (**January 7, 2027 at 00:00 UTC**) and coordinate `disableTradeBelowVersion` in
>   the signed filter.
> - `security-fix-disclosure-level`: the notes describe the effect of the security fixes, not how to exploit them.
>   Decide whether that level of detail may be published at the release, or only after most nodes updated.

These release notes cover the changes after `v1.10.12` (`11813dd3f9`) through `3250851fc8` of
`release-candidate-v1.10.13`. The branch merges `release/v1.10.12` into `master` (`196191a146`), followed by the
`master` pull requests (#8216 to #8271) and the release-candidate pull requests (#265 and #346 to #396). The `tor`
submodule is pinned at `bf20e2a088` (`v1.0.3`, Tor `0.4.9.17`).

- Total commits after `v1.10.12`: 421 (333 non-merge commits, 88 merge commits), of which 30 non-merge commits (#8147,
  #8151, #8167, #8199, #8200, #8202, #8204, #8209, #8210, #8211, #8212, #8213) shipped already in `1.10.12` under
  other hashes and are left out below.
- New non-merge commits after `196191a146`: 303 (73 pull-request merge commits, 74 merge commits total).
- Files changed: 556 (35,391 insertions, 3,639 deletions).
- Generated on: TODO (draft of 2026-12-06)

## Compatibility and Operator Notes

- The application and packaging version is `1.10.13`. `P2P_NETWORK_VERSION` (`1`), `LOCAL_DB_VERSION` (`1`) and
  `TRADE_PROTOCOL_VERSION` (`4`) remain unchanged.
- `proto/src/main/proto/pb.proto` adds `OnionAddressProof` as field 64 (`onion_address_proof`) of `NetworkEnvelope`;
  older decoders skip this field. `proto/src/main/proto/grpc.proto` and `proto-grpc/src/main/proto/grpc_services.proto`
  add `offer_payload_hash` to `OfferInfo`, `GetOfferRequest`, `GetBsqSwapOfferRequest`, and `GetOfferCategoryRequest`,
  and add `TakeOfferByHash` (`TakeOfferByHashRequest`).
- **Unlock input rule** (mainnet height `980 500`, expected about 2026-12-17): an unlock transaction unlocks only the
  lockup output spent by its first input and burns any BSQ of its other inputs. Seed nodes and other DAO data providers
  (explorer nodes and Bisq 1 nodes of the Bisq 2 bridge) must update before that height, and `disableDaoBelowVersion`
  should be set for the release (`docs/release-checklist.md`). Any node on an earlier release that parses such a
  transaction at or above activation will diverge from updated seed nodes and require an update and DAO resync.
- **Blind-vote payload commitment** (mainnet height `980 500`, from the cycle with RESULT block `983 577`): merit claims
  bind to the first input of the blind-vote transaction, the blind-vote OP_RETURN (version `0x02`) commits to the
  encrypted votes and encrypted merit list, and vote reveals commit to blind-vote transaction IDs and ciphertext hashes.
  Voters should update before the blind-vote phase of the first activated cycle (`982 657`), and seed nodes before its
  vote-reveal phase (`983 117`). Users starting `1.10.13` after RESULT block `983 577` must resync DAO state from
  resources if prompted.
- **Inbound onion address proof**: outbound Tor connections sign their first sender-address claim with the node's
  existing onion service key. Unsigned or stale inbound claims remain accepted at low trust until **January 7, 2027 at
  00:00 UTC**. From that cutoff on, they close the inbound Tor connection.
- **Headless `--acceptTerms`**: the daemon and bridge no longer accept the terms and conditions automatically on a
  new data directory (or after a terms update). Start once with `--acceptTerms=true` to accept and store them;
  existing data directories with an accepted flag start as before.
- **Daemon loopback binding**: when `--apiHost` is `127.0.0.1` or `::1`, the daemon also listens on the other loopback
  address of the API port (unless the host lacks that address) so another local process cannot claim it. Startup fails
  if `-Djava.net.preferIPv4Stack=true` or an ephemeral API port (`0`) prevents verifying the second loopback address.
  The CLI connects to `127.0.0.1` by default.
- **API offer takes (`TakeOfferByHash` and `--offer-hash`)**: `OfferInfo` now carries `offer_payload_hash` (shown as
  `Offer Hash` in CLI offer tables). Taking an offer through the API uses `TakeOfferByHash` (`takeoffer --offer-id ...
  --offer-hash ...`) with both the offer ID and `offer_payload_hash`. The legacy ID-only `TakeOffer` RPC is refused with
  `FAILED_PRECONDITION`, so API and CLI clients must be upgraded together with the daemon. `getoffer`, `getbsqswapoffer`,
  and `GetOfferCategory` accept an optional `offer_payload_hash` (`getoffer --offer-hash`) and refuse ambiguous ID-only
  lookups with `FAILED_PRECONDITION`. Default and `ratemeters.json` rate limits for `TakeOffer` carry over to
  `TakeOfferByHash` unless `TakeOfferByHash` is configured explicitly.
- **BSQ swaps**: BSQ swap funding now requires P2WPKH inputs.
- **Data directory permissions**: on Linux and macOS, every Bisq-owned subdirectory under the data directory is set to
  owner-only permissions, and denied access is reported to the user.

## Notable Changes

See `notable-changes.md` for the changes grouped by topic, with their commits.

### DAO and Consensus

- Scheduled the unlock input rule (height `980 500`) and blind-vote payload commitment (height `980 500`, first
  applied to the cycle with RESULT block `983 577`) in `DaoHardFork.java`.
- Wallets sign an unlock transaction only if it unlocks the lockup output.
- Blind-vote admission closes when the vote-reveal phase begins; nodes recover committed blind votes from stored
  alternatives, report missed vote results for replay, recheck startup broadcasts after sync, advance past declined
  blind votes, stop a vote on payload admission failure, and keep unrevealed local vote choices and encryption keys out
  of DAO logs.
- Unlock outputs of confiscated bonds are not reported as spendable BSQ after their lock time expires, so the BSQ wallet
  does not select them and BSQ swap sellers refuse them; the BSQ wallet unlocking balance and DAO supply totals count a
  confiscated bond only as confiscated.
- BSQ transactions keep outputs that may carry BSQ out of BTC inputs and recheck BTC inputs before signing. BSQ wallet
  BTC sends require parsed blocks and known issuance outcomes, bind BSQ funding to wallet history, estimate fees with
  eligible BTC inputs, and count only usable BTC for BSQ trade fees.
- Lite nodes start each block request with fresh retries, retry on closed connections, and resume pending block
  requests on the first connection.
- Non-seed nodes omit seed-node-only payloads from `GetDataResponse` without truncating remaining items.

### Network, Tor and P2P Security

- Updated the Tor library to `v1.0.3` (Tor `0.4.9.17`).
- Outbound Tor connections sign their first sender-address claim with the node's onion service key; receivers retain
  the last 65,536 nonces and check a 4-hour clock window.
- Inbound connections cannot displace outbound connections, modify persisted/reported peer failure records, or supply
  capability observations. Signed inbound addresses can be advertised as discovery hints. Undecodable direct messages
  count as invalid data types.
- P2P data requests ignore responses from other connections, end only when their own connection closes, and fail when
  the requested address is banned. Storage entry additions complete before listeners run.
- Transport send failures and closed-socket responses are handled cleanly, peer-exchange cleanup is tied to the request
  socket, transport failures are reported to mailbox senders, and accounting block requests retry on closed sockets.
- Alert selection and expiry use the alert's signed date, and the update footer is tied to the shown alert.
- Unreadable proofs of work return false, and Tor v3 address validation requires the dot separator.

### Trade Protocol, BSQ Swaps and Disputes

- BSQ swaps require P2WPKH inputs; unconfirmed swap transactions of the seller have their signatures checked; sellers
  and buyers sign at most once per trade/take and do not sign after failed trades or takes; BSQ swap offers close
  before the seller's signature leaves; verified swaps are recorded and broadcast even after protocol errors.
- Offer-book admission is shared across desktop and API, offers refresh when the DAO trade limit changes, and security
  deposits are capped for both peers. Duplicate takes of one offer are prevented, running availability checks end
  first, only spendable offer funds are counted, BSQ swap take amounts and buyer dust payouts are validated, BSQ swap
  selection shortfalls are kept, and trade fee transactions always receive BSQ change.
- Mempool fee transaction checks always end with a fitting result; own offers stay active on inconclusive verdicts,
  run fee checks even without a market price, and drop results of stale offers.
- Pending payouts are watched before the deposit is synced, checked again when the deposit arrives, and validated
  against wallet candidates; payout messages wait until the deposit is in the wallet. Trade messages are checked
  against the deposit transaction once the wallet has it, and precondition handlers run only when their precondition
  fails. Trade roles can be derived without the contract.
- Peer-opened disputes bind the trader ID to the opener.

### API, Daemon and CLI

- Headless applications require `--acceptTerms=true` once for new data directories or updated terms.
- Loopback API listeners bind both `127.0.0.1` and `::1`; the CLI connects to `127.0.0.1` by default.
- `OfferInfo` carries `offer_payload_hash` (`Offer Hash` in CLI offer tables), offer takes use `TakeOfferByHash`
  (`--offer-hash` in CLI `takeoffer`) and refuse legacy ID-only `TakeOffer` requests, and `getoffer`, `getbsqswapoffer`,
  and `GetOfferCategory` support `offer_payload_hash` (`getoffer --offer-hash`) while refusing ambiguous ID-only lookups;
  `getoffer` returns `UNAVAILABLE` when a market-price-based offer lacks a market price, and core take methods check
  offer kind and take eligibility directly.
- `getoffers`, `getbsqswapoffer`, and `takeoffer` enforce offer-book admission, node readiness, maker fees, spendable
  funds, usable BTC for BSQ fees, BSQ fee credits, BSQ swap amounts, requested amounts, and per-request fee currency;
  each take uses its own model and answers only once.
- Calls above the API rate limit are stopped without running the service method, and `TakeOffer` rate limits carry over
  to `TakeOfferByHash`. Client error messages use `Locale.ROOT`. The CLI sends the BTC amount written by the user and
  refuses non-positive amounts.

### Desktop Application and Translations

- Linux and macOS restrict every Bisq-owned subdirectory of the data directory to owner-only permissions and report
  denied access to the user.
- The instance lock is held until process exit and excluded from data directory backups.
- Popup links are created only from link tags in Bisq's own text.
- The top altcoin tab label stays in sync with the offer book, and the preferred cryptocurrency is preserved after a
  warning. Unavailable standby audio logs a warning.
- Translations updated across 15 languages (`cs`, `de`, `es`, `fa`, `fr`, `it`, `ja`, `pl`, `pt`, `pt-br`, `ru`, `th`,
  `vi`, `zh-hans`, `zh-hant`), BSQ hints use displayed preferences paths, and Transifex sync workflows were restored.

### Operators, Build Tooling and CI

- Bundled mainnet DAO and P2P resources are refreshed through block `978 961` (`DaoStateStore_BTC_MAINNET`,
  `BsqBlocks_BTC_MAINNET`, `BlindVoteStore_BTC_MAINNET`, `ProposalStore_BTC_MAINNET`, `SignedWitnessStore_BTC_MAINNET`,
  and `BurningManAccountingStore_v3_BTC_MAINNET` through `978 991`), together with `daoStateHash.checkpoints` through
  `978 000`, `bm-addresses-v0009.json`, and updated DAO resource audit baselines; `copy_dbs.sh` skips extended
  attributes (`cp -aX`).
- Seed-node installer trusts only the pinned Amazon Corretto key for its apt source.
- Gradle dependency verification parses the keyring with Bouncy Castle, scopes regex keys to their groups, scopes the
  Google API client key to its cloud and http-client POMs, and fails the signature report on keys without a key block.
- `gradle.properties` increases Maven Central retry attempts and backoff for HTTP 429 rate limits.
- Release scripts edit only version values, and the release-builder image fails early on unusable apt snapshots.
- CI builds and smoke-tests desktop installers on each platform, preserves per-phase e2e HTML reports and failure
  summaries, hardens GitHub Actions workflow verification, runs the workflow policy test, and updates `setup-java` and
  `codeql-action`.
- Regtest Gradle tasks and IDEA run configurations were updated.

## Known Issues

- Bitcoinj SPV wallet checkpoints (`core/src/main/resources/wallet/checkpoints.txt`) have not yet been refreshed for
  `1.10.13` on this release candidate branch.
- The Bitcoin connections drop the SOCKS credentials of `--torStreamIsolation`, so they share one isolation group.
- Trade statistics can be published by any peer; invented statistics can fill the 100,000 records of the writable
  store.
- Inbound onion address proof enforcement begins on January 7, 2027 at 00:00 UTC; until then, unsigned legacy claims
  remain accepted at low trust.

## Tests and Documentation

New and updated specifications in `docs/specifications/` cover API call rate limits, CLI BTC amounts, daemon API access,
alert admission, data directory access and backups, graceful shutdown, popup links, terms acceptance, bonds and bond
lockup spends, BTC inputs of BSQ transactions, lite-node block requests, merit and vote-result validation, dispute
opener identity, P2P data request completion, mailbox entry removal, peer connections, transport failure handling,
offer-book admission, offer-book offer IDs and payload-hash takes, own-offer fee checks, security deposit bounds,
take-offer preconditions, BSQ swap payout dust and seller signing, and BSQ trade fee transactions. This release note
summarizes source changes; it does not claim that release builds or tests were run for this note.

## Commit Summary

The 303 new non-merge commits of `release-candidate-v1.10.13` after `196191a146` (`Merge pull request #8223 from
HenrikJannsen/merge-release-v1.10.12-into-master`), in the order of their pull requests.

| Pull request | Commit | Summary |
| --- | --- | --- |
| #8218 | `956bb39669` | build(deps): bump github/codeql-action/init from 4.39.1 to 4.39.3 |
| #8220 | `d3db945cbf` | build(deps): bump github/codeql-action/analyze from 4.39.1 to 4.39.3 |
| #8219 | `09af65a3cb` | build(deps): bump actions/setup-java from 6.1.0 to 6.2.0 |
| #8216 | `98ced7728f` | Update the JDK instructions in the IDEA guide |
| #8216 | `142eea2909` | Fix the generateProto command in the IDEA guide |
| #8226 | `ffef408510` | build: parse the verification keyring with Bouncy Castle |
| #8226 | `6d7e492f19` | build: trust regex-scoped keys only for the groups they sign |
| #8226 | `5e2db8a030` | build: trust the Google API client key for its cloud and http-client POMs |
| #8226 | `dd6d7ac1c8` | build: fail the signature report on a key without its key block |
| #8229 | `f222f9475c` | fix(desktop): do not remove the preferred crypto currency after warning |
| #8229 | `19e2434dec` | fix(desktop): keep the top altcoin tab label and offer book in sync |
| #8231 | `a5d3c6f83b` | build(deps): bump actions/setup-java from 6.2.0 to 6.3.0 |
| #8233 | `5650f01fb6` | fix(core): derive the trade role without the contract |
| #8234 | `14bb17f372` | fix(desktop): leave the instance lock file out of the backup |
| #8234 | `88731cd6dd` | docs(spec): exclude the instance lock file from the data directory backup |
| #8234 | `c9da2220c6` | docs(common): warn at getLockFile and readOwnerPid that opening the lock file releases it |
| #8234 | `a399781a0e` | docs(common): document that a second InstanceLock in the same JVM releases the lock |
| #8221 | `541d4cd868` | initialDaoSetup: Extract lazy directory lookups out of doLast block |
| #8221 | `cdb4215d80` | initialDaoSetup: Migrate project.zipTree to archiveOperations.zipTree |
| #8221 | `30880d485e` | initialDaoSetup: Only extract initial dao data if not present |
| #8221 | `b865a33af0` | bitcoind: Bind p2p port in StartBitcoindTask |
| #8221 | `f70438d34c` | bitcoind: Replace StartBitcoindTask with Exec Gradle task |
| #8221 | `baa63a52a7` | seednode: Register two seednode regtest JavaExec tasks |
| #8221 | `54ee2e022f` | desktop: Register regtest Bisq client JavaExec tasks |
| #8221 | `c5fd7713c1` | Add IDEA regtest run configurations |
| #8235 | `61d45146f0` | fix(apitest): let the e2e daemons resolve peer names without the DNS cache |
| #8235 | `6471342467` | test(apitest): allow governance data to propagate before mining past DAO breaks |
| #8235 | `1daa18d418` | test(apitest): wait for blind votes on Bob and the seed |
| #8232 | `dd7056c13c` | fix(core): hold the instance lock until the process exits |
| #8232 | `6000d686bc` | docs(spec): specify the instance lock lifetime at shutdown |
| #8232 | `4668c6bd75` | test(core): check the instance lock from another process |
| #8232 | `eb01e01cd7` | docs(spec): limit the instance lock guarantee to an acquired lock |
| #8227 | `e5acab4a64` | test(apitest): keep cleanup mining best effort |
| #8227 | `e5d39eae10` | test(apitest): wait for the current cycle at setup |
| #8227 | `eba4362971` | ci(e2e): build the compat release image with the default builder |
| #8227 | `5b9a94e775` | build: retry rate-limited downloads longer |
| #8227 | `ae0bcdc515` | ci: restore the latest Gradle cache after a build file change |
| #8227 | `8f6a2081a5` | fix(build): move the release-builder apt snapshot past its base image |
| #8227 | `14e9add03e` | build(release): stop the release-builder image on an unusable apt snapshot |
| #8227 | `7fbad5f99f` | ci: build the release-builder image on each change to it |
| #8227 | `317b6bf7ff` | fix(release): stop the release scripts when the repository root is not found |
| #8227 | `018e6388e5` | fix(release): edit only the two version files in insert_snapshot_version.sh |
| #8227 | `383893bd17` | build(release): check the version of insert_snapshot_version.sh in the readiness report |
| #8227 | `241016115e` | fix(release): edit only the version values in replace_version_number.sh |
| #8227 | `dc44c9ce4e` | test(apitest): check the proposal pause decision at BREAK1 |
| #8227 | `dd1ba3bf56` | docs(apitest): give the measurement behind the BREAK1 pause |
| #8227 | `ed614c51a1` | docs(apitest): name the real failure of a seed conflict in skipped DAO tests |
| #8227 | `8264d230d0` | ci: check that the release-builder image rejects unusable apt snapshots |
| #8227 | `fcbf3df62f` | docs(release): let replace_version_number.sh own the version of Version.java |
| #8240 | `da8492fa3b` | docs: Clarify commit message expectations |
| #8237 | `8f56152d99` | fix(common): make every directory of the data directory owner-only |
| #8237 | `057733840d` | fix(common): create the data directory owner-only |
| #8237 | `183f566b41` | fix(common): create a data directory path ending in . owner-only |
| #8237 | `ed482c5755` | fix(common): make unreadable directories of the data directory owner-only |
| #8237 | `dc8297e020` | fix(common): restrict only directories of Bisq in the data directory |
| #8237 | `28995cde53` | fix(common): report denied access to the data directory to the user |
| #8245 | `4a8442fcb6` | Clarify contribution and private reporting rules |
| #8245 | `2cf561e586` | Post guidance on new issues and pull requests |
| #8246 | `ece27d2f33` | refactor: move the text of the terms and conditions to core |
| #8246 | `a7fc0d0196` | feat(app): accept the terms and conditions with --acceptTerms |
| #8246 | `786eaf3899` | test(apitest): start the test daemons with --acceptTerms=true |
| #8246 | `2e2267c40d` | feat(app): require --acceptTerms in headless applications |
| #8236 | `807429fbe3` | fix(dao): start each lite node block request with fresh retries |
| #8236 | `adb24b688c` | fix(dao): retry a lite node block request when its connection closes |
| #8236 | `c9233b875e` | fix(dao): resume a pending block request on the first connection |
| #8242 | `167bf42fa6` | Leave out seed node only payloads in the response of a non-seed node |
| #8242 | `d7090d13b2` | test(p2p): complete mocked GetData response sends |
| #8242 | `4b268cf330` | refactor: Remove unused constructors |
| #8241 | `2e0452e52a` | Watch for the payout before the deposit is synced |
| #8241 | `e487c44a93` | Check the payout again when the deposit tx arrives |
| #8241 | `7fdd87a0d9` | refactor(wallet): expose indexed transactions for an address |
| #8241 | `4ec787843c` | fix(trade): validate wallet payout candidates once the deposit arrives |
| #8241 | `dfbe99c1ad` | test: cover the mediated payout after a resync of the wallet |
| #8241 | `71f5e59b0e` | test: check the wallet lookup at startup for a pending deposit |
| #8241 | `468b4adca6` | refactor(wallet): remove the unused payout lookup by block height |
| #8241 | `a8a09f2efc` | fix(trade): defer a payout message until the deposit is in the wallet |
| #8247 | `b61b6ad394` | Bump version number to 1.10.13 |
| #8243 | `ef83fa207b` | ci: build the desktop installers on each platform |
| #8243 | `95156a3f4e` | ci: smoke test the installers until Tor and the app are ready |
| #8248 | `e08cb51f30` | Add agent skills |
| #8248 | `1b36090736` | docs: add a Bisq 1 security review skill |
| #8249 | `382e362512` | Update tor lib to v1.0.3 |
| #8251 | `7dfd931531` | Document the GitHub Actions workflows |
| #8252 | `c0b99175e0` | ci: pass the smoke test timeout to the called workflow as a number |
| #8250 | `0370c08ff8` | Enable wrapper validation explicitly in CI |
| #8250 | `0d3634523d` | Harden GitHub Actions workflow verification |
| #8250 | `c917bcd1d5` | Require review for all privileged workflow triggers |
| #8250 | `ebac9e7bcf` | Reject expressions in workflow scripts |
| #8250 | `e7e6e678d5` | Test expressions other than event data in run |
| #8250 | `93e617368d` | Match workflow actions regardless of case |
| #8250 | `da98097159` | Resolve workflow scalars like GitHub |
| #8250 | `3e86332643` | Match action inputs like GitHub |
| #8253 | `dacd4e2494` | ci: let the smoke test install the Linux packages on the runner |
| #8253 | `f439ae7f56` | ci: start, wait for and stop Bisq in one step of the smoke test |
| #8253 | `432be6a54f` | ci: give the installer smoke test 600 seconds by default |
| #8254 | `7e06603ca5` | ci: let the smoke test see the result of Bisq after an ERROR line |
| #8254 | `c3cce66193` | ci: ignore ERROR lines of the runners and the network in the smoke test |
| #8256 | `a8cc7936e1` | fix: Warn when standby audio is unavailable |
| #8257 | `cd74518794` | ci: Limit notices to first-time contributors |
| #8255 | `3040bfb05b` | docs: add a Gradle verification skill |
| #8255 | `6ddfafc6c4` | docs: describe the YAML pass of verifyGithubActionsSecurity |
| #8255 | `a401c9523b` | docs: add a GitHub workflows skill |
| #8255 | `378d12809f` | docs: require run evidence in the agent quality gate |
| #8255 | `6a9d3996d2` | docs: allow the metadata bootstrap in the Gradle verification skill |
| #8255 | `d1109f1c29` | docs: keep the documented trust steps out of the wrapper stop rule |
| #8255 | `fc22c7f33d` | docs: check scan resolution after a verification metadata rewrite |
| #8260 | `23f7f6a268` | Assign code owners to security-sensitive paths |
| #8258 | `a5050c8522` | Require DCO sign-off on contributed commits |
| #8261 | `193f338fe7` | docs: explain Windows checkout for Claude skills |
| #8261 | `2c0954b7ce` | docs: use the legacy DAO hash-chain preimage for parity |
| #8261 | `fd68d691b4` | docs: classify security findings awaiting a local test |
| #8261 | `92aed4c717` | docs: remove the plain skills file before restoring the link |
| #8259 | `b1c36a8a7d` | Add an AI-assisted contributions policy |
| #8266 | `9b4f661e2d` | fix(regtest): start the first bitcoind again with startRegtest |
| #8266 | `017bd58633` | docs: review a pull request from a checkout of the base |
| #8266 | `70f8874f1f` | ci: install only builds of the default branch in its smoke test |
| #8266 | `3b91297fb2` | fix(regtest): start a background bitcoind only once |
| #8266 | `81acb6d9de` | docs: keep secrets out of the sandbox for candidate builds |
| #8265 | `48b6605b0f` | Sync merged Bisq translations to Transifex |
| #8265 | `05a97c812e` | Recognize untranslated English fallbacks |
| #8265 | `c3adedfbbe` | Skip superseded Transifex updates |
| #8267 | `5a2c4c0076` | fix(trade): run a precondition handler only if its precondition fails |
| #8267 | `0e9804be9d` | fix(trade): check messages against the deposit tx once the wallet has it |
| #8267 | `5d1472f5c1` | docs(spec): state that a payment started message is acked after payout |
| #8268 | `d42985766b` | Publish merged English strings to Transifex |
| #8269 | `fb8cf92fc2` | Clarify where to verify English source sync |
| #8269 | `bbaef22da9` | Check the resource in source readback evidence |
| #8269 | `05114af0c7` | Verify the latest English publication |
| #8270 | `38355b9166` | Pass the Transifex environment secret by name |
| #8271 | `204e8d878c` | Automated translation update |
| #8271 | `8a85aadaa6` | Use the displayed preferences paths in BSQ hints |
| #349 | `fa1c2a3927` | Recover the merged Transifex translations |
| #355 | `a2efcb1a44` | refactor(desktop): extract the links of a popup message in one pass |
| #355 | `934fecaf6f` | fix(desktop): make popup links only of the link tags of our own texts |
| #360 | `24f677517f` | fix(cli): connect to 127.0.0.1 by default |
| #360 | `b652e76aba` | fix(api): listen on both loopback addresses of the api port |
| #357 | `23e0426d49` | fix(dispute): bind the trader ID of an opened dispute to its opener |
| #357 | `505d036572` | test(dispute): cover the stored-row identity check of a refund claim |
| #357 | `4bed7fca85` | docs(dispute): state when the agent acknowledges a refused opening |
| #352 | `d99435d902` | refactor(alert): extract adding an entry to the extra data of an alert |
| #352 | `02a64e45e2` | fix(alert): select and expire alerts by signed date |
| #352 | `2f85563df7` | fix(app): tie the update footer to the shown alert |
| #356 | `a968021222` | fix(seednode): trust only the pinned Corretto key for its apt source |
| #356 | `9becc386e4` | fix(p2p): complete the add of a storage entry before its listeners run |
| #356 | `78d717e9e8` | fix(p2p): ignore a data response from another connection |
| #356 | `1b52bd314a` | fix(p2p): end a data request only at the close of its connection |
| #356 | `8d4d426549` | fix(p2p): end a data request only when its own connection closes |
| #356 | `958639b13c` | docs(p2p): state that a ban of the requested address ends a data request |
| #356 | `7a71f6ec06` | fix(p2p): fail a data request when its address is banned |
| #346 | `3ffa4cf438` | test(dao): audit the lockup input of bundled unlock transactions |
| #346 | `53d84fd58c` | fix(dao): burn only the BSQ of the other inputs of an unlock tx |
| #346 | `cfd858dd48` | fix(dao): sign an unlock tx only if it unlocks the lockup output |
| #346 | `debe806a76` | test(dao): audit unlock transactions by the rules of their height |
| #362 | `b5304280b3` | refactor(wallet): allow per-selection spendability rules |
| #362 | `e0bc0fc4d5` | feat(trade): require P2WPKH inputs for BSQ swaps |
| #362 | `44f1d4e122` | fix(trade): check the signatures of an unconfirmed BSQ swap tx of the seller |
| #362 | `9439735a2d` | fix(trade): let the BSQ swap seller as taker sign only once |
| #362 | `2e47feae9a` | fix(trade): let the BSQ swap seller as taker not sign after its take failed |
| #362 | `d77e06a655` | fix(offer): close a BSQ swap offer before the seller's signature leaves |
| #362 | `60bb6140b9` | test(trade): cover repeated BSQ swaps with legacy inputs of the buyer |
| #362 | `fe5b86fe61` | fix(trade): let the BSQ swap buyer not sign after its trade failed |
| #362 | `f5915ed861` | fix(trade): process the BSQ swap buyer's finalized tx only while awaiting it |
| #362 | `33b67ff592` | fix(trade): record a verified BSQ swap settlement despite protocol errors |
| #362 | `348e3d1ae6` | docs(trade): specify how often the BSQ swap seller signs |
| #362 | `73f9ebb4ff` | docs(trade): note the second swap signature after a retake |
| #362 | `64f00a2c3b` | docs(trade): correct the history note on retakes |
| #362 | `658725e1b6` | fix(trade): sign one BSQ swap per buyer trade |
| #362 | `069b2cc75f` | fix(wallet): broadcast the verified BSQ swap |
| #369 | `0de143055d` | test(wallet): pin the BSQ swap publication decision |
| #369 | `c63ade9956` | docs(trade): scope the BSQ swap publication rule |
| #372 | `aec3b393b0` | Accept only a build of the smoke test's own branch |
| #372 | `57fa879898` | Match action names independent of the locale |
| #372 | `bfe1c16cf4` | Report an invalid workflow file by its name |
| #372 | `8793a19912` | Let the workflow policy test use the network |
| #372 | `ec406b13f1` | Run the workflow policy test in CI |
| #371 | `daaf6c0646` | test(apitest): move the BSQ of the trade scenario swaps to segwit outputs |
| #358 | `cb9f222654` | refactor(dao): pass the signed message to merit claim validation |
| #358 | `e566333e82` | feat(dao): bind merit claims to the first input of the blind vote tx |
| #358 | `379b7c8fc9` | test(dao): validate activated merit claims in the bundled merit audit |
| #358 | `1905163b13` | feat(dao): commit the encrypted merit list in the blind vote tx |
| #358 | `8f1603cae6` | feat(dao): identify blind vote list entries by transaction ID and ciphertext hash |
| #358 | `655661c634` | feat(dao): hash the blind vote monitoring state by its list entries |
| #358 | `0a0fad3404` | feat(dao): count a vote reveal only for a blind vote tx of the cycle rule |
| #358 | `5ee93ca78a` | fix(dao): show no outcome only for a cycle with a counted vote reveal |
| #358 | `b7207364a0` | docs(dao): specify the blind-vote payload commitment |
| #358 | `e3f54849eb` | docs: list the release steps of the blind-vote payload commitment |
| #358 | `23a4d88136` | test(dao): audit blind-vote bundles by the rule of their cycle |
| #365 | `0c364312f3` | feat(p2p): sign using the existing Tor onion service key |
| #365 | `91a105f5ab` | feat(p2p): sign the first outbound onion address claim |
| #365 | `7d95e43b60` | refactor(p2p): retain the unsigned connection constructor |
| #365 | `b830d1c1dd` | fix(p2p): keep onion claim failures local to the inbound socket |
| #365 | `7acbaf839a` | docs(p2p): explain why the onion signer uses I2P and not Bouncy Castle |
| #365 | `2479447f7c` | test(p2p): cover sender claim failures on dialed connections |
| #366 | `2ac5a97048` | fix(p2p): keep inbound proofs separate from dialed peer authority |
| #366 | `28d6413c82` | feat(p2p): require fresh inbound onion claims after rollout |
| #366 | `4ccc95902c` | fix(p2p): advertise signed inbound addresses as discovery hints |
| #366 | `3c8a559cbc` | docs(p2p): distinguish addressed replies from request socket responses |
| #366 | `2ada12e489` | fix(p2p): sample additional signed discovery hints fairly |
| #366 | `8a3eb90f17` | test(p2p): cover the inbound guards of activation, peer records and hints |
| #366 | `e5115a862f` | test(dao): require a signed claim for an ordinary state hash on inbound |
| #366 | `574a4210a3` | fix(p2p): count an undecodable direct message as an invalid data type |
| #366 | `c9fad91af5` | fix(p2p): lower failed attempts on the persisted peer record |
| #367 | `903fcbd8e4` | fix(p2p): report transport failures to mailbox senders |
| #367 | `ef8c92a30b` | fix(p2p): tie peer exchange cleanup to the request socket |
| #367 | `5eb1e91dd8` | fix(accounting): retry when the block request connection closes |
| #367 | `dbb261df76` | fix(p2p): count failed responses on closed sockets once |
| #367 | `088511577e` | fix(p2p): lower failed attempts on the persisted peer record |
| #367 | `5b75b9867c` | fix(p2p): handle a send that fails on a closed socket as its close |
| #368 | `ed9bb90da3` | fix(p2p): report transport failures to mailbox senders |
| #368 | `4bab0b752e` | fix(p2p): tie peer exchange cleanup to the request socket |
| #368 | `8ac3f63e35` | fix(accounting): retry when the block request connection closes |
| #368 | `3ab48f4479` | fix(p2p): count failed responses on closed sockets once |
| #368 | `f5af164015` | fix(p2p): lower failed attempts on the persisted peer record |
| #368 | `ea44997ac2` | fix(p2p): handle a send that fails on a closed socket as its close |
| #368 | `5b6f427b1a` | refactor(p2p): pass payload origin to append-only stores |
| #368 | `76a3bc044e` | fix(dao): close blind-vote admission when reveal begins |
| #368 | `63c350815a` | fix(dao): recover committed blind votes from stored alternatives |
| #368 | `d3aa03d869` | fix(dao): report a missed vote result for replay |
| #368 | `1a3d50cccc` | fix(dao): recheck startup broadcasts after sync |
| #368 | `1efca20e0d` | fix(p2p): advance past declined blind votes |
| #368 | `b3237a2f8e` | fix(dao): stop a vote when payload admission fails |
| #370 | `19222dab8e` | refactor(btc): let BtcCoinSelector skip outputs which the caller excludes |
| #370 | `b3134446be` | fix(dao): keep outputs which may carry BSQ out of the BTC inputs of BSQ txs |
| #370 | `9af41a7898` | feat(btc): check the BTC inputs of BSQ txs again before signing them |
| #370 | `8dc11f1446` | fix(btc): say that BSQ txs use only confirmed BTC when BTC is missing |
| #370 | `9f9e597401` | fix(wallet): Bind BSQ funding to wallet history |
| #370 | `272aa9bcbf` | fix(trade): Estimate fees with eligible BTC inputs |
| #370 | `1bb3c1e673` | fix(wallet): Report the applicable funding shortfall |
| #370 | `851bde5e4a` | fix(wallet): Require a known issuance outcome |
| #370 | `130701a5fb` | refactor(btc): split the DAO parsing check out of mayCarryBsq |
| #370 | `65a588be1c` | fix(wallet): send BTC from the BSQ wallet only from parsed blocks |
| #370 | `0d711bda2b` | fix(offer): count only usable BTC as funding for a BSQ trade fee |
| #373 | `049c8fed50` | fix(crypto): answer false for a proof of work which cannot be read |
| #373 | `984e663c0f` | fix(p2p): require the dot in Tor v3 addresses |
| #373 | `c8f94ff688` | fix(offer): share the offer book admission rule |
| #373 | `9f31713b0d` | fix(desktop): refresh offers when the DAO trade limit changes |
| #373 | `e21a6918ae` | fix(trade): cap deposits for both trade peers |
| #374 | `139e3f6be9` | fix(mempool): end every fee transaction check with a fitting result |
| #374 | `39a35e570f` | fix(offer): keep an own offer active if its fee tx check has no verdict |
| #374 | `918ba5c783` | fix(offer): check the fee tx of an own offer without a market price |
| #374 | `94e2a49054` | fix(offer): drop fee check results of stale offers |
| #375 | `660e4b57fa` | fix(common): format exception text only with args |
| #375 | `aed0622f57` | refactor(trade): name the unconfirmed tx check |
| #375 | `415863ee37` | fix(trade): prevent duplicate takes of one offer |
| #375 | `06252cc834` | refactor(trade): share the take after the answer |
| #375 | `1ef85e045b` | refactor(offer): share the BSQ taker fee rule |
| #375 | `46431e5e4a` | refactor(offer): share the BSQ fee credit rule |
| #375 | `d9bd8ff4dc` | fix(desktop): count only spendable offer funds |
| #375 | `92aaa323ef` | fix(wallet): always give a trade fee tx BSQ change |
| #375 | `7c47b00e1b` | fix(trade): keep BSQ swap selection shortfalls |
| #375 | `fc7b48f084` | fix(offer): validate BSQ swap take amounts |
| #375 | `c2c8289354` | fix(trade): refuse a BSQ swap buyer dust payout |
| #375 | `87c0070d85` | fix(offer): end a running availability check first |
| #359 | `f770e307af` | fix(api): use the swap lookup for getbsqswapoffer |
| #359 | `63ab09b4c1` | fix(api): list and take only admitted offers |
| #359 | `ba3d8a8b19` | fix(api): take the requested amount or refuse |
| #359 | `397222c91e` | fix(api): answer a refused take with its reason |
| #359 | `39106ef8b4` | fix(daemon): use locale-neutral error messages |
| #359 | `5be2ab4b6e` | fix(api): take offers only while the node is ready |
| #359 | `7408ed6775` | fix(api): refuse a take without BSQ for the fee |
| #359 | `48e9e19b94` | fix(cli): send the BTC amount which the user wrote |
| #359 | `14fc4957d3` | refactor(cli): refuse every non-positive amount |
| #359 | `c8ac09183b` | fix(api): count only spendable funds for a take |
| #359 | `b3bf87ece1` | fix(api): credit a BSQ fee as the desktop does |
| #359 | `37c8f2d0c6` | fix(api): check the maker fee before taking offers |
| #359 | `b4db06e652` | fix(daemon): stop calls above the rate limit |
| #359 | `d6c29b95e6` | fix(api): keep the fee currency of each request |
| #359 | `c2b0959a26` | fix(api): validate the amounts of a BSQ swap take |
| #359 | `102e7fca3a` | fix(daemon): answer a take offer call only once |
| #359 | `43bfa7da7e` | fix(api): use Locale.ROOT in texts for clients |
| #359 | `2ee11851dd` | refactor(api): give each take its own model |
| #359 | `dba7fe2da3` | fix(api): count only usable BTC for a BSQ fee |
| #386 | `afe5be6850` | docs: add 1.10.13 release notes |
| #385 | `0a5ed10619` | Keep unrevealed vote data out of logs |
| #387 | `b804805999` | fix(api): take an offer by its payload hash |
| #387 | `20bc2cd8df` | fix(api): refuse an ambiguous offer id |
| #388 | `a514e07b23` | test(apitest): keep e2e phase reports and summary |
| #388 | `9cdcfe8fca` | test(apitest): confirm fee tx in CancelOfferTest |
| #389 | `348802589e` | docs(agents): add boundary validation skill |
| #392 | `9735f73fe1` | refactor(cli): share the check of an offer hash |
| #392 | `25d774bbe3` | fix(cli): add --offer-hash to getoffer |
| #392 | `f02006a6d5` | fix(api): check the given offer in the core take |
| #392 | `03b41f1504` | docs(api): correct the texts of the offer hash |
| #392 | `7ed4a58312` | refactor(api): share the check of the offer price |
| #392 | `fe3c9bf0f3` | fix(api): answer getoffer without a market price |
| #392 | `a6fea12c23` | refactor(api): classify an offer after one lookup |
| #392 | `ab4158cfd4` | fix(api): find the offer category by payload hash |
| #393 | `c3a441855d` | feat(dao): activate scheduled DAO rules at 980500 |
| #393 | `1eb8664890` | feat(p2p): move onion address proof cutoff earlier |
| #396 | `4b546fb309` | Add bm-addresses-v0009.json Update daoStateHash.checkpoints |
| #396 | `f24de2c935` | Skips extended attributes in the copy task |
| #396 | `f42f3c39c4` | Update resources |
| #396 | `1f844f77c8` | Refresh the bundled DAO audit evidence |
| #265 | `d91e7c5c16` | fix(dao): do not report the output of a confiscated bond as spendable BSQ |
| #265 | `e61321d346` | fix(dao): count a confiscated bond only as confiscated in the bond totals |
| #265 | `7fce710b16` | docs(dao): state that the output of a confiscated bond is in no balance |
| #265 | `1e8d1d219a` | docs(dao): name the confiscation gap of a later lockup input as open item |
| #265 | `9377a7e126` | docs(dao): scope confiscation gap to old unlocks |
| #265 | `134d37cd54` | test(dao): cover the parser's confiscation lookup |
| #265 | `7765ff01e7` | test(dao): cover a mature post-fork confiscation |
| #265 | `6e9c534725` | test(trade): pin the BSQ swap spendability guard |
| #265 | `523d0cd4e1` | docs(dao): record the locked total as a known gap |
| #265 | `f84216fb7c` | docs(dao): narrow the BTC balance claim in 4.1 |

## Contributors

- Alva Swanson
- apeir
- balag3
- dependabot[bot]
- HenrikJannsen
- Takahiro Nagasawa
- Translation Bot (Takahiro Nagasawa)
- wodoro

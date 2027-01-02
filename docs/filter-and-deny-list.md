# Filter and deny-list policy

Bisq has these policy sources for emergency bans and feature switches:

* The signed network `Filter`, managed by `FilterManager` and distributed over P2P. This release has turned it off, so only
  older versions apply it.
* The static startup `DenyList`, loaded from `core/src/main/resources/denylist/<network>.denylist`.
* The [security advisories](specifications/application/security-advisories.md), of which only the entries apply which the
  user has accepted, see [security-advisory-effects.md](specifications/application/security-advisory-effects.md).

Use `FilterPolicyService` for policy decisions in application code. It merges the static deny-list, the active signed filter, if the release applies it, and the accepted entries of the security advisories where these sources apply. Direct `FilterManager` usage should be limited to filter lifecycle concerns, filter property listeners, developer filter publishing, and compatibility paths where the signed filter object itself is required.

## Signed network filter

The signed network filter is mutable operational policy for versions which apply it. Privileged developers publish it through the filter window. It can ban offers, trading peers, network peers, payment account data, witness signer keys, mediators, refund agents, infrastructure nodes, the API, BSQ swaps, auto-confirm, and DAO/trading versions.

Some fields of the filter are kept for older versions and have no effect in this version. The filter window has
no input for them:

* `btcFeeReceiverAddresses`: who receives trade fees in BTC besides the Burning Men is part of the release, see
  [btc-fee-receiver-routing.md](burningman/btc-fee-receiver-routing.md). A filter published with the filter window
  carries the receivers of the release, so that older versions pay and accept the same receivers.

* `makerFeeBtc`, `takerFeeBtc`, `makerFeeBsq` and `takerFeeBsq`: the trade fees are DAO parameters only, see
  [trade-fee-rate.md](specifications/trade/trade-fee-rate.md). A filter published with the filter window sets no
  trade fees, so that older versions use the ones of the DAO as well.

* `powDifficulty`, `enabledPowVersions` and `disablePowMessage`: the proof of work of BSQ swap offers is not checked,
  see [offer-book-admission.md](specifications/offer/offer-book-admission.md). A filter published with the filter
  window sets no difficulty, no version and does not drop BSQ swap offers, so that older versions accept the offers
  of this version, which carry a proof of work without difficulty.

The window copies the following legacy fields from the active filter, or from the last filter published from this
data directory if there is no active filter. Older versions continue to apply the copied values.

* `bannedCurrencies` and `bannedPaymentMethods`: which currencies and payment methods can be traded is decided by a
  release and is no reaction to an incident, so these bans come from the deny-list only.
* `preventPublicBtcNetwork`: the filter does not move a node from public to provided Bitcoin nodes. The desktop
  application does not offer public Bitcoin nodes in any case.
* `bannedPrivilegedDevPubKeys`: a filter cannot ban the key of a filter signer. The keys which may sign a filter
  are listed in the code, and only a release removes one of them.
* `disableMempoolValidation`: only the local option `--bypassMempoolValidation` turns the check of trade fee
  transactions with a block explorer off, see [take-offer-preconditions.md](specifications/offer/take-offer-preconditions.md).
* `delayedPayoutPaymentAccounts`: the seller's application no longer delays the release of the bitcoin for buyers
  whose account is on this list.
* `bannedAutoConfExplorers`: which block explorers the auto-confirmation of XMR trades does not use is decided by
  a release, so these bans come from the deny-list only. If an explorer misbehaves, publish a software security advisory to stop
  auto-confirm for this release (and set `disableAutoConf` in the network filter for older versions) until a release
  bans the explorer.
* `addedSeedNodes` and `addedBtcNodes`: the node connects only to the seed nodes and Bitcoin nodes of the release
  and to the ones the user configured. Older versions wrote these nodes to the options `filterProvidedSeedNodes`
  and `filterProvidedBtcNodes` and used them after the next start. This version removes both options at every
  start.

The release turns the network filter off with the constant `NETWORK_FILTER_ENABLED_BY_RELEASE` of `FilterManager`.
The node treats every filter as with `--ignoreNetworkFilter=true` (see below), whatever the value of that option is.
The P2P network still stores and relays filters, so older versions keep applying them until they are updated.
Publishing an empty filter would end its effect for older versions as well.

The filter window still publishes filters for older versions. As the node has no active filter, the window knows only
the filter which its own data directory published last. Publish from that data directory, or a backup made after that,
and compare all values with the filter which is active in the network. The window does not show the fields
which are kept for older versions (see above): from another data directory it publishes them empty.


A filter is empty for older versions only without the legacy fields which the window copies (see above). The window
copies none if the node has no active filter and its data directory has published none. Both ways to get there start
with empty fields, and the window takes payment accounts as plain account data only, not as hashes: the account bans
of the filter end unless their plain account data is entered again. So first note the values which are to stay, and
take the hashed account bans over into the deny-list, where they apply from the release which carries them (see
"Adding a payment account ban to the deny-list"). Then the key holder whose data directory published the active
filter removes it with "Remove filter", which also deletes the plain account data stored there, enters the values
which are to stay and publishes at once: no filter applies in between, and an older node which starts then warns its user
(see below). Or a key holder publishes from a new data directory which runs with `--ignoreNetworkFilter=true`.

Do not end the filter by removing it without a new one. A mainnet node of a version which applies the filter
warns its user at every start if it receives none.

Before the first release with the filter turned off:

* Publish a software security advisory with the stops of the active filter which are still needed, for example of the API or of
  the auto-confirmation. They end for the nodes of this release unless their users accept such a security advisory.
* Take the bans of the active filter which are still needed over into the deny-list, or into a trade or node security advisory.
  Network peer bans (`nodeAddressesBannedFromNetwork`) and account witness signer bans
  (`bannedAccountWitnessSignerPubKeys`) have no security advisory entry and can only be carried over into the deny-list of the
  release.
* Keep the minimum version for trading (`disableTradeBelowVersion`) in the published filter, also if it is otherwise
  empty. Older versions apply that field of the filter, so removing it would let versions trade again that do not
  know security advisories.

Only one active network filter is used. `FilterManager` accepts signed filters from trusted developer keys, rejects signatures that do not verify, rejects filters too far in the future, and prefers the newest valid filter by creation date, whichever trusted key signed it.

Some filter node settings are persisted into the local options file because they must be available before the next P2P or wallet startup:

* `bannedSeedNodes`
* `bannedBtcNodes`
* `bannedPriceRelayNodes`

Those persisted values are the bans of the filter together with the accepted entries of the node security advisory, not user preferences. `NodeBanService` is the only writer of these options. It writes them when the filter arrives or is removed, when the node has received the data of the network without a filter, and when a decision about a security advisory changes. Until the node knows whether there is a filter, it keeps the values of the last start and only adds accepted entries, also those which the options lack at the start. With `--ignoreNetworkFilter=true` it removes the bans of the filter at the start and keeps the accepted ones. Explicitly configured `bannedSeedNodes` and `bannedBtcNodes` values that are present in the runtime config are still honored by the seed and Bitcoin node startup providers.

First-run lag: `NodeBanService` rewrites the options file *during* the current startup, after `WalletsSetup` and `DefaultSeedNodeRepository` have already read `config.bannedBtcNodes` / `config.bannedSeedNodes`. The keys are dual-purpose (used both for filter-persisted state and for operator-supplied bans). This release ignores the filter on every node, so at its first start the seed and Bitcoin node bans which the filter persisted with an earlier version still apply for this run. The persisted state is cleared from the options file before the next run. The price relay bans of the filter end during that first start, as they apply at once.

## Static deny-list

The deny-list is release-bundled policy for startup or fallback cases where waiting for a network filter is too late or not reliable. It is loaded by `DenyList` from the classpath resource matching the configured base-currency network, for example `denylist/btc_mainnet.denylist`.

The deny-list currently supports:

* banned offer IDs
* trading node bans
* banned payment accounts, as `PAYMENT_METHOD|getMethod|sha256-v1:<64 hex chars>` entries in the format of the
  network filter. The deny-list rejects an entry with a value in plain text, so that a release carries no account
  data. A hash of a value with few possible inputs, such as a short account number, can still be found by trying
  them; the network filter publishes the same hashes.
* network peer bans
* banned currencies (not in the network filter)
* banned payment methods (not in the network filter)
* banned account witness signer pub keys
* banned mediators and refund agents
* banned seed nodes
* banned price relay nodes
* banned Bitcoin nodes
* banned auto-confirm explorers

The bans of offers, trading nodes and payment accounts apply only if the user has accepted the ban list or has
not decided yet, see [security-advisory-decisions.md](specifications/application/security-advisory-decisions.md). The other bans always
apply.

The deny-list does not hold a required trading version. The resource ships inside the release that
reads it, and the value would only be compared with the version of that same release, so it could
never require an update. A required trading version belongs to a software security advisory, and for older
versions to the signed network filter, as both can be published after a release.

Set `--ignoreDenyList=true` to skip loading the bundled resource. This is intended for development and controlled recovery scenarios.
Set `--denyListResource=<classpath-resource>` only for tests or controlled recovery when a non-network-specific resource must be loaded explicitly.

## Security Advisories

A signer publishes a security advisory with the security advisory window of the desktop application (`Cmd + P` on macOS,
`Ctrl + P` or `Alt + P` on Linux and Windows). Each type of security advisory has its
own list of keys in `SecurityAdvisorySigners`, and one signature of one of them is enough. The rules are in
[security-advisories.md](specifications/application/security-advisories.md); for the signers this means:

* For now, every type of security advisory is signed with one of the PGP keys of the releases. Choose the key in the window, copy
  the command, run it where the private key is, and paste its output into the window. Bisq never needs the private key.
  The command changes with the entries, so complete them first. Use the window of your own
  Bisq application for this, as the signed text contains only a hash of the entries. The command sets the hash and
  the kind of signature which the nodes require, also if the configuration of GnuPG sets others. A `local-user`
  setting in `gpg.conf` still adds the signature of a second key, and the window refuses the output then: run the
  command without that setting.
* Sign with the latest release. A later release can add a schema version of security advisories. Its window creates a security advisory in
  that schema version only if the security advisory needs it, and earlier versions refuse such a security advisory. Before you use its fields,
  require that release for trading and for the DAO with a software security advisory without these fields, signed with a key which
  the earlier versions list as well. Once its user has accepted it, an earlier version does neither, so it is not at
  risk there if it misses a security advisory.
* If the earlier versions need a security advisory of the same type next to one with such a field, for example the software security advisory
  which requires the release, publish it with a release from before the one which adds the field. That release needs its
  own data directory. A node which can read both security advisories follows the one with the later date, so that has to be the one
  with the field, and it has to arrive first:
  1. Complete and sign the security advisory for the earlier versions in the window of the earlier release. Do not publish it yet
     and leave the window open. Closing it or changing something in it, also the type, sets a new date.
  2. Only then open the window of the latest release. Check that it has every entry of the security advisory with the field, as it
     can start with the entries of another security advisory. Then sign and publish it.
  3. Once a second node of the latest release holds that security advisory, wait some minutes and publish the first one. If you
     have to sign the first one again, start again with step 1, as it has a later date then.
  4. Some minutes later, check on a second node of the earlier release that it holds the first one, and open the window
     of the latest release again. If the entry in the new field is missing there, the dates were in the wrong order. Do
     step 2 again.

  Do the same whenever you publish the one for the earlier versions again. Until then, the last one stays in the P2P
  network for its 180 days.
* To add a PGP key for a type, take the fingerprint of the key which signs: the primary key if it is made for
  signing, or else the subkey for signing. The command of the window signs with exactly the listed key. GnuPG refuses
  it for a key which is not made for signing, and Bisq refuses to list such a key, so `SecurityAdvisorySignersTest` fails for
  it. Save the public key as `<last 8 digits of this fingerprint>.asc` in the directory of the type below
  `core/src/main/resources/keys/notices/` (`software`, `trade` or `node`) and add the full fingerprint to the list of
  the type in `SecurityAdvisorySigners`. Update the expected signers in `SecurityAdvisorySignersTest`, which names every key of each
  type. Only PGP keys sign security advisories, and only RSA and Ed25519 keys of version 4, as GnuPG creates them. Use a new key
  for each type, and none of the network filter. The files directly in `core/src/main/resources/keys/` verify the in-app
  update and sign no security advisories.
* On testnet and regtest, also those of the DAO, a node which runs with `--useDevPrivilegeKeys=true` also accepts the
  developer key `5559F1C2EB08B1B9F22CF7A4B682233DAB2E96D7` for every type, and the window chooses it. Anyone can sign
  with it, so mainnet and the DAO beta network, which uses real bitcoin, never accept it. Its secret key has no
  passphrase: keep it out of the GnuPG home with your own keys. Import it into a separate one with
  `export GNUPGHOME=$(mktemp -d)` and `gpg --import core/src/test/resources/notices/developer-secret-key.asc`, and run
  the command of the window in the same shell.
* Publish with a separate data directory (`--appName` or `--userDataDir`) which you do not use for trading. The entry of
  a security advisory in the P2P network carries the public key of the node which published it, and the offers of that node carry
  the same key.
* When you publish, your node removes the older security advisories of the same type which it has published itself and
  which the same key has signed, and the window says for how many it has sent the removal. Only the node which has
  published an entry can remove it, whichever key has signed the security advisory, so always publish with the same
  data directory. An older one stays in the P2P network if another key has signed it, if another signer has published
  the newer one, or if your node had not received the data of the network when you published. The window then lists
  the older security advisories of your node below the current one, and a button removes them. If you always publish
  with the same key and data directory, there is usually nothing left to remove, and the window says so. Your node
  sends a removal once and does not learn whether the other nodes have received it. This button never removes the
  current one, as every node keeps the security advisory which it holds.
* To withdraw the current security advisory, select the key which has signed it and press "Remove this advisory". The
  window then says that the security advisory is yours. Sign the command which it shows and press "Publish removal".
  You do not have to clear the fields: the window publishes a security advisory without entries, which replaces the
  current one on every node. To withdraw the security advisory of another signer, clear the fields and publish.
* A version of Bisq which does not list the key of the current security advisory refuses it and follows the newest one of
  a key which it lists. The window says so if another key has signed one of the listed older security advisories. Remove
  such a security advisory only when no version which needs it is in use.
* To stop trading in an emergency, select "Stop trading on all versions" in a software security advisory. Do not enter a
  version which does not exist: the application would ask its users for an update which they cannot make. When the release
  which solves the problem is available, publish a software security advisory which requires its version for trading and no
  longer contains the stop on all versions. Bisq asks the users about it, and for those who have accepted the stop it goes
  on until they answer or update. Do not set both at the same time: Bisq would tell its users that the update to the
  required version resumes trading, while the stop on all versions goes on. Versions up to 1.10.13 do not know security advisories. They follow only the
  network filter, which can stop trading only with a required version.
* A security advisory replaces the current security advisory of its type entirely. The window starts with the entries of the current
  security advisory and shows what the new one adds and removes. An entry which is left out no longer applies. Publish after
  Bisq has finished its start and has received the data of the network: before that the window starts from the
  security advisory of the last run and asks you to confirm.
* A trade or node security advisory carries the bans added since the ban list of the latest release. Add its entries to the
  deny-list of the next release, and keep them in the security advisory until that release is required for trading.
* A security advisory leaves the P2P network 180 days after it was published. Publish the current entries again before, which
  the window does when nothing is changed. A node keeps a security advisory also after that, but a node which starts later
  does not receive it. Keep a security advisory without entries which has lifted another one published in the same way: a node
  which was offline since keeps the lifted security advisory until it receives the empty one.
* Check the clock of the computer before you publish. Nodes refuse a security advisory whose date is more than 2 hours ahead of
  their clock and do not check it again when that time has come: they accept it at their next start after that. If
  your clock was ahead, your node can publish no security advisory of this type which others accept until that date is at most
  2 hours ahead, as a new security advisory gets a later date than the one which the node holds. Publish again then, with the
  entries which are to apply. If another signer has published meanwhile, your node has not taken that security advisory, and
  the window starts with the entries of your own one: take the entries of the other security advisory from its signer, or from
  a second node which holds it, and enter them. Publish also in that case, as the refused security advisory has the later date
  and replaces the other one at the next start of each node. After publishing, check on a second node that it holds
  the new security advisory.
* Your node sends a security advisory once, to its peers which know security advisories. It refuses to publish while it has no such peer,
  for example while most nodes still run an earlier release. Keep the window open and publish again some minutes
  later, with the same signature. The node looks at its peers at the moment when you publish and does not learn
  whether one of them has received the security advisory, so check on a second node after each publication that it holds the
  new security advisory.
* Every newer software security advisory, also one with the same entries, asks the users again who have rejected a stop without a
  version. The trades which such a stop concerns pause until they answer, unless they have chosen to accept or
  reject security advisories automatically.
* Before a release removes a key from `SecurityAdvisorySigners`, publish every current security advisory which that key has signed again
  with another key of its type. A node of the new release drops a stored security advisory whose signer is no longer listed,
  and would then accept an older security advisory of a remaining signer which is still in the P2P network.

## Startup behavior

Startup policy is split by timing:

* Seed nodes are selected before a live network filter can arrive. `DefaultSeedNodeRepository` applies the static deny-list and configured seed-node bans.
* Bitcoin nodes are selected during wallet setup. `BtcNodesSetupPreferences` applies the static deny-list and configured Bitcoin-node bans.
* Price relay nodes are initialized before live filter updates. `PriceFeedNodeAddressProvider` applies the static deny-list and the persisted price-relay bans, then `NodeBanService` updates the runtime price relay bans when a valid network filter arrives or the user accepts an entry of a node security advisory.
* P2P network peer bans use the `BanFilter` predicate registered by `FilterManager`, which includes static deny-list network-peer bans and active signed-filter network-peer bans.

A ban option on the command line replaces the value of the config file for that run. The node then selects the seed
nodes or Bitcoin nodes of that option without the bans of the file, also without the accepted entries of a node
security advisory, and it applies price relay bans of the command line only until it knows whether there is a network filter.
Accepted price relay entries of a node security advisory apply in that run as well. It does not write the value of the command
line into the file.

When `--ignoreNetworkFilter=true` is set, live network filters are not loaded. Static deny-list bans (including deny-list seed, Bitcoin, and price-relay nodes) remain in effect; use `--ignoreDenyList=true` to skip the static resource instead. The options `bannedSeedNodes` and `bannedBtcNodes` apply as local operator bans if the command line sets them. In the config file they count as bans of the filter: the node uses them at that start and then removes them from the file, except for the accepted entries of a node security advisory. Manual user options such as custom seed nodes or custom Bitcoin nodes are not part of signed-filter state and are not disabled by that flag.

## Payment account filters

Payment account filters use `PaymentAccountFilter` entries in this format:

```text
PAYMENT_METHOD_ID|getMethodName|value
```

Network-published payment account filters should use tagged SHA-256 values:

```text
PAYMENT_METHOD_ID|getMethodName|sha256-v1:<64 hex chars>
```

`PaymentAccountFilterMatcher` hashes runtime account payload values with a domain-separated preimage:

```text
bisq:PaymentAccountFilter:v1
PAYMENT_METHOD_ID
getMethodName
canonicalized value
```

Only the account value is canonicalized by trimming and lowercasing. The payment method id and getter name remain part of the hash domain exactly as supplied. An account whose getter returns an empty value matches no entry.

The filter window stores plaintext preimages only in local `UserPayload` fields so developers can edit filters later. Those preimages are not included in the signed network `Filter`; the network filter receives only hash values. Plaintext filter values remain supported by the matcher only as transitional compatibility for already-published filters.

### Adding a payment account ban to the deny-list

The filter managers keep the plain account data of all bans. The deny-list has only the hashes; plain account data
must not get into the repository, an issue or a pull request. To add a ban:

1. Give the bans with the plain value to `scripts/hash_payment_account_bans` in a checkout of the repository, as
   `PERFECT_MONEY|getAccountNr|12345`, separated by commas or line breaks. The script reads them as the filter
   window does, so the field of the filter window with the plain account data can be copied as it is. A pipe from
   the clipboard leaves no file: `LC_ALL=en_US.UTF-8 pbpaste | scripts/hash_payment_account_bans` on macOS, where
   `pbpaste` takes the encoding from the locale, and `wl-paste | scripts/hash_payment_account_bans` or the same with
   `xclip -selection clipboard -o` on Linux. Or save the bans with a text editor in a file outside of the checkout,
   for example `~/bans.txt`, run `scripts/hash_payment_account_bans < ~/bans.txt` and
   delete the file afterwards. Do not paste the bans into a terminal, not even for a command such as
   `cat > ~/bans.txt`: a terminal cuts a long line without an error. The script refuses a terminal as its input, but
   it cannot see whether its input passed through one before. So it prints how many bans it hashed: check that this
   is the number of bans in your input.
2. Paste the entries, the lines which end with `,\`, below the line `bannedPaymentAccounts=\` in
   `core/src/main/resources/denylist/btc_mainnet.denylist`.

Enter the value as it is in the account of the trader. The payment method is part of the hash, so the same IBAN
needs one entry for `SEPA` and one for `SEPA_INSTANT`. The script refuses an entry which would ban nobody: an
unknown payment method ID or getter, and a value which is a hash already. It also refuses an empty value. As in
the filter window, a comma separates two bans, so a value which contains a comma cannot be banned.

The network filter has its account bans as hashes already, in the format of the deny-list. To take them over, add
them unchanged, one per line ending with `,\`. They do not go through the script, which refuses a hash. The test of
the bundled list refuses an entry with an unknown payment method ID or getter, as it would ban nobody, and the hash
of an empty value.

Take the hashes from the filter which is active in the network. The filter window does not always show all of
them: it shows the filter which its own data directory published last, and while that data directory has plain
account data, the field with the hashed account data shows only the hashes of this plain data. The field has all
hashed bans of the active filter only in the data directory which published it, and only if that data directory
has the plain account data of every ban or of none.

A ban of the deny-list applies from the release which carries it, and only a later release lifts it. Earlier
versions do not read payment account bans from the deny-list, so the network filter has to keep them until these
versions can no longer trade.

## Dispute agent filters

Mediator and refund-agent filters are applied by their dispute-agent services before managers refresh their observable maps. On each refresh, managers rebuild the user's accepted dispute-agent lists from the filtered maps. This keeps offer payload creation and later trade validation from using agents that were removed only by policy and not by P2P storage removal.

A banned agent is also suspended for the open trades which name it, see [suspended-dispute-agents.md](specifications/dispute/suspended-dispute-agents.md). Ban an agent only if it must not be trusted anymore, not if it retires. An agent on the deny-list is suspended from the start of the release on, and its users have no answer which they could withdraw.

Arbitrator filters are legacy. The `Filter.arbitrators` protobuf field is deprecated so old protobuf payloads can still be deserialized, but runtime policy ignores those values and new `Filter` serialization does not emit them.

Bisq v1 offer placement validates dispute-agent availability before funding or publishing the offer:

* the offer's accepted mediator list must include at least one currently allowed mediator;
* the local refund-agent manager must have at least one currently allowed refund agent, because refund agents are selected when the maker answers an offer availability request.

If filters remove all mediators or refund agents after an offer has already been published, the maker answers later availability requests with `NO_MEDIATORS` or `NO_REFUND_AGENTS` instead of selecting a banned agent.

## Adding or changing policy

When adding a policy category, prefer this order:

1. Add an entry to a security advisory if the policy must be updateable over P2P. A new kind of entry needs a new schema version of the security advisory, see rule 10 of [security-advisories.md](specifications/application/security-advisories.md), and it applies only after the user has accepted it. Do not add a filter field: this release ignores the filter, and the released versions which still apply it do not know a new field.
2. Add the deny-list field only if the policy must apply before a security advisory can arrive or must be bundled with a release.
3. Expose the decision through `FilterPolicyService`.
4. Route consumers through `FilterPolicyService`, not directly through `FilterManager`.
5. Add tests for the security advisory behavior, the deny-list behavior, and the merged behavior when both sources exist.
6. If the policy persists filter-derived node state to config, let `NodeBanService` write it, so that the removal of the filter, `--ignoreNetworkFilter=true` and the filter switch of the release remove it. A startup reader cannot see that switch.

Keep deny-list values normalized to the format expected by the consuming component. Node-address lists use `host:port`. Price relay bans use the bare onion service id without protocol, slash, or `.onion`.

# Release checklist

This checklist lists every task that a Bisq 1 release requires. It covers the version number, the
bundled data files, the build, the signatures, the publication and the consensus activation heights.

[release-process.md](release-process.md) describes the manual build and upload work in more detail.
This file is the complete task list and points to the document that explains how to create each file.

Steps 1 to 7 are required for every release. Work through them in order. Step 2 needs a fully synced
mainnet node, so start the sync early.

The section [Consensus and protocol constants](#consensus-and-protocol-constants) at the end lists
values that an ordinary release only checks. If the release plans a consensus or protocol change,
decide those values before anything else, because the activation heights depend on the planned
release date. Some checks in that section also need a synced mainnet node.

---

## Step 1: Update the version number

Eleven values in nine files hold the version. Set `oldVersion` and `newVersion` in
`desktop/package/macosx/replace_version_number.sh` by hand first, then run that script. It updates
most of the other files.

| # | File | Line | Value |
|---|------|------|-------|
| 1 | `common/src/main/java/bisq/common/app/Version.java` | 39 | `VERSION` |
| 2 | `build-logic/packaging/src/main/kotlin/bisq/gradle/packaging/PackagingPlugin.kt` | 23 | `APP_VERSION` |
| 3 | `desktop/package/macosx/Info.plist` | 8 | `CFBundleVersion` |
| 4 | `desktop/package/macosx/Info.plist` | 11 | `CFBundleShortVersionString` |
| 5 | `desktop/package/macosx/finalize.sh` | 6 | `version=` |
| 6 | `desktop/package/macosx/copy_dbs.sh` | 5 | `version=` |
| 7 | `desktop/package/macosx/insert_snapshot_version.sh` | 5 | `version=` |
| 8 | `desktop/package/macosx/replace_version_number.sh` | 5 | `oldVersion=` |
| 9 | `desktop/package/macosx/replace_version_number.sh` | 6 | `newVersion=` |
| 10 | `desktop/src/main/resources/version.txt` | 1 | The version |
| 11 | `reproducible-build/rpm/Dockerfile` | 3 | `ARG TAG_NAME=`, the release tag `v<version>` |

The version must have exactly three parts that are separated by a dot. `Version.getSubVersion`
rejects any other form.

The task `verifyGithubReleaseReadiness` checks only entries 1, 2, 5 and 7. Check the other seven by
hand, for example with `grep -rn "<old version>"`.

The version number on the website is changed in a separate repository, in `_config.yml` of
`bisq-network/bisq-website`.

---

## Step 2: Update the bundled data files

For most of these you need a Bisq desktop client that runs as a DAO full node against a local Bitcoin
Core node, fully synced on mainnet.

### 2.1 Data stores from the peer-to-peer network

Document: [data-stores.md](data-stores.md)

**Set the new version number first.** `copy_dbs.sh` holds the version in its own `version=` variable
(line 5) and uses it to name the two new files. If you run the script while that variable still holds
the previous release version, it writes files with the previous version in the name and overwrites
resource files that were already released. Those files must never change, see the note further below.
So finish step 1, or at least the `copy_dbs.sh` part of it, before you run the script.

1. Start the client and let it sync completely. A restart may be needed more than once, because one
   request returns at most 3000 trade statistic objects.
2. Compare the hashes under `DAO > Network Monitor` and the total number of trade statistics with at
   least one other client that runs as a light node.
3. Check that `version=` in `desktop/package/macosx/copy_dbs.sh` is the new release version.
4. Set `BISQ_DIR` to your Bisq data directory and run
   `desktop/package/macosx/copy_dbs.sh`.

The script writes into `p2p/src/main/resources/`:

| Resource file | Note |
|---------------|------|
| `DaoStateStore_BTC_MAINNET` | Overwritten |
| `BsqBlocks_BTC_MAINNET/` | Directory, new block files are added |
| `SignedWitnessStore_BTC_MAINNET` | Overwritten |
| `BurningManAccountingStore_v3_BTC_MAINNET` | Overwritten |
| `ProposalStore_BTC_MAINNET` | Overwritten |
| `BlindVoteStore_BTC_MAINNET` | Overwritten |
| `TradeStatistics3Store_<version>_BTC_MAINNET` | New file with the release version in the name |
| `AccountAgeWitnessStore_<version>_BTC_MAINNET` | New file with the release version in the name |

**If you commit the two new files that carry the version in the name, you must also add the version
string to `HISTORICAL_RESOURCE_FILE_VERSION_TAGS` in
`common/src/main/java/bisq/common/app/Version.java` (line 46).** The application reads only the
versions listed there. A file that is not listed is ignored, and a listed version without a file is
accepted without an error.

Add the new version to that list only after the seed nodes run the new release. If a user client has
a historical resource file that the seed node does not have, it causes many unnecessary requests.
This is why commit `c2a4c8d2de` removed such files again.

Old files that carry a version in the name must never be renamed or deleted. Older peers still
request them.

After the other resources of this step are refreshed, run the audits of step 2.7.

Create a pull request against the release branch that contains screenshots of the hashes of a full
node and a light node, so that a reviewer can compare them, and the audit summaries of step 2.7.

### 2.2 Burning Man address list

Document: [burning-man-address-list.md](burning-man-address-list.md)

Directory: `p2p/src/main/resources/burningman/`, files `bm-addresses-v0001.json`,
`bm-addresses-v0002.json`, `bm-addresses-v0003.json`.

A new file is required for every release. The value `cappedBurnAmountShare` changes with every block,
so the file changes even when no new address was added.

1. Sync the DAO data on mainnet.
2. Start the client with the program argument `--dumpBurningManData=true`.
3. The file is written into the application data directory, not into the database directory. The
   exporter chooses the next version number automatically, which is the highest bundled version plus
   one.
4. Compare the new file with the previous one. A large change in the set of addresses is a reason to
   review it manually.
5. Copy the file into `p2p/src/main/resources/burningman/`.

There is no constant to change. The service reads the directory and takes the highest version number
it finds. The value `listVersion` inside the file must match the number in the file name. Entry order
is not significant; the loader accepts unsorted entries while still rejecting blank or duplicate
receiver addresses.

Never change a file that was already released.

### 2.3 Bitcoinj checkpoints

Document: [bitcoinj-checkpoint.md](bitcoinj-checkpoint.md)

File: `core/src/main/resources/wallet/checkpoints.txt` (mainnet), and
`core/src/main/resources/wallet/checkpoints.testnet.txt` (testnet).

The tool is in a different repository:

1. Clone `https://github.com/bisq-network/bitcoinj`.
2. Run `cd tools ; ./build-checkpoints --peer=127.0.0.1 --days=10`. A local Bitcoin node must run.
3. Copy the generated `tools/checkpoints.txt` into `core/src/main/resources/wallet`.

These checkpoints let a new user start from a recent block header instead of downloading the whole
chain, so an old file makes the first start much slower.

### 2.4 DAO state hash checkpoints

Document: [specifications/dao/dao-state-checkpoints.md](specifications/dao/dao-state-checkpoints.md)

File: `core/src/main/resources/dao/daoStateHash.checkpoints`

Each line has the form `<blockHeight>,<daoStateHash>`. The hash must be exactly 40 lower case
hexadecimal characters. A wrong entry makes every node delete its local DAO data, so the file is
validated strictly when it is loaded and a wrong entry stops the start.

1. Run a full node with the program argument `--dumpDaoStateHashCheckpoints=true`.
2. It appends a line for every block height that can be divided by 1000 to
   `dao_state_hash_checkpoints.txt` in the application data directory.
3. Copy the new lines into the resource file.

Only hashes that the node calculated itself are compared. A hash that was taken over from a seed node
or from the bundled resources says nothing about the local DAO state. For that reason a checkpoint
above the height of the bundled `DaoStateStore_BTC_MAINNET` cannot be verified by a fresh
installation. Extend the checkpoints after you refresh the DAO state resource, and keep that in mind
when you choose the heights.

### 2.5 Translations

Document: [translation-process.md](translation-process.md)

Run `core/update_translations.sh`. It uses the Transifex command line client and updates all files in
`core/src/main/resources/i18n`. Check the result for obvious problems before you commit it. Only the
English file `displayStrings.properties` is edited directly in the project.

### 2.6 Other bundled lists

Update these only when a change is needed.
The deny list also takes over the bans which the network filter got since the last release. The filter has
its account bans as hashes, which are added unchanged. The filter window does not always show all of them, see
[Adding a payment account ban to the deny-list](filter-and-deny-list.md#adding-a-payment-account-ban-to-the-deny-list).

| File | Content |
|------|---------|
| `core/src/main/resources/denylist/btc_mainnet.denylist` | Bans that apply from the start, and the only bans of currencies and payment methods. Add the entries of the fields `bannedCurrencies` and `bannedPaymentMethods` of the live filter which it misses, and the entries of the current trade and node security advisories. See [filter-and-deny-list.md](filter-and-deny-list.md) and [security-advisories.md](specifications/application/security-advisories.md) |
| `core/src/main/java/bisq/core/securityadvisory/SecurityAdvisorySigners.java` (`getSignersOfRelease`) | The public keys which can sign each type of security advisory, with the PGP keys in `core/src/main/resources/keys/notices/<type>/`. Before a key is removed, the security advisories which it signed are published again with another key of their type, see [filter-and-deny-list.md](filter-and-deny-list.md#security-advisories) |
| `core/src/main/resources/btcfeereceivers/btc_mainnet.btcfeereceivers` | Who receives trade fees in BTC besides the Burning Men, and with which share. See [btc-fee-receiver-routing.md](burningman/btc-fee-receiver-routing.md) |
| `core/src/main/resources/btc_mainnet.trusted_bsq_block_providers` | Trusted BSQ block providers with their public keys |
| `core/src/main/resources/btc_mainnet.seednodes` | Seed nodes |
| `p2p/src/main/resources/bitcoin_core_nodes_main.txt` | Bitcoin Core nodes used for peer discovery |

Before the first release which ignores the filter field `btcFeeReceiverAddresses`, compare the addresses
of `receivers` with that field of the live filter. For a later release, compare them with the previous
release. A change of the shares alone needs no further step.

- Removed address: move it to `formerReceivers`, without the fraction. The fee transaction of an open
  offer may have paid it, and the offer stays open after the update.
- Added address: earlier versions do not know it and refuse the offers which paid it, until the update is
  enforced for trading with the filter field `disableTradeBelowVersion`.

Versions up to v1.10.13 know only the addresses of the filter. A filter published from the new release
carries `receivers`, but not `formerReceivers`. If an address was removed, the first such filter has to
enforce the update for trading as well.

Before the first release which ignores the filter fields `bannedAutoConfExplorers`, `addedSeedNodes`,
`addedBtcNodes` and `delayedPayoutPaymentAccounts`, read them in the live filter:

- Banned explorers: add them to `bannedAutoConfExplorers` of the deny list. The release takes these bans
  from the deny list only.
- Added seed and Bitcoin nodes: the release connects only to its own nodes and to the ones the user
  configured. Add a node which is still needed to the nodes of the release.
- Accounts with a delayed payout: the release does not delay the payout for them. Decide for each one
  whether it becomes a ban of the deny list.

Before the first release which creates the proof of work of BSQ swap offers without difficulty, read
`powDifficulty` and `enabledPowVersions` in the live filter. Versions up to v1.10.13 check that proof against
the filter. While the filter has a difficulty, or a list of versions without version 0, they do not show the
BSQ swap offers of the new release. The filter of step 7, item 3, ends this, so publish it together with the
release.

The release also has no options `--filterProvidedSeedNodes` and `--filterProvidedBtcNodes` any more. A start
with one of them on the command line ends with an error, so the release notes name their removal.

The daemon requires `--onNotice` (`pause`, `accept`, or `reject`) and refuses to start without it, so the
release notes announce this option for daemon operators.

`core/src/main/java/bisq/core/dao/node/full/RpcService.java` holds
`SUPPORTED_NODE_VERSION_RANGE`. Change it if a newer Bitcoin Core version should be supported.

Before the first security advisory is published, the seed nodes must run a release with security advisories. A node which starts
gets the stored security advisories from the seed nodes, and a seed node of an earlier version has none.

The release turns off the network filter, so it needs at least one key for each type of security advisory. Without a key
for trade security advisories, a trader can be banned only with the next release. The steps before the first such release
are in [filter-and-deny-list.md](filter-and-deny-list.md#signed-network-filter).

The fields `disableTradeBelowVersion` and `disableDaoBelowVersion` of the filter require an update only from
versions which apply the filter. Where a step of this checklist requires a later release with one of them,
publish also a software security advisory with the same version. It applies for the users who accept it.

### 2.7 Audit the bundled resources

Documents:
[specifications/dao/vote-result-validation.md](specifications/dao/vote-result-validation.md#historical-compatibility-audit)
and [specifications/dao/merit.md](specifications/dao/merit.md), section 7.1

Run this in every release, after steps 2.1 to 2.4. Two tests read the bundled mainnet resources
directly:

- `core/src/test/java/bisq/core/dao/BundledDaoStateAuditTest.java` checks that the separate BSQ block
  resources are contiguous through the DAO-state height, that their embedded transaction and output
  coordinates are internally consistent, that every DAO state hash checkpoint matches the bundled hash
  chain, that no historical lockup was spent by anything other than an unlock transaction which is
  valid by the rules of its block height and whose first input spends the lockup output which it
  unlocks, and that evaluated role terms still match their role types. It also
  validates proposal common fields and transaction-ID uniqueness, resolves every stored vote reveal
  against the bundled block history, decrypts the vote and merit ciphertexts of the audited entries,
  checks decrypted proposal-ID uniqueness, and checks that the refreshed P2P stores and versioned Burning Man address
  lists are readable and internally consistent. It is kept out of the regular unit-test suite because
  it scans the full bundled history, so it runs only with `-PrunResourceAudits=true`.
- `core/src/test/java/bisq/core/dao/governance/merit/BundledMeritDuplicationAuditTest.java` checks
  that no issuance backs the merit of more than one blind vote in the same cycle. It also runs in the
  regular unit-test suite.

Run both:

```bash
./gradlew :core:test --rerun -PrunResourceAudits=true \
  --tests bisq.core.dao.BundledDaoStateAuditTest \
  --tests bisq.core.dao.governance.merit.BundledMeritDuplicationAuditTest
```

`--rerun` is required. Without it, Gradle reports the test task as up to date, or restores it from
the build cache, when its inputs did not change, and the audits do not run. Gradle does not print the
audit summaries. Read them in the tab "Standard output" of
`core/build/reports/tests/test/classes/bisq.core.dao.BundledDaoStateAuditTest.html` and
`core/build/reports/tests/test/classes/bisq.core.dao.governance.merit.BundledMeritDuplicationAuditTest.html`.

`BundledDaoStateAuditTest` pins five values, so that a changed resource fails the audit until a
person has reviewed the change:

| Constant | Meaning |
|----------|---------|
| `EXPECTED_BLIND_VOTE_COUNT` | Number of payloads in `BlindVoteStore_BTC_MAINNET` |
| `EXPECTED_BLIND_VOTE_ENTRIES` | Number of distinct audited entries. From payload commitment activation, equivalent representations of an eligible transaction count once |
| `EXPECTED_REVEALED_BLIND_VOTE_COUNT` | Number of entries decrypted with an audited reveal. From activation, unlock-only reveals require no payload |
| `PREVIOUS_BOND_AUDIT_HEIGHT` | DAO-state height of the previous audit. The last line of the summary reports the lockups, unlock spends and evaluated role proposals after this height |
| `EXPECTED_UNLOCKS_WITH_BURNT_INPUTS` | Number of unlock transactions which burnt BSQ of other inputs or further lockup outputs. The unlock input rule permits them from its activation height on. When the count changes, follow step 6 of [Activation with the seed nodes first](#activation-with-the-seed-nodes-first) |

#### Refresh the audit when the resources changed

After new votes, the audit fails with "bundled blind-vote count changed; refresh the compatibility
audit", or gives the corresponding message for the entry or revealed count. Review each change
before updating its pinned value.

1. Set `PREVIOUS_BOND_AUDIT_HEIGHT` to the height of the previous audit. The DAO specifications name
   it as the height of their audited DAO state, for example
   [specifications/dao/bond-lockup-spend.md](specifications/dao/bond-lockup-spend.md).
2. Run the audit. When a count check fails, its message shows the new value (`but was: <n>`). Review
   the change as described in the next items, set the constant to the reviewed value and run the audit
   again. Repeat until the audit passes.
3. Review the blind votes. Compare the summary line
   beginning with `blind-vote payloads=` with the values in
   [specifications/dao/vote-result-validation.md](specifications/dao/vote-result-validation.md#historical-compatibility-audit).
   - New payloads normally belong to the most recent voting cycle. From activation, review equivalent
     payloads, ignored payloads and unlock-only reveals separately. A counted reveal must have an entry
     matching the on-chain commitment. An equivalent payload increases only the raw payload count.
   - An entry can lack an audited reveal while the vote-reveal phase is still open, or if the voter
     missed that phase. After that phase, identify each such entry in the pull request.
   - If an audited reveal has no matching bundled payload, obtain a store containing the committed
     data from a synchronized node, run `copy_dbs.sh` again and repeat the audit.
4. Review the line `since height ...: lockups=..., unlock spends=..., evaluated role proposals=...`
   and the lockup totals per reason. A new `BONDED_ROLE` lockup or a new evaluated role proposal
   changes the bonded-role evidence and needs a closer review.
5. Every other check must pass without changing it. A checkpoint that does not match, a gap in the
   block history, a non-canonical lockup spend, a decryption failure, a duplicate storage key,
   a duplicate historical blind-vote transaction ID, a mismatched payload commitment or a
   role-term mismatch stops the release until the cause is understood.
6. Check that the `BundledMeritDuplicationAuditTest` summary reports 0 issuances claimed by several
   blind votes of one cycle. From the blind-vote payload commitment activation, it also reports the
   blind votes whose first input spends no BSQ output. The wallet does not create them, and the audit
   compares their claims only without validation, so look at each one it names.
7. Update the audit evidence in the DAO specifications to the new DAO-state height:

   | Specification | Values to update |
   |---------------|------------------|
   | [vote-result-validation.md](specifications/dao/vote-result-validation.md#historical-compatibility-audit) | Payloads, reveals and payloads without a reveal |
   | [merit.md](specifications/dao/merit.md), section 7.1 | The table, from the `BundledMeritDuplicationAuditTest` summary |
   | [proposal-validation.md](specifications/dao/proposal-validation.md) | Number of append-only proposal payloads |
   | [bonded-roles.md](specifications/dao/bonded-roles.md), section 1.2 | Evaluated role proposals |
   | [bond-lockup-spend.md](specifications/dao/bond-lockup-spend.md), [bonds.md](specifications/dao/bonds.md), [bonded-reputation.md](specifications/dao/bonded-reputation.md) | Lockups, unlock transactions and the audited height |

   If the new height passes an activation height of the section
   [Consensus and protocol constants](#consensus-and-protocol-constants), also update the audit
   obligations that the specifications list for that activation.
8. Commit the changed constants and the specification updates together, and add both audit summaries
   to the pull request of step 2.1.

---

## Step 3: Release notes

Create the directory `release-notes/<version>/` with three files, as in the earlier releases:

- `full-release-notes.md`
- `notable-changes.md`
- `release-highlights.md`

Also write a short version of the notes. It is used in the update message that is shown inside the
application.

Helpful commands, described in [release-process.md](release-process.md):

```
git shortlog --no-merges v<previous version>..v<new version>
git log --format='- %aN' v<previous version>..v<new version> | sort -fiu
```

You can create a local tag to write the notes before the final tag exists, and delete it again
afterwards.

---

## Step 4: Build

Document: [reproducible-builds/](reproducible-builds/) and
[reproducible-builds/usage.md](reproducible-builds/usage.md)

The build environment is pinned in `gradle.properties`:

```
releaseBuild.javaVersion=21.0.13.1
releaseBuild.javaVendor=Amazon.com Inc.
releaseBuild.gradleVersion=9.0.0
```

`verifyReleaseEnvironment` compares these values with the Java virtual machine that runs Gradle, not
with the Java toolchain. The vendor and the Gradle version must match exactly. `releaseBuild.javaVersion`
is the minimum: every Corretto build of Java 21 at or above it passes, so `21.0.13.1+2` and `21.0.14+7`
pass, and `21.0.13+9` fails.

Build the installers with the newest Amazon Corretto 21 build that is available for each OS. The installers
bundle it as their runtime. The build info records the exact runtime and Corretto build. Raise
`releaseBuild.javaVersion` before the build when the release must not ship without a fix of a newer
Java build, for example a security fix.

The project does not enable the Gradle build cache. If you enabled it in `~/.gradle/gradle.properties`,
pass `--no-build-cache` for release and evidence builds. Restored task outputs are not covered by
dependency verification and would hide non-determinism in a two-build comparison.

1. Verify the build and produce the evidence files:

   ```
   ./gradlew verifyReleaseBuild
   ```

   This also runs `verifyGradleWrapperSecurity`, `verifyReleaseBuilderImage`,
   `verifyGithubActionsSecurity`, `verifyDependencySignaturePolicy` and
   `verifyReproducibleArchives`.

2. Produce the installers and their evidence files:

   ```
   ./gradlew verifyInstallerEvidenceBundle
   ```

   The installer tasks are `:desktop:generateInstallers` (disk image on macOS, executable installer
   on Windows, DEB and RPM on Linux), `:desktop:deb` and `:desktop:rpm`.
   On Windows the WiX toolset must be installed and must be on the search path.

3. Optional, for a second independent build in a container:

   ```
   docker build --pull=false -t bisq-release-builder-linux:java-21 docker/release-builder/linux
   docker run --rm --platform linux/amd64 --user "$(id -u):$(id -g)" \
     -v "$PWD:/workspace" -w /workspace \
     bisq-release-builder-linux:java-21 \
     ./gradlew clean verifyReleaseBuild verifyInstallerEvidenceBundle
   ```

   The GitHub workflow `release-builder.yml` builds the same commit twice and compares the two
   results with `compareReleaseEvidenceBundles` and `compareInstallerEvidenceBundles`.

The results are written to `build/reports/release/`, among them `SHA256SUMS`, `release-manifest.tsv`,
`build-info.json`, `release-evidence.zip`, `INSTALLER-SHA256SUMS`, `installer-manifest.tsv` and
`installer-evidence.zip`.

Install the produced application on macOS and check that it works before you build the other
platforms. Install and start the package on Linux and on Windows as well. Run a virus scan on the
Windows machine.

If dependencies were added, changed or removed, or if the Gradle version changed, update the
dependency verification data. The commands are documented in
[../gradle/README.md](../gradle/README.md):

In `gradle/verification-metadata.xml`, change `<key-servers enabled="false"/>` to
`<key-servers enabled="true"/>` before refreshing. If configuration fails for a missing
metadata entry, follow the bootstrap procedure in
[gradle/README.md](../gradle/README.md#verifying-and-refreshing-build-dependencies).

```
./gradlew refreshDependencyVerificationKeyring
./gradlew resolveAndVerifyDependencies --write-verification-metadata pgp,sha256 --export-keys
```

Restore `<key-servers enabled="false"/>` after `<keyring-format>` (metadata writing
removes the setting). Review the metadata and `gradle/verification-keyring.keys` changes,
then verify with key servers disabled and regenerate the report:

```bash
./gradlew resolveAndVerifyDependencies
./gradlew verifyDependencySignaturePolicy
./gradlew dependencySignatureReport
```

An artifact that has no signature must be listed in
`gradle/dependency-checksum-fallback-allowlist.tsv`. The list must be exact: an entry that is no
longer needed also makes the build fail.

---

## Step 5: Sign

Set `BISQ_GPG_USER` and `BISQ_SHARED_FOLDER` in your environment.

Run `desktop/package/macosx/finalize.sh`. Run it for every platform, even though it is stored in the
macOS directory, and change into `desktop/package/macosx` before you start it.

It collects the installers, renames them to the public names, creates `Bisq-<version>.jar.txt` from
the four SHA-256 files of the platform jar files, and creates a detached signature for every file.

You can do the same with Gradle tasks:

```
./gradlew createReleaseJarTxt \
  -PreleaseVersion=${NEW_VERSION} \
  -PreleaseDir=/path/to/final-release-dir \
  -PmacosX86_64JarSha256=/path/to/desktop-${NEW_VERSION}-all-mac-x86_64.jar.SHA-256 \
  -PmacosAarch64JarSha256=/path/to/desktop-${NEW_VERSION}-all-mac-aarch64.jar.SHA-256 \
  -PlinuxJarSha256=/path/to/desktop-${NEW_VERSION}-all-linux.jar.SHA-256 \
  -PwindowsJarSha256=/path/to/desktop-${NEW_VERSION}-all-win.jar.SHA-256

./gradlew signReleaseArtifacts \
  -PreleaseVersion=${NEW_VERSION} \
  -PreleaseDir=/path/to/final-release-dir \
  -PgpgUser=${BISQ_GPG_USER}
```

Sign the evidence files as well, as described in
[reproducible-builds/usage.md](reproducible-builds/usage.md):

```
gpg --digest-algo SHA256 --armor --detach-sign build/reports/release/release-evidence.zip
gpg --digest-algo SHA256 --armor --detach-sign build/reports/release/release-manifest.tsv
gpg --digest-algo SHA256 --armor --detach-sign build/reports/release/SHA256SUMS
gpg --digest-algo SHA256 --armor --detach-sign build/reports/release/installer-evidence.zip
gpg --digest-algo SHA256 --armor --detach-sign build/reports/release/installer-manifest.tsv
gpg --digest-algo SHA256 --armor --detach-sign build/reports/release/INSTALLER-SHA256SUMS
```

Signing the application for macOS and for Windows is not part of the build. There is no script and no
workflow for it in this repository.

`desktop/package/signingkey.asc` holds the identifier of the key that was used. The public keys are
stored twice and must be identical in both places: `desktop/package/<id>.asc` and
`core/src/main/resources/keys/<id>.asc`.

---

## Step 6: Publish

1. Make at least one real trade on mainnet with a currency that is rarely used, so that no other
   trader is disturbed.

2. Commit the version change and create a signed tag:

   ```
   git tag -s v<new version> -m"Release v<new version>"
   git push --tags origin master
   ```

3. Upload all files to the GitHub release page, including `signingkey.asc` and the public keys.

4. Run the readiness check. Set `GITHUB_TOKEN` in the environment if the release is not public yet:

   ```
   ./gradlew verifyGithubReleaseReadiness -PreleaseVersion=${NEW_VERSION}
   ```

   It writes `build/reports/release/github-release-readiness.md` and stops on any failure. It checks
   the version in three files, the release tag, all 21 expected files on the GitHub release page,
   the download addresses on `bisq.network`, the public keys in all four places, the expiry date of
   the keys and their presence on the common key servers.

5. Check the uploaded files with `virustotal.com`.

6. Publish the release on GitHub and merge the pull request for the website.

The application searches for an update at the address
`https://bisq.network/downloads/v<version>/`. These files must exist there:

| Platform | File |
|----------|------|
| macOS Intel | `Bisq-x86_64-<version>.dmg` and `.asc` |
| macOS Apple Silicon | `Bisq-aarch64-<version>.dmg` and `.asc` |
| Windows | `Bisq-64bit-<version>.exe` and `.asc` |
| Debian | `Bisq-64bit-<version>.deb` and `.asc` |
| Red Hat | `Bisq-64bit-<version>.rpm` and `.asc` |
| all | `signingkey.asc` |

Document: [in-app-update-download.md](in-app-update-download.md)

---

## Step 7: After the release

1. Add the note "A newer version is already available! Please don't use this version anymore." to the
   older GitHub releases.

2. Send the update message. The application does not poll for a new version. It receives a signed
   alert over the peer-to-peer network. Start the alert sender application (`Cmd + M`), remove the
   old version, select the update option, enter the version number and add the short release notes.
   Send it from the new release: nodes ignore an alert without the alert signature, which earlier
   versions do not add (see `docs/specifications/application/alert-admission.md`). Leave the
   application running for about one minute so that the message spreads well, then make a
   backup of its data directory.

3. Once, after the first release which takes the trade fees from the DAO alone: publish the filter again from
   the new release with the filter window (`Cmd + F`). Use the data directory which published the active
   filter, or a backup made after that: the window starts with the filter saved there, not with the active one.
   Do not copy the active filter into another data directory. It has only the hashes of the banned payment
   accounts, and the window needs the original account data: it hashes a hash again, and the result bans
   nobody. Before sending, compare all values in the window with the active filter. Otherwise the new filter
   drops or reverts its bans and the versions which it requires. The new filter sets no trade fees, so that
   earlier versions use the trade fees of the DAO as the new release does. It also sets no proof of work, so
   that earlier versions show the BSQ swap offers of the new release (see section 2.6). The new release
   refuses an open offer whose maker fee was half or less of the fee which it expects (see
   `docs/specifications/trade/trade-fee-rate.md`).

4. Sign the source code archive for Arch Linux. GitHub creates the archive, so this is only possible
   after the tag exists:

   ```
   gpg --digest-algo SHA256 --local-user $BISQ_GPG_USER --output bisq-${NEW_VERSION}.tar.gz.asc \
     --detach-sig --armor bisq-${NEW_VERSION}.tar.gz
   ```

5. Set the version back to a snapshot version. Set the version in
   `desktop/package/macosx/insert_snapshot_version.sh`, run it and commit the result.

6. Announce the release in the forum, in the Matrix space (General room), on Twitter and optionally
   on Reddit.

---

## Reference: files that a release can change

| File or directory | Required every release | How it is created |
|-------------------|------------------------|-------------------|
| `common/src/main/java/bisq/common/app/Version.java` | Yes | `replace_version_number.sh` |
| `build-logic/packaging/.../PackagingPlugin.kt` | Yes | `replace_version_number.sh` |
| `desktop/package/macosx/Info.plist` | Yes | `replace_version_number.sh` |
| `desktop/package/macosx/{finalize,copy_dbs,insert_snapshot_version}.sh` | Yes | `replace_version_number.sh` |
| `desktop/package/macosx/replace_version_number.sh` | Yes | By hand, before running it |
| `desktop/src/main/resources/version.txt` | Yes | `replace_version_number.sh` |
| `reproducible-build/rpm/Dockerfile` (`TAG_NAME` default) | Yes | `replace_version_number.sh` |
| `p2p/src/main/resources/DaoStateStore_BTC_MAINNET` | Yes | `copy_dbs.sh` |
| `p2p/src/main/resources/BsqBlocks_BTC_MAINNET/` | Yes | `copy_dbs.sh` |
| `p2p/src/main/resources/SignedWitnessStore_BTC_MAINNET` | Yes | `copy_dbs.sh` |
| `p2p/src/main/resources/BurningManAccountingStore_v3_BTC_MAINNET` | Yes | `copy_dbs.sh` |
| `p2p/src/main/resources/{Proposal,BlindVote}Store_BTC_MAINNET` | Yes | `copy_dbs.sh` |
| `p2p/src/main/resources/TradeStatistics3Store_<version>_BTC_MAINNET` | When a new snapshot is added | `copy_dbs.sh`, plus the entry in `HISTORICAL_RESOURCE_FILE_VERSION_TAGS` |
| `p2p/src/main/resources/AccountAgeWitnessStore_<version>_BTC_MAINNET` | When a new snapshot is added | Same as above |
| `p2p/src/main/resources/burningman/bm-addresses-vNNNN.json` | Yes | `--dumpBurningManData=true` |
| `core/src/main/resources/wallet/checkpoints.txt` | Yes | `build-checkpoints` in the bitcoinj repository |
| `core/src/main/resources/dao/daoStateHash.checkpoints` | Recommended | `--dumpDaoStateHashCheckpoints=true` |
| `core/src/test/java/bisq/core/dao/BundledDaoStateAuditTest.java` | When the bundled DAO state changes | Step 2.7, after review |
| `docs/specifications/dao/*.md`, audit evidence | When the bundled DAO state changes | Step 2.7, from the audit summaries |
| `core/src/main/resources/i18n/` | Yes | `core/update_translations.sh` |
| `core/src/main/resources/denylist/btc_mainnet.denylist` | Only when needed | By hand |
| `core/src/main/resources/btcfeereceivers/btc_mainnet.btcfeereceivers` | When the receivers or their shares change | By hand |
| `core/src/main/java/bisq/core/securityadvisory/SecurityAdvisorySigners.java` | When a signer of security advisories changes | By hand |
| `core/src/main/resources/btc_mainnet.trusted_bsq_block_providers` | Only when needed | By hand |
| `core/src/main/resources/btc_mainnet.seednodes` | Only when needed | By hand |
| `p2p/src/main/resources/bitcoin_core_nodes_main.txt` | Only when needed | By hand |
| `core/src/main/java/bisq/core/dao/DaoHardFork.java` | Only for a hard fork | Decision by the developers |
| `release-notes/<version>/` | Yes | By hand |
| `gradle/verification-metadata.xml`, `gradle/verification-keyring.keys`, `docs/dependency-signature-report.md` | Only when dependencies change | Gradle tasks, see `gradle/README.md` |

---

## Known differences between the documentation and the code

These points are wrong or missing in the current documentation and tooling. Check them before you
rely on a step.

1. [release-process.md](release-process.md) tells you to run `./gradlew packageInstallers` in four
   places. That task does not exist in this repository. The tasks are `:desktop:generateInstallers`,
   `:desktop:deb` and `:desktop:rpm`, or `verifyInstallerEvidenceBundle`, which starts them.

2. No Gradle task creates the four files `desktop-<version>-all-mac-x86_64.jar.SHA-256`,
   `desktop-<version>-all-mac-aarch64.jar.SHA-256`, `desktop-<version>-all-linux.jar.SHA-256` and
   `desktop-<version>-all-win.jar.SHA-256`, but `finalize.sh` and `createReleaseJarTxt` both need
   them. Create them by hand from the platform jar files.

3. Set `oldVersion` and `newVersion` in `replace_version_number.sh` by hand before running it.
   The script updates `insert_snapshot_version.sh` as well as the release version files.

4. [verify-download-files.md](verify-download-files.md) names `E222AA02` as the signing key, while
   `desktop/package/signingkey.asc` currently holds `387C8307`.

5. `updater/` contains an installer for a Windows `.msi` file, but the build produces an `.exe`
   file.

6. `verifyGithubActionsSecurity` compares fixed text from `release-builder.yml`. If you change that
   workflow or the Java feature version of `releaseBuild.javaVersion`, you must change the workflow,
   the file `docker/release-builder/linux/Dockerfile` and the expected text in that task together.

---

## Consensus and protocol constants

These items change how nodes calculate the DAO state or how they validate trade messages. A node that
runs an older release will calculate a different result. An ordinary release does not change them;
check them before the build. If the release plans such a change, decide it before anything else,
because the activation heights depend on the planned release date.

### Hard fork activation heights

File: `core/src/main/java/bisq/core/dao/DaoHardFork.java`

| Scheduled rule | Constant prefix | Mainnet | Bitcoin testnet | Regtest and DAO test networks | Rule-selection height |
|----------------|-----------------|--------:|----------------:|------------------------------:|-----------------------|
| Hard fork 3 | `ACTIVATE_HARD_FORK_3_HEIGHT_` | `963_350` | `3_000_000` | `1` | Height consumed by each hard-fork-3 rule |
| Duplicate vote proposal-ID validation | `DUPLICATE_VOTE_PROPOSAL_TX_ID_ACTIVATION_HEIGHT_` | `963_350` | `3_000_000` | `1` | Cycle's RESULT block |
| Blind-vote merit fallback and equal-ID ordering | `BLIND_VOTE_MERIT_DECRYPTABILITY_ACTIVATION_HEIGHT_` | `963_350` | `3_000_000` | `1` | Cycle's RESULT block |
| Proposal data-field validation | `PROPOSAL_DATA_FIELD_VALIDATION_ACTIVATION_HEIGHT_` | `963_350` | `3_000_000` | `1` | First RESULT block of the proposal's cycle |
| Unlock input rule | `UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_` | `980_500` | `3_000_000` | `1` | Block of the transaction which spends the lockup output |
| Blind-vote payload commitment | `BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_` | `980_500` | `3_000_000` | `1` | RESULT block of the blind vote's cycle |

The rows at `963_350` are finalized consensus constants for the coordinated rollout. Verify every row
during release preparation, but do not change one as part of an ordinary release. The mainnet
heights of the last two rows are set for the release `1.10.13` to `980_500`, expected about
2026-12-17. They hold only if the release ships in time; check each again before publication and
move it otherwise. For the unlock input rule, see
[Activation with the seed nodes first](#activation-with-the-seed-nodes-first).

Three consensus rules activate together with hard fork 3:

- `core/src/main/java/bisq/core/dao/node/parser/TxParser.java` — spending a lockup output outside an
  unlock transaction becomes invalid.
- `core/src/main/java/bisq/core/dao/governance/merit/MeritConsensus.java` — an issuance may back merit
  at most once per cycle.
- `core/src/main/java/bisq/core/dao/governance/proposal/role/RoleValidator.java` — the required bond
  unit and the unlock time in a role proposal must match the bonded role type.

Three additional rules currently use the same network heights but retain independent constants:

- `VoteResultService` rejects a decrypted vote containing a duplicate proposal transaction ID and
  isolates that malformed voter.
- `BlindVoteConsensus`, `VoteRevealService`, and `VoteResultService` preserve the complete
  majority-committed blind-vote list, order equal transaction IDs by full canonical payload bytes,
  and treat an undecryptable merit list as empty. Vote reveal must select this rule with the current
  cycle's future RESULT height so reveal and result cannot disagree.
- Proposal validators apply full proposal data-field validation at consensus consumers, including
  startup replay and persisted ballots. `ProposalService` applies common admission checks and a full
  post-parse recheck. Both select the rule for an entire cycle by its first RESULT block.

The blind-vote payload commitment is not finalized. From its activation a merit claim signs the
outpoint of the first input of the blind vote transaction, the blind-vote OP_RETURN (version `0x02`)
commits to the encrypted votes and the encrypted merit list, and the vote reveal commits to the
blind-vote transaction IDs and the hashes of their ciphertexts instead of the payload bytes.
The mainnet height is `980_500`. Before the release:

- Check the mainnet height. It must lie after the RESULT block of every cycle evaluated before the
  release. With the current phase durations, any height from `978_898` to `983_577` makes the cycle
  starting at `978_907` the first one with the rule; its blind-vote phase starts at `982_657`,
  expected about 2026-12-31. Voters need time to update before that block. If the release is not
  out by about 2026-12-23, move the height to the next cycle before publication, to a height from
  `983_578` to `988_257`. After publication a move needs another release which every node installs.
- Ship the release before the blind-vote phase of the first cycle with the rule, and ask voters in
  the release notes to update before it. In that cycle neither the votes of older clients nor their
  reveals count, so they cannot fail the 80 % majority; their reveals still unlock the stake.
- The rule does not need the filter field `disableDaoBelowVersion`. If the filter is set for the
  release, for example so that older clients do not create blind votes which do not count, it also
  blocks their vote reveals, so it must not take effect between the start of a blind-vote phase and
  the end of the vote-reveal phase of the same cycle. With the current phase durations, set it
  between `978_888` and `982_656`. One filter change in this window also serves every other item of
  the release which does not require the filter earlier. The unlock input rule requires it with the
  release, see step 4 of
  [Activation with the seed nodes first](#activation-with-the-seed-nodes-first). If both rules ship
  in one release, that earlier change serves the payload commitment as well.
- Update all seed nodes before the vote-reveal phase of the first cycle with the rule, block
  `983_117` with the current phase durations. The filter does not stop a seed node of an earlier
  release. From that block the blind-vote state monitor of every node of the release which receives
  its hashes shows a conflict with it. If the nodes of the release apply a vote result for that
  cycle, its other DAO state hash from the RESULT block `983_577` blocks the trades of those which
  compare hashes with it, and a DAO resync does not help while they do. A node without the full mode
  DAO monitor can store its hashes in the DAO state snapshot and then stays in conflict with the
  updated seed nodes until a DAO resync.
- Tell users in the release notes who start the release only after the RESULT block of the first
  cycle with the rule, `983_577` with the current phase durations, to resync from resources when
  the warning that the DAO state needs a resync appears. An earlier release which ran past that
  block may have persisted the result of the earlier rules in its DAO state snapshot.

The independent constants are intentional: each rule can be rescheduled without silently changing
another consensus rule. Before publication, obtain and record explicit developer approval for every
row, including the future-RESULT selection used by blind-vote ordering and the whole-cycle selection
used by proposal validation. Equal numeric values do not substitute for that approval and are not a
reason to fold the constants together.

The release must ship far enough before the activation height that users have time to upgrade. If the
schedule no longer permits that, stop and obtain an explicit new consensus decision rather than
silently moving the height. The rule is described in
[specifications/dao/bond-lockup-spend.md](specifications/dao/bond-lockup-spend.md) and in
[specifications/dao/merit.md](specifications/dao/merit.md), section 7. The additional voting and
proposal rules are specified in
[specifications/dao/vote-result-validation.md](specifications/dao/vote-result-validation.md) and
[specifications/dao/proposal-validation.md](specifications/dao/proposal-validation.md).

Before the release:

1. Step 2.7 runs the bundled DAO resource audits. They reproduce the stored proposal checks and the
   blind-vote decryption audit through the height of the bundled DAO state.
2. While an activation height in the table above lies above the bundled DAO-state height:
   - Repeat the duplicate merit audit described in
     [specifications/dao/merit.md](specifications/dao/merit.md), section 7.2, against a node synced
     past the last completed voting cycle.
   - From a synced mainnet node, audit proposal, blind-vote, and completed RESULT data after the
     bundled height for invalid proposal fields, duplicate proposal transaction IDs, blind-vote
     entries under the rule of each cycle, and vote or merit decryption failures.
   - Repeat the synced-node audits after every proposal or RESULT phase between release and
     activation. Preserve the command and output used for release review.
3. On mainnet, the `963_350` heights of the table lie below the bundled DAO-state height, and the DAO
   specifications record the audit through that height. The unlock input rule lies above it. It
   changes no transaction below its height, so the steps of
   [Activation with the seed nodes first](#activation-with-the-seed-nodes-first) apply to it
   instead. The blind-vote payload commitment lies above it as well and changes no cycle whose
   RESULT block lies below its height. The remaining mainnet obligation is the
   proposal-type-specific validation named in
   [specifications/dao/proposal-validation.md](specifications/dao/proposal-validation.md).

Historical hard fork heights must not be changed. Only check that they are unchanged:

| File | Constant | Value |
|------|----------|-------|
| `core/src/main/java/bisq/core/dao/node/parser/TxOutputParser.java` | `ACTIVATE_HARD_FORK_1_HEIGHT_MAINNET` | `605000` |
| `core/src/main/java/bisq/core/dao/node/full/RpcService.java` | `ACTIVATE_HARD_FORK_2_HEIGHT_MAINNET` | `680300` |
| `core/src/main/java/bisq/core/dao/state/model/governance/DaoArithmetics.java` | `DAO_CONSENSUS_V2_ACTIVATION_HEIGHT` | `954_200` |
| `core/src/main/java/bisq/core/dao/governance/merit/MeritConsensus.java` | `MERIT_CONSENSUS_V2_ACTIVATION_HEIGHT` | `954_200` |
| `core/src/main/java/bisq/core/dao/governance/bond/role/BondedRolesRepository.java` | `LEGACY_REGISTRATION_CUTOFF_HEIGHT_MAINNET` | `963_350` |

### Activation with the seed nodes first

The unlock input rule (`UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_`,
[specifications/dao/bond-lockup-spend.md](specifications/dao/bond-lockup-spend.md)) changes the DAO
state only for the transactions which its specification names under "Activation and Compatibility".
All of them spend a lockup output. A node without the rule keeps a consistent DAO state and differs
from the updated nodes only after such a transaction occurred at or above the activation height. For
this rule the seed nodes are therefore updated before the release, which deviates from the order
above, and one release is enough.

Such a transaction can occur in any block from the activation height on. From that block on, the DAO
state of a node without the rule conflicts with the seed nodes. Such a node starts no trade, BTC
trades included, until it is updated and its DAO state is resynced.

1. Set the mainnet height
   - above the height at which the last seed node will run the rule. A node does not parse the
     blocks below its last DAO state snapshot again after an update: a seed node which parsed such a
     transaction at or above the activation height with an older version keeps the old result until
     it is resynced;
   - and after the planned release date, with the time for users to upgrade which every other
     activation height gets. A height before the release works as well, as the nodes differ only
     after such a transaction. But from that height on all nodes of the users run without the rule
     until the release is out and installed, and a single such transaction stops their trades for
     that time. Choose it only if that risk is accepted explicitly.
2. Update all seed nodes and the other providers of DAO data, which are the explorer nodes and the
   Bisq 1 nodes of the Bisq 2 bridge, before that height.
3. Publish the commits and the release only after the seed nodes run the rule.
4. With the release, require it for the DAO with the filter field `disableDaoBelowVersion`, so that
   a node which is not updated shows the update notice before such a transaction stops its trades.
   The filter also blocks the vote reveals of older clients, so it must not take effect between the
   start of a blind-vote phase and the end of the vote-reveal phase of the same cycle.
5. From the activation height on, check whether a node of the previous release still has the DAO
   state hash of the updated seed nodes. If not, such a transaction occurred: every node which parsed
   its block with an older release reports a conflict with the seed nodes and needs the update and a
   resync of the DAO state. Say so in the release notes of the next release, and take the bundled DAO
   state from an updated node.
6. `BundledDaoStateAuditTest` checks every unlock transaction of the bundled history by the rules of
   its block height. It counts the unlock transactions which burnt BSQ of other inputs or further
   lockup outputs under this rule, and its expected count changes with the first one, so that the
   release reports it. Verify that transaction against the specification, then update the expected
   count and record the transaction in the specification.

### Consensus fixes without activation height

Some fixes change the parsing of transactions on which every older node fails, so they need no
activation height. Their rollout still has an order.

The OP_RETURN type byte `0x00` (`fix(dao): treat the OP_RETURN type byte 0x00 as an unknown type`):
a node without the fix throws on a BSQ transaction with such an OP_RETURN and keeps a half parsed
block. Before the release:

1. Update the seed nodes and the other block providers of lite nodes first. A seed node without the
   fix keeps running after the exception and serves its incomplete block, signed, and updated lite
   nodes accept it.
2. Publish the commit only after the seed nodes run the fix, as the change shows how to trigger the
   failure.
3. If such a transaction occurred before the release, take the bundled DAO state from a node with
   the fix, and resync every node which parsed that block with an older release: its snapshots keep
   the incomplete block and are not parsed again.
4. After the release, require it for the DAO with the filter field `disableDaoBelowVersion`. The
   filter also blocks the vote reveals of older clients, so it must not take effect between the
   start of a blind-vote phase and the end of the vote-reveal phase of the same cycle.

The rule is described in `specifications/dao/transactions/parsing.md` (rule `op-return-type-zero`) on
branch `dao-bsq-transaction-specs`, which is not merged yet.

### Rules without an activation height

Some DAO rules apply from the release on, without an activation height. Nodes of an earlier release
still apply the old rule, so all seed nodes must run the release before the first block at which the
two rules give different results. A seed node of an earlier release then reports another DAO state
hash, and every node of the release which compares hashes with it is in conflict (see
[specifications/dao/seed-node-state-hashes.md](specifications/dao/seed-node-state-hashes.md)); a
resync of those nodes does not resolve it.

| Rule | Specification | Deadline for the seed nodes |
|------|---------------|-----------------------------|
| A proposal without an accept or reject vote is not part of the vote result (v1.10.12) | [specifications/dao/vote-result-validation.md](specifications/dao/vote-result-validation.md) | The first RESULT block after the release: block `978 897` for the cycle which started at `974 227`, unless a vote changes the phase durations |

A seed node which processed the RESULT block `969 537` while running an earlier release recorded the
proposal without votes. If its DAO state still holds it, the checkpoints at `970 000` and `971 000`,
shipped since v1.10.10, remove its DAO data at its next start, and it must be restarted once.

### Activation dates

Some rules activate on a calendar date instead of a block height. Check that the release ships before
the date, and remove the compatibility code once a date has passed.

No rule activates on a calendar date at the moment.

### Compatibility code for older releases

Code that exists only for nodes of older releases is marked with a comment that starts with
`Compatibility with v<version> and earlier:`, followed by the change that becomes possible. When a
release is no longer supported, search for its marker, for example
`grep -rn "Compatibility with v1.10.11 and earlier" --include=*.java .`, and decide for each place
whether the change can be made. Some changes also wait until no trade or dispute of that release
is open anymore. `grep -rn "Compatibility with v"` lists all markers.

### Values in the trade protocol that must stay identical between peers

Do not change these unless the change is planned as a protocol change. Both trade peers calculate the
delayed payout transaction from them, so a difference breaks the trade.

`core/src/main/java/bisq/core/dao/burningman/DelayedPayoutTxReceiverService.java`:
`MIN_SNAPSHOT_HEIGHT` (`767950`), `SNAPSHOT_SELECTION_GRID_SIZE`, `DPT_MIN_OUTPUT_AMOUNT`,
`DPT_MIN_REMAINDER_TO_LEGACY_BM`, `DPT_MIN_TX_FEE_RATE`, `BM_ADDRESS_LIST_SHARE_RANGE_TOLERANCE`.

`core/src/main/java/bisq/core/dao/burningman/BurnTargetService.java`: `ACTIVATION_BLOCK` (`769845`).

`core/src/main/java/bisq/core/dao/burningman/accounting/BurningManAccountingService.java`:
`EARLIEST_BLOCK_HEIGHT` (`656035`).

### Inbound onion address proof

Before releasing the version that requires signed onion address claims, confirm that the deployment schedule
gives traders time to upgrade before January 7, 2027 at 00:00 UTC. Coordinate the minimum trading version
in the signed filter, and in a software security advisory, with that cutoff. Revisit the activation date if the
signing release is delayed.
[Peer connection activation](specifications/network/peer-connections.md#activation-and-legacy-peers)

### Protocol and database version numbers

File: `common/src/main/java/bisq/common/app/Version.java`

| Line | Constant | Current | Increase only when |
|------|----------|---------|--------------------|
| 96 | `P2P_NETWORK_VERSION` | `1` | An object sent over the network changes in a way that older nodes cannot read |
| 100 | `LOCAL_DB_VERSION` | `1` | The format of the data written to disk changes in a way that older releases cannot read |
| 111 | `TRADE_PROTOCOL_VERSION` | `4` | The trade protocol changes. Existing offers become invalid or must be migrated |

A normal release does not change these three values.

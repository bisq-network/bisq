# Vote-result payload validation

## Scope

This specification defines how a DAO vote result consumes the untrusted vote data revealed from a
blind vote. It covers P2P blind-vote admission, validation after decryption, the failure boundary for a
malformed voter, majority blind-vote-list reconstruction, which proposals a result records, and
compatibility with results evaluated before a rule activates. It also defines what the blind-vote
transaction commits to and which vote data may appear in diagnostics. Merit-claim validity is
specified separately in [`merit.md`](merit.md).

## Trust boundary

The blind-vote transaction commits to the encrypted vote bytes, and from the blind-vote payload
commitment activation also to the encrypted merit list. The contents cannot be validated until the
secret key is published during vote reveal. Successful decryption therefore does not make the
plaintext valid. Every structural invariant of the decrypted vote list must be checked before it is
converted into ballots or included in DAO state.

Malformed plaintext belonging to one blind vote must not prevent valid, independently committed
blind votes from being evaluated. The malformed voter is excluded as one unit; individual entries
must not be merged, discarded, or otherwise repaired in a way which could assign an attacker-chosen
meaning to ambiguous input.

An undecryptable merit list is different from malformed vote plaintext. Before the payload
commitment activation the transaction commits to the encrypted votes but not to the merit
ciphertext, so anyone can attach an undecryptable merit list to a valid blind vote. Failure of the
merit ciphertext must therefore not discard the committed ballots or the on-chain stake. From the
activation only the voter can commit to an undecryptable merit list, and the same rule applies.

## Blind-vote privacy

Before the reveal phase of its cycle, a voter's choices and vote encryption key must stay private
even when the voter shares a log for support. Logs at every level, object descriptions written to
them and exception messages must omit the local ballots, the key and the plaintext vote data.
This includes plaintext hashes and encoded lengths that can distinguish choices. A vote input error
may suggest supported choices and must omit the submitted value. A blind vote can be identified by
its transaction ID, its height and its reveal transaction ID when available.

Local vote and ballot descriptions must be independent of the choice, including whether the voter
abstained. A proposal transaction ID may identify the ballot. When preparing a reveal or reporting
a failed publication, DAO governance identifies the reveal transaction by ID. Preparing the
transaction alone does not publish its key.

Result diagnostics may describe votes decrypted with a published reveal key. Their contents must
be independent of the node operator's local selections, which the operator may never have published.

## Blind-vote payload commitment

Before the activation of this rule, the blind-vote transaction commits only to the encrypted votes.
Each merit claim signs the blind-vote transaction ID, so the merit list can only be signed after the
transaction exists, and the transaction cannot commit to it. Several P2P payloads with one transaction
ID are then valid at the same time: they can differ in the encrypted merit list, the date, the stake
field and the extra data. Anyone holding a published payload can create such payloads. Each one is a
separate P2P storage entry and, under the earlier list rules, a separate entry of the cycle list.

From the activation:

- A merit claim signs a digest of the outpoint that the first input of the blind-vote transaction
  spends, as specified in [`merit.md`](merit.md) §1. The outpoint is known before the transaction is
  complete.
- The OP_RETURN of the blind-vote transaction carries the version byte `0x02` and the 20-byte hash
  `Sha256Ripemd160(Sha256Ripemd160(encryptedVotes) || Sha256Ripemd160(encryptedMeritList))`. Both
  parts have a fixed length, so the boundary between the two ciphertexts is unambiguous. The
  OP_RETURN keeps its length of 22 bytes, so parsing BSQ transactions and estimating the fee do not
  change.
- A payload is valid only if its transaction carries the OP_RETURN of the rule of its cycle: in an
  activated cycle the payloads of a transaction with the earlier version `0x01` are invalid, and
  before the activation those of a transaction with `0x02`. The transaction itself stays a valid
  blind-vote transaction, because BSQ parsing checks only the type and the length of the OP_RETURN.
  Its fee is burned, and its stake stays locked until a vote-reveal transaction spends it.
- In an activated cycle the vote reveal of a transaction without the version `0x02` does not count:
  its stake is not part of the majority computation, and its vote is not in the result. A client
  without the rule commits its reveal to the list hash of the earlier rule, which no client with the
  rule computes. If such reveals counted, their stake would count against the list hash of the
  voters with the rule, and above 20 % of the revealed stake they would fail the vote result for
  every node. The rule reads only the blind-vote transaction, so every node decides it alike. The
  reveal still unlocks the stake. Before the activation every blind-vote transaction counts,
  whatever its version byte.
- A client creates a blind vote in this order: it selects the BSQ inputs, signs the merit claims for
  the outpoint of the first input, encrypts the merit list, adds the OP_RETURN, adds the BTC fee
  inputs after the BSQ inputs and signs. It stops before publishing anything if the first input of
  the completed transaction spends another outpoint.

All valid payloads of one transaction then carry the same encrypted votes and the same encrypted
merit list, unless the creator of the transaction finds two pairs of ciphertexts with the same
commitment, which takes about 2^80 hash evaluations. They can still differ in the date, the stake
field and the extra data. The vote result reads none of these fields: the stake comes from the stake
output of the blind-vote transaction, which the vote-reveal transaction spends.

## Blind-vote admission

A synchronized node accepts new live blind votes for the current cycle up to and including the
last block before vote reveal. From the first block of vote reveal through the last block of
RESULT, the node keeps the current cycle's list closed. Voters can commit to that list as soon
as reveal begins. The node rejects new entries at storage admission, before persistence, delivery
to the DAO, or relay. An unknown cycle height also keeps live admission closed.

The next cycle reopens admission for its own votes. A confirmed transaction belonging to a past
cycle can still be imported in a requested data response. Before initial DAO synchronization,
requested data responses supply missing history. The node can retain a bounded set of live
broadcasts in memory during startup. When synchronization finishes it checks them against the
phase at that height before storing, delivering or relaying them. If reveal has already begun,
the cutoff applies. Previously stored votes are available for replay in every phase. Publication before transaction confirmation
is supported during the open interval. A voter submits the stake transaction only after its own
node accepts the payload for publication. If admission fails, the wallet reports the error before
committing the transaction or recording a vote for reveal.

## Majority blind-vote-list commitment

Each vote-reveal transaction commits to the voter's view of the complete blind-vote list. From the
payload commitment activation, the list hash is `Sha256Ripemd160` over the distinct entries of the
list in ascending unsigned lexicographic order of their 64 bytes. An entry is the transaction ID, as
the 32 bytes that its hexadecimal form encodes in the byte order defined in [`merit.md`](merit.md)
§1, followed by `SHA-256(SHA-256(encryptedVotes) || SHA-256(encryptedMeritList))` of the payload.
Payloads of one transaction with the same ciphertexts give the same entry, and the cycle list keeps
one payload for each entry, the canonically first. Further payloads of a transaction therefore
cannot change the list or its hash. From the activation the blind-vote state monitoring hash of a
cycle covers this list hash instead of the payload bytes, so such payloads do not make it differ
between nodes either.

Payloads of one transaction with different ciphertexts need a collision of the 160-bit commitment.
They remain separate entries: voters who hold different ones commit to different lists, the majority
decides which one counts, and a node which holds several leaves out those the majority did not
commit to. A list hash over the transaction IDs alone would let nodes which hold different payloads
agree on the list and decrypt different votes. Every order among the entries of one transaction uses
only the transaction ID and the hash of the ciphertexts, because anyone can change the other fields
of a payload between nodes. The OP_RETURN of a proposal binds its payload with the same 160-bit
margin, which this rule does not change.

Before the activation, the list hash covers the canonical bytes of every payload, including the
encrypted merit list. Vote result processing must therefore reconstruct and match that exact list
before interpreting merit data. It must not remove a payload merely because the payload's merit list
fails to decrypt: doing so would make a majority-committed list impossible to reconstruct because
recovery can remove additional local payloads but cannot restore one removed by validation.

From merit-decryptability activation, blind-vote payloads are ordered by:

1. blind-vote transaction ID; then
2. unsigned lexicographic order of the complete canonical payload bytes.

From the payload commitment activation, the second key is the unsigned lexicographic order of the
hash of the two ciphertexts, and the canonical payload bytes only select the payload kept for an
entry.

The second key makes the order total when several P2P payloads name the same transaction. Before this
rule, sorting only by transaction ID preserved P2P arrival order for equal IDs, so nodes holding the
same payload set could commit to different hashes. Vote reveal selects this ordering rule using the
current cycle's future result-evaluation height; vote result uses that same height directly.

Nodes first check their complete, ordered local list. If it differs, they can reconstruct a
candidate by keeping one representation of a transaction, or omitting that transaction, while
retaining every other entry in order. This handles historical stores containing extra versions
of a single vote without discarding a version already committed by voters. Each candidate must
match the on-chain majority hash before use. The work for this check is bounded independently of
the general subset search, which remains available for other differences. If neither search finds
the committed list, the node records the failure and applies no result. It evaluates the cycle
only when parsing its first RESULT block. To recover, the node needs the missing payloads and
must replay that block. A DAO resync can do this when the bundled data and requested history
supply a list from which the bounded searches can reconstruct the majority commitment.
A restart alone can replay the block only if the restored DAO snapshot predates it.

## Same-transaction-ID payload selection

Before the payload commitment activation, the blind-vote transaction authenticates
`encryptedVotes`, so valid payloads sharing its transaction ID ordinarily contain the same committed
vote ciphertext. It does not authenticate `encryptedMeritList`, allowing a forged P2P duplicate to
replace only the merit data. From the payload commitment activation the matched list holds one
payload per entry, so a transaction has several candidates only if the majority committed to
payloads with different ciphertexts. The "canonically first" payload below is then the first in the
order of the hashes of their ciphertexts.

After the exact majority list has been matched, payloads are grouped by blind-vote transaction ID.
From merit-decryptability activation:

- a single payload is retained whether or not its merit list decrypts;
- among several payloads, the canonically first payload whose merit list decrypts under the on-chain
  reveal key supplies the vote and merit data;
- if none decrypts, the canonically first payload supplies the vote data and its merit is empty; and
- candidate selection does not remove or reorder entries in the already matched majority list.

Consequently malformed merit data can contribute no merit, but it cannot erase ballots, erase
on-chain stake, or make the majority commitment structurally unreachable.

## Proposal transaction ID uniqueness

A decrypted vote list may contain at most one entry for each proposal transaction ID. A duplicate
is ambiguous even when both entries carry the same vote, because accepting duplicates would make
the interpretation of malformed serialized input dependent on a merge policy.

From activation:

- duplicate proposal transaction IDs invalidate that blind vote;
- the invalid blind vote contributes no ballots, stake, or merit;
- other voters in the cycle continue to be evaluated; and
- the validation failure is recorded for diagnosis.

The node's valid ballot universe is defined by [`proposal-validation.md`](proposal-validation.md)
and is expected to contain only one canonical proposal for a proposal transaction ID. A conflict in
that local consensus input is a DAO-state integrity failure, not malformed data attributable to one
voter, and must not be silently resolved by choosing a ballot.

Persisted ballot lists can nevertheless contain duplicate objects. Vote-result reconstruction
collapses them only when the proposals have identical canonical bytes; the local `Vote` values are
irrelevant because the decrypted voter's vote replaces them. If the canonical proposal bytes differ,
processing raises an explicit integrity failure outside the per-voter malformed-data catch. This
keeps local state corruption visible instead of turning it into a node-local voter exclusion.

## Activation and compatibility

All rules are selected by the result-evaluation block height of the cycle being processed. Each has
its own activation setting so it can be scheduled independently of other hard-fork rules and of the
other rules in this specification. Their initial schedules are:

| Rule | Mainnet | Bitcoin testnet | Regtest and DAO test networks |
|---|---:|---:|---:|
| Duplicate proposal transaction ID validation | `963 350` | `3 000 000` | `1` |
| Blind-vote merit decryptability and equal-ID ordering | `963 350` | `3 000 000` | `1` |
| Blind-vote payload commitment: merit message, OP_RETURN version `0x02`, list entries of transaction ID and ciphertext hash | `980 500` | `3 000 000` | `1` |

The mixed-version e2e fixture can set the JVM property
`bisq.regtest.blindVotePayloadCommitmentHeight` on Bitcoin regtest to run cycles before the
commitment activates. Regular regtest runs use the default height in the table.

The constants remain independent even though the initial schedules are equal. A release must verify
and approve each rule explicitly; equality with hard fork 3 is not an instruction to couple their
future schedules. Vote-reveal code must select the ordering rule using the current cycle's future
RESULT height, while vote-result code uses the RESULT height being evaluated.

Before the respective activation, historical behavior is preserved:

- constructing the proposal-ID map throws on a duplicate and aborts the cycle's result calculation;
- payloads with an observed reveal are removed before majority matching when their merit list does
  not decrypt;
- equal transaction IDs retain P2P arrival order; and
- the first same-ID payload in the matched list is used for result processing.

These behaviors are retained only for deterministic replay of old cycles; they are not the desired
validation or failure boundaries.

### Rollout of the payload commitment

The mainnet height is `980 500`. With the current phase durations, the cycle starting at `974 227`
has its RESULT phase at `978 897` and keeps the earlier rules. The cycle starting at `978 907` is
the first one evaluated with the new rules: its blind-vote phase covers heights `982 657` to
`983 107` and its RESULT phase starts at `983 577`. Every height from `978 898` to `983 577` has the
same effect. A change of the phase durations moves these heights. The activation height must lie
after the RESULT height of every cycle evaluated before the release; otherwise a node that replays
the history evaluates a past cycle with other rules.

A client without the rule creates blind votes with the OP_RETURN version `0x01`. In an activated
cycle neither these votes nor their reveals count, as specified above, so such clients cannot keep
the voters with the rule below 80 % of the revealed stake. Their voters lose the vote and the fee.
The reveal still unlocks the stake, also when the voter has updated in the meantime and the client
with the rule reveals the blind vote. The release notes must ask voters to update before the
blind-vote phase of the first activated cycle.

Nothing stops a node of an earlier release from parsing blocks and evaluating the cycle.
A seed node without the rule reports another blind-vote state hash from the first block of the
vote-reveal phase of the first activated cycle, which the blind-vote state monitor of a node with
the rule that receives it shows as a conflict with the seed nodes. If the nodes with the rule apply
a vote result for that cycle, the seed node also reports another DAO state hash from its RESULT
block. Every node with the rule which compares hashes with it is then in conflict with the seed
nodes and cannot start a trade, as described in
[`seed-node-state-hashes.md`](seed-node-state-hashes.md), and a DAO resync does not end the conflict
while the node compares hashes with such a seed node. A node without the full mode DAO monitor which
takes the hashes it lacks from such a seed node stores them in its DAO state snapshot, and stays in
conflict with the updated seed nodes until it resyncs. All seed nodes must therefore run the rule
before that vote-reveal phase.

A node which runs an earlier release past the RESULT block of the first activated cycle evaluates
that cycle with the earlier rules. An earlier release applies a result only for a list hash which it
can reproduce, never for the list hash to which clients with the rule commit their vote reveals, so
each result it applies contains votes of clients without the rule, which the rule ignores. The two
rule sets therefore apply the same result only if neither applies one, as in a cycle without a vote
reveal. With the default settings a node persists its DAO state snapshot at the chain tip once it
has synchronized after a start, and later some blocks behind the tip. After an update it continues
from its latest snapshot. A node updated before its snapshot includes that RESULT block evaluates
the cycle again with the rule. A node updated later keeps the result of the earlier rules. If it
differs from the result of the rule, the DAO state hash of the node differs from that of the updated
seed nodes: it shows the warning that its DAO state needs a resync and blocks the actions which
depend on it, as described in [`dao-state-resync-warning.md`](dao-state-resync-warning.md). A resync
from resources replaces the snapshot with the bundled DAO state, which ends before the activation or
was built with the rule, and the node evaluates every later cycle with the rule. It takes the
blind-vote payloads of the cycle from the initial data of the seed nodes, and it reproduces the
result only if they hold the majority list and at most as many other entries as its bounded search
can leave out. The release notes must tell users who start the release only after that RESULT block
to resync from resources when the warning appears. Known gap: the node does not discard such a
snapshot by itself. Neither the snapshot nor the DAO state records which release wrote it; whether
to record it, so that a release can replay the cycle without user action, is an open decision.

The vote result does not need the filter `disableDaoBelowVersion`. The filter can stop clients
without the rule from creating blind votes which do not count, but it also stops them from
publishing vote reveals: a voter who created a blind vote before the filter took effect can unlock
the stake only after an update, with a late reveal. If the filter is set for the release, it must
therefore not take effect between the start of the blind-vote phase and the end of the vote-reveal
phase of a cycle. With the current phase durations, the span before the first activated cycle runs
from `978 888`, after the vote-reveal phase of the cycle starting at `974 227`, to `982 656`.

The rule leaves these limits:

- Anyone can still store further payloads of a valid blind-vote transaction, with another date,
  stake field or extra data. Each one is a separate entry in the append-only blind-vote store. They
  no longer change the vote result. Limiting the stored payloads per transaction at P2P admission is
  a separate change.
- Every valid blind-vote transaction is still its own entry of the list. Whoever publishes one can
  deliver its payload to only part of the nodes. Each such transaction costs its creator the
  blind-vote fee and the mining fee. Apart from the dust limit of an output, no minimum stake
  applies, and the stake is locked only until a vote reveal, also a late one, spends it. If the
  voters who hold it and those who do not each have more than 20 % of the revealed stake, no list
  hash reaches 80 % and the vote result of the cycle fails for every node. If the majority did not
  see several such transactions, each node which holds them can exceed its bounded search for the
  majority list and fail. The cause is that a vote reveal commits only to a hash of the list it saw,
  so that a node has to search for that list. A vote reveal which names the transactions of its list
  would remove the search, but not the failure below 80 %, which follows from the payloads being
  available only to part of the voters. It needs a new vote-reveal transaction format and is a
  separate decision of the developers.

## Proposals without counted votes

Each entry of a decrypted vote list names a proposal with an accept vote, a reject vote, or no vote.
Only accept and reject votes are counted; a valid proposal that a voter's list does not name counts
as a reject vote from that voter. A proposal that gets no accept or reject vote in the cycle
produces no evaluated proposal: it is not accepted, and the result contains no entry for it. If the
issuance of the accepted proposals exceeds the issuance limit of the cycle, the cycle is invalid and
the result contains only the proposals that would have been accepted, all as rejected.

The evaluated proposals are part of the hashed DAO state. The recorded set must therefore depend
only on chain data, the matched blind-vote data and the valid ballot universe defined by
[`proposal-validation.md`](proposal-validation.md). It must not depend on presentation state such as
proposal lists kept for display, or on whether the node processed the result block while running or
while parsing during startup or a resync.

From the first block of the RESULT phase of its cycle, the vote result view and its JSON export show
such a proposal as not accepted with no counted votes if the node has the vote result of the cycle:
the decrypted ballots of the cycle are in the DAO state, or the cycle had no vote reveal which the
vote result counts. The vote result counts a vote reveal transaction in the vote reveal phase only
if the blind-vote transaction it reveals is in the blind-vote phase of the same cycle and, in a
cycle with the payload commitment, carries the version `0x02` (see
[Blind-vote payload commitment](#blind-vote-payload-commitment)). The reveal of any other blind-vote
transaction only unlocks the stake. A node without the result, for example one without the blind
votes of the majority, shows no outcome for such a proposal. A proposal with accept or reject votes
is not shown this way, also if the issuance limit left it out of the result. The view derives these
entries for display from the validated proposals of the cycle that the node has. They never enter
the DAO state. The API returns the evaluated proposals only, so a proposal without counted votes is
absent there. A node that does not have the proposal's payload cannot show it, and the proposals
view of the current cycle shows no result for it.

Earlier versions recorded such a proposal as rejected with zero accept and reject votes when it was
in a proposal list kept for display. That list is not refreshed per block during initial parsing, so
a running node recorded the proposal while a node that parsed the result block during startup or a
resync usually did not. The two groups computed different DAO state hashes from that block on.

This rule has no activation height. The bundled mainnet resources through height `978 961`, which
include the RESULT blocks `969 537`, `974 217`, and `978 897`, contain no evaluated proposal without
an accept or reject vote, so replaying them gives the same results.
The first known result in which running nodes recorded such a proposal is the RESULT block
`969 537`, where one reimbursement request got no accept or reject vote. Nodes that did not record
it already match this rule; nodes that recorded it must rebuild their DAO state. Nodes on an earlier
version still record such a proposal when they process a RESULT block while running, so they can
diverge again in a later cycle.

A node is in conflict with the seed nodes as soon as one seed node reports a different hash, see
[`seed-node-state-hashes.md`](seed-node-state-hashes.md). All seed nodes therefore need the DAO
state without the entry at `969 537` and must run this rule before the next RESULT block. A seed
node on an earlier version that records such a proposal would put every node with this rule that
compares hashes with it in conflict, and a resync of those nodes would not resolve it.

## Historical compatibility audit

The opt-in `BundledDaoStateAuditTest` makes the bundled-history claims executable. It reads every
payload in `BlindVoteStore_BTC_MAINNET` and verifies its unique storage key. For historical cycles
it requires one payload per transaction ID and decrypts every on-chain reveal, including late ones.
From payload commitment activation it verifies the eligible transactions' payloads against their
on-chain commitments and counts each distinct list entry once. A counted reveal requires a matching
entry. An unlock-only reveal requires no payload. The audit reports equivalent representations,
ignored payloads and unlock-only reveals separately. It checks proposal transaction-ID uniqueness
in every decrypted vote list. It also checks that the bundled DAO state contains no
evaluated proposal without an accept or reject vote. Run it with:

```bash
./gradlew --no-daemon --max-workers=2 :core:test --rerun \
  --tests bisq.core.dao.BundledDaoStateAuditTest.bundledBlockHistoryAndRevealedBlindVotesAreInternallyConsistent \
  -PrunResourceAudits=true --console=plain
```

For the bundled mainnet resources through height `978 961`, 981 stored payloads yield 973 audited
entries. Exactly 968 have an on-chain reveal and decrypt successfully. There are no duplicate
proposal transaction IDs in decrypted vote lists and no merit-list decryption failures. Five
entries are from completed cycles and have no reveal. Eight payloads have no matching transaction
parsed as a blind vote. The audit uses the snapshot cycle's RESULT height for these payloads and
ignores them because that cycle is subject to the payload commitment rule. Seven were already in
the previous bundle. The audit found zero equivalent payloads and zero unlock-only reveals.

Of the 33 revealed payloads added after the pre-activation audit at `963 120`, five were cast in
the blind-vote phase of the cycle that started at height `960 187`; all five were revealed and
decrypt. Eleven were cast between heights `968 645` and `968 922` in the blind-vote phase of the
cycle that started at height `964 867`; all 11 were revealed and decrypt. Ten of them were revealed in that cycle's vote-reveal
phase (heights `969 077` to `969 527`). The last one was revealed at height `970 486`, after the
cycle's RESULT phase (heights `969 537` to `969 546`). `TxParser` accepts such a late reveal as a
valid BSQ transaction, so the audit decrypts it, but `VoteResultService` ignores reveals outside the
vote-reveal phase. Another eight were cast between heights `973 306` and `973 610` in the blind-vote
phase of the cycle that started at height `969 547`; all 8 were revealed in that cycle's vote-reveal
phase (heights `973 758` to `973 831`) and decrypt. The remaining nine were cast between heights
`977 993` and `978 220` in the cycle that started at height `974 227`. All nine were revealed
between heights `978 438` and `978 822`, within that cycle's vote-reveal phase, and decrypt.

This audit supports deployment confidence but does not replace the explicit height gates. Between the
pre-activation audit at `963 120` and the mainnet activation height `963 350`, the network was in the
proposal phase of the cycle that started at height `960 187`, so no blind-vote, vote-reveal, or RESULT
data exists in that interval. The blind votes, reveals and RESULT phase (heights `964 857` to
`964 866`) of that cycle, which is the first cycle evaluated with these rules on mainnet, are part of
the audited bundled history. A changed resource count requires review and an intentional update to
the test's expected snapshot counts, not a weakened assertion.

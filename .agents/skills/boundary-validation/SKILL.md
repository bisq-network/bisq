---
name: boundary-validation
description: "Systematic, field-by-field check of every place where untrusted data enters Bisq 1 (peer messages, trade and BSQ swap protocol messages, offers, mailbox, gRPC API, persisted and imported state, bitcoind RPC, price and mempool providers, privileged messages, lite node blocks, the Bisq 2 bridge). Builds a catalogue of each field with the rule that admits it, checks that each rule also holds on the sibling paths (desktop and API, Bisq v1 trade and BSQ swap, maker and taker, full and lite node, live and restored state), sweeps known land mines, and writes tests that reject every value outside the admitted set. Use it when auditing input validation, when a field, message, entry point or protocol path is added or changed, when a rule is added, removed or relaxed in one path, and when a validation gap is found and its siblings must be checked."
---

# Boundary Validation

Bisq validates untrusted data once, at the boundary where it enters, and trusts it inside. That design is only safe when every boundary admits a closed set: each field has an explicit rule, every value outside the rule is refused, and a field without a rule is a gap. This skill makes that set explicit and checks it systematically, instead of relying on a reviewer to notice the one check that is missing.

Use the `security-review` skill to establish whether a gap is exploitable and the `root-cause-analysis` skill to choose the fix. Follow [the security policy](../../../SECURITY.md) for every gap that is not yet fixed.

## Find the Boundaries

A boundary is any point where data that another party controls becomes a value the node acts on. List the boundaries in scope before checking any of them. In Bisq 1 they include:

* Network messages: implementations of `MessageListener`, `DecryptedDirectMessageListener` and `DecryptedMailboxListener`, and the `fromProto` methods that build them from `NetworkEnvelope`.
* Network storage: payloads admitted by `P2PDataStorage`, including offers, trade statistics, account age and signed witnesses, filters and alerts.
* Trade, BSQ swap, offer availability and dispute protocols: each task that processes a peer message, and each peer transaction, input, output, signature, amount and address it reads.
* Local APIs: the gRPC services of `GrpcServer` and the `restapi` module. The API caller is authenticated, but its parameters still select offers, amounts, accounts and currencies, and must pass the same rules as the desktop application.
* Bitcoin and DAO data: `RpcService` results of a full node, blocks a lite node receives, bitcoinj wallet data from peers, and mempool and explorer answers (`MempoolService`, `TxValidator`).
* Providers: price data (`PriceFeedService`) and other HTTP answers.
* Persisted and imported state: stores read through `PersistenceManager`, backups, imported accounts and files. Restored state passes the rules of live data, or the gap is recorded.
* Bridges: data exported to or received from Bisq 2 (`bridge`).

A boundary is not a method. One message can reach several handlers, and one effect can be reached through several messages. Follow the data from where it is received to where it is acted on.

## Catalogue Every Field

For each boundary, list every field of the input, including nested messages, repeated fields and maps, and classify each one:

* **checked**: the rule that admits it, where it is enforced (`file:line`) and the test that refuses a value outside it.
* **bound**: covered by a signature or hash that the node verifies against data it already admitted. Name the signature and the key that must have made it.
* **not acted on**: the node never reads it for a decision, a transaction, a display that the user relies on or a value it stores and passes on. Name why this is safe, and check that it stays true for every reader of the field.
* **gap**: none of the above.

A field is not checked because it is well formed. Write each rule as the complete set of admitted values:

* Presence: protobuf defaults are values. An empty string, `0`, `false` and an absent message are inputs that must have a rule.
* Range and format: bounds for amounts, prices, fees, sizes, lengths, dates and counts, including zero, negative, dust and overflow.
* Enumerations: unknown values from newer or modified clients, and values that are valid in general but not for this message.
* Collections: maximum size, duplicates, order and empty collections.
* Relations: a field that names or repeats something the node already knows must match it. The trade ID matches the trade, the market and currency match the offer, the amount lies within the offer's bounds, the payload hash matches the offer, the payment method matches the account, the input belongs to the expected party, the output pays the expected address. Missing relational checks are the most common gap: each field passes its own rule while the combination is one the node would never create.

## Close the Other Sets

The same principle applies beyond fields:

* States: each message is accepted only in the protocol phases where it is expected (`FluentProtocol` `expect(...)` and `preCondition(...)`). List the phases for each message; a message in any other phase is refused without effect.
* Repetition: an effect that must happen at most once, such as signing, publishing, paying out or consuming a receipt, is guarded by state that survives retries, reconnects, restarts and a second take of the same offer.
* Failure: after a trade or take has failed or been cancelled, no later message signs, publishes or moves funds for it.
* Versions: which peer versions, input script types and legacy formats are admitted, and why each one still is.

## Check the Sibling Paths

A rule that holds on one path and not on another is a gap until a reason is recorded. For each rule, list every other path that reaches the same effect and check that the rule, or a recorded reason for its absence, exists there:

* desktop application and API
* Bisq v1 trade protocol and BSQ swap protocol
* maker and taker, buyer and seller
* direct message and mailbox message
* first delivery and repeated delivery
* full node and lite node
* live data and persisted, restored or imported data
* mediation, arbitration and refund
* creation of an object and its later edit, clone or republication

When a change adds, removes or relaxes a rule, such as dropping support for a legacy input type or adding a check on one request, apply the same question to the change: which sibling paths need the same change, and which do not and why.

## Sweep Known Land Mines

Before concluding that a boundary is complete, collect the places where the code or the specification already admits uncertainty, and check each one against the catalogue:

* `TODO`, `FIXME`, `XXX` and `HACK` comments in the code of the boundary and of its callers.
* "Known gaps", "unspecified" and "disputed" sections of the related specifications in [the specification index](../../../docs/specifications/README.md).
* Comments that mention legacy, backward compatibility, temporary handling, trusting the peer or skipping a check.
* Caught exceptions that are logged and ignored where a refusal would be expected.
* Checks that are disabled, guarded by a dev option or a filter flag, or only active after an activation height or date.

A land mine of low severity alone can combine with another into a serious defect. Record each one with the boundary and field it affects, even when it is not exploitable alone.

## Test the Closed Set

Test the boundary, not the internal code behind it. Internal methods rely on the boundary and do not repeat its checks, so feeding them invalid data tests nothing that can happen.

* Start from one valid input that the boundary admits, and assert that it is admitted.
* For each field classified as checked, change only that field to each class of value outside its rule and assert that the boundary refuses it without effect: no state change, no signature, no transaction, no stored or relayed data.
* For each relation, change one side so the combination is inconsistent while each field stays well formed.
* For each message, deliver it in every phase where it is not expected, and deliver it twice where it is.
* A test asserts the refusal and the absence of the effect. A test that only asserts that no exception was thrown, or that repeats the implementation's result as its expectation, does not test the rule.

When an input has many fields, prefer a test that enumerates them from one table, so a new field without a rule is noticed. Do not add a test dependency or framework for this without the developer's decision.

## Compatibility

A closed set refuses what released versions might still send. Before tightening a rule, check which released versions produce the refused values, and whether the rule needs an activation, a protocol version or a grace period. For DAO consensus and hashed or signed data, use the `canonical-encoding` skill and the activation rules of the DAO specifications. Refusing a value that honest peers send splits the network or breaks trades.

## Record the Result

* Rules that are intended behavior belong in the domain specification of the boundary, with the reason for each non-obvious rule. Use the `write-specification` skill.
* Gaps that are not yet fixed, with their trace, belong only in a private security advisory or the private security repository. A list of open gaps is a map for an attacker: never put it in a public issue, pull request, commit message, code comment or specification until the fix is released.
* A finished catalogue states which boundaries and fields were in scope, which were not checked, and which classifications rest on reading code rather than on a test.

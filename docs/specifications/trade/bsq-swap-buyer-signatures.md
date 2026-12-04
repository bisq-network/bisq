# BSQ swap buyer signatures

## Scope

This specification defines what the BTC seller of a BSQ swap must verify about the buyer's
signatures before it accepts the finalized swap transaction. Before signing, the seller also
checks for duplicate buyer inputs and enforces the shared
[funding input rule](bsq-swap-seller-inputs.md#funding-inputs-for-both-parties). It applies whether
the seller is maker or taker. It also defines when either party publishes the verified
transaction.

The seller builds the swap transaction from the buyer's input descriptions, signs its own inputs and
sends the transaction to the buyer. The buyer signs its inputs, publishes the transaction and sends
it back. The seller compares the returned transaction with its own after clearing only the buyer's
witnesses. This comparison also checks that every buyer scriptSig is still empty.
The other checks of the buyer's input descriptions before the seller signs, against its DAO state,
are outside this scope.

## Rule

Before the seller applies the returned transaction to the trade, marks the trade as completed or
publishes the transaction, each buyer input must be in the form in which a Bisq wallet signs it, and
its signature must be valid for the value and the script of the spent output. The form is the one
defined for seller inputs in
[`bsq-swap-seller-inputs.md`](bsq-swap-seller-inputs.md#seller-signatures).

Without this rule a buyer can return the transaction with invalid signatures. The seller then
commits its BTC inputs to a transaction which the network rejects, while the buyer keeps its BSQ.

## Publication

After verifying the finalized transaction, the seller publishes it if the buyer's broadcast has
yet to reach its wallets. Either party can skip publication if one of its wallets has the swap in
a block or has the exact signed transaction, including its witnesses. Otherwise the party
broadcasts the verified transaction even if it already has an unconfirmed copy with the same ID.
Such a copy is only what a peer relayed. Its transaction ID does not cover the witnesses, so it
does not show that the network has a transaction which can confirm.
The seller's independent wallet observation is specified in
[`bsq-swap-seller-signing.md`](bsq-swap-seller-signing.md).

## Buyer inputs listed twice

The buyer's input descriptions must name different outputs. The seller rejects a request which
names the same output twice before it signs, and it rejects a returned transaction which spends the
same outpoint twice.

An output listed twice counts twice when the seller checks the value of the buyer's inputs against
its DAO state, and the seller would build a transaction which spends the same outpoint twice. The
network rejects such a transaction, but the buyer can sign both copies, so the rule above accepts
it. The seller would then complete the trade on a transaction which never confirms.

## Compatibility

An older buyer can complete a swap with native P2WPKH inputs using its existing messages.

## Not covered

- The buyer holds the transaction signed by the seller from the time the seller sends it, and can
  publish it later. This option is part of the protocol design and does not depend on this rule.
  That the seller signs only once for a trade and, as maker, closes its offer before it sends the
  transaction: [`bsq-swap-seller-signing.md`](bsq-swap-seller-signing.md).
- The seller marks the trade as completed before the broadcast result is known, and a broadcast
  timeout counts as success.

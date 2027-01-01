# BSQ swap seller signing

## Scope

This specification covers how often the BTC seller of a BSQ swap signs the swap transaction, when
the seller closes its offer as maker, and how the seller learns that the buyer has published the
transaction. It applies whether the seller is maker or taker. Rules 1 and 2 apply to the buyer as well.

The seller builds the swap transaction from the buyer's input descriptions, signs its own inputs and
sends the transaction to the buyer. The buyer signs its inputs and publishes the transaction. Which
outputs both parties may spend is specified in
[`bsq-swap-seller-inputs.md`](bsq-swap-seller-inputs.md#funding-inputs-for-both-parties), what the
seller verifies about the buyer's inputs and signatures in
[`bsq-swap-buyer-signatures.md`](bsq-swap-buyer-signatures.md), what the buyer verifies about the
seller's inputs in [`bsq-swap-seller-inputs.md`](bsq-swap-seller-inputs.md), and which requests the
maker accepts in [`bsq-swap-request-admission.md`](bsq-swap-request-admission.md).

## A signature of the seller is a swap

The seller signs each of its inputs with SIGHASH_ALL. The signature commits to all inputs and
outputs of the transaction, but not to the scripts and witnesses of the buyer's inputs. Once the
seller has sent the transaction, the buyer can publish it at any time until another transaction
spends one of the seller's inputs. The seller cannot withdraw a signature in any other way.

Two signed transactions that spend different inputs of the seller do not conflict. The buyer can
publish both if it receives both signatures. A signature that stays on the seller's node gives the
buyer no authorization.

## Rules

1. **One signature per trade.** Each party signs one swap transaction per trade. Once it has signed,
   the seller as taker ignores further input messages and the buyer in either role ignores further
   requests to finalize a transaction, including while its broadcast result is pending. These
   messages leave the trade and any running timeout unchanged.
2. **No signature after a failed trade.** Once its trade has failed, for example because the peer
   did not answer within the timeout of the protocol, a party does not sign the swap transaction
   anymore and ignores a message of the peer which arrives later. The seller as taker does not
   sign for inputs of the maker. The buyer, as maker or taker, does not sign and publish a
   transaction of the seller. The seller processes the buyer's optional finalized transaction
   only after handing its signature to the transport and while the trade is still in preparation
   without a protocol error. Ignored messages leave the running timeout in place. Before the party
   has sent its signature, a security advisory or a ban which arrives during the swap also fails it, see
   rules 12 and 13 of [`trade-holds.md`](trade-holds.md).
3. **The offer is closed before the signature leaves the node.** As maker, the seller closes the
   offer for which it signed and writes its open offers to disk before it sends the signed
   transaction. The offer must still be reserved for the trade at that point. If it is not, or if
   the write fails, the seller does not send the transaction, does not watch for it, and the trade
   fails. A failed write makes the offer available for another take. Once the removal is written,
   the offer stays closed across restarts. If the trade fails while the write is pending, a later
   successful write leaves the offer closed and the seller keeps its signature private.
4. **The published transaction is found by its transaction ID.** The seller completes the trade
   when its wallet has a transaction with the transaction ID of the transaction that it signed. All
   inputs spend native P2WPKH outputs, so the buyer completes its inputs with witnesses, which are
   not part of the transaction ID. If the seller has already released its signature, verified
   wallet settlement also completes a trade that reported a protocol error and clears that error.
   A later timeout or delivery error leaves that settlement recorded as completed. If the buyer's
   message already put the trade in history, the seller updates the same entry when the wallet
   verifies settlement. The seller sends the user a single completion notification.
5. **An unconfirmed transaction needs valid signatures.** While such a transaction is unconfirmed,
   each of its inputs, of the buyer and of the seller, must be signed in the form defined in
   [`bsq-swap-seller-inputs.md`](bsq-swap-seller-inputs.md#seller-signatures), with a signature that
   is valid for the value and the script of the spent output. Once the transaction is in a block,
   its signatures are not checked.

## Rationale

A legacy input has its signature in the input script, which is part of the transaction ID. Before
the funding input rule, a buyer could pay with a legacy input, and the published transaction had
another transaction ID than the one the seller signed and watched. The seller did not see the swap
complete. Its trade stayed in preparation, and as maker its offer stayed open.

Such a trade or offer let the buyer get further signatures. Before rule 1, a maker could send the
seller as taker new inputs. Before rule 3, the offer was available again when its reservation ended
after 60 seconds, and after a restart, because a swap trade is stored only when it is completed.
Once the seller's wallet had seen the earlier transaction, the seller signed with other inputs, so
every new signature was one more swap at the price of the offer, for as long as the seller's wallet
had funds.

Rules 1 to 3 do not rely on rule 4. Detection completes a trade only after the fact: a wallet cannot
see a transaction that the buyer holds back, and which inputs the seller selects for a second
signature depends on the state of its wallet. Limiting the signatures keeps the swaps at one per
trade and one per offer in every case.

Rule 2 prevents a late message from committing funds after the user has been told that the trade
failed. A signature already released can still settle. The seller records a settlement verified by
its wallet so that the trade history agrees with the movement of funds.

Rule 5 applies the reasoning of [`payout-seen-in-network.md`](payout-seen-in-network.md): an
unconfirmed transaction is only what a peer relayed, while a transaction in a block has passed the
consensus checks, and a light wallet receives it without witness data. The transaction ID does not
cover the witnesses, so a peer can relay a transaction with the right transaction ID which can never
be mined.

## Compatibility

No message and no persisted data change.

A peer message arriving after a timeout no longer advances the swap. Before, the seller
as taker signed for late inputs of the maker, and the buyer signed and published a late transaction
of the seller, although the trade had been reported as failed. A maker which sells BTC has then
closed its offer for a transaction which is not published, as described below.

A maker whose taker does not publish the transaction no longer gets its offer back after 60
seconds. The offer is closed, and the maker creates a new one if it wants to. The transaction stays
valid until the maker spends one of its inputs.

Nodes of earlier versions still sign in the cases that rules 1 to 3 exclude, until they update.

## Not covered

- The buyer holds the signed transaction and can publish it later, for example after the price of
  BSQ has changed. This option is part of the protocol design. Only spending one of its inputs
  withdraws a signature of the seller.
- Rule 1 limits the seller to one signature per trade, not per offer. A seller as taker whose take
  failed, for example when the delivery of its signed transaction reported an error although the
  buyer received it, can take the same offer again once the reservation of the offer ends, and it
  signs again in the new trade. If the two transactions spend different inputs of the seller, the
  buyer can settle both at the price of the offer. If they spend the same inputs, only one of them
  can confirm. A swap trade has the ID of its offer, and the trade history keeps one trade per ID.
  If both transactions settle, only the trade which completes first enters the history and
  notifies the user. The other swap shows only in the seller's wallets, so in this case the history
  does not agree with the movement of funds. Once a trade for the offer is in the history, the
  seller cannot take the offer again. Refusing a new take while an earlier signature of the seller
  can still be published is not part of this specification.
- A swap trade is stored only when it is completed. After a restart, the seller has no trade for a
  transaction that it signed and the buyer has not published yet. If the buyer publishes it later,
  the seller's wallets show the transaction, but no trade completes. Storing pending swap trades
  needs a change of the persisted data, which this specification does not make.
- The maker is not told that its offer was closed for a swap that has not been published. This
  needs new text in the user interface.
- The buyer's side beyond rules 1 and 2. The buyer signs its inputs only into a transaction that it
  publishes itself, and as maker it removes its offer once it has published the transaction.

# BSQ swap seller inputs

## Scope

This specification defines what the BTC buyer of a BSQ swap must verify about the BTC seller's
inputs before it signs the swap transaction, and which of its outputs the seller may select as
inputs. It applies whether the buyer or the seller is maker or taker.

The seller builds the swap transaction and sends it to the buyer, together with a description of
each of its inputs: the parent transaction, the output index, the value and the script type. The
buyer uses the described values to check that the seller pays its share of the miner fee and does
not take more change than it is due. How the fees are shared is described in
[`../../bsq-swap-fee-handling.md`](../../bsq-swap-fee-handling.md).

Both parties apply the funding script rule below. The seller builds the transaction
itself from the buyer's input descriptions, so the buyer's inputs are bound to their descriptions
by construction. The seller's check of the buyer's signatures is specified in
[`bsq-swap-buyer-signatures.md`](bsq-swap-buyer-signatures.md).

## Funding inputs for both parties

Every buyer BSQ input and seller BTC input must spend a native P2WPKH output. Each party checks
the script of the referenced parent output before signing. A transaction with even one other input
type is ineligible. The buyer completes a P2WPKH input by adding its witness, which preserves the
transaction ID the seller already monitors.

Wallet selection, fee estimates and offer funding checks use only eligible outputs. The buyer
needs spendable BSQ recognized by the DAO. The seller needs selectable BTC. A wallet with mixed
output types can trade up to the amount its eligible outputs cover, including fees. Payout and
change addresses follow the existing swap address rules.

## Security invariant

Before the buyer signs, each seller input of the transaction must spend exactly the output that the
matching description names: the same parent transaction ID and the same output index, in the order
of the descriptions. Every check that uses a seller input value or script type must use the output
that the input spends.

The buyer's own signature does not protect the buyer here. It commits to the outpoints of all
inputs, but not to the values of the seller's inputs. If a seller input could spend another output
than the described one, the seller could spend a smaller output of a parent transaction and describe
a larger output of the same transaction. The buyer would then accept seller change that is paid from
the miner fee, including the buyer's own fee share. The taker may choose a fee rate up to twice the
maker's local estimate, which makes the buyer's fee share larger when the buyer is the maker.

## Rules

- The parent transaction ID is computed from the described parent transaction and commits to its
  outputs. The value and script type of the described output are therefore those of the spent
  output once the input spends exactly the described outpoint.
- The transaction must have one seller input for each description, after the buyer's inputs.
- The transaction must not spend the same outpoint twice. Otherwise a description could be listed
  twice and its value counted twice.

## BSQ outputs as seller inputs

The seller must pay with BTC only. Before the buyer signs, no seller input may spend an output which
the buyer's DAO state holds as an unspent BSQ output. The buyer's DAO state must be ready and in
sync to evaluate this rule; otherwise the buyer rejects the request.

A seller input which spends a BSQ output changes how the DAO parses the swap transaction. Spending a
lockup output from the hard fork 3 height on (see
[`../dao/bond-lockup-spend.md`](../dao/bond-lockup-spend.md)), or an unlock output before its lock
time has passed, makes the whole transaction invalid for the DAO. All BSQ inputs of an invalid
transaction are burnt and none of its outputs becomes a BSQ output, so the buyer loses its BSQ
change.

The rule is evaluated on the output which the seller input spends, as required by the security
invariant above. A check of the described output alone could be bypassed by describing a BTC output
of the same parent transaction.

The seller may spend a native P2WPKH output of a BSQ transaction that the DAO classifies as BTC,
for example the BTC change of a transaction which paid a trade fee in BSQ.

The seller applies the same rule when it selects its BTC inputs, for the swap and for the estimate
of the funds it needs. It does not select an output which its DAO state holds as an unspent BSQ
output, for example BSQ sent to one of its BTC addresses. If its BTC wallet does not have enough BTC
besides such outputs, the seller has missing funds.

## Seller signatures

Before the buyer signs, each seller input must have an empty scriptSig and a witness with exactly
two items, a SIGHASH_ALL signature followed by the compressed public key. The signature must be
valid for the value and script of the spent P2WPKH output.

The buyer checks the witness form as well as the signature. A seller input which
the network rejects or does not relay leaves the buyer with a transaction which does not confirm. If
the seller can correct such an input later, it also gives the seller the same option as an unsigned
input.

These SIGHASH_ALL signatures cover the outpoints of all inputs and all outputs, but not the scripts
and witnesses of the buyer's inputs, so they stay valid when the buyer signs its own inputs.

The rule prevents the buyer from signing a transaction which is incomplete because of the seller's
inputs. It does not remove the seller's option to decide later whether the swap happens: an input of
a parent transaction which the seller has not published has the same effect, and the buyer cannot
detect it (see Not covered).

## Compatibility

Older peers can trade when all funding inputs spend native P2WPKH outputs. An updated peer
rejects legacy funding before it signs. Existing trade history uses the same persisted format.

A seller of an older version does not exclude BSQ outputs from its coin selection and can select a
BSQ output which its BTC wallet holds. The buyer rejects such a request instead of signing a
transaction which changes how the DAO parses the swap.

The buyer now also checks that its DAO state is ready and in sync when it processes the seller's
request.

## Not covered

- The buyer uses an SPV wallet and cannot verify that a seller input exists, is unspent and is
  confirmed. The seller can therefore delay or prevent the confirmation of the swap, for example
  with an input of a parent transaction which it has not published or which it replaces later. The
  buyer's wallet then shows a swap which does not confirm.
- An output which the DAO state does not hold yet, for example an output of a parent transaction
  which is not confirmed, is not detected as a BSQ output, neither by the buyer nor when the seller
  selects its inputs.
- The buyer commits the swap transaction to its wallet and sends it to the seller before the
  broadcast result is known, and a broadcast timeout counts as success. A transaction which the
  network rejects can therefore still complete the trade on the buyer side.
- The fee rate tolerance for the taker is not changed. The taker chooses the fee rate, and the maker
  accepts a rate between half and twice its own estimate
  (`MinerFeeValidation.checkBsqSwapMinerFeeRateIsInTolerance`). With the invariant above the seller cannot
  take back any part of the miner fee. A seller who takes the offer of a buyer can still make the
  buyer pay its share of the fee at up to twice the buyer's estimate, and this share grows with the
  size of the buyer's inputs and change output. The extra fee goes to the miners, and the seller
  pays its own share at the same rate. The tolerance lets traders with different fee estimates trade
  with each other, and a narrower one would reject takes which are accepted today, so a change is a
  decision of the maintainers and not part of this change.

# Fiat buyer payment-account validation

## Scope

This specification defines when a Bisq v1 BTC seller may rely on a fiat BTC buyer's payment account
and continue through deposit publication and settlement. It applies whether the buyer is maker or
taker.

Cryptocurrency trades do not use account-age witnesses and are outside these requirements.

## Offer-level witness data

An account-age witness hash carried by an offer is a preliminary availability hint. It lets a taker
estimate whether a maker may satisfy a trade limit before the maker's private payment-account data is
available.

The hash is not an authorization proof. By itself it does not establish that the witness belongs to
the offer owner, the account committed to the trade contract, or the account that will be used for
payment. A seller must not rely on the offer-carried hash at an irreversible protocol boundary.

## Authoritative buyer validation

For a fiat trade, the buyer must reveal the payment-account payload committed to the trade contract.
Before the seller records that reveal as validated, the seller must verify all of the following:

1. the revealed payload hashes to the buyer payload commitment in the contract;
2. the revealed payload is of the payment method the buyer stated in the contract (see
   [`revealed-payment-account-payment-method.md`](revealed-payment-account-payment-method.md));
3. the account-age witness is derived from the revealed payload and the buyer's trade public key;
4. the buyer's signature over the trade challenge is valid; and
5. the witness-derived trade limit at trade time is at least the negotiated trade amount.

Successful validation is persisted. Merely receiving or persisting a payment-account payload is not
equivalent to successful validation because the later witness check may fail.

A ban of the buyer or of the revealed account is not a part of the validation. It puts the trade on
hold instead, see [`trade-holds.md`](trade-holds.md).

## Deposit publication

Before the seller broadcasts the fiat deposit transaction, two independent prerequisites must have
completed:

- the buyer payment account has passed the authoritative validation above; and
- the buyer has received the deposit and delayed-payout transaction message, so the buyer retains the
  recovery transaction before funds are locked.

The buyer's acknowledgment counts as delivery even if it arrives during or after a retry.
Storage in the mailbox alone does not count as delivery.

The prerequisites may complete in either order. Completing either one must re-evaluate deposit
publication, but publication must remain blocked until both are persisted as complete. Repeated
messages and retries must not cause a second logical publication.

Deferred publication belongs to fiat trades only. A crypto deposit is published as soon as the
delayed-payout signature has been processed and the buyer has received the message with the deposit,
so a buyer account reveal must not trigger publication for a crypto trade.

Publication is single-flight per trade. The persisted trade phase advances only when the wallet
reports the broadcast result or has seen the deposit in the network, so it cannot express that a
broadcast is still pending. A second publication attempt that starts before that result arrived must
complete without broadcasting again, and the first attempt stays responsible for recording the
transaction on the trade. Requesting a second broadcast of a transaction that is already being
broadcast must never disturb the pending broadcast; otherwise the transaction can reach the
blockchain while the trade keeps no record of it.

The seller must persist the finalized deposit transaction before publication can be deferred. If the
seller restarts while either prerequisite is still pending, it must restore the exact transaction,
resume delivery of the deposit and delayed-payout transaction message when necessary, and
idempotently re-evaluate publication. A stored buyer-account reveal must be processed through the
same validation path as a directly delivered reveal. Restart recovery must not depend on the buyer
resending a reveal that the seller already received. A successful acknowledgment from the seller
for that reveal ends the buyer's retries. An acknowledgment of another message cannot end them.

The buyer receives a fully signed deposit transaction as part of this exchange. A modified client
can broadcast it at any time. An unmodified client broadcasts it too: the buyer adds it to its
wallet as a pending transaction when it accepts the message, and the wallet broadcasts its pending
transactions when it connects at the next start of the application. A seller which refuses the
buyer's account therefore does not keep the deposit from being published
(`trade-buyer-pending-deposit-rebroadcast`). Its node watches for that, see rule 5 of
[`trade-holds.md`](trade-holds.md). The seller therefore must also enforce the validation state at
settlement; delayed seller publication alone is defense in depth, not the complete authorization
boundary.

## Settlement gates

For a fiat trade, the seller must fail closed if buyer account validation is absent before either of
these transitions:

- accepting the buyer's payment-started message; or
- signing and broadcasting the normal payout transaction after the seller confirms receipt.

For a trade persisted by an older release without an explicit validation result, the seller may
reconstruct the result from the persisted revealed payload and the original trade-time witness
evidence. Reconstruction must perform the same payload-to-witness binding, signature, and trade-limit
checks. The absence of the newly introduced marker alone must not block an in-progress trade after an
upgrade. A missing reveal or invalid evidence remains a hard failure.

A ban does not change the result of the validation, also if it comes after the reveal. While it
applies, the hold keeps the seller from publishing the deposit and from confirming the payment.

## Security rationale

Without these gates, a malicious BTC buyer can omit the reveal message and bypass the seller's real
account-age and banned-account checks. A buyer who is also an offer maker can additionally place a
borrowed public witness hash in an offer so the preliminary offer filter appears to pass. Mandatory
validation of the revealed, contract-bound account closes both paths.

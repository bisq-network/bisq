# Trade fee rate

## Scope

Who sets the trade fees of makers and takers, and which fee a node expects from a fee transaction of a Bisq
v1 trade. Not covered:

- When a node checks a fee transaction and what it does with the result, see
  [`../offer/take-offer-preconditions.md`](../offer/take-offer-preconditions.md), section "Maker fee
  transaction", and [`../offer/own-offer-fee-check.md`](../offer/own-offer-fee-check.md).
- The outputs of a fee transaction in BSQ, see [`bsq-trade-fee-tx.md`](bsq-trade-fee-tx.md).
- Who receives a trade fee in BTC, see
  [`../../burningman/btc-fee-receiver-routing.md`](../../burningman/btc-fee-receiver-routing.md).

## Rules

1. Only the DAO sets the trade fees. It has a fee rate and a minimum fee for each of: maker fee in BTC, maker
   fee in BSQ, taker fee in BTC, taker fee in BSQ. The rate is an amount for each 1 BTC of the trade amount.
   Neither a message of the network nor a setting of the node changes a fee.
2. The fee of a trade is the rate times the trade amount, and at least the minimum fee.
3. Who creates a fee transaction or a BSQ swap uses the values of the DAO at the current block height.
4. Who checks a fee transaction uses the values of the DAO at the block height of the payment: the block which
   holds the transaction, or the current block if it is not confirmed yet. If the fee was lower 2016 blocks
   before, the lower fee counts.
5. A fee transaction passes if it pays more than 50% of the fee of rule 4.
6. The block height which an offer states as the height of its creation, and the lock time of a trade, do not
   count for rule 4.

## Reasons

- Rule 1: the filter held its own fee rates, which came before the ones of the DAO. The holders of the
  filter keys could change the trade fees at any time and without a vote.
- Rule 4, height of the payment: who pays does it at the rate of the time of the payment, and an offer can
  stay open for months. The fee transaction of a cloned offer is the one of its first offer.
- Rule 4, 2016 blocks before: a fee transaction can get confirmed after the DAO has changed the fee. Bitcoin
  nodes drop a transaction which stays unconfirmed for 2 weeks. A cycle of the DAO on mainnet has 4680 blocks,
  so the fee changes at most once in that time.
- Rule 5: the DAO changes a rate by 15 to 20% in most cases, so a fee also passes if the DAO state of the
  one who paid it was behind. A vote can change a rate by up to the factor 5, so the 50% alone do not cover
  each change.
- Rule 6: the fee which a node expects must not depend on a value which comes from the one who pays it.

## Compatibility

Earlier versions use the rates of the filter if it has any. A filter which the filter window of this version
publishes has no rates, so earlier versions then use the ones of the DAO as well. Until then each node compares
the fees of the other one with its own rates, so two nodes can trade only while these rates are close to the
ones of the DAO:

- A fee transaction has to pay more than 50% of the fee, see rule 5. This also holds for the fee of an open offer
  which an earlier version paid at a rate of the filter.
- A taker states the taker fee in the take request. The maker refuses the request if it differs from the fee at
  their own rate by more than the factor 1.5.
- The request for a BSQ swap also states the maker fee. It must not differ by more than the factor 2.

# Dust limit of the payouts of a BSQ swap

## Scope

The payout which each trader of a BSQ swap gets in the swap transaction, as maker and as taker: the BSQ
payout of the seller of BTC and the BTC payout of the buyer of BTC. When a taker refuses a take for
amounts which give no valid payout is specified in "Trade amount" in
[`../offer/take-offer-preconditions.md`](../offer/take-offer-preconditions.md).

## Rules

The dust limit is the smallest output which the network relays: 546 satoshi, which is 5.46 BSQ.

1. The seller refuses the swap if its BSQ payout, the BSQ amount minus the seller's trade fee, is below the
   dust limit. It checks this when it has received the inputs of the buyer, before it signs.
2. The buyer refuses the swap if its BTC payout, the BTC amount minus the buyer's share of the miner fee, is
   below the dust limit. It checks this when it has selected its BSQ inputs, before it reserves an
   address and before it sends its inputs to the seller.
3. A refusal fails the swap. No transaction is signed.

## Reasons

- The network does not relay a transaction with an output below the dust limit, so such a swap cannot
  complete. A negative payout cannot be built at all.
- Rule 2: the buyer pays its miner fee from its BTC payout, and the fee grows with the number of its BSQ
  inputs. So the payout is known only when the inputs are selected. Before, only the seller checked its
  payout. A buyer with a payout below dust sent its BSQ inputs to the seller and signed a transaction which
  the network rejects.

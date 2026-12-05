# Take offer preconditions

## Scope

What the node of a taker checks before it starts to take an offer, for Bisq v1 offers and for BSQ swap
offers. "Before it starts" means: before the node asks the maker whether the offer is available, and
before it creates a trade or a transaction. This document covers the checks of the desktop application
and the checks which the node makes for every take. Which of them the API makes is not covered here.

The answers of the maker are covered by [`take-offer-refusals.md`](take-offer-refusals.md).

## Principle

The desktop application tells the user the reason of a refusal in the take offer screen or in a popup. A
refused take starts nothing: no trade is created and the maker is not asked. One refusal comes after the
maker was asked: the second check of rule 1 of the offer and the wallet, which the node makes when the
maker has answered.

## Trade amount

1. A node refuses to take a BSQ swap offer if
   - the minimum amount or the amount of the offer is not positive, or the minimum amount is above the amount
     of the offer;
   - the trade amount is not positive, is below the dust limit or the minimum amount, or is above the amount
     of the offer;
   - the price of the offer is not positive, or the trade amount at that price does not give a positive BSQ
     trade amount;
   - the BSQ payout of the seller or the BTC payout of the buyer is below the dust limit. If the taker is
     the buyer, its payout is the one with the BSQ inputs which its wallet selects. If the taker is the
     seller, the payout of the maker depends on the inputs of the maker: the taker estimates it with the
     smallest transaction of a buyer, one BSQ input without change. The traders check their own payouts in
     the swap again, see [`../trade/bsq-swap-payout-dust.md`](../trade/bsq-swap-payout-dust.md).
2. The desktop application does not let the user confirm such an amount or an amount above the trade limit
   of BSQ swaps, or it refuses the take with a warning.

## Offer and wallet

1. A node refuses to take an offer which it has used in a trade before, in whatever state that trade is.
   It checks this before it asks the maker, and again when the maker has answered that the offer is
   available, before it creates the trade. The second check also refuses the take if another take has
   created a trade for the offer since this take has started, also if that trade is a BSQ swap which has
   not completed. A node stores the trade of a BSQ swap only when the swap has completed. Both checks
   count a BSQ swap of the offer which has not failed from the moment when the node creates it, until the
   node restarts.
2. A node refuses to take an offer while the BTC wallet or the BSQ wallet holds more than 20 unconfirmed
   transactions. Transactions with a lock time are not counted.
3. A node refuses to take a Bisq v1 offer with a price relative to the market price while it has no recent
   market price for the currency of the offer.
4. A node refuses to take an offer while the wallet does not hold the funds for the take. For a Bisq v1
   offer these are the BTC for the security deposit, for the mining fees, for the trade fee if it is paid
   in BTC, and for the trade amount if the taker sells BTC. A trade fee in BSQ is credited against the
   mining fees, up to the mining fee of the fee transaction, as the BSQ which that transaction burns pays
   for its mining fee, up to the amount of the fee, see
   [`../trade/bsq-trade-fee-tx.md`](../trade/bsq-trade-fee-tx.md).
   For a BSQ swap the wallet must be able to select the inputs for the requested amount and fees. The
   seller's mining fee depends on the number and type of BTC inputs. If selection reports a shortfall,
   the take is refused even when the balance covers the estimated fee. The desktop application lets the
   user take the offer only when the funds are there. For a Bisq v1 offer a node counts the BTC which the
   fee transaction of the take can spend:
   - when the user pays from the wallet: the available balance of the BTC wallet. The funds of the address
     which the wallet holds reserved for the offer do not count;
   - when the user of the desktop application pays to the address which the take offer screen shows:
     the balance of that address.

## Reasons

- Trade amount, rule 1: no external price feed gives a price for BSQ, so the price of a BSQ swap offer is not
  checked against a market price. Without these checks a node started a swap for an amount which gives no
  valid payout, and the swap failed in the trade protocol after the taker had asked the maker.
- Offer and wallet, rule 1, second check: two takes of one offer can wait for the answer of the maker at
  the same time, for example two API requests. Both have passed the first check. The node created a trade
  for each answer. The second trade had the ID of the first one and reset its trade protocol. The list of
  the trades of a node does not show a BSQ swap before it has completed, so the second check does not
  rely on that list alone.
- Offer and wallet, rule 1, BSQ swap: the first check did not see a BSQ swap which had not completed. A
  take which started while the swap of an earlier take of the offer was on its way asked the maker. A
  maker which has accepted the request of the earlier swap holds the offer reserved for a limited time
  and answers that the offer is taken while it does. If the maker answered that the offer was available
  while the earlier swap was still on its way, the node created a second trade, which ended the trade
  protocol of the earlier swap.
- Offer and wallet, rule 4, funds of the address of the offer: the desktop application counted the
  available balance and the balance of the address which it shows for the offer together, when the user
  paid from the wallet. A user who had sent a part of the funds to that address and paid the rest from
  the wallet passed the check, and the fee transaction then failed for lack of funds. The create offer
  screen counted the same way and counts as the take offer screen now.

## Known gaps

- A BSQ swap which neither completes nor fails keeps its offer refused by rule 1 of the offer and the
  wallet until the node restarts. It is not defined when such a swap has ended.
- Rule 1 of the offer and the wallet does not hold for a BSQ swap which has failed. A node keeps no
  trade of such a swap, and its offer can be taken again. Whether the node has to refuse that take or
  the rule has to except it is not decided.

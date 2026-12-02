# Offer book admission

## Scope

Which offers of the network a node presents to its user as offers to take. In the desktop application
these are the offers of the offer book, of the offer book chart and of the spread view of the market
view. Whether the user can take a presented offer, for example with one of their payment accounts, is
not covered here.

## Rules

1. A node presents an offer of the network only if all of the following hold:
   - The price is within the bounds. For an offer with a price relative to the market price, the
     distance to the market price is at most 26.25%. For an offer with a fixed price, the price differs
     by at most 26.25% from the market price. The fixed price is checked only if the price feed has a
     recent price for the currency.
   - The amount is not above the trade limit of the payment method of the offer. The trade limit
     follows the maximum trade limit which the DAO sets, which is capped at 0.5 BTC, see
     [`../../trade-limits.md`](../../trade-limits.md).
   - The ID of the offer is not banned by the filter.
   - The address of the maker is not banned from trading, neither by the filter nor by the deny list
     which the application ships.
   - The maker has a Tor v3 address. This does not apply on regtest.
   - A BSQ swap offer carries a valid proof of work: of a version which the filter enables, with the
     difficulty of the filter. Without a filter the proof of work is not checked.
2. The rule applies to all offers, also to the offers of the user. The user sees and manages their own
   offers in the portfolio, whatever the rule says.
3. The desktop application applies the rule when an offer arrives and each time it builds the list of
   offers, for example when the offer book is opened. An offer which is not admitted when it arrives
   stays out of the list until the list is built again.
4. While an offer is in the list of the desktop application:
   - an offer whose price has left the bounds is removed with the next update of the market prices;
   - a BSQ swap offer whose proof of work is no longer valid is removed when the filter changes;
   - an offer whose amount is above the trade limit after the DAO has lowered the limit stays in the
     list until the list is built again;
   - an offer whose ID or maker gets banned stays in the list until the list is built again. The user
     cannot take it: it is shown dimmed and a click explains the reason.

## Trust model

The maker chooses every field of an offer. The node of an honest maker refuses to publish an offer with
a price more than 27.5% from the market price, and it creates the proof of work of a BSQ swap offer. A
modified node publishes any offer, and the network relays it. So the node of the taker has to decide
which offers it presents.

## Reasons

- Price bounds: a price far from the market price is a mistake of the maker or a lure for a taker who
  does not compare the price, such as a trading bot. The bound is 5% above the largest price distance of
  25% which a user can set, so that offers are not dropped while the market is volatile.
- Proof of work: a BSQ swap offer costs its maker no fee. The proof of work limits how many of them a
  maker can publish.
- One rule: the list of offers is the only place where a user or a program learns about offers. An offer
  which is dropped when the list is built, but presented when it arrives, is presented by chance.
- Trade limit: the node of an honest maker does not place an offer above the trade limit of its payment
  method. The offer book of the desktop application hid such an offer by a filter of its own, and the API
  by a check of its own. The chart and the spread view showed it.

## Known gaps

- A fixed price is not checked for a currency without a recent price from the price feed. This holds for
  BSQ as long as the price providers deliver no BSQ price: a BSQ offer with a fixed price is admitted at
  any price.
- The BSQ offer book and the chart of the desktop application hide BSQ offers by another rule, the price
  range of [`bsq-offer-price-range.md`](bsq-offer-price-range.md). The price range is a display filter
  and not a check: any peer can move its reference price with invented trade statistics, so it does not
  stop an offer at a bad price from a peer who does that.
- Between two updates of the market prices the list of the desktop application can hold an offer whose
  price has left the bounds.

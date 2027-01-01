# Offer book admission

## Scope

Which offers of the network a node presents to its user as offers to take. In the desktop application
these are the offers of the offer book, of the offer book chart and of the spread view of the market
view. In the API these are the offers which `getoffers`, `getbsqswapoffers`, `getoffer`,
`getbsqswapoffer` and `getoffercategory` return, and the offers which `takeoffer` takes. Whether the
user can take a presented offer, for example with one of their payment accounts, is not covered here.

## Rules

1. A node presents an offer of the network only if all of the following hold:
   - The price is within the bounds. For an offer with a price relative to the market price, the
     distance to the market price is at most 26.25%. For an offer with a fixed price, the price is
     positive and its volume for both the amount and the minimum amount is representable; if the price
     feed has a recent price for the currency, the price also differs by at most 26.25% from the
     market price.
   - The amount and the minimum amount are positive, the minimum amount is not above the amount, and
     the amount is not above the trade limit of the payment method of the offer. The trade limit
     follows the maximum trade limit which the DAO sets, which is capped at 0.5 BTC, see
     [`../../trade-limits.md`](../../trade-limits.md).
   - The ID of the offer is not banned, neither by the filter nor by the deny list which the application
     ships. The bans of the deny list count unless the user has rejected them, see
     [`../application/security-advisory-effects.md`](../application/security-advisory-effects.md).
   - The address of the maker is not banned from trading, neither by these two sources nor by an entry
     of a trade security advisory which the user has accepted.
   - The maker has a Tor v3 address. This does not apply on regtest.

   The proof of work which a BSQ swap offer carries is not checked.
2. The rule applies to all offers, also to the offers of the user. The user sees and manages their own
   offers in the portfolio, whatever the rule says.
3. The desktop application applies the rule when an offer arrives and each time it builds the list of
   offers. It rebuilds the list when the offer book opens, when the effective DAO trade limit changes
   and when the filter, a security advisory or a decision of the user about the security advisories or the deny list changes.
   A lower limit removes offers above it, and a new ban removes the offers which it bans. A higher limit
   or a lifted ban restores offers that now meet all admission rules.
4. An offer in the list of the desktop application whose price has left the bounds is removed with the
   next update of the market prices.
5. The API applies rule 1 at every request, to every offer which it lists or looks up for the requests
   named in the scope. `getoffers` lists the offers of the user among the others, so the rule hides such
   an offer there as well. An offer which does not pass is not listed, and a request for it is answered
   as if the offer did not exist, with "not found". This includes `takeoffer`, which applies the rule once
   more to the offer of its request before the take starts, see rule 8 of the maker fee transaction in
   [`take-offer-preconditions.md`](take-offer-preconditions.md). A request which names the offer by its ID
   and its payload hash gets that offer only if it passes, see
   [`offer-book-offer-id.md`](offer-book-offer-id.md). Which offers with the ID count for a request which
   names the offer by its ID only is defined there as well. The requests for the user's own offers, such
   as `getmyoffers`, are not affected. They answer from the open offers of the user, also for a BSQ swap
   offer, so they include an offer which the node does not publish at the moment, for example while it
   starts no new trades, and they say whether the offer is activated. `getbsqswapoffer` returns a BSQ
   swap offer only: for the ID of a Bisq v1 offer which passes it answers with an error which says that
   the offer is no BSQ offer.

   For the ID of an offer of the user the answers differ, whether the offer passes or not:
   - `getoffer` without a payload hash returns an open offer of the user, also a deactivated one, as the
     user manages their offers with this request;
   - the other requests for an offer to take, such as `takeoffer`, `getbsqswapoffer` and `getoffer` with
     a payload hash, answer that the user cannot take their own offer, if the node holds the offer among
     the offers of the network.

## Trust model

The maker chooses every field of an offer. The node of an honest maker refuses to publish an offer with
a price more than 27.5% from the market price. A modified node publishes any offer, and the network relays it. So the node of the taker has to decide
which offers it presents.

## Reasons

- Price bounds: a price far from the market price is a mistake of the maker or a lure for a taker who
  does not compare the price, such as a trading bot. The bound is 5% above the largest price distance of
  25% which a user can set, so that offers are not dropped while the market is volatile.
- No proof of work: a BSQ swap offer costs its maker no fee. A proof of work with a difficulty and a
  version from the filter could make it costly to have many of them presented. Only the list of offers
  checked it, the network stored and relayed an offer without a valid proof all the same. The limit was
  not needed and depended on a setting of the filter, so it was removed. No rule limits the number of
  BSQ swap offers of one maker. As for all offers, the network limits the messages of each connection,
  and an offer expires 9 minutes after the node of its maker last refreshed it. The payload of a BSQ
  swap offer still requires a proof of work: the node of an honest maker mints it without difficulty.
  Older versions check it against the filter and accept it as long as the filter has no proof of work
  settings.
- One rule: the list of offers is the only place where a user or a program learns about offers. An offer
  which is dropped when the list is built, but presented when it arrives, is presented by chance.
- Trade limit and amount bounds: the node of an honest maker does not place an offer above the trade
  limit of its payment method, with a non-positive amount or fixed price, with a minimum amount above
  the amount, or with a volume that overflows. The offer book of the desktop application hid offers
  above the trade limit by a filter of its own, and the API by a check of its own. The chart and the
  spread view showed them. Non-positive values, inverted ranges, and overflowing volumes cannot be
  priced or taken and would otherwise break offer-book display and API listings.
- Rule 5: the rule was part of the desktop application only. The API listed and took offers which the
  desktop application never shows, for example an offer to buy BTC far below the market price. A program
  which trades through the API has no user who looks at the price. "Not found" is the answer because the
  offer is not part of the offer book: a refusal with a reason would let an offer which is not admitted
  stand in the way of an admitted offer with the same ID.

## Open decisions

- `api-bsq-offer-price-range`: whether the API also hides the BSQ offers which the price range of the
  desktop application hides. It would present the same BSQ offers as the desktop application. It needs a
  way for an API client to set the factor of the range and to learn that the range hides offers. Until
  it is decided, the API does not apply the range, as
  [`bsq-offer-price-range.md`](bsq-offer-price-range.md) states.

## Known gaps

- A fixed price is not checked against a market price for a currency without a recent price from the
  price feed. This holds for BSQ as long as the price providers deliver no BSQ price: a BSQ offer with a
  fixed price is admitted at any positive price whose volume is representable.
- The BSQ offer book and the chart of the desktop application hide BSQ offers by another rule, the price
  range of [`bsq-offer-price-range.md`](bsq-offer-price-range.md). The API does not apply that rule, so it
  lists and takes a BSQ offer which the desktop application hides. The price range is a display filter
  and not a check: any peer can move its reference price with invented trade statistics, so it does not
  stop an offer at a bad price from a peer who does that. The user of the desktop application sets the
  factor of the range in the preferences and gets a hint when the range hides every offer. The API has
  neither: a moved reference price would hide the BSQ offers of one side from an API client without a
  reason, and the client could not turn the range off. A program which takes BSQ offers through the API
  has to check the price of the offer in its listing. The take names the offer of the listing by its
  payload hash, see [`offer-book-offer-id.md`](offer-book-offer-id.md). See the open decision
  `api-bsq-offer-price-range`.
- Between two updates of the market prices the list of the desktop application can hold an offer whose
  price has left the bounds.

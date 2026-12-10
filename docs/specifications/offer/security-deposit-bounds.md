# Security deposit bounds

## Scope

The bounds of the two security deposits of a Bisq v1 offer, and which node checks them. A BSQ swap has no
security deposits.

## The deposits of an offer

An offer states the security deposit of the BTC buyer and the security deposit of the BTC seller. The
maker sets both when the offer is created, and they stay as they are for the lifetime of the offer, also
when the node of the maker is updated to a version with other bounds. The taker pays the deposit of
their side into the deposit transaction of the trade. The deposits are the same for every trade amount
within the range of the offer.

## Rules

1. The node of a maker sets both deposits to the same percentage of the offer amount, which is the
   maximum amount of an offer with an amount range. The maker chooses the percentage between 15% and 50%.
   The result is rounded to a whole satoshi, half a satoshi up, and is at least 0.0003 BTC.
2. A node refuses to take an offer if one of the deposits is below 0.0003 BTC. A trade does not start if
   one of the deposits is below 15% of the trade amount. The nodes of the maker and of the taker both
   check this.
3. A node refuses to take an offer if one of the deposits is above the maximum for the offer. The maximum
   is 50% of the offer amount, rounded as in rule 1, or 0.006 BTC if that is more.
4. The node of the taker applies rules 2 and 3 to both deposits, although the taker pays only one of
   them:
   - before the take, the minimum of 0.0003 BTC of rule 2 and the maximum of rule 3: the offer book of
     the desktop application shows the offer dimmed and a click explains the reason. The API refuses
     `getoffer` and `takeoffer` with the reason `HAS_INVALID_SECURITY_DEPOSIT` or
     `HAS_EXCESSIVE_SECURITY_DEPOSIT`. The offer lists of the API hold such an offer, like other offers
     which the user cannot take;
   - when the trade starts, before the node creates a transaction: both again, and the 15% of rule 2.
     The percentage depends on the trade amount, and neither the desktop application nor the API checks
     it before the take. The node has asked the maker and has created the trade by then, and the trade
     fails with its first tasks. An offer which an unmodified node has created since v1.2.5 (January
     2020) passes the percentage for every trade amount, by rule 1. For older offers see the section
     about compatibility.
5. The node of the maker applies rules 2 and 3 to both deposits of its offer when a trade starts, before
   it creates a transaction. A trade of an offer with a deposit out of the bounds fails with the first
   tasks of the trade protocol of the maker.

## Trust model

The maker chooses the deposits, and a modified node can publish an offer with any values. The network
relays the offer without checking them. The deposit which the taker pays is locked in the deposit
transaction until the trade ends. A maker who does not cooperate keeps it locked until mediation or
arbitration ends the trade.

A user of the desktop application sees the deposit before they fund the trade. A program which takes
offers through the API takes what the offer states.

## Reasons

- Rule 3: without a maximum, an offer for a small amount can ask for a deposit as high as the balance of
  the taker, and a taker who does not compare the deposit with the amount locks it.
- 0.006 BTC in rule 3: the minimum deposit of rule 1 was higher in earlier versions: 0.006 BTC from
  v1.2.5 until v1.6.0, and 0.001 BTC after that until early 2025. An offer for a small amount from that
  time carries a deposit above 50% of its amount, and it can still be open.
- Both deposits in rule 4: the node of a maker keeps both within the bounds, so an offer with one deposit
  outside does not come from such a node.
- Rule 5: the node of a maker keeps the deposits within the bounds, so an offer outside of them comes from
  an early version or from a modified node. With the same check on both sides no trade relies on the
  check of the other node, also not on a taker of an earlier version which does not apply rule 3. The
  check is cheap, and the maker learns from the first trade which fails that the offer cannot be traded.

## Compatibility

- Every offer which an unmodified node has created since v0.9.5 (March 2019) passes rule 3. Since that
  version the deposits are a percentage of the offer amount, the highest percentage was never above 50%,
  and the minimum was never above 0.006 BTC.
- Before v0.9.5 the maker chose the deposit of the buyer as an amount of up to 0.05 BTC. Such an offer
  with a deposit above the maximum of rule 3 can no longer be taken by a node with this rule, and the
  node of its maker does not trade it with this rule either. Its maker has to create it again. The second
  part of rule 2 already limits the amount at which such an offer can be taken.
- From v0.9.5 until v1.2.5 the lowest percentage of rule 1 was below 15%. The second part of rule 2
  limits the amount at which an offer with such a deposit can be taken as well.
- A node with an earlier version does not apply rule 3, neither as taker nor as maker. A trade of a taker
  with an earlier version fails at the node of a maker with this rule if a deposit is above the maximum.

## Known gaps

- The deposits do not depend on the trade amount. The maximum of rule 3 relates to the maximum amount of
  the offer, so a taker who takes the minimum amount of an offer with a wide amount range pays a deposit
  which is a multiple of the trade amount. An offer for 0.0001 to 0.5 BTC can ask for 0.25 BTC. A maximum
  relative to the trade amount would refuse such takes of offers from unmodified nodes, so it is not
  applied. A taker who does not accept that has to compare the deposit of an offer with the amount they
  take.
- For an offer amount below 0.012 BTC the maximum is 0.006 BTC, up to 60 times the smallest offer amount.
  A lower value would refuse offers from the versions named above.

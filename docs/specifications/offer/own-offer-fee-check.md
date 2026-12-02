# Fee check of own offers

## Scope

The check which the node of a maker makes of the maker fee transaction of its own open Bisq v1 offers, and
when its result deactivates an offer. The check of a maker fee transaction before a take is specified in
[`take-offer-preconditions.md`](take-offer-preconditions.md), section "Maker fee transaction". Both checks ask
the block explorers in the same way and share the limit of 5 lookups on their way.

## Results of a lookup

1. A lookup asks the block explorers in turn until one answers with the transaction. The result is "BTC fee
   tx not found" only if every block explorer has answered that it does not know the transaction. If one of
   them did not answer, answered with another error, or could not be asked, the result is "could not reach a
   block explorer". This holds for the check of an own offer, for the check before a take and for the check
   of the taker fee transaction in the trade view.

## Rules

1. On mainnet the node checks the maker fee transaction of each own Bisq v1 offer which is available and has
   not been checked yet. It starts the check at an update of the price feed, not before the chain has one
   block more than when the offer was created. The check needs no market price: the node also checks an
   offer in a currency for which the price feed has no price. A BSQ swap offer has no maker fee
   transaction.
2. A result which passes ends the checks of the offer while it stays active.
3. A result which says that the transaction is not valid deactivates the offer and shows a notice with the
   result: for example a transaction which no block explorer knows, a fee which is too low, or an unknown
   receiver of the fee. The node checks the offer again when the user activates it. Such a result for an
   offer which is not available any more when the result comes, for example because a taker has reserved
   it or the user has deactivated it, changes nothing: the node checks the offer again once it is
   available.
4. A result which gives no verdict on the transaction leaves the offer active and unchecked: no block
   explorer was reached (rule 1 of "Results of a lookup"), or the node could not evaluate the answer. The
   node checks the offer again at an update of the price feed which comes at least 10 minutes after the
   start of the last check.
5. The node makes at most one check of an offer at a time. A result for an offer which the user has removed
   or edited in the meantime is dropped. An edited offer is checked as a new one.
6. The node starts a check of an own offer only while fewer than 3 lookups are on their way. Of the 5
   lookups which may be on their way, 2 stay free for the checks before a take and in the trade view.
7. A taker refuses the offer also on a result without a verdict, see
   [`take-offer-preconditions.md`](take-offer-preconditions.md).

## Reasons

- Rule 1, market price: the node made the check together with the check of the trigger price of the offer,
  and only for offers in a currency for which the price feed had a price. An offer with a fixed price in
  another currency stayed unchecked for as long as the price feed had no price for its currency.
- Rule 4: the node of the maker created the fee transaction itself. An outage of the block explorers, or an
  answer which the node cannot evaluate, says nothing against the transaction. Such a result deactivated
  every own offer, and the user had to activate each one by hand. A node which runs without a user, such as
  the daemon of the API, lost its offers until someone noticed.
- Rule 4, delay: a lookup during an outage can take minutes, and the price feed updates about every minute.
  Without the delay a node would ask the block explorers for each of its offers at every update for as long
  as the outage lasts.
- Rule 3, offer not available: a lookup can take minutes. A result which came while a taker had reserved
  the offer deactivated it in the middle of the take, and a result for a removed or edited offer changed
  the state of an offer which the node did not hold any more.
- Rule 5: before, every update of the price feed started another lookup for an offer whose check had not
  answered yet.
- Rule 6: the checks of the own offers do not take all lookups, so that the other checks of the node can be
  made.

## Known gaps

- An own offer whose fee transaction the node can never evaluate stays active and is checked again every
  10 minutes. Takers refuse it.
- The trade view offers to open a support ticket also when the check of the taker fee transaction reached no
  block explorer.

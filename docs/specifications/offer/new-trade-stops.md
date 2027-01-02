# New trade stops

## Scope

What a node does while it must not start new trades: which actions it refuses, at which step, and
which trades continue.

## Rules

1. A node stops new trades while:
   - the network filter or an accepted software security advisory requires a newer version for trading than its
     own, see [`../application/security-advisory-effects.md`](../application/security-advisory-effects.md),
   - an accepted software security advisory stops trading on all versions, or
   - entries of a security advisory wait for an answer. Then it stops only the trades which these entries
     pause, for example only BSQ swaps, see rule 18 of
     [`../application/security-advisory-decisions.md`](../application/security-advisory-decisions.md).
2. While new trades are stopped, the node:
   - neither publishes its offers nor extends their lifetime, so they leave the offer book of other
     nodes when their lifetime ends,
   - refuses to create an offer, for a Bisq v1 offer before it creates the maker fee transaction. The
     desktop application names the reason when the user starts to create, duplicate or clone an
     offer. If the stop begins when the maker fee transaction is already created, the node keeps the
     offer without publishing it, and the desktop application says so,
   - refuses to activate a deactivated offer, but keeps an offer available when the user cancels
     editing it, unless a clone of the offer which shares its maker fee, payment method and
     currencies was activated meanwhile,
   - applies an edit of an available offer, which stays available without being published,
   - applies an edit through the API which enables a deactivated offer, but refuses to activate the
     offer, so that it stays deactivated and the client receives the refusal as an error,
   - does not take offers. It checks this before it asks the maker, and again when the maker has
     answered that the offer is available, before it creates the trade. The desktop application
     names the reason at the offer. A pause neither hides nor reveals an offer of its offer book.
     With the setting to show only the offers which match the accounts of the user, an offer stays
     hidden if the maker ignores the user or the trade limit of the maker or of the user is too low,
   - answers the availability requests of takers that it starts no new trades,
   - fails a new trade at the first step of the trade protocol, as maker and as taker, and as taker
     again before it publishes its fee.
3. A Bisq v1 trade which has passed the first step of the trade protocol continues, unless it is on
   hold. A BSQ swap fails if the node has not signed it yet. Both are defined in
   [`../trade/trade-holds.md`](../trade/trade-holds.md).
4. When a stop or pause ends for a kind of trades, the node publishes its open offers of this kind
   again at once. At the start, it takes the security advisories and the network filter which it holds into
   account before it publishes its offers.
5. While the network filter or an accepted software security advisory stops BSQ swaps, rules 2 to 4 apply to
   the BSQ swap offers and BSQ swaps of the node, as maker and as taker.
6. When the node refuses a request of the API because of a stop of rule 1 or rule 5, the answer names
   the stop. For that, each reason of a stop which the node reports as a text has one line, in every
   language.

## Reasons

- Rule 2, maker fee: the offer book refuses an offer only after the maker fee transaction is
  published. The maker would pay the fee for an offer which is never published. For the same reason
  the node keeps an offer whose fee is paid when the stop begins, and rule 4 publishes it.
- Rule 2, availability requests: the taker would otherwise start a trade which the maker fails at its
  first step, and would learn it only from the timeout of the trade protocol. Earlier versions do not
  know this answer and show an error without the reason.
- Rule 2, taking: a stop can begin while the maker is asked, for example when a security advisory arrives.
  The first step of the trade would fail when the node has already created the trade. A Bisq v1 trade
  would stay with an error, and the node could not take its offer again after the stop, see
  [`take-offer-preconditions.md`](take-offer-preconditions.md).
- Rule 2, activation: the node activates a BSQ swap offer for which the wallet lacks the funds
  without publishing it, and publishes it once the funds arrive. During a stop its activation is
  refused as for any other offer, so that the user learns about the stop.
- Rule 2, editing: the node takes an offer from the offer book while the user edits it. Cancelling
  restores the offer, which rule 4 publishes again. Of the clones which share a maker fee, payment
  method and currencies only one can be available, as at an activation.
- Rule 2, API: an edit which enables a deactivated offer is an activation, so each check of an
  activation applies to it at any time, also the check that no clone which shares the maker fee,
  payment method and currencies is available. The node learns about some refusals only when it
  publishes the offer, so it applies the edit before. The client can enable the offer later without
  repeating the edit.
- Rule 3: the stop of BSQ swaps concerns no Bisq v1 trade.
- Rule 4: the offers have expired at the other nodes during the stop.
- Rule 5: each user decides about a stop of a security advisory, and the trade fails if the decisions of the
  traders differ. Earlier versions stopped BSQ swaps only as taker, so the BSQ swap offers of a
  maker stayed in the offer book and could be taken by nodes which did not stop them.
- Rule 6: the API passes on only the last line of a text which the node reports as an error. A reason
  of several lines would reach the client without the line which names the stop.

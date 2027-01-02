# Trade holds

## Scope

When a node takes no own step of a running Bisq v1 trade, which steps wait, and how the trade
continues. What stops new trades is defined in
[`../offer/new-trade-stops.md`](../offer/new-trade-stops.md).

## Rules

### When a trade is on hold

1. A trade is on hold while at least one of these reasons applies:
   - a ban concerns it: of the peer by its address in the contract, of the payment account of the
     peer, of the offer, the currency or the payment method. Until the trade has its contract, the
     address of the maker in the offer and the addresses of the messages of the peer which the node
     has accepted count as its address. Which bans count is defined in
     [`../application/security-advisory-effects.md`](../application/security-advisory-effects.md),
   - the network filter or an accepted software security advisory requires a newer version for trading than the
     one of the node, until the update,
   - an accepted software security advisory stops trading on all versions, until this stop ends,
   - an entry of a security advisory waits for an answer and pauses the trades of its kind, see rule 18 of
     [`../application/security-advisory-decisions.md`](../application/security-advisory-decisions.md).
2. A hold can begin at any step of the trade. A trade whose payout is published is not on hold.

### What waits

3. During a hold, the node takes no own step which moves the trade forward:
   - The steps of the take offer process after the taker fee is published wait: the next step of the
     taker after the publication of its fee, the answer to the deposit transaction of the taker, to
     the request to sign the delayed payout transaction, and to that signature. They continue if the
     hold ends before the take offer process times out, the step of the taker first. If that step
     fails at once, the node does not process a message which has waited with it. After the timeout
     they do not continue, and the trade fails without a deposit. The taker fee is then lost.
   - The seller of a fiat trade does not publish the deposit transaction. The trade shows the reason
     as its error, so the user can move it to the failed trades. The error goes when the hold ends,
     also if the language or the version of the application has changed meanwhile. It does not replace
     another error of the trade.
   - The buyer cannot report the payment, also not again. The node does not repeat a report which
     the seller has not confirmed.
   - The seller does not repeat the message with the deposit transaction and its payment account, if
     the buyer has not confirmed it. An altcoin trade then fails, as the seller does not publish the
     deposit without that confirmation. The buyer can still get the message from its mailbox and
     publish the deposit, so the node of the seller goes on to watch it.
   - The seller cannot confirm the payment, so the payout is not published.
   - The auto-confirmation of a payment in XMR does not confirm it.
   - The steps which the node repeats after a restart wait: the publication of the deposit
     transaction and the repeated report of the payment.
4. A trade which has not reached the fee of the taker is a new trade. The taker checks the stop of
   new trades again when it gets the answer of the maker, before it publishes its fee, and fails the
   trade.
5. The node processes what the peer has done also during a hold: the deposit and delayed payout
   transaction with the payment account of the seller, the payment account of the buyer, the report
   of the payment and the payout. It answers these messages as usual, and the buyer sends the seller
   its payment account. The node goes on to watch the deposit transaction and the payout
   transaction. The node of the seller watches the deposit from the moment at which it sends it to
   the buyer, also after the trade has failed, after a restart, and for a trade which the user has
   moved to the failed trades. Until the deposit is in a block, it counts as published only with the
   signatures which the seller has sent. Once the deposit is published, the node of the seller
   publishes the trade statistics, as after its own publication, and it moves such a trade
   back to the open trades, unless the wallet already knows its payout when the node starts. A trade
   which the user has moved after the publication of its deposit stays there. The node of the buyer
   moves no trade back, so the application tells a buyer who has signed for the deposit that the
   other trader can still publish it.
6. A dispute goes on during a hold: opening it, rejecting the result of a mediation, and the
   arbitration. The mediated payout waits if a ban of the peer, its payment account or the offer
   concerns the trade, if a newer version is required, or if trading is stopped on all versions:
   - The user cannot accept the result, and gets the reason. The node neither signs the payout nor
     stores the acceptance. The user can accept the result once the hold has ended.
   - If both traders have accepted the result before, the node does not publish the payout while the
     hold lasts, and publishes it at its end, by the rules of
     [`mediated-payout-finalization.md`](mediated-payout-finalization.md).
   - An entry of a security advisory which waits for an answer does not hold the mediated payout. The ban of a
     currency or payment method does not hold it either.
   - A payout which the peer publishes is processed, by rule 5.

   The ban of a dispute agent is no hold of the trade. It stops only what depends on this agent, see
   [`../dispute/suspended-dispute-agents.md`](../dispute/suspended-dispute-agents.md).
7. The trade shows the reason of the hold, and asks a buyer who has not reported the payment not to
   send it. Before the deposit is published, the desktop application has no step of the trade to
   show. The user then sees the hold in the details of the trade, and a seller whose deposit waits
   sees the reason as the error of the trade. During the hold, neither the application nor a paired
   phone notifies the buyer that the payment is due. A notification or popup of the application
   which asks for the payment and is open when the hold begins is closed, also if the application
   shows another trade at that time. If the deposit has confirmed meanwhile, or the hold has closed
   an open notification or popup of the application, the buyer is notified once the hold has ended
   only if the trade is still open and no dispute has been opened. The opening of a dispute also
   closes a notification or popup which asks for the payment, whichever trade the application shows
   at that time, as the payout can then go another way. During a hold the API refuses to confirm a
   payment, gives the reason and names the hold in the data of the trade.

### How a trade continues

8. When the hold ends, the node takes the steps which have waited. It takes no step for the user: a
   buyer reports the payment and a seller confirms it again.
   A trade which the user moves back from the failed trades continues in the same way if the hold has
   ended meanwhile.
9. The auto-confirmation starts again after the hold with all its checks. It does not start if the
   user has turned it off or accepted its stop, or if the trade has moved on.
10. A stored hold decides nothing: after a restart, the trade is on hold if the reason still applies.
    The node stores when each hold began and ended, and which kind of reason it had, but not who is
    banned. The details of the trade show it, so that the user can explain a delay to a mediator. A
    hold which ended while the node was not running ends in this record at the next start. The record
    also ends when the payout is published and when the trade leaves the open trades. The node does
    not send it to anybody.

### Bans before the deposit

11. A ban fails the trade instead of putting it on hold at the steps before the taker fee is
    published, and when the buyer gets the payment account of the seller. In the second case the
    buyer does not send its own payment account, and does not add the deposit transaction to its
    wallet, which would publish it at the next start.

### BSQ swaps

12. A BSQ swap checks the stops, pauses and bans at its first step and again at each later step
    before the node signs the swap transaction, as maker and as taker. The seller as maker checks them
    once more before it sends its signature, as it closes its offer in between. If one applies, the
    node does not sign or keeps its signature, and the swap fails at once with the reason. It is not
    put on hold, and does not continue when the reason ends. The closed offer stays closed.
13. A swap for which the node has sent its signature goes on. The buyer publishes the transaction in the same step in
    which it signs, and the seller processes the published transaction of the buyer.

## Reasons

- Rule 1, required update and stop on all versions: the problem can be in a step which a running
  trade still takes, and the payout cannot be undone.
- Rule 1, bans: a banned trader must not complete a trade because the ban arrived after the deposit.
  A ban which ends, for example because the user withdraws the answer to a security advisory, must not leave a
  failed trade behind.
- Rule 1: a security problem can also concern the later steps of a trade, and the payout is the step
  which cannot be undone.
- Rule 1, address of the peer: the node writes the address of the peer into the contract when it
  creates the contract. Once the trade has its contract, the address of a message does not count,
  so it neither begins nor ends a hold.
- Rule 3, take offer process: the peer waits for the answer only until its own timeout.
- Rule 3, deposit: the seller of a fiat trade waits for the payment account of the buyer anyway, so
  it can also wait for the end of a hold. This keeps the bitcoin of both traders free only until the
  buyer publishes the deposit, see rule 5. The seller of an altcoin trade publishes it right after
  sending it, without a step in between which could wait.
- Rule 5, deposit: the buyer has got the complete transaction before the seller publishes it. It can
  publish it at any time, and its wallet does so at the next start. The bitcoin of the seller is
  locked then, and the messages of the peer and a dispute need the trade among the open trades.
- Rule 5, signatures: the ID of a transaction does not cover them, and an unconfirmed transaction is
  only what a peer relayed, see [`payout-seen-in-network.md`](payout-seen-in-network.md). If the seller
  took one which can never be mined for the deposit, it would not publish its own.
- Rule 5: a message which has arrived is not sent again. If the node ignored it, the trade could not
  continue after the hold. The account of the buyer is sent as well, because the seller has all
  signatures of the buyer at that step.
- Rule 6: a user who follows a ban does not pay out to the banned trader, also not by a mediation.
  The arbitration stays the way out for a trade whose ban does not end: it needs no signature for the
  peer, and the arbitrator decides about the reimbursement.
- Rule 6, signature: the peer can publish the payout with the signature of the user. The hold cannot
  stop that once the user has accepted the result.
- Rule 6, waiting security advisory: the user has not decided to follow the security advisory. The mediated payout uses
  neither the currency nor the payment method, so the end of their support must not lock the bitcoin.
- Rule 9: the end of a pause can be the acceptance of the stop of the auto-confirmation.
- Rule 11: the buyer must not give its account data to a banned trader. The seller of a fiat trade
  does not publish the deposit without them, so the bitcoin of both traders stay free if the buyer
  does not publish it either. The seller of an altcoin trade can have published it already.
- Rule 12: a swap times out after 40 seconds and locks no funds before its transaction is published, so
  failing it costs nothing, and the user can start another one. A hold would mostly end by the
  timeout, without a reason for the user.
- Rule 13: a signature which the peer has got cannot be taken back. If a security advisory arrives after the seller
  has sent its signature and stops the swap at the buyer, the rules of
  [`bsq-swap-seller-signing.md`](bsq-swap-seller-signing.md) apply to that signature.
- The trade period goes on during a hold. A mediator can consider the delay, for which rule 10 keeps the
  times.

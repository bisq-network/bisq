# Notice effects

## Scope

This specification defines what an accepted entry of a [signed notice](signed-notices.md) changes in
the node, and how the bans of the release, the network filter and the notices add up. Which entries
are accepted is defined in [notice-decisions.md](notice-decisions.md).

## Rules

### Sources

1. The node bans and stops what at least one of these sources bans or stops:
   - the ban list of the release,
   - the network filter, as long as the release still applies it,
   - the accepted entries of the notices.

   No source can lift what another one bans or stops. The choices of the user decide only which
   entries of the ban list and of the notices apply, see rules 2 and 7. A ban option on the command
   line is no source, but it replaces the persisted bans of seed nodes and Bitcoin nodes for its
   run, see rule 8.
2. The bans of traders, offers and payment accounts on the ban list of the release apply only if the
   ban list choice of the user is not a rejection. The other bans of the ban list always apply: those
   of network peers, mediators, refund agents, seed nodes, Bitcoin nodes, price relay nodes, signers
   of account witnesses, explorers, currencies and payment methods.

### Entries

3. An accepted stop of a software notice has the same effect as the corresponding field of the
   network filter:

   | Entry | Effect |
   | --- | --- |
   | Trading below a version | New trades stop, see [`../offer/new-trade-stops.md`](../offer/new-trade-stops.md) |
   | DAO below a version, or the DAO | The DAO stops |
   | BSQ swaps | BSQ swaps stop, as maker and as taker, see [`../offer/new-trade-stops.md`](../offer/new-trade-stops.md) |
   | API | Offers cannot be taken with the API |
   | Auto-confirmation | The auto-confirmation of XMR trades stops, also for open trades |

4. An accepted trader or payment account of a trade notice is banned from trading, as the traders
   and payment accounts of the network filter are. A ban of any source matches no account which has
   no value in the field of the ban. For trades which are running, see rule 7.
5. An accepted mediator or refund agent of a node notice is not selected for new trades. An accepted
   seed node or Bitcoin node is avoided from the next start, as the node selects them before it
   receives notices, unless the command line of that start sets the ban option, see rule 8. An
   accepted price relay node is avoided from the next request of prices, unless no other one is left.
6. A change of the network filter, of a notice or of a decision takes effect without a restart, with
   two exceptions: the seed nodes and Bitcoin nodes of rule 5, and the end of a stop of the
   auto-confirmation for the open trades whose proof was already sent, which it checks again only
   after a restart. A trade notices a change at its next step, see rule 7.

### Running trades

7. A trade checks the bans of the trader, the offer and the payment account of the peer at the
   steps of the trade protocol which move it forward, for example when the buyer reports the
   payment, when the seller confirms it and when a trader accepts the result of a mediation. A ban
   stops the trade at that step.
   - Until the node has seen the deposit transaction in the Bitcoin network or has started to
     broadcast it, every source counts. For an offer other than a fiat offer, the buyer counts the
     deposit from the message of the seller which carries it, as that seller broadcasts it at once.
   - After that, the deposit locks the funds of both traders until the trade completes or a dispute
     ends. Then the bans of the network filter count, and those of the ban list and of the notices
     only if the halt choice of the user is not a rejection.
   - When a trader accepts the result of a mediation, and when the node publishes the payout which
     both traders have accepted, only the bans of the network filter count, whatever the halt choice
     is.
   - The ban of a currency or a payment method on the ban list of the release stops the trade at each
     of these steps except at the two steps of the mediated payout, whatever the halt choice is.
   - A BSQ swap locks no funds before it completes, so every source counts.

### Persisted node bans

8. The node writes the seed, Bitcoin and price relay nodes to avoid into its config file, as it needs
   them before it connects at the next start. One writer combines the bans of the network filter with
   the accepted entries of the node notice, so that the removal of the filter or the filter switch of
   the release removes only the bans of the filter. If the file cannot be written, the bans of price
   relay nodes still apply for the run. At each start, the node adds accepted entries which the file
   lacks. A value which the command line gives one of these options replaces the value of the file
   for that run and is not written into the file, from which the node takes the bans of the last
   start. In such a run the bans of the file, also the accepted entries, do not count for the seed
   nodes or Bitcoin nodes of that option. The node avoids the price relay nodes of the command line
   only until it knows whether there is a network filter (rule 9). It avoids the accepted price
   relay nodes also in such a run.
9. Until the node knows whether there is a network filter, it only adds accepted entries to these
   options, so that the bans of the filter of the last start stay in place until then.
   - If the user withdraws an answer or a newer notice lifts a ban meanwhile, the node removes only an
     entry which it has added since the start. An older one can also be a ban of the filter.
   - The node knows it when it holds a filter, or when it has received the initial data of another node
     which contains none. If it has already given up on the seed nodes when that data arrives, it knows
     it from the next start at which a seed node answers. A node whose bans cover every seed node
     requests no data at its start and usually does not learn it, see the known gaps of
     [`signed-notices.md`](signed-notices.md).

## Reasons

- Rule 1: the network filter stays the base protection until it is turned off. The notices only add
  bans and stops, so they cannot lower that protection.
- Rule 2: the bans of network peers, agents, signers and nodes protect the network or values which
  both traders need to be the same. A node which ignored them would fail trades with others or put
  other users at risk.
- Rule 4: a ban names one account or its holder, and an empty field names none.
- Rule 5: the node selects seed and Bitcoin nodes at the start, before notices arrive.
- Rule 7: a trade which stops after the deposit leaves the funds to a dispute. The user decides
  once whether a ban which arrives during a trade does that. Before the deposit, a stop costs at most
  the fees, and the payment accounts of the traders are checked only then. The network filter is the
  base protection which the user cannot reject, until it is removed.
- Rule 7, deposit: the trade phase does not tell when the deposit locks the funds. The buyer receives
  the deposit before the seller of a fiat offer publishes it, as that seller waits for the payment
  account of the buyer, and the buyer checks the account of the seller before it sends its own.
  Sellers wait for it since v1.10.5. Earlier versions apply the minimum version for trading of the
  network filter, which excludes them, also when this version has turned the filter off. A filter
  without that minimum would let them trade again. The seller of another offer publishes the deposit
  when it sends it, so a stop at that point would leave the funds to a dispute. The seller enters the
  phase only when its broadcast has ended. A node which has not observed the deposit lets every
  source count, as all bans did before the halt choice existed.
- Rule 7, mediation: a trade which a ban has halted waits for a dispute, and the result of the
  mediation releases its funds. A mediator has decided it and both traders sign it. If the ban stopped
  the user here as well, their bitcoin would stay locked until an arbitration. The payout does not
  use the currency or the payment method, so the end of their support must not stop it.
- Rule 8: an earlier version wrote only the bans of the filter and removed them when the filter was
  gone. With two sources, the removal of one must not remove the bans of the other.
- Rule 8, command line: an operator sets such an option for one run. Written into the file, its
  value would count for all later runs and replace the bans which the file held. That the value
  replaces the bans of the file for its run, and that the filter replaces it for the price relay
  nodes, is how these options worked before the notices. The maintainers have not decided whether
  such a start should add the bans of the file instead.
- Rule 9: a node which reaches no seed node at the start may not learn during the whole run whether
  there is a filter. The bans which its user has accepted must not wait for that.

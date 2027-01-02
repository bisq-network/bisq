# Security Advisory effects

## Scope

This specification defines what an accepted entry of a [security advisory](security-advisories.md) changes in
the node, and how the bans of the release, the network filter and the security advisories add up. Which entries
are accepted is defined in [security-advisory-decisions.md](security-advisory-decisions.md).

## Rules

### Sources

1. The node bans and stops what at least one of these sources bans or stops:
   - the ban list of the release,
   - the network filter, if the release applies it. The release has turned it off, so only older
     versions apply it. The rules below which name it describe a release which applies it,
   - the accepted entries of the security advisories.

   No source can lift what another one bans or stops. The choices of the user decide only which
   entries of the ban list and of the security advisories apply, see rules 2 and 7. A ban option on the command
   line is no source, but it replaces the persisted bans of seed nodes and Bitcoin nodes for its
   run, see rule 8.
2. The bans of traders, offers and payment accounts on the ban list of the release apply only if the
   ban list choice of the user is not a rejection. The other bans of the ban list always apply: those
   of network peers, mediators, refund agents, seed nodes, Bitcoin nodes, price relay nodes, signers
   of account witnesses, explorers, currencies and payment methods.

### Entries

3. An accepted stop of a software security advisory has the same effect as the corresponding field of the
   network filter. The filter has no field for the stop of trading on all versions, which has the
   same effect as a required version which the node does not have:

   | Entry | Effect |
   | --- | --- |
   | Trading below a version | New trades stop, see [`../offer/new-trade-stops.md`](../offer/new-trade-stops.md), and running trades are on hold until the update, see [`../trade/trade-holds.md`](../trade/trade-holds.md). The windows say that an update is needed to continue them |
   | Trading on all versions | As trading below a version, but until the signers end the stop or the user withdraws the answer. The windows and the API do not ask for an update. They name this stop also if a newer version is required as well |
   | DAO below a version, or the DAO | The DAO stops |
   | BSQ swaps | BSQ swaps stop, as maker and as taker, see [`../offer/new-trade-stops.md`](../offer/new-trade-stops.md) |
   | API | Offers cannot be taken with the API |
   | Auto-confirmation | The auto-confirmation of XMR trades stops, also for open trades |

4. An accepted trader or payment account of a trade security advisory is banned from trading, as the traders
   and payment accounts of the network filter are. A ban of any source matches no account which has
   no value in the field of the ban. For trades which are running, see rule 7.
5. An accepted mediator or refund agent of a node security advisory is not selected for new trades. For open
   trades with this agent, see
   [`../dispute/suspended-dispute-agents.md`](../dispute/suspended-dispute-agents.md). If the maker
   of an offer has selected it, the taker starts no trade, see rule 6 of "Offer and wallet" of
   [`../offer/take-offer-preconditions.md`](../offer/take-offer-preconditions.md). An accepted seed
   node or Bitcoin node is avoided among the default nodes of the release from the next start,
   as the node selects them before it receives security advisories, unless the command line of that start sets
   the ban option, see rule 8. Manually configured custom seed nodes and custom Bitcoin nodes are
   not filtered by persisted bans. An accepted price relay node is avoided from the next request of
   prices, unless no other one is left.
6. A change of the network filter, of a security advisory or of a decision takes effect without a restart, with
   two exceptions: the seed nodes and Bitcoin nodes of rule 5, and the end of a stop of the
   auto-confirmation for the open trades whose proof was already sent, which it checks again only
   after a restart. A running trade notices a change at once, see rule 7.

### Running trades

7. A ban of the trader, the offer or the payment account of the peer puts a running trade on hold,
   see [`../trade/trade-holds.md`](../trade/trade-holds.md), or fails it at the steps which that
   specification names.
   - Every source counts, before and after the deposit. After the deposit, the funds of both traders
     then stay locked until an arbitrator has decided about the trade, or until the ban ends. The
     ban also holds the payout of a mediation, see rule 6 of
     [`../trade/trade-holds.md`](../trade/trade-holds.md).
   - The ban of a currency or a payment method on the ban list of the release has the same effect,
     except on the payout of a mediation.
   - Every source counts for a BSQ swap as well. A ban fails it at the next step before the
     node signs, see rule 12 of [`../trade/trade-holds.md`](../trade/trade-holds.md).

### Persisted node bans

8. The node writes the seed, Bitcoin and price relay nodes to avoid into its config file, as it needs
   them before it connects at the next start. One writer combines the bans of the network filter with
   the accepted entries of the node security advisory, so that the removal of the filter or the filter switch of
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
   - If the user withdraws an answer or a newer security advisory lifts a ban meanwhile, the node removes only an
     entry which it has added since the start. An older one can also be a ban of the filter.
   - The node knows it when it holds a filter, or when it has received the initial data of another node
     which contains none. If it has already given up on the seed nodes when that data arrives, it knows
     it from the next start at which a seed node answers. A node whose bans cover every seed node
     requests no data at its start and usually does not learn it, see the known gaps of
     [`security-advisories.md`](security-advisories.md).

## Reasons

- Rule 1: the security advisories only add bans and stops, so they cannot lower the protection of the ban list.
  The network filter applied without a decision of the user, and the security advisories replace it.
- Rule 2: the bans of network peers, agents, signers and nodes protect the network or values which
  both traders need to be the same. A node which ignored them would fail trades with others or put
  other users at risk.
- Rule 3, both stops of trading: an update does not end the stop on all versions, so a user who
  updates because the application asked for it would still not be able to trade.
- Rule 4: a ban names one account or its holder, and an empty field names none.
- Rule 5: the node selects seed and Bitcoin nodes at the start, before security advisories arrive. Manual custom
  seed nodes and custom Bitcoin nodes already bypassed persisted filter bans; the maintainers have
  not decided whether accepted node security advisories or the ban list should filter custom node selections.
- Rule 7: a trade which stays on hold after the deposit leaves the funds to a dispute, and one which
  stops before it costs at most the fees. A user who accepts a ban accepts both, so that a banned
  trader cannot complete a trade because the ban arrived after the deposit. The windows say it
  before the user decides.
- Rule 7, mediation: the payout of a mediation needs the signature of the user and can pay the banned
  trader, so it is a trade with them like any other step. The price is that the bitcoin of the user
  stay locked until an arbitration, which can start only after the lock time of the trade.
- Rule 8: an earlier version wrote only the bans of the filter and removed them when the filter was
  gone. With two sources, the removal of one must not remove the bans of the other.
- Rule 8, command line: an operator sets such an option for one run. Written into the file, its
  value would count for all later runs and replace the bans which the file held. That the value
  replaces the bans of the file for its run, and that the filter replaces it for the price relay
  nodes, is how these options worked before the security advisories. The maintainers have not decided whether
  such a start should add the bans of the file instead.
- Rule 9: a node which reaches no seed node at the start may not learn during the whole run whether
  there is a filter. The bans which its user has accepted must not wait for that.

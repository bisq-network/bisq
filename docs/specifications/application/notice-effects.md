# Notice effects

## Scope

This specification defines what an accepted entry of a [signed notice](signed-notices.md) changes in
the node, and how the bans of the release, the network filter and the notices add up. Which entries
are accepted is defined in [notice-decisions.md](notice-decisions.md).

## Rules

### Sources

1. The node bans and stops what at least one of these sources bans or stops:
   - the ban list of the release,
   - the network filter, if the release applies it,
   - the accepted entries of the notices.

   No source can lift what another one bans or stops. The choices of the user decide only which
   entries of the ban list and of the notices apply, see rules 2 and 7.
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
   receives notices. An accepted price relay node is avoided from the next request of prices, unless
   no other one is left.
6. A change of the network filter, of a notice or of a decision takes effect without a restart, with
   two exceptions: the seed nodes and Bitcoin nodes of rule 5, and the end of a stop of the
   auto-confirmation for the open trades whose proof was already sent, which it checks again only
   after a restart.

### Running trades

7. A ban of the trader, the offer or the payment account of the peer fails a running trade at its
   next filter check, as a ban of the network filter does. Every source counts.

## Reasons

- Rule 1: the notices only add bans and stops, so they cannot lower the protection of the ban list.
  The network filter applied without a decision of the user, and the notices replace it.
- Rule 2: the bans of network peers, agents, signers and nodes protect the network or values which
  both traders need to be the same. A node which ignored them would fail trades with others or put
  other users at risk.
- Rule 4: a ban names one account or its holder, and an empty field names none.
- Rule 5: the node selects seed and Bitcoin nodes at the start, before notices arrive.

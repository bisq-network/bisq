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

   No source can lift what another one bans or stops.
2. The bans of traders, offers and payment accounts on the ban list of the release apply only if the
   ban list choice of the user is not a rejection. The other bans of the ban list always apply: those
   of network peers, mediators, refund agents, seed nodes, Bitcoin nodes, price relay nodes, signers
   of account witnesses, explorers, currencies and payment methods.

### Entries

3. An accepted stop of a software notice has the same effect as the corresponding field of the
   network filter:

   | Entry | Effect |
   | --- | --- |
   | Trading below a version | The node neither publishes offers nor creates or takes them, as when the network filter requires a newer version for trading |
   | DAO below a version, or the DAO | The DAO stops |
   | BSQ swaps | BSQ swaps stop |
   | API | Offers cannot be taken with the API |
   | Auto-confirmation | The auto-confirmation of XMR trades stops, also for open trades |

4. An accepted trader or payment account of a trade notice is banned from trading, as the traders
   and payment accounts of the network filter are.
5. An accepted mediator or refund agent of a node notice is not selected for new trades. An accepted
   seed node or Bitcoin node is avoided from the next start, as the node selects them before it
   receives notices. An accepted price relay node is avoided at once.
6. A change of the network filter, of a notice or of a decision takes effect without a restart, with
   two exceptions: the seed nodes and Bitcoin nodes of rule 5, and the end of a stop of the
   auto-confirmation for the open trades whose proof was already sent, which it checks again only
   after a restart.

### Persisted node bans

7. The node writes the seed, Bitcoin and price relay nodes to avoid into its config file, as it needs
   them before it connects at the next start. One writer combines the bans of the network filter with
   the accepted entries of the node notice, so that the removal of the filter or the filter switch of
   the release removes only the bans of the filter.
8. Until the node knows whether there is a network filter, it does not change these options, so that
   the bans of the filter of the last start stay in place until then.

## Reasons

- Rule 1: the network filter stays the base protection until it is turned off. The notices only add
  bans and stops, so they cannot lower that protection.
- Rule 2: the bans of network peers, agents, signers and nodes protect the network or values which
  both traders need to be the same. A node which ignored them would fail trades with others or put
  other users at risk.
- Rule 5: the node selects seed and Bitcoin nodes at the start, before notices arrive.
- Rule 7: an earlier version wrote only the bans of the filter and removed them when the filter was
  gone. With two sources, the removal of one must not remove the bans of the other.
